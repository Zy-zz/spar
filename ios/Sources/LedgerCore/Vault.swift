import Foundation
import Security

public struct LedgerVault {
    private let file: URL
    private let key: Data
    private let context = "time-ledger/1/local"

    public init(directory: URL? = nil, service: String = "app.timeledger.ios") throws {
        var directory = try directory ?? FileManager.default.url(
            for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true
        ).appendingPathComponent("TimeLedger", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var properties = URLResourceValues()
        properties.isExcludedFromBackup = true
        try directory.setResourceValues(properties)
        file = directory.appendingPathComponent("ledger.vault")
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service, kSecAttrAccount as String: "local-vault"
        ]
        var result: CFTypeRef?
        let search = query.merging([kSecReturnData as String: true]) { _, newer in newer }
        let status = SecItemCopyMatching(search as CFDictionary, &result)
        if status == errSecSuccess, let existing = result as? Data, existing.count == 32 {
            key = existing
        } else {
            guard status == errSecItemNotFound, !FileManager.default.fileExists(atPath: file.path) else {
                throw LedgerError.keyUnavailable
            }
            let newKey = try LedgerCrypto.decode(LedgerCrypto.randomKey(), size: 32)
            let attributes = query.merging([
                kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
                kSecValueData as String: newKey
            ]) { _, newer in newer }
            guard SecItemAdd(attributes as CFDictionary, nil) == errSecSuccess else { throw LedgerError.keyUnavailable }
            key = newKey
        }
    }

    public func read() throws -> LedgerState? {
        guard FileManager.default.fileExists(atPath: file.path) else { return nil }
        let plain = try LedgerCrypto.open(Data(contentsOf: file), key: key, context: context)
        return try JSONDecoder().decode(LedgerState.self, from: plain)
    }

    public func write(_ state: LedgerState) throws {
        // shortcut: the whole vault is written atomically, switch to encrypted rows when archive size affects writes.
        let sealed = try LedgerCrypto.seal(JSONEncoder().encode(state), key: key, context: context)
        #if os(iOS)
        try sealed.write(to: file, options: [.atomic, .completeFileProtection])
        #else
        try sealed.write(to: file, options: .atomic)
        #endif
    }
}
