package com.rld.justlisten.ui.bottombars.bottombarnav

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import com.rld.justlisten.navigation.Route
import justlisten.shared.generated.resources.Res
import justlisten.shared.generated.resources.ic_feed_filled
import justlisten.shared.generated.resources.ic_feed_outlined
import justlisten.shared.generated.resources.ic_library_music_filled
import justlisten.shared.generated.resources.ic_library_music_outlined
import justlisten.shared.generated.resources.ic_monetization_on_filled
import justlisten.shared.generated.resources.ic_monetization_on_outlined
import justlisten.shared.generated.resources.nav_feed
import justlisten.shared.generated.resources.nav_library
import justlisten.shared.generated.resources.nav_playlists
import justlisten.shared.generated.resources.nav_settings
import justlisten.shared.generated.resources.nav_support
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private fun resolveCurrentTab(backStack: List<NavBackStackEntry>): String {
    // The nearest tab root owns every detail above it, including restored stacks.
    // Do not infer ownership from the last tab tapped or remember a detail route.
    return backStack.asReversed().firstNotNullOfOrNull { entry ->
        when {
            entry.destination.hasRoute<Route.Library>() -> "Library"
            entry.destination.hasRoute<Route.Feed>() -> "Feed"
            entry.destination.hasRoute<Route.Settings>() -> "Settings"
            entry.destination.hasRoute<Route.Support>() -> "Support"
            entry.destination.hasRoute<Route.Search>() -> "Search"
            entry.destination.hasRoute<Route.Playlist>() -> "Playlist"
            else -> null
        }
    } ?: "Playlist"
}

private fun navigateToTab(
    navController: NavHostController,
    currentTab: String,
    tabName: String,
    rootRoute: Route,
    onItemClick: () -> Unit,
) {
    onItemClick()
    if (currentTab == tabName) {
        // Reselecting a tab returns to its existing root without duplicating it.
        navController.popBackStack(rootRoute, inclusive = false)
    } else {
        // Restore through the root so Navigation restores the entire stack:
        // Library -> Favorites, not just Favorites above the Playlist tab.
        navController.navigate(rootRoute) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
}

@Composable
fun Level1BottomBar(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    showSupportTab: Boolean = false,
    onItemClick: () -> Unit = {}
) {
    val backStack by navController.currentBackStack.collectAsState()
    val currentTab = resolveCurrentTab(backStack)
    val playlistLabel = stringResource(Res.string.nav_playlists)
    val libraryLabel = stringResource(Res.string.nav_library)
    val feedLabel = stringResource(Res.string.nav_feed)
    val supportLabel = stringResource(Res.string.nav_support)
    val settingsLabel = stringResource(Res.string.nav_settings)

    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = MaterialTheme.colorScheme.primaryContainer,
        selectedTextColor = MaterialTheme.colorScheme.primaryContainer,
        unselectedIconColor = MaterialTheme.colorScheme.onBackground,
        unselectedTextColor = MaterialTheme.colorScheme.onBackground,
        indicatorColor = Color.Transparent
    )

    NavigationBar(
        containerColor = MaterialTheme.colorScheme.background,
        modifier = modifier,
    ) {
        NavigationBarItem(
            icon = {
                Icon(
                    if (currentTab == "Playlist") Icons.Filled.Home else Icons.Outlined.Home,
                    contentDescription = playlistLabel,
                )
            },
            label = { Text(playlistLabel, fontSize = 10.sp) },
            selected = currentTab == "Playlist",
            onClick = { navigateToTab(navController, currentTab, "Playlist", Route.Playlist, onItemClick) },
            colors = itemColors
        )
        NavigationBarItem(
            icon = {
                Icon(
                    painter = if (currentTab == "Library") painterResource(Res.drawable.ic_library_music_filled) else painterResource(Res.drawable.ic_library_music_outlined),
                    contentDescription = libraryLabel,
                )
            },
            label = { Text(libraryLabel, fontSize = 10.sp) },
            selected = currentTab == "Library",
            onClick = { navigateToTab(navController, currentTab, "Library", Route.Library, onItemClick) },
            colors = itemColors
        )
        NavigationBarItem(
            icon = {
                Icon(
                    painter = if (currentTab == "Feed") painterResource(Res.drawable.ic_feed_filled) else painterResource(Res.drawable.ic_feed_outlined),
                    contentDescription = feedLabel,
                    modifier = Modifier.size(24.dp)
                )
            },
            label = { Text(feedLabel, fontSize = 10.sp) },
            selected = currentTab == "Feed",
            onClick = { navigateToTab(navController, currentTab, "Feed", Route.Feed(), onItemClick) },
            colors = itemColors
        )
        if (showSupportTab) {
            NavigationBarItem(
                icon = {
                    Icon(
                        painter = if (currentTab == "Support") painterResource(Res.drawable.ic_monetization_on_filled) else painterResource(Res.drawable.ic_monetization_on_outlined),
                        contentDescription = supportLabel,
                    )
                },
                label = { Text(supportLabel, fontSize = 10.sp) },
                selected = currentTab == "Support",
                onClick = { navigateToTab(navController, currentTab, "Support", Route.Support, onItemClick) },
                colors = itemColors
            )
        }
        NavigationBarItem(
            icon = {
                Icon(
                    if (currentTab == "Settings") Icons.Filled.Settings else Icons.Outlined.Settings,
                    contentDescription = settingsLabel,
                )
            },
            label = { Text(settingsLabel, fontSize = 10.sp) },
            selected = currentTab == "Settings",
            onClick = { navigateToTab(navController, currentTab, "Settings", Route.Settings, onItemClick) },
            colors = itemColors
        )
    }
}

