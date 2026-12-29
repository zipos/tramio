import SwiftUI
import TramioKit

@main
struct TramioApp: App {
    @Environment(\.scenePhase) private var phase

    var body: some SwiftUI.Scene {
        WindowGroup {
            Screen().ignoresSafeArea()
        }
        .onChange(of: phase) { now in AppScreen.shared.onScreen(on: now == .active) }
    }
}

private struct Screen: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController { AppScreen.shared.screen() }
    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
