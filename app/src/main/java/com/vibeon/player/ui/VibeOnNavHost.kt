package com.vibeon.player.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import com.vibeon.player.data.AppSettings
import com.vibeon.player.data.SettingsRepository
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.vibeon.player.data.LocalVideoItem
import com.vibeon.player.player.VideoPlayerViewModel
import com.vibeon.player.ui.browse.BrowseScreen
import com.vibeon.player.ui.browse.BrowseViewModel
import com.vibeon.player.ui.history.HistoryScreen
import com.vibeon.player.ui.history.HistoryViewModel
import com.vibeon.player.ui.settings.SettingsScreen
import com.vibeon.player.ui.videos.LibrarySection
import com.vibeon.player.ui.videos.VideosScreen
import com.vibeon.player.ui.videos.VideosViewModel
import com.vibeon.player.ui.watchlist.WatchlistScreen
import com.vibeon.player.ui.watchlist.WatchlistViewModel
import com.vibeon.player.ui.player.ImmersivePlayerScreen
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.text.Charsets.UTF_8

/**
 * Duration of the cross-fade between destinations. navigation-compose defaults this to 700ms, which
 * is what made tab switches and the Settings push feel sluggish — the two screens dissolve through
 * each other for the better part of a second. At 120ms the swap reads as immediate while still
 * softening the cut. Set to 0 for a hard cut.
 */
private const val NAV_TRANSITION_MS = 120

private fun playerRoute(uri: Uri, title: String, videoId: Long, resume: Boolean, path: String): String {
    val u = URLEncoder.encode(uri.toString(), UTF_8.name())
    val t = URLEncoder.encode(title, UTF_8.name())
    // ifBlank keeps the route segment non-empty so navigation can still match (path is only used to
    // log completed local watches into History; it's irrelevant for streams/browsed files).
    val p = URLEncoder.encode(path.ifBlank { "-" }, UTF_8.name())
    return "player/$u/$t/$videoId/$resume/$p"
}

