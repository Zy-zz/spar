import Foundation

@main
struct AppleCoreCheck {
    static func main() async throws {
        precondition(LedgerDay.preceding("2026-11-19", month: false, available: ["2026-11-09", "2026-11-14"]) == "2026-11-14")
        precondition(LedgerDay.preceding("2026-11-19", month: true, available: ["2026-10-22"]) == "2026-10-22")
        let key = try LedgerCrypto.decode(LedgerCrypto.randomKey(), size: 32)
        let ciphertext = try LedgerCrypto.seal(Data("栗子拿铁".utf8), key: key, context: "record-1")
        let text = try LedgerCrypto.open(ciphertext, key: key, context: "record-1")
        precondition(String(decoding: text, as: UTF8.self) == "栗子拿铁")
        precondition((try? LedgerCrypto.open(ciphertext, key: key, context: "record-2")) == nil)
        var record = LedgerRecord()
        record.day = "2026-11-19"
        record.time = "17:42"
        record.zone = "Asia/Shanghai"
        record.product = "Chestnut Latte"
        record.brand = "坡上咖啡"
        record.place = "五原路"
        record.review = "尾韵柔和"
        record.score = 4
        record.point = LedgerPoint(lat: 31.211, lng: 121.444)
        let device = ledgerID()
        record.prepare(device: device)
        precondition(record.occurredAt != nil)
        var state = LedgerState()
        state.enqueue(LedgerItem(record: record))
        var revision = LedgerVersion(revision: 1, item: LedgerItem(record: record))
        revision.item.record?.review = "另一台设备写下的评价"
        state.reject(id: record.id, version: revision)
        precondition(state.records.first == revision && state.conflicts[record.id]?.local.record?.review == record.review)
        print("Swift core dates, encrypted record authentication, and conflicts passed")

        let args = CommandLine.arguments
        guard args.count == 3 else { return }
        let directory = URL(fileURLWithPath: args[2], isDirectory: true)
        let endpoint = args[1]
        let session = LedgerSession(endpoint: endpoint, book: ledgerID(), token: LedgerCrypto.randomKey(), key: LedgerCrypto.randomKey())
        let wire = try LedgerRelay(endpoint: endpoint, book: session.book, device: device, token: session.token)
        try await wire.create(name: "Apple core test")
        var pairing = LedgerPairing.host(session: session, device: device)
        pairing.invite.expires = try await wire.start(pairing)
        try pairing.invite.text().write(to: directory.appendingPathComponent("invite"), atomically: true, encoding: .utf8)
        print("Waiting for Android claim")
        var paired = false
        for _ in 0..<170 {
            let status = try await wire.status(pairing.invite.invite)
            if status.complete { paired = true; break }
            if status.guest != nil && !status.ownerOK {
                let keys = try pairing.keys(status: status, device: device)
                let envelope = try LedgerCrypto.encode(LedgerCrypto.seal(
                    LedgerCrypto.decode(session.key, size: 32), key: keys.key, context: keys.context))
                _ = try await wire.approve(pairing.invite.invite, envelope: envelope)
                try keys.code.write(to: directory.appendingPathComponent("code"), atomically: true, encoding: .utf8)
            }
            try await Task.sleep(for: .milliseconds(700))
        }
        precondition(paired)
        let category = LedgerCategory(name: "咖啡")
        record.categoryID = category.id
        guard case .accepted = try await wire.push(LedgerMutation(base: 0, item: LedgerItem(category: category)), session: session),
              case .accepted(let sent) = try await wire.push(LedgerMutation(base: 0, item: LedgerItem(record: record)), session: session)
        else { preconditionFailure("initial push failed") }
        print("Paired and sent an encrypted record from Swift")
        var cursor = sent.seq
        for _ in 0..<170 {
            let batch = try await wire.pull(cursor)
            for event in batch.changes {
                let value = try event.version(session)
                cursor = event.seq
                if let received = value.item.record, received.id == record.id,
                   received.review == "Android8", received.editedBy != device {
                    precondition(received.point == record.point && received.categoryID == category.id)
                    print("Verified Android edited the same encrypted record and Swift decrypted revision \(value.revision)")
                    return
                }
            }
            try await Task.sleep(for: .milliseconds(700))
        }
        preconditionFailure("Android edit was not received")
    }
}
