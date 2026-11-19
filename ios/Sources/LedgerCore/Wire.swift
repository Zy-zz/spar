import CryptoKit
import Foundation
import Security

public enum LedgerError: LocalizedError, Equatable {
    case invalidEndpoint, invalidInvite, invalidPayload, keyUnavailable, network, changed, joining
    case relay(Int, String)
    public var errorDescription: String? {
        switch self {
        case .invalidEndpoint: "请填写 HTTPS 中继地址"
        case .invalidInvite: "邀请无法验证，或已过期"
        case .invalidPayload: "收到的数据无法验证"
        case .keyUnavailable: "无法读取设备上的加密账本"
        case .network: "暂时连不上中继，改动已存本机"
        case .changed: "这条记录已有更新，请确认保留哪一份"
        case .joining: "请先完成或取消配对"
        case .relay(let status, let code):
            code == "book_already_paired" ? "账本已连接两台设备" :
                status == 410 ? "配对邀请已过期" :
                code == "invite_already_claimed" ? "邀请已被另一台设备领取" : "中继请求失败（\(status)）"
        }
    }
}

public enum LedgerCrypto {
    public static func encode(_ data: Data) -> String {
        data.base64EncodedString().replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }
    public static func decode(_ text: String, size: Int? = nil) throws -> Data {
        let value = text.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        guard let data = Data(base64Encoded: value + String(repeating: "=", count: (4 - value.count % 4) % 4)),
              encode(data) == text, size == nil || data.count == size else { throw LedgerError.invalidPayload }
        return data
    }
    public static func randomKey() -> String {
        encode(SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) })
    }
    public static func seal(_ data: Data, key: Data, context: String) throws -> Data {
        guard key.count == 32, let sealed = try AES.GCM.seal(
            data, using: SymmetricKey(data: key), authenticating: Data(context.utf8)
        ).combined else { throw LedgerError.invalidPayload }
        return sealed
    }
    public static func open(_ data: Data, key: Data, context: String) throws -> Data {
        guard key.count == 32 else { throw LedgerError.invalidPayload }
        return try AES.GCM.open(
            AES.GCM.SealedBox(combined: data), using: SymmetricKey(data: key), authenticating: Data(context.utf8)
        )
    }
}

public struct LedgerInvite: Codable, Equatable, Sendable {
    public var endpoint: String
    public var book: String
    public var invite: String
    public var owner: String
    public var ownerPublic: String
    public var secret: String
    public var expires: Int64

    public func text() throws -> String {
        try "TL1." + LedgerCrypto.encode(JSONEncoder().encode(self))
    }
    public static func parse(_ text: String) throws -> Self {
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard value.hasPrefix("TL1."), value.utf8.count <= 4096 else { throw LedgerError.invalidInvite }
        guard let descriptor = try? JSONDecoder().decode(Self.self, from: LedgerCrypto.decode(String(value.dropFirst(4)))) else {
            throw LedgerError.invalidInvite
        }
        guard descriptor.expires > Int64(Date().timeIntervalSince1970),
              [descriptor.book, descriptor.invite, descriptor.owner].allSatisfy(validID) else { throw LedgerError.invalidInvite }
        _ = try LedgerCrypto.decode(descriptor.secret, size: 32)
        _ = try P256.KeyAgreement.PublicKey(x963Representation: LedgerCrypto.decode(descriptor.ownerPublic, size: 65))
        _ = try relayURL(descriptor.endpoint)
        return descriptor
    }
    public func proof() throws -> String {
        try LedgerCrypto.encode(Data(SHA256.hash(data: Data("time-ledger/1/invite|".utf8)
            + LedgerCrypto.decode(secret, size: 32))))
    }
}

public struct LedgerPairing: Codable, Equatable, Sendable {
    public var invite: LedgerInvite
    public var token: String
    public var privateKey: String

    public static func host(session: LedgerSession, device: String) -> Self {
        let key = P256.KeyAgreement.PrivateKey()
        let invite = LedgerInvite(endpoint: session.endpoint, book: session.book, invite: ledgerID(),
            owner: device, ownerPublic: LedgerCrypto.encode(key.publicKey.x963Representation),
            secret: LedgerCrypto.randomKey(), expires: 0)
        return Self(invite: invite, token: session.token, privateKey: LedgerCrypto.encode(key.rawRepresentation))
    }

