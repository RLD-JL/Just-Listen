import SwiftUI
import shared

func getRouteTitle(_ route: Route) -> String {
    if route is Route.Library { return "Library" }
    if route is Route.Playlist { return "Playlists" }
    if route is Route.Feed { return "Feed" }
    if route is Route.Search { return "Search" }
    if route is Route.Settings { return "Settings" }
    if route is Route.Support { return "Support" }
    if let detail = route as? Route.PlaylistDetail { return detail.playlistTitle }
    if let seeAll = route as? Route.SeeAll { return seeAll.categoryName }
    if let artist = route as? Route.ArtistProfile { return artist.artistName }
    if route is Route.Notifications { return "Notifications" }
    if route is Route.ArtistDashboard { return "Artist Dashboard" }
    if route is Route.CustomTheme { return "Custom Theme" }
    if route is Route.MusicInsights { return "Music Insights" }
    if route is Route.Comments { return "Comments" }
    return ""
}

@available(iOS 17.0, *)
struct TabContentView: View {
    let topLevelRoute: Route
    let coordinator: TabNavigationCoordinator
    let title: String
    let onNavigateTabRoute: (Route) -> Bool
    let onSwitchToSettingsTab: () -> Void

    var body: some View {
        NavigationStack(path: Binding(
            get: { coordinator.path },
            set: { coordinator.path = $0 }
        )) {
            NativeNavComposeView(
                topLevelRoute: topLevelRoute,
                coordinator: coordinator,
                onNavigateTabRoute: onNavigateTabRoute,
                onSwitchToSettingsTab: onSwitchToSettingsTab
            )
            .ignoresSafeArea(.all)
            .navigationTitle(title)
            .toolbar(.hidden, for: .navigationBar)
            .navigationDestination(for: RouteWrapper.self) { wrapper in
                DetailComposeView(
                    routeID: wrapper.id,
                    route: wrapper.route,
                    coordinator: coordinator,
                    onNavigateTabRoute: onNavigateTabRoute,
                    onSwitchToSettingsTab: onSwitchToSettingsTab
                )
                .ignoresSafeArea(.all)
                .navigationTitle(getRouteTitle(wrapper.route))
                .toolbar(.visible, for: .navigationBar)
                .toolbarTitleDisplayMode(.inline)
            }
        }
    }
}

@available(iOS 26.1, *)
struct NativeNavContentView: View {
    let themeTintState: ThemeTintState

    @State private var appCoordinator = AppNavigationCoordinator()
    @State private var playerExpanded = false
    @State private var miniPlayerState = MiniPlayerPresentationState()
    @State private var pendingImportPlaylist: Route.PlaylistDetail?

    var body: some View {
        if !themeTintState.isSettingsLoaded {
            Color(uiColor: .systemBackground)
                .ignoresSafeArea(.all)
        } else if themeTintState.isFirstLaunch {
            OnboardingComposeView()
                .ignoresSafeArea(.all)
        } else {
            mainTabView
        }
    }

    /// Switches the native bottom TabView when navigating to a top-level tab route.
    /// Returns `true` if handled as a tab switch, `false` if it should be pushed as a detail route.
    private func handleTabRouteIfNeeded(_ route: Route) -> Bool {
        if let feedRoute = route as? Route.Feed {
            FeedFilterBus.shared.dispatch(
                category: feedRoute.category,
                timeRange: feedRoute.timeRange
            )
            appCoordinator.feedCoordinator.popToRoot()
            appCoordinator.activateTab(for: .feed)
            return true
        }
        if route is Route.Settings {
            appCoordinator.settingsCoordinator.popToRoot()
            appCoordinator.activateTab(for: .settings)
            return true
        }
        if route is Route.Search {
            appCoordinator.searchCoordinator.popToRoot()
            appCoordinator.activateTab(for: .search)
            return true
        }
        if route is Route.Library {
            appCoordinator.libraryCoordinator.popToRoot()
            appCoordinator.activateTab(for: .library)
            return true
        }
        if route is Route.Playlist {
            appCoordinator.playlistsCoordinator.popToRoot()
            appCoordinator.activateTab(for: .playlists)
            return true
        }
        return false
    }

