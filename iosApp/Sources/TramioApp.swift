import SwiftUI
import TramioKit

@main
struct TramioApp: App {
    @Environment(\.scenePhase) private var phase

    var body: some SwiftUI.Scene {
        WindowGroup {
            Screen().ignoresSafeArea()
        }
        .onChange(of: phase) { now in Tramio2.shared.onScreen(on: now == .active) }
    }
}

private struct Screen: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController { Tramio2.shared.screen() }
    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
