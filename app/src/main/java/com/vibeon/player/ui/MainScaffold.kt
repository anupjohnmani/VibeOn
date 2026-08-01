package com.vibeon.player.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import com.vibeon.player.ui.theme.NavBarLabelTextStyle

/** The bottom-bar destinations. */
enum class TopLevelDestination(val route: String, val label: String, val icon: ImageVector) {
    MOVIES("movies", "Movies", Icons.Rounded.Movie),
    TV_SHOWS("tvshows", "TV Shows", Icons.Rounded.Tv),
    BROWSE("browse", "Browse", Icons.Rounded.FolderOpen),
    HISTORY("history", "History", Icons.Rounded.History),
    // One word on the bar so there's no space for the layout to break at; the screen's own heading
    // stays "Watch List".
    WATCHLIST("watchlist", "Watchlist", Icons.Rounded.Bookmarks),
}

/** Bottom-bar icon size — trimmed from the M3 default of 24dp to fit five tabs comfortably. */
private val NavBarIconSize = 20.dp

/**
 * Settings is no longer a tab — it's a full-screen route pushed from the gear icon in the
 * Movies / TV Shows / Browse headers, so it hides the bottom bar and comes back via the back arrow.
 */
const val SETTINGS_ROUTE = "settings"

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
                icon = {
                    Icon(
                        imageVector = dest.icon,
                        contentDescription = dest.label,
                        modifier = Modifier.size(NavBarIconSize),
                    )
                },
                label = {
                    // Pinned to one line: a wrapped label would make its item taller than the rest
                    // and knock the row out of alignment, whatever the label text ends up being.
                    Text(
                        text = dest.label,
                        style = NavBarLabelTextStyle,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}
