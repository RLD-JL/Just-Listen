import SwiftUI
import shared

private var activeKeyWindowSafeAreaBottom: CGFloat {
    UIApplication.shared.connectedScenes
        .filter { $0.activationState == .foregroundActive }
        .compactMap { $0 as? UIWindowScene }
        .first?.windows
        .first { $0.isKeyWindow }?
        .safeAreaInsets.bottom ?? 0
}

private func refreshComposeBottomSafeArea() {
    ScreenHosts_iosKt.updateIosBottomSafeArea(bottomSafeArea: Double(activeKeyWindowSafeAreaBottom))
    DispatchQueue.main.async {
        ScreenHosts_iosKt.updateIosBottomSafeArea(bottomSafeArea: Double(activeKeyWindowSafeAreaBottom))
    }
}

@available(iOS 17.0, *)
struct DetailComposeView: UIViewControllerRepresentable {
    let routeID: UUID
    let route: Route
    let coordinator: TabNavigationCoordinator
    let onNavigateTabRoute: (Route) -> Bool
    let onSwitchToSettingsTab: () -> Void
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    func makeUIViewController(context: Context) -> UIViewController {
        coordinator.controllerStore.detail(id: routeID) {
            ScreenHosts_iosKt.ScreenViewController(
                route: route,
                bottomSafeArea: Double(activeKeyWindowSafeAreaBottom),
                onNavigate: { newRoute in
                    DispatchQueue.main.async {
                        if !onNavigateTabRoute(newRoute) {
                            coordinator.push(newRoute)
                        }
                    }
                },
                onPopBackStack: {
                    DispatchQueue.main.async {
                        coordinator.pop()
                    }
                },
                onNavigateToNotifications: {
                    DispatchQueue.main.async {
                        coordinator.push(Route.Notifications.shared)
                    }
                },
                onSwitchToSettingsTab: {
                    DispatchQueue.main.async {
                        onSwitchToSettingsTab()
                    }
                }
            )
        }
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {
        _ = verticalSizeClass
        _ = horizontalSizeClass
        refreshComposeBottomSafeArea()
    }
}

@available(iOS 17.0, *)
struct NativeNavComposeView: UIViewControllerRepresentable {
    let topLevelRoute: Route
    let coordinator: TabNavigationCoordinator
    let onNavigateTabRoute: (Route) -> Bool
    let onSwitchToSettingsTab: () -> Void
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    func makeUIViewController(context: Context) -> UIViewController {
        coordinator.controllerStore.root {
            ScreenHosts_iosKt.ScreenViewController(
                route: topLevelRoute,
                bottomSafeArea: Double(activeKeyWindowSafeAreaBottom),
                onNavigate: { route in
                    DispatchQueue.main.async {
                        if !onNavigateTabRoute(route) {
                            coordinator.push(route)
                        }
                    }
                },
                onPopBackStack: {
                    DispatchQueue.main.async {
                        coordinator.pop()
                    }
                },
                onNavigateToNotifications: {
                    DispatchQueue.main.async {
                        coordinator.push(Route.Notifications.shared)
                    }
                },
                onSwitchToSettingsTab: {
                    DispatchQueue.main.async {
                        onSwitchToSettingsTab()
                    }
                }
            )
        }
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {
        _ = verticalSizeClass
        _ = horizontalSizeClass
        refreshComposeBottomSafeArea()
    }
}

@available(iOS 17.0, *)
struct OnboardingComposeView: UIViewControllerRepresentable {
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    func makeUIViewController(context: Context) -> UIViewController {
        ScreenHosts_iosKt.ScreenViewController(
            route: Route.Onboarding.shared,
            bottomSafeArea: Double(activeKeyWindowSafeAreaBottom),
            onNavigate: { _ in },
            onPopBackStack: {},
            onNavigateToNotifications: {},
            onSwitchToSettingsTab: {}
        )
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {
        _ = verticalSizeClass
        _ = horizontalSizeClass
        refreshComposeBottomSafeArea()
    }
}
