import SwiftUI
import UIKit

@main
@MainActor
struct TimeLedgerApp: App {
    @StateObject private var ledger = LedgerStore()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            LedgerHome(store: ledger).tint(LedgerInk.accent)
                .task(id: scenePhase) {
                    guard scenePhase == .active else { return }
                    while !Task.isCancelled {
                        await ledger.sync()
                        try? await Task.sleep(for: .seconds(8))
                    }
                }
        }
    }
}

enum LedgerInk {
    private static func color(_ light: UInt32, _ dark: UInt32) -> Color {
        Color(uiColor: UIColor { traits in
            let value = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: Double((value >> 16) & 255) / 255,
                green: Double((value >> 8) & 255) / 255, blue: Double(value & 255) / 255, alpha: 1)
        })
    }
    static let paper = color(0xF9F7F2, 0x202124)
    static let field = color(0xF0EEE9, 0x2B2C2F)
    static let ink = color(0x24252A, 0xF4F4F6)
    static let muted = color(0x616269, 0xB9BAC0)
    static let rule = color(0xD8D7D5, 0x43444A)
    static let accent = color(0x214399, 0xB8C9FF)
}

struct LedgerIcon: View {
    let symbol: String
    let label: String
    var size: CGFloat = 18
    var tint = LedgerInk.ink
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol).font(.system(size: size, weight: .medium))
                .foregroundStyle(tint).frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityLabel(label)
    }
}

struct LedgerSheetHeader: View {
    let title: String
    var cancel = "返回"
    var actionLabel: String?
    let close: () -> Void
    var action: (() -> Void)?

    var body: some View {
        ZStack {
            Text(title).font(.system(size: 16, weight: .semibold)).lineLimit(1).padding(.horizontal, 68)
            HStack {
                Button(cancel, action: close).frame(minHeight: 44)
                Spacer()
                if let actionLabel, let action {
                    Button(actionLabel, action: action).fontWeight(.semibold).frame(minHeight: 44)
                }
            }.padding(.horizontal, 16)
        }.frame(height: 49)
    }
}