@Composable
fun Level1NavigationRail(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    showSupportTab: Boolean = false,
    onItemClick: () -> Unit = {}
) {
    val backStack by navController.currentBackStack.collectAsState()
    val currentTab = resolveCurrentTab(backStack)
    val playlistLabel = stringResource(Res.string.nav_playlists)
    val libraryLabel = stringResource(Res.string.nav_library)
    val feedLabel = stringResource(Res.string.nav_feed)
    val supportLabel = stringResource(Res.string.nav_support)
    val settingsLabel = stringResource(Res.string.nav_settings)

    val itemColors = NavigationRailItemDefaults.colors(
        selectedIconColor = MaterialTheme.colorScheme.primaryContainer,
        selectedTextColor = MaterialTheme.colorScheme.primaryContainer,
        unselectedIconColor = MaterialTheme.colorScheme.onBackground,
        unselectedTextColor = MaterialTheme.colorScheme.onBackground,
        indicatorColor = Color.Transparent
    )

    NavigationRail(
        containerColor = MaterialTheme.colorScheme.background,
        modifier = modifier,
    ) {
        Spacer(modifier = Modifier.weight(1f))
        NavigationRailItem(
            icon = {
                Icon(
                    if (currentTab == "Playlist") Icons.Filled.Home else Icons.Outlined.Home,
                    contentDescription = playlistLabel,
                )
            },
            label = { Text(playlistLabel, fontSize = 10.sp) },
            selected = currentTab == "Playlist",
            onClick = { navigateToTab(navController, currentTab, "Playlist", Route.Playlist, onItemClick) },
            colors = itemColors
        )
        NavigationRailItem(
            icon = {
                Icon(
                    painter = if (currentTab == "Library") painterResource(Res.drawable.ic_library_music_filled) else painterResource(Res.drawable.ic_library_music_outlined),
                    contentDescription = libraryLabel,
                )
            },
            label = { Text(libraryLabel, fontSize = 10.sp) },
            selected = currentTab == "Library",
            onClick = { navigateToTab(navController, currentTab, "Library", Route.Library, onItemClick) },
            colors = itemColors
        )
        NavigationRailItem(
            icon = {
                Icon(
                    painter = if (currentTab == "Feed") painterResource(Res.drawable.ic_feed_filled) else painterResource(Res.drawable.ic_feed_outlined),
                    contentDescription = feedLabel,
                    modifier = Modifier.size(24.dp)
                )
            },
            label = { Text(feedLabel, fontSize = 10.sp) },
            selected = currentTab == "Feed",
            onClick = { navigateToTab(navController, currentTab, "Feed", Route.Feed(), onItemClick) },
            colors = itemColors
        )
        if (showSupportTab) {
            NavigationRailItem(
                icon = {
                    Icon(
                        painter = if (currentTab == "Support") painterResource(Res.drawable.ic_monetization_on_filled) else painterResource(Res.drawable.ic_monetization_on_outlined),
                        contentDescription = supportLabel,
                    )
                },
                label = { Text(supportLabel, fontSize = 10.sp) },
                selected = currentTab == "Support",
                onClick = { navigateToTab(navController, currentTab, "Support", Route.Support, onItemClick) },
                colors = itemColors
            )
        }
        NavigationRailItem(
            icon = {
                Icon(
                    if (currentTab == "Settings") Icons.Filled.Settings else Icons.Outlined.Settings,
                    contentDescription = settingsLabel,
                )
            },
            label = { Text(settingsLabel, fontSize = 10.sp) },
            selected = currentTab == "Settings",
            onClick = { navigateToTab(navController, currentTab, "Settings", Route.Settings, onItemClick) },
            colors = itemColors
        )
        Spacer(modifier = Modifier.weight(1f))
    }
}
