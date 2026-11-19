import Foundation

public func ledgerID() -> String { UUID().uuidString.lowercased() }

public struct LedgerPoint: Codable, Equatable, Sendable {
    public var lat: Double
    public var lng: Double
    public var accuracy: Double?
    public var source: String

    public init(lat: Double, lng: Double, accuracy: Double? = nil, source: String = "map") {
        self.lat = lat
        self.lng = lng
        self.accuracy = accuracy
        self.source = source
    }
}

public struct LedgerRecord: Codable, Equatable, Identifiable, Sendable {
    public var id = ledgerID()
    public var day = LedgerDay.today
    public var time = ""
    public var zone = TimeZone.current.identifier
    public var occurredAt: Int64?
    public var product = ""
    public var brand = ""
    public var place = ""
    public var review = ""
    public var categoryID: String?
    public var score: Int?
    public var point: LedgerPoint?
    public var createdAt: Int64 = 0
    public var createdBy = ""
    public var editedAt: Int64 = 0
    public var editedBy = ""

    public init() {}
    public var title: String {
        [product, brand, place, String(review.prefix(28))].first(where: { !$0.isEmpty })
            ?? score.map { "\($0) 分" } ?? (point == nil ? "记录" : "地图标记")
    }
    public var detail: String { [brand, place].filter { !$0.isEmpty && $0 != title }.joined(separator: " · ") }
    public var hasContent: Bool {
        [product, brand, place, review].contains { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
            || score != nil || point != nil
    }
    public var valid: Bool {
        let timeParts = time.split(separator: ":").compactMap { Int($0) }
        let checkTime = time.isEmpty || (time.count == 5 && timeParts.count == 2
            && (0..<24).contains(timeParts[0]) && (0..<60).contains(timeParts[1]))
        let checkPoint = point.map {
            (-90...90).contains($0.lat) && (-180...180).contains($0.lng)
                && ($0.accuracy.map { $0.isFinite && $0 >= 0 } ?? true)
        } ?? true
        return hasContent && LedgerDay.key(LedgerDay.date(day)) == day && checkTime && checkPoint
            && (score.map { (1...5).contains($0) } ?? true)
    }

    public mutating func prepare(device: String, now: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) {
        product = product.trimmingCharacters(in: .whitespacesAndNewlines)
        brand = brand.trimmingCharacters(in: .whitespacesAndNewlines)
        place = place.trimmingCharacters(in: .whitespacesAndNewlines)
        review = review.trimmingCharacters(in: .whitespacesAndNewlines)
        if createdAt == 0 { createdAt = now; createdBy = device }
        editedAt = now
        editedBy = device
        let parser = DateFormatter()
        parser.locale = Locale(identifier: "en_US_POSIX")
        parser.calendar = Calendar(identifier: .gregorian)
        parser.timeZone = TimeZone(identifier: zone) ?? .current
        parser.dateFormat = "yyyy-MM-dd'T'HH:mm"
        parser.isLenient = true
        occurredAt = time.isEmpty ? nil : parser.date(from: "\(day)T\(time)").map { Int64($0.timeIntervalSince1970 * 1000) }
    }
}

public struct LedgerCategory: Codable, Equatable, Identifiable, Sendable {
    public var id = ledgerID()
    public var name: String
    public init(name: String) { self.name = name }
    public var key: String { ledgerCategoryKey(name) }
}

public func ledgerCategoryKey(_ value: String) -> String {
    value.trimmingCharacters(in: .whitespacesAndNewlines).precomposedStringWithCanonicalMapping.lowercased()
}

public struct LedgerItem: Codable, Equatable, Sendable {
    public var record: LedgerRecord?
    public var category: LedgerCategory?
    public var deleted = false
    public init(record: LedgerRecord, deleted: Bool = false) { self.record = record; self.deleted = deleted }
    public init(category: LedgerCategory) { self.category = category }
    public var id: String { record?.id ?? category?.id ?? "" }
    public var valid: Bool {
        (record == nil) != (category == nil) && UUID(uuidString: id)?.uuidString.lowercased() == id
            && (record?.valid ?? (category?.key.isEmpty == false))
    }
}

public struct LedgerVersion: Codable, Equatable, Sendable {
    public var revision: Int
    public var item: LedgerItem
    public init(revision: Int, item: LedgerItem) { self.revision = revision; self.item = item }
}

public struct LedgerMutation: Codable, Equatable, Identifiable, Sendable {
    public var operation = ledgerID()
    public var base: Int
    public var item: LedgerItem
    public var id: String { operation }
    public init(base: Int, item: LedgerItem) { self.base = base; self.item = item }
}

public struct LedgerConflict: Codable, Equatable, Identifiable, Sendable {
    public var local: LedgerItem
    public var remote: LedgerVersion
    public var id: String { local.id }
    public init(local: LedgerItem, remote: LedgerVersion) { self.local = local; self.remote = remote }
}

public struct LedgerSession: Codable, Equatable, Sendable {
    public var endpoint: String
    public var book: String
    public var token: String
    public var key: String
    public init(endpoint: String, book: String, token: String, key: String) {
        self.endpoint = endpoint; self.book = book; self.token = token; self.key = key
    }
}

public struct LedgerState: Codable, Equatable, Sendable {
    public var device = ledgerID()
    public var confirmed: [String: LedgerVersion] = [:]
    public var pending: [LedgerMutation] = []
    public var conflicts: [String: LedgerConflict] = [:]
    public var cursor: Int64 = 0
    public var session: LedgerSession?
    public var pairing: LedgerPairing?
    public var linked: Bool?

