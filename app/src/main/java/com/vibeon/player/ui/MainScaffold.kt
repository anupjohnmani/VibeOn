package com.vibeon.player.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination

/** The bottom-bar destinations. */
enum class TopLevelDestination(val route: String, val label: String, val icon: ImageVector) {
    MOVIES("movies", "Movies", Icons.Rounded.Movie),
    TV_SHOWS("tvshows", "TV Shows", Icons.Rounded.Tv),
    BROWSE("browse", "Browse", Icons.Rounded.FolderOpen),
    HISTORY("history", "History", Icons.Rounded.History),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings),
}

/** M3 bottom navigation bar shown on the top-level tabs (hidden on the player route). */
@Composable
fun VibeOnBottomBar(
    navController: NavController,
    currentRoute: String?,
    onReselect: (String) -> Unit,
) {
    NavigationBar {
        TopLevelDestination.entries.forEach { dest ->
            NavigationBarItem(
                selected = currentRoute == dest.route,
                onClick = {
                    if (currentRoute != dest.route) {
                        navController.navigate(dest.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    } else {
                        // Tapping the already-selected tab scrolls that tab back to the top.
                        onReselect(dest.route)
                    }
                },
                icon = { Icon(dest.icon, contentDescription = dest.label) },
                label = { Text(dest.label) },
            )
        }
    }
}