    private var mainTabView: some View {
        let switchToSettingsTab: () -> Void = {
            appCoordinator.activateTab(for: .settings)
        }
        let handleTabRoute: (Route) -> Bool = { route in
            handleTabRouteIfNeeded(route)
        }

        return TabView(selection: Binding(
            get: { appCoordinator.selectedTab },
            set: { appCoordinator.selectedTab = $0 }
        )) {
            Tab("Playlists", systemImage: "music.note.list", value: AppNavigationCoordinator.AppTab.playlists) {
                TabContentView(
                    topLevelRoute: Route.Playlist.shared,
                    coordinator: appCoordinator.playlistsCoordinator,
                    title: "Playlists",
                    onNavigateTabRoute: handleTabRoute,
                    onSwitchToSettingsTab: switchToSettingsTab
                )
            }
            Tab("Library", systemImage: "books.vertical.fill", value: AppNavigationCoordinator.AppTab.library) {
                TabContentView(
                    topLevelRoute: Route.Library.shared,
                    coordinator: appCoordinator.libraryCoordinator,
                    title: "Library",
                    onNavigateTabRoute: handleTabRoute,
                    onSwitchToSettingsTab: switchToSettingsTab
                )
            }
            Tab("Feed", systemImage: "newspaper.fill", value: AppNavigationCoordinator.AppTab.feed) {
                TabContentView(
                    topLevelRoute: Route.Feed(category: nil, timeRange: nil),
                    coordinator: appCoordinator.feedCoordinator,
                    title: "Feed",
                    onNavigateTabRoute: handleTabRoute,
                    onSwitchToSettingsTab: switchToSettingsTab
                )
            }
            Tab("Search", systemImage: "magnifyingglass", value: AppNavigationCoordinator.AppTab.search) {
                TabContentView(
                    topLevelRoute: Route.Search.shared,
                    coordinator: appCoordinator.searchCoordinator,
                    title: "Search",
                    onNavigateTabRoute: handleTabRoute,
                    onSwitchToSettingsTab: switchToSettingsTab
                )
            }
            Tab("Settings", systemImage: "gearshape.fill", value: AppNavigationCoordinator.AppTab.settings) {
                TabContentView(
                    topLevelRoute: Route.Settings.shared,
                    coordinator: appCoordinator.settingsCoordinator,
                    title: "Settings",
                    onNavigateTabRoute: handleTabRoute,
                    onSwitchToSettingsTab: switchToSettingsTab
                )
            }
        }
        .tabBarMinimizeBehavior(.never)
        .tint(themeTintState.tint)
        .tabViewBottomAccessory(isEnabled: miniPlayerState.visible && !playerExpanded) {
            MiniPlayerAccessoryView(
                state: miniPlayerState,
                onExpand: {
                    self.playerExpanded = true
                },
                onPlayPause: {
                    IosMiniPlayerBridgeKt.iosPlayerTogglePlayback()
                },
                onSkipNext: {
                    IosMiniPlayerBridgeKt.iosPlayerSkipToNext()
                },
                onSkipPrevious: {
                    IosMiniPlayerBridgeKt.iosPlayerSkipToPrevious()
                }
            )
        }
        .background {
            ZStack {
                PlayerStateObserverComposeView { state in
                    if self.miniPlayerState != state {
                        self.miniPlayerState = state
                    }
                }

                SharedTrackDeepLinkObserverView(
                    onTrackLoaded: {
                        self.playerExpanded = true
                    },
                    onNavigate: { route in
                        self.playerExpanded = false
                        if !handleTabRouteIfNeeded(route) {
                            appCoordinator.currentTabCoordinator().push(route)
                        }
                    },
                    onImportPlaylist: { playlist in
                        self.playerExpanded = false
                        self.pendingImportPlaylist = playlist
                    }
                )
            }
            .frame(width: 1, height: 1)
            .allowsHitTesting(false)
        }
        .alert(
            "Import Playlist",
            isPresented: Binding(
                get: { pendingImportPlaylist != nil },
                set: { if !$0 { pendingImportPlaylist = nil } }
            ),
            presenting: pendingImportPlaylist
        ) { playlist in
            Button("Import & View") {
                let importedRoute = IosMiniPlayerBridgeKt.iosConfirmImportPlaylist(playlist: playlist)
                pendingImportPlaylist = nil
                playerExpanded = false
                appCoordinator.currentTabCoordinator().push(importedRoute)
            }
            Button("Cancel", role: .cancel) {
                pendingImportPlaylist = nil
            }
        } message: { playlist in
            Text(
                "Title: \(playlist.playlistTitle)\nCreated by: \(playlist.playlistCreatedBy)\nTracks: \(playlist.songsList.count)"
            )
        }
        .fullScreenCover(isPresented: $playerExpanded) {
            GlobalPlayerComposeView(
                initialExpanded: true,
                onNavigate: { route in
                    self.playerExpanded = false
                    if !handleTabRouteIfNeeded(route) {
                        appCoordinator.currentTabCoordinator().push(route)
                    }
                },
                onHeightChanged: { expanded in
                    self.playerExpanded = expanded
                },
                onVisibilityChanged: { _ in }
            )
            .ignoresSafeArea(.all)
            .presentationBackground(.clear)
        }
    }
}

@available(iOS 26.1, *)
private struct SharedTrackDeepLinkObserverView: UIViewControllerRepresentable {
    let onTrackLoaded: () -> Void
    let onNavigate: (Route) -> Void
    let onImportPlaylist: (Route.PlaylistDetail) -> Void

    func makeUIViewController(context: Context) -> UIViewController {
        let viewController = IosMiniPlayerBridgeKt.SharedTrackDeepLinkObserverViewController(
            onTrackLoaded: {
                DispatchQueue.main.async {
                    self.onTrackLoaded()
                }
            },
            onNavigate: { route in
                DispatchQueue.main.async {
                    self.onNavigate(route)
                }
            },
            onImportPlaylist: { playlist in
                DispatchQueue.main.async {
                    self.onImportPlaylist(playlist)
                }
            }
        )
        viewController.view.backgroundColor = .clear
        return viewController
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}

    static func dismantleUIViewController(_ uiViewController: UIViewController, coordinator: ()) {
        IosMiniPlayerBridgeKt.disposeSharedTrackDeepLinkObserverViewController(
            controller: uiViewController
        )
    }
}
