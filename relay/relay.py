"""Small, opaque relay for one two-device ledger per book ID."""

import argparse
import base64
import hashlib
import hmac
import json
import re
import sqlite3
import time
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

UUID = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
BASE64 = re.compile(r"[A-Za-z0-9_-]+")
INVITE_TTL = 300
MAX_REQUEST = 256 * 1024
BATCH = 96

SCHEMA = """
CREATE TABLE IF NOT EXISTS books (
    id TEXT PRIMARY KEY, owner TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS devices (
    book TEXT NOT NULL, id TEXT NOT NULL, token TEXT NOT NULL, name TEXT NOT NULL,
    ack INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (book,id)
);
CREATE TABLE IF NOT EXISTS invites (
    book TEXT PRIMARY KEY, id TEXT NOT NULL, proof TEXT NOT NULL, expires INTEGER NOT NULL,
    owner_public TEXT NOT NULL, guest TEXT, guest_public TEXT, guest_token TEXT, guest_name TEXT,
    owner_ok INTEGER NOT NULL DEFAULT 0, guest_ok INTEGER NOT NULL DEFAULT 0, envelope TEXT
);
CREATE TABLE IF NOT EXISTS events (
    seq INTEGER PRIMARY KEY AUTOINCREMENT, book TEXT NOT NULL, operation TEXT NOT NULL,
    id TEXT NOT NULL, device TEXT NOT NULL, base INTEGER NOT NULL, sealed TEXT NOT NULL,
    UNIQUE (book, operation), UNIQUE (book, id, base)
);
CREATE INDEX IF NOT EXISTS events_cursor ON events (book, seq);
"""


class ApiError(Exception):
    def __init__(self, status, message, **details):
        super().__init__(message)
        self.status = status
        self.payload = {"error": message, **details}


def identifier(value):
    if not isinstance(value, str) or not UUID.fullmatch(value):
        raise ApiError(400, "invalid_id")
    return value


def integer(value):
    if type(value) is not int or not 0 <= value < 2**53:
        raise ApiError(400, "invalid_number")
    return value


def encoded(value, minimum, maximum=None):
    maximum = minimum if maximum is None else maximum
    if not isinstance(value, str) or len(value) > (maximum * 4 + 2) // 3 or not BASE64.fullmatch(value):
        raise ApiError(400, "invalid_encoding")
    try:
        raw = base64.urlsafe_b64decode(value + "=" * (-len(value) % 4))
    except ValueError:
        raise ApiError(400, "invalid_encoding") from None
    if not minimum <= len(raw) <= maximum or base64.urlsafe_b64encode(raw).decode().rstrip("=") != value:
        raise ApiError(400, "invalid_encoding")
    return raw


def token_hash(value):
    return hashlib.sha256(encoded(value, 32)).hexdigest()


def display_name(value):
    if not isinstance(value, str) or not 1 <= len(value.strip()) <= 64 or not value.isprintable():
        raise ApiError(400, "invalid_name")
    return value.strip()


def public_key(value):
    if encoded(value, 65)[0] != 4:
        raise ApiError(400, "invalid_key")
    return value


def change(row):
    return {key: row[key] for key in ("seq", "operation", "id", "device", "base", "sealed")}