/**
 * Top-level navigation: Movies / TV Shows / Browse / History / Watch List tabs (with bottom bar),
 * plus the two full-screen routes that hide it — the player and Settings.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VibeOnNavHost(modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val onTab = TopLevelDestination.entries.any { it.route == currentRoute }

    // Bumped when the already-selected tab is re-tapped; each tab observes its own tick and
    // scrolls back to the top.
    val reselectTicks = remember { mutableStateMapOf<String, Int>() }

    Scaffold(
        modifier = modifier,
        bottomBar = {
            if (onTab) {
                VibeOnBottomBar(
                    navController = navController,
                    currentRoute = currentRoute,
                    onReselect = { route -> reselectTicks[route] = (reselectTicks[route] ?: 0) + 1 },
                )
            }
        },
    ) { innerPadding ->
        // The player route is full-bleed (it hides the system bars and draws into the cutout), so
        // the Scaffold's system-bar insets are applied per tab destination instead of globally.
        // Shared by the Movies and TV Shows tabs — both are the same library screen over a
        // different section of the scan.
        val onPlayLocal: (LocalVideoItem, Boolean) -> Unit = { item, resume ->
            navController.navigate(
                playerRoute(item.uri, item.displayName, item.id, resume, item.path),
            )
        }

        // Settings moved out of the bottom bar into a gear in each library header; launchSingleTop
        // keeps repeated taps from stacking copies of the screen.
        val onOpenSettings: () -> Unit = {
            navController.navigate(SETTINGS_ROUTE) { launchSingleTop = true }
        }

        NavHost(
            navController = navController,
            startDestination = TopLevelDestination.MOVIES.route,
            modifier = Modifier.fillMaxSize(),
            // Applies to every destination — the five tabs, Settings and the player alike.
            enterTransition = { fadeIn(tween(NAV_TRANSITION_MS)) },
            exitTransition = { fadeOut(tween(NAV_TRANSITION_MS)) },
            popEnterTransition = { fadeIn(tween(NAV_TRANSITION_MS)) },
            popExitTransition = { fadeOut(tween(NAV_TRANSITION_MS)) },
        ) {
            composable(TopLevelDestination.MOVIES.route) {
                val vm: VideosViewModel =
                    viewModel(factory = VideosViewModel.factory(LibrarySection.MOVIES))
                LaunchedEffect(Unit) { vm.onAppear() }
                Box(Modifier.padding(innerPadding)) {
                    VideosScreen(
                        viewModel = vm,
                        title = "Movies",
                        emptyMessage = "No movies found.",
                        onPlay = onPlayLocal,
                        onOpenSettings = onOpenSettings,
                        scrollToTopTick = reselectTicks[TopLevelDestination.MOVIES.route] ?: 0,
                    )
                }
            }

            composable(TopLevelDestination.TV_SHOWS.route) {
                val vm: VideosViewModel =
                    viewModel(factory = VideosViewModel.factory(LibrarySection.TV_SHOWS))
                LaunchedEffect(Unit) { vm.onAppear() }
                Box(Modifier.padding(innerPadding)) {
                    VideosScreen(
                        viewModel = vm,
                        title = "TV Shows",
                        emptyMessage = "No TV shows found.",
                        onPlay = onPlayLocal,
                        onOpenSettings = onOpenSettings,
                        scrollToTopTick = reselectTicks[TopLevelDestination.TV_SHOWS.route] ?: 0,
                    )
                }
            }

            composable(TopLevelDestination.BROWSE.route) {
                val vm: BrowseViewModel = viewModel()
                Box(Modifier.padding(innerPadding)) {
                    BrowseScreen(
                        viewModel = vm,
                        onOpenSettings = onOpenSettings,
                        scrollToTopTick = reselectTicks[TopLevelDestination.BROWSE.route] ?: 0,
                        onPlayFile = { file: File ->
                            navController.navigate(
                                playerRoute(
                                    Uri.fromFile(file), file.name, videoId = -1L, resume = false,
                                    path = file.absolutePath,
                                ),
                            )
                        },
                        onPlayStream = { url: String, title: String ->
                            navController.navigate(
                                playerRoute(
                                    Uri.parse(url), title, videoId = -1L, resume = false, path = url,
                                ),
                            )
                        },
                    )
                }
            }

            composable(TopLevelDestination.HISTORY.route) {
                val vm: HistoryViewModel = viewModel()
                Box(Modifier.padding(innerPadding)) {
                    HistoryScreen(
                        viewModel = vm,
                        scrollToTopTick = reselectTicks[TopLevelDestination.HISTORY.route] ?: 0,
                        onPlay = { entry ->
                            navController.navigate(
                                playerRoute(
                                    Uri.fromFile(File(entry.path)),
                                    entry.title,
                                    entry.videoId,
                                    resume = true,
                                    path = entry.path,
                                ),
                            )
                        },
                    )
                }
            }

            composable(TopLevelDestination.WATCHLIST.route) {
                val vm: WatchlistViewModel = viewModel()
                Box(Modifier.padding(innerPadding)) {
                    WatchlistScreen(
                        viewModel = vm,
                        scrollToTopTick = reselectTicks[TopLevelDestination.WATCHLIST.route] ?: 0,
                    )
                }
            }

            composable(SETTINGS_ROUTE) {
                Box(Modifier.padding(innerPadding)) {
                    SettingsScreen(onBack = { navController.popBackStack() })
                }
            }

            composable(
                route = "player/{uri}/{title}/{videoId}/{resume}/{path}",
                arguments = listOf(
                    navArgument("uri") { type = NavType.StringType },
                    navArgument("title") { type = NavType.StringType },
                    navArgument("videoId") { type = NavType.LongType },
                    navArgument("resume") { type = NavType.BoolType },
                    navArgument("path") { type = NavType.StringType },
                ),
            ) { entry ->
                val playerVm: VideoPlayerViewModel = viewModel()
                val state by playerVm.ui.collectAsStateWithLifecycle()
                val player by playerVm.player.collectAsStateWithLifecycle()
                val context = LocalContext.current
                val settingsRepo = remember(context) { SettingsRepository(context) }
                val settings by settingsRepo.settings.collectAsStateWithLifecycle(AppSettings())

                val rawUri = entry.arguments?.getString("uri").orEmpty()
                val rawTitle = entry.arguments?.getString("title").orEmpty()
                val videoId = entry.arguments?.getLong("videoId") ?: -1L
                val resume = entry.arguments?.getBoolean("resume") ?: false
                val rawPath = entry.arguments?.getString("path").orEmpty()

                LaunchedEffect(rawUri) {
                    val uri = Uri.parse(URLDecoder.decode(rawUri, UTF_8.name()))
                    val path = URLDecoder.decode(rawPath, UTF_8.name()).takeIf { it != "-" }.orEmpty()
                    playerVm.open(uri, URLDecoder.decode(rawTitle, UTF_8.name()), videoId, resume, path)
                }

                // A DLNA cast keeps running in a foreground service whose notification ("Casting
                // to …", with Stop) needs POST_NOTIFICATIONS on Android 13+. Ask on the first DLNA
                // cast; the cast starts once answered either way, as it works without the
                // notification (the user just can't see or stop it from the shade).
                var pendingDlnaTarget by remember { mutableStateOf<String?>(null) }
                val notificationPermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) {
                    pendingDlnaTarget?.let(playerVm::selectCastTarget)
                    pendingDlnaTarget = null
                }
                val selectCastTarget: (String) -> Unit = { id ->
                    val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        playerVm.isDlnaTarget(id) &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    if (needsPermission) {
                        pendingDlnaTarget = id
                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        playerVm.selectCastTarget(id)
                    }
                }

                // Auto-close the player when the video finishes playing.
                LaunchedEffect(Unit) {
                    playerVm.finished.collect { navController.popBackStack() }
                }

                ImmersivePlayerScreen(
                    player = player,
                    state = state,
                    backgroundMode = settings.backgroundMode,
                    onClose = { navController.popBackStack() },
                    onDismissCastWarning = playerVm::dismissCastWarning,
                    onOpenCastPicker = playerVm::openCastPicker,
                    onCloseCastPicker = playerVm::closeCastPicker,
                    onSelectCastTarget = selectCastTarget,
                    onDisconnectCast = playerVm::disconnectCast,
                    onToggleControls = playerVm::toggleControls,
                    onSetControlsVisible = playerVm::setControlsVisible,
                    onPlayPause = playerVm::playPause,
                    onPauseForBackground = playerVm::pauseForBackground,
                    onSeek = playerVm::seekTo,
                    onStepBack = playerVm::seekBack,
                    onStepForward = playerVm::seekForward,
                    onSpeedSelected = playerVm::setSpeed,
                    onAspectRatioSelected = playerVm::setAspectRatioMode,
                    onSelectAudio = playerVm::selectAudioTrack,
                    onSelectSubtitle = playerVm::selectSubtitleTrack,
                    onDisableSubtitle = playerVm::disableSubtitles,
                    onSelectAudioOutput = playerVm::selectAudioOutput,
                    onSelectEqualizerPreset = playerVm::selectEqualizerPreset,
                    onSetEqualizerGains = playerVm::setEqualizerCustomGains,
                    onSetCastAudioDelay = playerVm::setCastAudioDelay,
                    onExternalDisplayDisconnected = playerVm::onExternalDisplayDisconnected,
                )
            }
        }
    }
}
