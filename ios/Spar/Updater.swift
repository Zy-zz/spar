import Foundation

struct SparRelease: Equatable, Sendable {
    let version: String
    let tag: String
    let title: String
    let notes: String
    let pageURL: URL
    let ipaURL: URL?
    let ipaSize: Int64
}

enum SparUpdateState: Equatable {
    case idle
    case checking
    case upToDate(SparRelease)
    case noRelease
    case available(SparRelease)
    case failed(String)
}

enum SparVersion {
    private struct SemVer: Comparable {
        let major: Int
        let minor: Int
        let patch: Int
        let pre: String?

        static func < (lhs: SemVer, rhs: SemVer) -> Bool {
            if lhs.major != rhs.major { return lhs.major < rhs.major }
            if lhs.minor != rhs.minor { return lhs.minor < rhs.minor }
            if lhs.patch != rhs.patch { return lhs.patch < rhs.patch }
            switch (lhs.pre, rhs.pre) {
            case (nil, nil): return false
            case (nil, _): return false
            case (_, nil): return true
            case let (left?, right?):
                let a = left.split(separator: ".").map(String.init)
                let b = right.split(separator: ".").map(String.init)
                let count = max(a.count, b.count)
                for index in 0..<count {
                    if index >= a.count { return true }
                    if index >= b.count { return false }
                    let l = a[index]
                    let r = b[index]
                    if let ln = Int(l), let rn = Int(r) {
                        if ln != rn { return ln < rn }
                    } else if Int(l) != nil {
                        return true
                    } else if Int(r) != nil {
                        return false
                    } else if l != r {
                        return l < r
                    }
                }
                return false
            }
        }
    }

    static func normalize(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.hasPrefix("v") || trimmed.hasPrefix("V") {
            return String(trimmed.dropFirst())
        }
        return trimmed
    }

    static func isNewer(_ remote: String, than current: String) -> Bool {
        guard let r = parse(remote), let c = parse(current) else { return false }
        return r > c
    }

    private static func parse(_ raw: String) -> SemVer? {
        let noBuild = normalize(raw).split(separator: "+", maxSplits: 1).first.map(String.init) ?? ""
        guard !noBuild.isEmpty else { return nil }
        let parts = noBuild.split(separator: "-", maxSplits: 1).map(String.init)
        let coreParts = parts[0].split(separator: ".").map(String.init)
        guard (2...3).contains(coreParts.count) else { return nil }
        var nums: [Int] = []
        for p in coreParts {
            guard let n = Int(p), n >= 0 else { return nil }
            nums.append(n)
        }
        let pre = parts.count > 1 && !parts[1].isEmpty ? parts[1] : nil
        return SemVer(major: nums[0], minor: nums[1], patch: nums.count > 2 ? nums[2] : 0, pre: pre)
    }
}

private struct GitHubAssetDTO: Decodable {
    let name: String
    let downloadURL: String
    let size: Int64?

    enum CodingKeys: String, CodingKey {
        case name
        case downloadURL = "browser_download_url"
        case size
    }
}

private struct GitHubReleaseDTO: Decodable {
    let tagName: String
    let name: String?
    let body: String?
    let htmlURL: String
    let assets: [GitHubAssetDTO]?

    enum CodingKeys: String, CodingKey {
        case tagName = "tag_name"
        case name
        case body
        case htmlURL = "html_url"
        case assets
    }
}

@MainActor
final class SparUpdater: ObservableObject {
    static let repo = "Zy-zz/spar"
    static let apiURL = URL(string: "https://api.github.com/repos/\(repo)/releases/latest")!
    static let releasesURL = URL(string: "https://github.com/\(repo)/releases/latest")!

    static var currentVersion: String {
        (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String)
            .flatMap { $0.isEmpty ? nil : $0 } ?? "0.1.0"
    }

    @Published private(set) var state: SparUpdateState = .idle

    func check() async {
        if case .checking = state { return }
        state = .checking
        var request = URLRequest(url: Self.apiURL, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 15)
        request.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        request.setValue("2022-11-28", forHTTPHeaderField: "X-GitHub-Api-Version")
        request.setValue("Spar-iOS/\(Self.currentVersion)", forHTTPHeaderField: "User-Agent")

        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse else {
                state = .failed("无法读取 GitHub 响应")
                return
            }
            switch http.statusCode {
            case 404:
                state = .noRelease
            case 403, 429:
                state = .failed("GitHub 请求过于频繁，请稍后再试或前往发布页")
            case 200...299:
                let dto = try JSONDecoder().decode(GitHubReleaseDTO.self, from: data)
                let version = SparVersion.normalize(dto.tagName)
                let pageURL = URL(string: dto.htmlURL).flatMap { $0.scheme?.lowercased() == "https" ? $0 : nil } ?? Self.releasesURL
                let ipaAsset = (dto.assets ?? []).first { asset in
                    asset.name.lowercased().hasSuffix(".ipa") &&
                        URL(string: asset.downloadURL)?.scheme?.lowercased() == "https"
                }
                let release = SparRelease(
                    version: version.isEmpty ? dto.tagName : version,
                    tag: dto.tagName,
                    title: (dto.name?.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0.isEmpty ? nil : $0 } ?? dto.tagName,
                    notes: (dto.body ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                    pageURL: pageURL,
                    ipaURL: ipaAsset.flatMap { URL(string: $0.downloadURL) },
                    ipaSize: ipaAsset?.size ?? 0
                )
                if SparVersion.isNewer(release.version, than: Self.currentVersion) {
                    state = .available(release)
                } else {
                    state = .upToDate(release)
                }
            default:
                state = .failed("检查更新失败（\(http.statusCode)）")
            }
        } catch is CancellationError {
            state = .idle
        } catch {
            state = .failed("暂时无法连接 GitHub，请检查网络或前往发布页")
        }
    }

    static func formatSize(_ bytes: Int64) -> String {
        guard bytes > 0 else { return "" }
        if bytes >= 1_048_576 {
            return String(format: "%.1f MB", Double(bytes) / 1_048_576.0)
        }
        return String(format: "%.0f KB", Double(bytes) / 1024.0)
    }
}