class Relay:
    def __init__(self, path):
        self.path = path
        with self.connection() as db:
            db.executescript(SCHEMA)

    @contextmanager
    def connection(self):
        db = sqlite3.connect(self.path, timeout=10)
        db.row_factory = sqlite3.Row
        try:
            db.execute("PRAGMA journal_mode=WAL")
            yield db
        finally:
            db.close()

    @staticmethod
    def authorized(db, book, device, token):
        row = db.execute("SELECT token FROM devices WHERE book=? AND id=?", (book, device)).fetchone()
        if not row or not hmac.compare_digest(row["token"], token):
            raise ApiError(403, "device_not_authorized")

    @staticmethod
    def invitation(db, book, invite, owner):
        pair = db.execute("SELECT * FROM invites WHERE book=? AND id=?", (book, invite)).fetchone()
        if not pair:
            raise ApiError(410, "invite_expired")
        complete = pair["owner_ok"] and pair["guest_ok"]
        if not complete and pair["expires"] <= time.time():
            raise ApiError(410, "invite_expired")
        return pair

    def handle(self, path, payload, bearer):
        if path not in {
            "/v1/books", "/v1/invites", "/v1/claim", "/v1/pair/status", "/v1/pair/approve",
            "/v1/pair/cancel", "/v1/push", "/v1/pull"
        }:
            raise ApiError(404, "not_found")
        book = identifier(payload.get("book"))
        device = identifier(payload.get("device"))
        token = token_hash(bearer)
        with self.connection() as db, db:
            db.execute("BEGIN IMMEDIATE")
            owner_row = db.execute("SELECT owner FROM books WHERE id=?", (book,)).fetchone()
            owner = owner_row["owner"] if owner_row else None
            if path == "/v1/books":
                if owner and owner != device:
                    raise ApiError(409, "book_exists")
                if owner:
                    self.authorized(db, book, device, token)
                else:
                    name = display_name(payload.get("name"))
                    db.execute("INSERT INTO books VALUES (?,?)", (book, device))
                    db.execute("INSERT INTO devices (book,id,token,name) VALUES (?,?,?,?)", (book, device, token, name))
                return {"ok": True}
            if owner is None:
                raise ApiError(404, "book_not_found")
            if path.startswith("/v1/pair/") or path == "/v1/claim":
                return self.pair(db, path, payload, token, book, device, owner)
            self.authorized(db, book, device, token)
            if path == "/v1/invites":
                if owner != device or db.execute("SELECT COUNT(*) FROM devices WHERE book=?", (book,)).fetchone()[0] != 1:
                    raise ApiError(409, "book_already_paired")
                invite = identifier(payload.get("invite"))
                proof = payload.get("proof")
                encoded(proof, 32)
                owner_key = public_key(payload.get("publicKey"))
                existing = db.execute("SELECT * FROM invites WHERE book=?", (book,)).fetchone()
                if existing and existing["id"] == invite:
                    if existing["owner_public"] != owner_key or existing["proof"] != proof:
                        raise ApiError(409, "invite_mismatch")
                    if existing["expires"] <= time.time():
                        raise ApiError(410, "invite_expired")
                    return {"expires": existing["expires"]}
                expires = int(time.time()) + INVITE_TTL
                db.execute("DELETE FROM invites WHERE book=?", (book,))
                db.execute(
                    "INSERT INTO invites (book,id,proof,expires,owner_public) VALUES (?,?,?,?,?)",
                    (book, invite, proof, expires, owner_key),
                )
                return {"expires": expires}
            if path == "/v1/push":
                return self.push(db, payload, book, device)
            return self.pull(db, payload, book, device)

    def pair(self, db, path, payload, token, book, device, owner):
        invite = identifier(payload.get("invite"))
        pair = self.invitation(db, book, invite, owner)
        complete = bool(pair["owner_ok"] and pair["guest_ok"])
        if path == "/v1/claim":
            proof = payload.get("proof")
            encoded(proof, 32)
            if device == owner or not hmac.compare_digest(proof, pair["proof"]):
                raise ApiError(403, "invalid_invite")
            guest_key = public_key(payload.get("publicKey"))
            name = display_name(payload.get("name"))
            if pair["guest"] is not None:
                if device != pair["guest"] or not hmac.compare_digest(token, pair["guest_token"]) or guest_key != pair["guest_public"]:
                    raise ApiError(409, "invite_already_claimed")
            else:
                if complete or db.execute("SELECT COUNT(*) FROM devices WHERE book=?", (book,)).fetchone()[0] != 1:
                    raise ApiError(409, "book_already_paired")
                db.execute(
                    "UPDATE invites SET guest=?,guest_public=?,guest_token=?,guest_name=? WHERE book=?",
                    (device, guest_key, token, name, book),
                )
        elif device == owner:
            self.authorized(db, book, device, token)
        elif device != pair["guest"] or not hmac.compare_digest(token, pair["guest_token"]):
            raise ApiError(403, "device_not_authorized")

        if path == "/v1/pair/cancel":
            if complete:
                raise ApiError(409, "book_already_paired")
            db.execute("DELETE FROM invites WHERE book=?", (book,))
            return {"ok": True}
        if path == "/v1/pair/approve" and not complete:
            if pair["guest"] is None:
                raise ApiError(409, "waiting_for_guest")
            if device == owner:
                envelope = payload.get("envelope")
                encoded(envelope, 60)
                db.execute("UPDATE invites SET owner_ok=1,envelope=COALESCE(envelope,?) WHERE book=?", (envelope, book))
            else:
                db.execute("UPDATE invites SET guest_ok=1 WHERE book=?", (book,))
            updated = db.execute("SELECT * FROM invites WHERE book=?", (book,)).fetchone()
            if updated["owner_ok"] and updated["guest_ok"]:
                db.execute(
                    "INSERT INTO devices (book,id,token,name) VALUES (?,?,?,?)",
                    (book, updated["guest"], updated["guest_token"], updated["guest_name"]),
                )

        pair = db.execute("SELECT * FROM invites WHERE book=?", (book,)).fetchone()
        complete = bool(pair["owner_ok"] and pair["guest_ok"])
        owner_name = db.execute("SELECT name FROM devices WHERE book=? AND id=?", (book, owner)).fetchone()["name"]
        return {
            "owner": owner, "ownerPublic": pair["owner_public"], "ownerName": owner_name, "guest": pair["guest"],
            "guestPublic": pair["guest_public"], "guestName": pair["guest_name"], "ownerOK": bool(pair["owner_ok"]),
            "guestOK": bool(pair["guest_ok"]), "expires": pair["expires"],
            "envelope": pair["envelope"] if complete and device == pair["guest"] else None,
        }

    @staticmethod
    def push(db, payload, book, device):
        operation = identifier(payload.get("operation"))
        item = identifier(payload.get("id"))
        base = integer(payload.get("base"))
        sealed = payload.get("sealed")
        encoded(sealed, 29, 96 * 1024)
        repeated = db.execute("SELECT * FROM events WHERE book=? AND operation=?", (book, operation)).fetchone()
        if repeated:
            if (repeated["device"], repeated["id"], repeated["base"]) != (device, item, base):
                raise ApiError(409, "operation_mismatch")
            return change(repeated)
        latest = db.execute(
            "SELECT * FROM events WHERE book=? AND id=? ORDER BY base DESC LIMIT 1", (book, item)
        ).fetchone()
        if base != (latest["base"] + 1 if latest else 0):
            raise ApiError(409, "version_conflict", current=change(latest) if latest else None)
        seq = db.execute(
            "INSERT INTO events (book,operation,id,device,base,sealed) VALUES (?,?,?,?,?,?)",
            (book, operation, item, device, base, sealed),
        ).lastrowid
        return change(db.execute("SELECT * FROM events WHERE seq=?", (seq,)).fetchone())

    @staticmethod
    def pull(db, payload, book, device):
        cursor = integer(payload.get("cursor"))
        latest = db.execute("SELECT COALESCE(MAX(seq),0) FROM events WHERE book=?", (book,)).fetchone()[0]
        if cursor > latest:
            raise ApiError(409, "invalid_cursor")
        db.execute("UPDATE devices SET ack=MAX(ack,?) WHERE book=? AND id=?", (cursor, book, device))
        peer = db.execute("SELECT ack FROM devices WHERE book=? AND id<>?", (book, device)).fetchone()
        rows = db.execute(
            "SELECT * FROM events WHERE book=? AND seq>? ORDER BY seq LIMIT ?", (book, cursor, BATCH)
        )
        return {"changes": [change(row) for row in rows], "latest": latest, "peerAck": peer["ack"] if peer else None}