    public init() {}

    public var items: [String: LedgerVersion] {
        pending.reduce(into: confirmed) { $0[$1.item.id] = LedgerVersion(revision: $1.base + 1, item: $1.item) }
    }
    public var records: [LedgerVersion] {
        items.values.filter { !$0.item.deleted && $0.item.record != nil }.sorted { left, right in
            guard let a = left.item.record, let b = right.item.record else { return false }
            if a.day != b.day { return a.day > b.day }
            if a.time != b.time { return a.time > b.time }
            if a.createdAt != b.createdAt { return a.createdAt > b.createdAt }
            return a.id < b.id
        }
    }
    public var categories: [LedgerCategory] {
        let candidates = items.values.compactMap { $0.item.deleted ? nil : $0.item.category }.sorted { $0.id < $1.id }
        var seen = Set<String>()
        return candidates.filter { seen.insert($0.key).inserted }.sorted { $0.name < $1.name }
    }
    public func category(_ id: String?) -> LedgerCategory? { id.flatMap { items[$0]?.item.category } }
    public func brands(matching query: String) -> [String] {
        let search = ledgerCategoryKey(query)
        var seen = Set<String>()
        return records.compactMap(\.item.record?.brand).filter {
            let key = ledgerCategoryKey($0)
            return !key.isEmpty && key.contains(search) && seen.insert(key).inserted
        }
    }
    public func brand(for product: String) -> String? {
        let search = ledgerCategoryKey(product)
        guard !search.isEmpty else { return nil }
        let candidates = records.compactMap(\.item.record).filter {
            ledgerCategoryKey($0.product) == search && !ledgerCategoryKey($0.brand).isEmpty
        }.map(\.brand)
        return Set(candidates.map(ledgerCategoryKey)).count == 1 ? candidates.first : nil
    }
    public mutating func enqueue(_ item: LedgerItem) {
        pending.append(LedgerMutation(base: items[item.id]?.revision ?? 0, item: item))
    }
    public mutating func accept(_ version: LedgerVersion, operation: String? = nil) {
        if version.revision > (confirmed[version.item.id]?.revision ?? 0) { confirmed[version.item.id] = version }
        if let operation { pending.removeAll { $0.operation == operation } }
    }
    public mutating func reject(id: String, version: LedgerVersion) {
        guard let latest = pending.last(where: { $0.item.id == id }) else { return }
        conflicts[id] = LedgerConflict(local: latest.item, remote: version)
        pending.removeAll { $0.item.id == id }
        accept(version)
    }
}

public enum LedgerDay {
    private static var calendar: Calendar {
        var calendar = Calendar(identifier: .iso8601)
        calendar.timeZone = TimeZone(secondsFromGMT: 0)!
        return calendar
    }
    private static func key(_ date: Date, in calendar: Calendar) -> String {
        let components = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", components.year ?? 1, components.month ?? 1, components.day ?? 1)
    }

    public static var today: String {
        var local = calendar
        local.timeZone = .current
        return key(Date(), in: local)
    }
    public static func date(_ key: String) -> Date {
        let parts = key.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3 else { return Date() }
        return calendar.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2])) ?? Date()
    }
    public static func key(_ date: Date) -> String { key(date, in: calendar) }
    public static func shift(_ day: String, by days: Int) -> String {
        key(calendar.date(byAdding: .day, value: days, to: date(day)) ?? date(day))
    }
    public static func title(_ day: String) -> String {
        "\(Int(day.dropFirst(5).prefix(2)) ?? 0)月\(Int(day.suffix(2)) ?? 0)日"
    }
    public static func weekday(_ day: String) -> String {
        ["日", "一", "二", "三", "四", "五", "六"][calendar.component(.weekday, from: date(day)) - 1]
    }
    public static func preceding(_ day: String, month: Bool, available: [String]) -> String {
        let interval = calendar.dateInterval(of: month ? .month : .weekOfYear, for: date(day))
        let end = calendar.date(byAdding: .day, value: -1, to: interval?.start ?? date(day)) ?? date(day)
        let start = calendar.dateInterval(of: month ? .month : .weekOfYear, for: end)?.start ?? end
        return available.filter { $0 >= key(start) && $0 <= key(end) }.max() ?? key(end)
    }
}
