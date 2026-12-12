import SwiftUI
import shared

struct ThemeTintState: Equatable {
    var tint = Color(red: 1.0, green: 0.596, blue: 0.663)
    var isDarkTheme = true
    var isSettingsLoaded = false
    var isFirstLaunch = true
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        ScreenHosts_iosKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

struct ContentView: View {
    @AppStorage("useLiquidGlassNavigation") private var useLiquidGlassNavigation = true
    @Environment(\.scenePhase) private var scenePhase
    @State private var themeTintState = ThemeTintState()

    var body: some View {
        Group {
            if #available(iOS 26.1, *), useLiquidGlassNavigation {
                NativeNavContentView(themeTintState: themeTintState)
            } else {
                ComposeView()
                    .ignoresSafeArea(.all)
            }
        }
        .background {
            ThemeTintObserverView { appearance in
                let updated = ThemeTintState(
                    tint: Color(themeHex: appearance.primaryHex) ?? self.themeTintState.tint,
                    isDarkTheme: appearance.isDarkTheme,
                    isSettingsLoaded: appearance.isSettingsLoaded,
                    isFirstLaunch: appearance.isFirstLaunch
                )
                if self.themeTintState != updated {
                    self.themeTintState = updated
                }
            }
            .frame(width: 1, height: 1)
            .allowsHitTesting(false)
        }
        .onOpenURL(perform: handleDeepLink)
        .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
            if let url = activity.webpageURL {
                handleDeepLink(url)
            }
        }
        .onChange(of: scenePhase) { newPhase in
            if newPhase == .active {
                IOSModuleKt.retrySessionRestoration()
            }
        }
        .preferredColorScheme(themeTintState.isDarkTheme ? .dark : .light)
    }

    private func handleDeepLink(_ url: URL) {
        if url.scheme == "justlisten", url.host == "oauth" {
            if let components = URLComponents(url: url, resolvingAgainstBaseURL: true),
               let queryItems = components.queryItems,
               let code = queryItems.first(where: { $0.name == "code" })?.value {
                let state = queryItems.first(where: { $0.name == "state" })?.value
                IOSModuleKt.iosHandleOAuthCallback(code: code, state: state)
            }
        } else if url.scheme == "justlisten" ||
                    (url.scheme == "https" && url.host == "justlisten.cloud") {
            IOSModuleKt.handleDeepLink(url: url.absoluteString)
        }
    }
}

private struct ThemeTintObserverView: UIViewControllerRepresentable {
    let onThemeChanged: (IosThemeAppearance) -> Void

    func makeUIViewController(context: Context) -> UIViewController {
        let viewController = IosThemeTintBridgeKt.ThemeTintObserverViewController(
            onThemeChanged: { appearance in
                DispatchQueue.main.async {
                    self.onThemeChanged(appearance)
                }
            }
        )
        viewController.view.backgroundColor = .clear
        return viewController
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}

    static func dismantleUIViewController(_ uiViewController: UIViewController, coordinator: ()) {
        IosThemeTintBridgeKt.disposeThemeTintObserverViewController(controller: uiViewController)
    }
}

extension Color {
    init?(themeHex: String) {
        let cleaned = themeHex.trimmingCharacters(in: CharacterSet.alphanumerics.inverted)
        guard (cleaned.count == 6 || cleaned.count == 8),
              let value = UInt64(cleaned, radix: 16) else {
            return nil
        }

        let hasAlpha = cleaned.count == 8
        let red = Double((value >> (hasAlpha ? 24 : 16)) & 0xFF) / 255.0
        let green = Double((value >> (hasAlpha ? 16 : 8)) & 0xFF) / 255.0
        let blue = Double((value >> (hasAlpha ? 8 : 0)) & 0xFF) / 255.0
        let alpha = hasAlpha ? Double(value & 0xFF) / 255.0 : 1.0

        self.init(.sRGB, red: red, green: green, blue: blue, opacity: alpha)
    }
}

struct ContentView_Previews: PreviewProvider {
    static var previews: some View {
        ContentView()
    }
}