def http_handler(relay):
    class Handler(BaseHTTPRequestHandler):
        def setup(self):
            super().setup()
            self.request.settimeout(15)

        def send_json(self, status, body):
            encoded_body = json.dumps(body, separators=(",", ":")).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(encoded_body)))
            self.end_headers()
            self.wfile.write(encoded_body)

        def do_GET(self):
            if self.path == "/health":
                self.send_json(200, {"ok": True})
            else:
                self.send_json(404, {"error": "not_found"})

        def do_POST(self):
            try:
                if self.headers.get_content_type() != "application/json":
                    raise ApiError(415, "invalid_content_type")
                length = self.headers.get("Content-Length", "")
                if not length.isdecimal() or len(length) > 10 or not 0 < int(length) <= MAX_REQUEST:
                    raise ApiError(413, "invalid_size")
                scheme, _, bearer = self.headers.get("Authorization", "").partition(" ")
                if scheme != "Bearer":
                    raise ApiError(401, "missing_credentials")
                body = json.loads(self.rfile.read(int(length)))
                if not isinstance(body, dict):
                    raise ApiError(400, "invalid_json")
                self.send_json(200, relay.handle(self.path, body, bearer))
            except ApiError as exc:
                self.send_json(exc.status, exc.payload)
            except (ValueError, UnicodeDecodeError):
                self.send_json(400, {"error": "invalid_json"})
            except sqlite3.Error:
                self.send_json(503, {"error": "relay_busy"})
            except (TimeoutError, BrokenPipeError, ConnectionResetError):
                return

        def log_message(self, _format, *_args):
            pass

    return Handler


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--bind", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--db", type=Path, default=Path("ledger.sqlite3"))
    options = parser.parse_args()
    options.db.parent.mkdir(parents=True, exist_ok=True)
    with ThreadingHTTPServer((options.bind, options.port), http_handler(Relay(options.db))) as server:
        print(f"Ledger relay listening on {options.bind}:{server.server_port}", flush=True)
        server.serve_forever()


if __name__ == "__main__":
    main()
