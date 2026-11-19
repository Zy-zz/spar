import Combine
import Foundation

@MainActor
public final class LedgerStore: ObservableObject {
    @Published public private(set) var state = LedgerState()
    @Published public private(set) var storageError = false
    @Published public private(set) var status = "仅此设备"
    @Published public private(set) var syncError: String?
    @Published public private(set) var pairStatus: LedgerPairStatus?
    @Published public private(set) var busyPairing = false
    @Published public private(set) var undoVersion: LedgerVersion?
    private var vault: LedgerVault?
    private var syncing = false

    public init() { open() }

    public func open() {
        do {
            let store = try LedgerVault()
            state = try store.read() ?? LedgerState()
            try store.write(state)
            vault = store
            storageError = false
            if state.linked == true { status = "已连接 2 台设备" }
        } catch { storageError = true }
    }

    private func commit(_ next: LedgerState) throws {
        guard let vault else { throw LedgerError.keyUnavailable }
        try vault.write(next)
        state = next
    }

    @discardableResult
    public func save(_ draft: LedgerRecord, revision: Int?) throws -> Bool {
        guard state.session != nil || state.pairing == nil else { throw LedgerError.joining }
        guard draft.hasContent else { return false }
        var next = state
        var record = draft
        record.prepare(device: next.device)
        let item = LedgerItem(record: record)
        if let current = next.items[record.id], current.revision != revision {
            next.conflicts[record.id] = LedgerConflict(local: item, remote: current)
        } else {
            next.enqueue(item)
        }
        try commit(next)
        Task { await sync() }
        return true
    }

    public func addCategory(_ text: String) throws -> LedgerCategory? {
        guard state.session != nil || state.pairing == nil else { throw LedgerError.joining }
        let name = String(text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(40))
        guard !name.isEmpty else { return nil }
        if let existing = state.categories.first(where: { $0.key == ledgerCategoryKey(name) }) { return existing }
        let category = LedgerCategory(name: name)
        var next = state
        next.enqueue(LedgerItem(category: category))
        try commit(next)
        Task { await sync() }
        return category
    }

    public func delete(_ id: String) throws {
        guard let current = state.items[id], !current.item.deleted, let record = current.item.record else { return }
        var next = state
        next.enqueue(LedgerItem(record: record, deleted: true))
        try commit(next)
        undoVersion = next.items[id]
        Task { await sync() }
    }

    public func undoDelete() throws {
        guard let removed = undoVersion, let latest = state.items[removed.item.id],
              latest == removed, let record = latest.item.record else {
            undoVersion = nil
            return
        }
        var next = state
        next.enqueue(LedgerItem(record: record))
        try commit(next)
        undoVersion = nil
        Task { await sync() }
    }

    public func clearUndo() { undoVersion = nil }

    public func resolve(_ conflict: LedgerConflict, keepMine: Bool) throws {
        guard let known = state.conflicts[conflict.id], let current = state.items[conflict.id] else { return }
        var next = state
        if keepMine && current != conflict.remote {
            next.conflicts[conflict.id] = LedgerConflict(local: known.local, remote: current)
            try commit(next)
            throw LedgerError.changed
        }
        next.conflicts.removeValue(forKey: conflict.id)
        if keepMine {
            var item = known.local
            if current.item.deleted && !item.deleted, var record = item.record {
                record.id = ledgerID()
                record.createdAt = 0
                record.prepare(device: state.device)
                item = LedgerItem(record: record)
            }
            next.enqueue(item)
        }
        try commit(next)
        Task { await sync() }
    }

    public var verificationCode: String? {
        guard let pair = state.pairing, let pairStatus else { return nil }
        return try? pair.keys(status: pairStatus, device: state.device).code
    }

    private func wire(_ pair: LedgerPairing) throws -> LedgerRelay {
        try LedgerRelay(endpoint: pair.invite.endpoint, book: pair.invite.book, device: state.device, token: pair.token)
    }

    public func invite(endpoint: String, name: String) async throws {
        guard !busyPairing, state.pairing == nil else { return }
        let normalized = try relayURL(endpoint).absoluteString
        busyPairing = true
        defer { busyPairing = false }
        let session = state.session ?? LedgerSession(endpoint: normalized, book: ledgerID(),
            token: LedgerCrypto.randomKey(), key: LedgerCrypto.randomKey())
        guard session.endpoint == normalized else { throw LedgerError.invalidEndpoint }
        let api = try LedgerRelay(endpoint: normalized, book: session.book, device: state.device, token: session.token)
        try await api.create(name: name)
        var next = state
        next.session = session
        try commit(next)
        var invitation = LedgerPairing.host(session: session, device: state.device)
        invitation.invite.expires = try await api.start(invitation)
        next = state
        next.pairing = invitation
        try commit(next)
        pairStatus = nil
    }

