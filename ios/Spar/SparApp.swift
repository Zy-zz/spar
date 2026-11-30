import SwiftUI

@main
@MainActor
struct SparApp: App {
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