    public static func guest(invite: LedgerInvite) -> Self {
        let key = P256.KeyAgreement.PrivateKey()
        return Self(invite: invite, token: LedgerCrypto.randomKey(), privateKey: LedgerCrypto.encode(key.rawRepresentation))
    }
    public func publicKey() throws -> String {
        try LedgerCrypto.encode(P256.KeyAgreement.PrivateKey(rawRepresentation: LedgerCrypto.decode(privateKey)).publicKey.x963Representation)
    }
    public func keys(status: LedgerPairStatus, device: String) throws -> PairKeys {
        guard status.owner == invite.owner, status.ownerPublic == invite.ownerPublic,
              let guest = status.guest, let guestPublic = status.guestPublic, validID(guest), guest != status.owner,
              device == status.owner || (device == guest && guestPublic == (try? publicKey())) else {
            throw LedgerError.invalidInvite
        }
        let privateKey = try P256.KeyAgreement.PrivateKey(rawRepresentation: LedgerCrypto.decode(privateKey))
        let peerPublicKey = try P256.KeyAgreement.PublicKey(x963Representation:
            LedgerCrypto.decode(device == status.owner ? guestPublic : status.ownerPublic, size: 65))
        let shared = try privateKey.sharedSecretFromKeyAgreement(with: peerPublicKey)
        let context = ["time-ledger/1/pair", invite.book, invite.invite, status.owner, guest, status.ownerPublic, guestPublic]
            .joined(separator: "|")
        let material = try shared.hkdfDerivedSymmetricKey(
            using: SHA256.self, salt: LedgerCrypto.decode(invite.secret, size: 32),
            sharedInfo: Data(context.utf8), outputByteCount: 32
        )
        let verification = HMAC<SHA256>.authenticationCode(for: Data("time-ledger/1/verify".utf8), using: material)
        let code = verification.prefix(4).reduce(0) { ($0 << 8) | UInt32($1) } % 1_000_000
        return PairKeys(key: material.withUnsafeBytes { Data($0) }, context: context, code: String(format: "%06d", code))
    }
}

public struct PairKeys: Sendable {
    public var key: Data
    public var context: String
    public var code: String
}

public struct LedgerPairStatus: Codable, Sendable {
    public let owner: String
    public let ownerPublic: String
    public let ownerName: String
    public let guest: String?
    public let guestPublic: String?
    public let guestName: String?
    public let ownerOK: Bool
    public let guestOK: Bool
    public let expires: Int64
    public let envelope: String?
    public var complete: Bool { ownerOK && guestOK }
}

public struct LedgerEvent: Codable, Sendable {
    public let seq: Int64
    public let operation: String
    public let id: String
    public let device: String
    public let base: Int
    public let sealed: String

    public static func context(book: String, operation: String, id: String, device: String, base: Int) -> String {
        ["time-ledger/1/item", book, operation, id, device, String(base)].joined(separator: "|")
    }
    public func version(_ session: LedgerSession) throws -> LedgerVersion {
        guard [operation, id, device].allSatisfy(validID), base >= 0, base < Int.max, seq > 0 else { throw LedgerError.invalidPayload }
        let data = try LedgerCrypto.open(LedgerCrypto.decode(sealed), key: LedgerCrypto.decode(session.key, size: 32),
            context: Self.context(book: session.book, operation: operation, id: id, device: device, base: base))
        let item = try JSONDecoder().decode(LedgerItem.self, from: data)
        guard item.valid, item.id == id else { throw LedgerError.invalidPayload }
        return LedgerVersion(revision: base + 1, item: item)
    }
}

public struct LedgerPull: Codable, Sendable {
    public let changes: [LedgerEvent]
    public let latest: Int64
    public let peerAck: Int64?
}

public enum LedgerPush: Sendable {
    case accepted(LedgerEvent), conflict(LedgerEvent)
}

private func validID(_ value: String) -> Bool { UUID(uuidString: value)?.uuidString.lowercased() == value }