    public func join(_ text: String, name: String) async throws {
        guard !busyPairing, state.session == nil, state.pairing == nil, state.items.isEmpty, state.conflicts.isEmpty else {
            throw LedgerError.invalidInvite
        }
        let invitation = try LedgerInvite.parse(text)
        guard invitation.owner != state.device else { throw LedgerError.invalidInvite }
        let pair = LedgerPairing.guest(invite: invitation)
        var next = state
        next.pairing = pair
        try commit(next)
        try await pollPair(name: name)
    }

    public func pollPair(name: String) async throws {
        guard !busyPairing, let pair = state.pairing else { return }
        busyPairing = true
        defer { busyPairing = false }
        let api = try wire(pair)
        do {
            let remote = try await (pair.invite.owner == state.device
                ? api.status(pair.invite.invite) : api.claim(pair, name: name))
            try finishPair(pair, remote)
        } catch let error as LedgerError {
            if case .relay(let code, _) = error, code == 410 {
                var next = state
                next.pairing = nil
                try commit(next)
                pairStatus = nil
            }
            throw error
        }
    }

    public func approve() async throws {
        guard !busyPairing, let pair = state.pairing, let pairStatus else { return }
        busyPairing = true
        defer { busyPairing = false }
        let keys = try pair.keys(status: pairStatus, device: state.device)
        let envelope = try state.session.map { session in
            try LedgerCrypto.encode(LedgerCrypto.seal(LedgerCrypto.decode(session.key, size: 32), key: keys.key, context: keys.context))
        }
        let remote = try await wire(pair).approve(pair.invite.invite, envelope: envelope)
        try finishPair(pair, remote)
    }

    public func cancelPair() async throws {
        guard !busyPairing, let pair = state.pairing else { return }
        busyPairing = true
        defer { busyPairing = false }
        do { try await wire(pair).cancel(pair.invite.invite) } catch LedgerError.relay(410, _) {}
        var next = state
        next.pairing = nil
        try commit(next)
        pairStatus = nil
    }

    private func finishPair(_ pair: LedgerPairing, _ remote: LedgerPairStatus) throws {
        if remote.guest != nil { _ = try pair.keys(status: remote, device: state.device) }
        pairStatus = remote
        if remote.complete {
            var next = state
            if state.device != pair.invite.owner {
                let keys = try pair.keys(status: remote, device: state.device)
                guard let envelope = remote.envelope else { throw LedgerError.invalidInvite }
                let key = try LedgerCrypto.open(LedgerCrypto.decode(envelope, size: 60), key: keys.key, context: keys.context)
                guard key.count == 32 else { throw LedgerError.invalidInvite }
                next.session = LedgerSession(endpoint: pair.invite.endpoint, book: pair.invite.book, token: pair.token, key: LedgerCrypto.encode(key))
            }
            next.pairing = nil
            next.linked = true
            try commit(next)
            status = "已连接 2 台设备"
            Task { await sync() }
        }
    }

    public func sync() async {
        guard !syncing, let session = state.session, vault != nil else { return }
        syncing = true
        defer { syncing = false }
        do {
            let api = try LedgerRelay(endpoint: session.endpoint, book: session.book, device: state.device, token: session.token)
            for _ in 0..<128 {
                guard let mutation = state.pending.first else { break }
                try Task.checkCancellation()
                let result = try await api.push(mutation, session: session)
                var next = state
                switch result {
                case .accepted(let event):
                    guard event.operation == mutation.operation, event.id == mutation.item.id,
                          event.device == state.device, event.base == mutation.base else { throw LedgerError.invalidPayload }
                    next.accept(try event.version(session), operation: mutation.operation)
                case .conflict(let event):
                    guard event.id == mutation.item.id else { throw LedgerError.invalidPayload }
                    next.reject(id: event.id, version: try event.version(session))
                }
                try commit(next)
            }
            for _ in 0..<10 {
                try Task.checkCancellation()
                let batch = try await api.pull(state.cursor)
                if batch.changes.isEmpty {
                    if batch.peerAck != nil && state.linked != true {
                        var next = state
                        next.linked = true
                        try commit(next)
                    }
                    status = state.pending.isEmpty
                        ? (batch.peerAck.map { $0 >= batch.latest ? "两端已同步" : "已上传 · 等另一台" } ?? "仅此设备")
                        : "已存本机 · 待同步"
                    break
                }
                var next = state
                for event in batch.changes {
                    guard event.seq > next.cursor else { throw LedgerError.invalidPayload }
                    next.accept(try event.version(session), operation: event.device == state.device ? event.operation : nil)
                    next.cursor = event.seq
                }
                try commit(next)
            }
            syncError = nil
        } catch is CancellationError {
        } catch {
            status = state.pending.isEmpty ? "等待连接" : "已存本机 · 待同步"
            syncError = error.localizedDescription
        }
    }
}
