import base64
import concurrent.futures
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from uuid import uuid4

from relay import ApiError, Relay


def uid():
    return str(uuid4())


def blob(value, size):
    return base64.urlsafe_b64encode(bytes([value]) * size).decode().rstrip("=")


class RelayTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.relay = Relay(Path(self.directory.name) / "relay.sqlite3")
        self.book, self.owner, self.guest, self.third, self.invite = [uid() for _ in range(5)]
        self.keys = {device: blob(index, 32) for index, device in enumerate([self.owner, self.guest, self.third], 1)}
        self.public = blob(4, 65)
        self.proof = blob(7, 32)
        self.call("books", self.owner, name="Apple")
        self.call("invites", self.owner, invite=self.invite, proof=self.proof, publicKey=self.public)

    def call(self, route, device, **values):
        return self.relay.handle(f"/v1/{route}", dict(book=self.book, device=device, **values), self.keys[device])

    def claim(self, device):
        return self.call("claim", device, name="Android", invite=self.invite, proof=self.proof, publicKey=self.public)

    def approves(self, device):
        sealed = {"envelope": blob(11, 60)} if device == self.owner else {}
        return self.call("pair/approve", device, invite=self.invite, **sealed)

    def test_two_approvals_one_guest_and_no_early_envelope(self):
        self.claim(self.guest)
        with self.assertRaises(ApiError) as error:
            self.claim(self.third)
        self.assertEqual(409, error.exception.status)
        self.assertIsNone(self.approves(self.owner)["envelope"])
        self.assertIsNone(self.call("pair/status", self.guest, invite=self.invite)["envelope"])
        with self.assertRaises(ApiError) as error:
            self.call("pull", self.guest, cursor=0)
        self.assertEqual(403, error.exception.status)
        self.assertEqual(self.approves(self.guest)["envelope"], blob(11, 60))
        self.assertTrue(self.approves(self.guest)["guestOK"])
        self.assertIsNone(self.approves(self.owner)["envelope"])
        with self.assertRaises(ApiError):
            self.call("invites", self.owner, invite=uid(), proof=self.proof, publicKey=self.public)

    def test_idempotence_cas_race_and_ack(self):
        self.claim(self.guest)
        self.approves(self.guest)
        self.approves(self.owner)
        record, operation = uid(), uid()
        event = self.call("push", self.owner, id=record, operation=operation, base=0, sealed=blob(17, 44))
        retry = self.call("push", self.owner, id=record, operation=operation, base=0, sealed=blob(19, 45))
        self.assertEqual(event, retry)
        def concurrent_edit(device):
            try:
                return self.call("push", device, id=record, operation=uid(), base=1, sealed=blob(20, 45))
            except ApiError as error:
                self.assertEqual(409, error.status)
                self.assertEqual("version_conflict", error.payload["error"])
                return error.payload["current"]
        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
            accepted = list(pool.map(concurrent_edit, [self.owner, self.guest]))
        self.assertEqual(accepted[0], accepted[1])
        pull = self.call("pull", self.guest, cursor=0)
        self.assertEqual([item["base"] for item in pull["changes"]], [0, 1])
        self.call("pull", self.guest, cursor=pull["latest"])
        self.assertEqual(pull["latest"], self.call("pull", self.owner, cursor=0)["peerAck"])

    def test_expiry(self):
        with patch("relay.time.time", return_value=2**40), self.assertRaises(ApiError) as error:
            self.claim(self.guest)
        self.assertEqual(410, error.exception.status)


if __name__ == "__main__":
    unittest.main()