public func relayURL(_ value: String) throws -> URL {
    guard var url = URLComponents(string: value.trimmingCharacters(in: .whitespacesAndNewlines)),
          let host = url.host, !host.isEmpty, url.user == nil, url.password == nil,
          url.query == nil, url.fragment == nil, url.path == "" || url.path == "/" else { throw LedgerError.invalidEndpoint }
    let local = ["127.0.0.1", "localhost"].contains(host.lowercased())
    #if DEBUG
    let allowed = url.scheme == "https" || (url.scheme == "http" && local)
    #else
    let allowed = url.scheme == "https"
    #endif
    guard allowed else { throw LedgerError.invalidEndpoint }
    url.path = ""
    guard let result = url.url else { throw LedgerError.invalidEndpoint }
    return result
}

private final class NoRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

public struct LedgerRelay: Sendable {
    private let endpoint: URL
    private let book: String
    private let device: String
    private let token: String
    private static let http = URLSession(configuration: .ephemeral, delegate: NoRedirect(), delegateQueue: nil)

    public init(endpoint: String, book: String, device: String, token: String) throws {
        self.endpoint = try relayURL(endpoint)
        self.book = book; self.device = device; self.token = token
    }
    private struct Failure: Decodable { var error: String; var current: LedgerEvent? }
    private struct Ok: Decodable { var ok: Bool }
    private struct Expiry: Decodable { var expires: Int64 }

    private func request(_ path: String, _ payload: [String: Any]) async throws -> (Int, Data) {
        var url = URLRequest(url: endpoint.appendingPathComponent("v1/\(path)"), timeoutInterval: 12)
        url.httpMethod = "POST"
        url.setValue("application/json", forHTTPHeaderField: "Content-Type")
        url.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        url.httpBody = try JSONSerialization.data(withJSONObject: payload.merging(["book": book, "device": device]) { _, value in value })
        let response: (Data, URLResponse)
        do { response = try await Self.http.data(for: url) }
        catch is CancellationError { throw CancellationError() }
        catch { throw LedgerError.network }
        guard let http = response.1 as? HTTPURLResponse, response.0.count <= 16 * 1024 * 1024 else { throw LedgerError.invalidPayload }
        return (http.statusCode, response.0)
    }

    private func post<T: Decodable>(_ path: String, _ payload: [String: Any] = [:]) async throws -> T {
        let (status, data) = try await request(path, payload)
        guard status == 200 else {
            throw LedgerError.relay(status, (try? JSONDecoder().decode(Failure.self, from: data).error) ?? "")
        }
        return try JSONDecoder().decode(T.self, from: data)
    }

    public func create(name: String) async throws { let _: Ok = try await post("books", ["name": name]) }
    public func start(_ pair: LedgerPairing) async throws -> Int64 {
        let response: Expiry = try await post("invites", ["invite": pair.invite.invite, "proof": pair.invite.proof(), "publicKey": pair.publicKey()])
        return response.expires
    }
    public func claim(_ pair: LedgerPairing, name: String) async throws -> LedgerPairStatus {
        try await post("claim", ["invite": pair.invite.invite, "proof": pair.invite.proof(), "publicKey": pair.publicKey(), "name": name])
    }
    public func status(_ id: String) async throws -> LedgerPairStatus { try await post("pair/status", ["invite": id]) }
    public func approve(_ id: String, envelope: String?) async throws -> LedgerPairStatus {
        var payload = ["invite": id]
        if let envelope { payload["envelope"] = envelope }
        return try await post("pair/approve", payload)
    }
    public func cancel(_ id: String) async throws { let _: Ok = try await post("pair/cancel", ["invite": id]) }
    public func pull(_ cursor: Int64) async throws -> LedgerPull { try await post("pull", ["cursor": cursor]) }
    public func push(_ mutation: LedgerMutation, session: LedgerSession) async throws -> LedgerPush {
        let context = LedgerEvent.context(book: book, operation: mutation.operation, id: mutation.item.id, device: device, base: mutation.base)
        let sealed = try LedgerCrypto.encode(LedgerCrypto.seal(JSONEncoder().encode(mutation.item),
            key: LedgerCrypto.decode(session.key, size: 32), context: context))
        let (status, data) = try await request("push", ["operation": mutation.operation, "id": mutation.item.id, "base": mutation.base, "sealed": sealed])
        if status == 200 { return .accepted(try JSONDecoder().decode(LedgerEvent.self, from: data)) }
        let error = try? JSONDecoder().decode(Failure.self, from: data)
        if status == 409, error?.error == "version_conflict", let conflict = error?.current { return .conflict(conflict) }
        throw LedgerError.relay(status, error?.error ?? "")
    }
}
