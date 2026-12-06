package com.vibeon.player.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Matrix
import android.media.AudioManager
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.TextureView
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.ScreenLockRotation
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.vibeon.player.player.CastTarget
import com.vibeon.player.R
import com.vibeon.player.data.BackgroundMode
import com.vibeon.player.player.AspectRatioMode
import com.vibeon.player.player.EqualizerPreset
import com.vibeon.player.player.PlayerPipState
import com.vibeon.player.player.PlayerUiState
import com.vibeon.player.player.RemoteKeyRouter
import kotlin.math.roundToInt

/**
 * Full-screen immersive player. The video surface and the control overlay live in the SAME view
 * tree — the controls are layered via [AnimatedVisibility] (no dialog / sub-window), emerging and
 * dismissing with a physics-backed [spring] for an organic, tactile bounce.
 *
 * Tap behaviour (configurable in Settings ▸ Playback):
 * - Single tap: toggles the controls overlay, EXCEPT a centre-zone tap when "Tap to pause" is on,
 *   which toggles play/pause with a brief flash.
 * - Double tap (left/right thirds): skips back/forward when those gestures are enabled, with a
 *   side ripple indicator. Controls auto-hide after the configured timeout while playing.
 *
 * A Bluetooth remote (e.g. the Apple TV Siri Remote) or keyboard also drives playback — see the
 * remote section below and [RemoteKeyRouter].
 *
 * Orientation follows the device naturally; a lock toggle in the top bar freezes it.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun ImmersivePlayerScreen(
    player: Player?,
    state: PlayerUiState,
    backgroundMode: BackgroundMode,
    onClose: () -> Unit,
    onDismissCastWarning: () -> Unit,
    onOpenCastPicker: () -> Unit,
    onCloseCastPicker: () -> Unit,
    onSelectCastTarget: (String) -> Unit,
    onDisconnectCast: () -> Unit,
    onToggleControls: () -> Unit,
    onSetControlsVisible: (Boolean) -> Unit,
    onPlayPause: () -> Unit,
    onPauseForBackground: () -> Unit,
    onSeek: (Long) -> Unit,
    onStepBack: () -> Unit,
    onStepForward: () -> Unit,
    onSpeedSelected: (Float) -> Unit,
    onAspectRatioSelected: (AspectRatioMode) -> Unit,
    onSelectAudio: (String) -> Unit,
    onSelectSubtitle: (String) -> Unit,
    onDisableSubtitle: () -> Unit,
    onSelectAudioOutput: (Int?) -> Unit,
    onSelectEqualizerPreset: (EqualizerPreset) -> Unit,
    onSetEqualizerGains: (List<Double>) -> Unit,
    onSetCastAudioDelay: (Int) -> Unit,
    onExternalDisplayDisconnected: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val springFloat = spring<Float>(
        dampingRatio = Spring.DampingRatioLowBouncy,
        stiffness = Spring.StiffnessMedium,
    )
    val springInt = spring<androidx.compose.ui.unit.IntOffset>(
        dampingRatio = Spring.DampingRatioLowBouncy,
        stiffness = Spring.StiffnessMedium,
    )
    val context = LocalContext.current
    val inPip by PlayerPipState.inPip.collectAsState()

    // The inflated PlayerView and the on-screen size of the surface, needed to recompute the
    // aspect-ratio transform whenever the mode, the video size, or the container size changes.
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    // True while video is being shown on an external display (dual-screen); the phone shows controls.
    var externalDisplayActive by remember { mutableStateOf(false) }

    // "Cast to" device picker visibility.
    var showCastPicker by remember { mutableStateOf(false) }

    // Transient gesture-feedback state (no ViewModel involvement).
    var showPauseFlash by remember { mutableStateOf(false) }
    var pauseNonce by remember { mutableIntStateOf(0) }
    var skipSide by remember { mutableStateOf<Int?>(null) } // -1 = back (left), +1 = forward (right)
    var skipNonce by remember { mutableIntStateOf(0) }

    // Vertical-drag feedback: kind 0 = volume (right half), 1 = brightness (left half); null hides it.
    var adjustKind by remember { mutableStateOf<Int?>(null) }
    var adjustFraction by remember { mutableFloatStateOf(0f) } // 0f..1f for the level bar + percent
    var adjustNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(pauseNonce) {
        if (showPauseFlash) {
            kotlinx.coroutines.delay(450)
            showPauseFlash = false
        }
    }
    LaunchedEffect(skipNonce) {
        if (skipSide != null) {
            kotlinx.coroutines.delay(650)
            skipSide = null
        }
    }
    // Hide the volume/brightness indicator a beat after the last adjustment.
    LaunchedEffect(adjustNonce) {
        if (adjustKind != null) {
            kotlinx.coroutines.delay(1200)
            adjustKind = null
        }
    }

    // Media-volume controller (right-half swipes). Held across recompositions.
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val maxVolume = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
    // Smoothly-accumulating levels, seeded from the live device values on each drag start so that
    // partial drags don't jump. Brightness is a player-session override (0.01f..1f).
    var volumeFraction by remember { mutableFloatStateOf(0f) }
    var brightnessLevel by remember { mutableFloatStateOf(0.5f) }

    LaunchedEffect(
        playerView,
        state.aspectRatioMode,
        state.videoWidth,
        state.videoHeight,
        state.pixelAspectRatio,
        containerSize,
    ) {
        val texture = playerView?.videoSurfaceView as? TextureView ?: return@LaunchedEffect
        texture.setTransform(
            computeAspectRatioMatrix(
                mode = state.aspectRatioMode,
                viewW = containerSize.width,
                viewH = containerSize.height,
                rawVw = state.videoWidth,
                rawVh = state.videoHeight,
                par = state.pixelAspectRatio,
            ),
        )
        texture.invalidate()
    }

    // True while a bottom sheet launched from the controls (equalizer, aspect ratio) is open. The
    // sheets live inside the controls' composition, so auto-hiding would dismiss them mid-use.
    var controlsSheetOpen by remember { mutableStateOf(false) }

    // Bumped on every tap of the centre transport buttons (and every remote key press) so the
    // auto-hide timer restarts.
    var controlsInteractionNonce by remember { mutableIntStateOf(0) }

    // Controls auto-hide: while controls are visible and playback runs, hide after the timeout —
    // unless remote-control persistence pins the overlay on-screen or a sheet is open.
    LaunchedEffect(
        state.isControlsVisible, state.isPlaying, state.controlsTimeoutSec, state.controlsAlwaysOn,
        controlsSheetOpen, controlsInteractionNonce,
    ) {
        // Never while casting: there's no video on the phone to reveal, only the remote controls.
        if (state.isControlsVisible && state.isPlaying && !state.controlsAlwaysOn && !controlsSheetOpen &&
            !state.isCasting
        ) {
            kotlinx.coroutines.delay(state.controlsTimeoutSec * 1000L)
            onSetControlsVisible(false)
        }
    }
    // Remote-control persistence: re-show the overlay whenever the preference is enabled.
    LaunchedEffect(state.controlsAlwaysOn) {
        if (state.controlsAlwaysOn) onSetControlsVisible(true)
    }
    // Casting: pin the controls on-screen alongside the "Casting to <device>" message.
    LaunchedEffect(state.isCasting) {
        if (state.isCasting) onSetControlsVisible(true)
    }

    // --- Bluetooth remote / keyboard (e.g. Apple TV Siri Remote) ---------------------------------
    // Netflix-style mapping: Left / Right skip by the user's skip lengths (holding repeats),
    // Centre / Enter toggles play-pause, Up shows the controls, Down shows them and then moves
    // focus into the bottom row — where the arrows navigate the controls until Back or auto-hide.
    // Back hides the controls before it leaves the player. Media keys other than fast-forward /
    // rewind stay with the MediaSession, so they also work in the background.
    var remoteNavigatingControls by remember { mutableStateOf(false) }
    val firstControlFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(state.isControlsVisible) {
        if (!state.isControlsVisible) remoteNavigatingControls = false
    }
    val latestState by rememberUpdatedState(state)
    val latestInPip by rememberUpdatedState(inPip)

    /** Screen-tap toggle. While casting the controls stay pinned, so a tap only (re)shows them. */
    fun toggleControls() {
        if (latestState.isCasting) onSetControlsVisible(true) else onToggleControls()
    }
    val latestPlayPause by rememberUpdatedState(onPlayPause)
    val latestStepBack by rememberUpdatedState(onStepBack)
    val latestStepForward by rememberUpdatedState(onStepForward)
    val latestSetControlsVisible by rememberUpdatedState(onSetControlsVisible)
    DisposableEffect(Unit) {
        // Keys whose press was consumed, so their release is consumed too (a stray BACK release
        // must not reach the Activity once the press already hid the controls).
        val consumed = mutableSetOf<Int>()

        // Holding a direction repeats the skip a few times a second, not at the raw key-repeat rate.
        fun skip(event: KeyEvent, forward: Boolean) {
            if (event.repeatCount % REMOTE_SKIP_REPEAT_EVERY != 0) return
            if (latestState.seekUnavailable) return
            if (forward) latestStepForward() else latestStepBack()
            skipSide = if (forward) 1 else -1
            skipNonce++
        }

        fun onKeyDown(event: KeyEvent): Boolean {
            val first = event.repeatCount == 0
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { skip(event, forward = true); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { skip(event, forward = false); return true }
                KeyEvent.KEYCODE_BACK -> {
                    // The phone's own back gesture arrives as a virtual key: leave it alone so it
                    // still closes the player in one go.
                    if (event.device?.isVirtual != false) return false
                    return when {
                        remoteNavigatingControls -> {
                            if (first) {
                                remoteNavigatingControls = false
                                focusManager.clearFocus()
                            }
                            true
                        }
                        latestState.isControlsVisible -> {
                            if (first) latestSetControlsVisible(false)
                            true
                        }
                        else -> false
                    }
                }
            }
            // While focus is in the controls, the arrows and centre click drive the focused
            // control instead of the shortcuts below.
            if (remoteNavigatingControls) return false
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> skip(event, forward = false)
                KeyEvent.KEYCODE_DPAD_RIGHT -> skip(event, forward = true)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE -> if (first) {
                    latestPlayPause()
                    showPauseFlash = true
                    pauseNonce++
                }
                KeyEvent.KEYCODE_DPAD_UP -> if (first) latestSetControlsVisible(true)
                KeyEvent.KEYCODE_DPAD_DOWN -> if (first) {
                    if (latestState.isControlsVisible) {
                        // Not attached if the controls are mid-animation; the next press retries.
                        remoteNavigatingControls =
                            runCatching { firstControlFocus.requestFocus() }.isSuccess
                    } else {
                        latestSetControlsVisible(true)
                    }
                }
                else -> return false
            }
            return true
        }

        val handler: (KeyEvent) -> Boolean = handler@{ event ->
            if (latestInPip) return@handler false
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    // Any remote activity keeps the controls up while they're in use.
                    controlsInteractionNonce++
                    onKeyDown(event).also { if (it) consumed += event.keyCode }
                }
                KeyEvent.ACTION_UP -> consumed.remove(event.keyCode)
                else -> false
            }
        }
        RemoteKeyRouter.handler = handler
        onDispose {
            if (RemoteKeyRouter.handler === handler) RemoteKeyRouter.handler = null
        }
    }

    // Publish presence + playback so MainActivity can decide whether to enter PIP on app-leave.
    LaunchedEffect(state.isPlaying, state.videoWidth, state.videoHeight, state.isCasting) {
        PlayerPipState.playing = state.isPlaying
        PlayerPipState.videoWidth = state.videoWidth
        PlayerPipState.videoHeight = state.videoHeight
        PlayerPipState.isCasting = state.isCasting
    }
    DisposableEffect(Unit) {
        PlayerPipState.active = true
        onDispose {
            PlayerPipState.active = false
            PlayerPipState.playing = false
            PlayerPipState.isCasting = false
        }
    }

    // Dual-screen: render video on an external (HDMI/secondary) display while the phone keeps the
    // controls. Recreated when the player or the dual-screen preference changes; on HDMI unplug it
    // forwards to the disconnect-action handler.
    DisposableEffect(player, state.enableDualScreen, state.isCasting) {
        val activity = context.findActivity()
        if (player == null || activity == null) {
            onDispose { }
        } else {
            val displayController = ExternalDisplayController(
                activity = activity,
                player = player,
                // Dual-screen is inert while casting (the receiver is the remote sink).
                dualScreenEnabled = state.enableDualScreen && !state.isCasting,
                onActiveChanged = { externalDisplayActive = it },
                onDisconnected = onExternalDisplayDisconnected,
            )
            displayController.start()
            onDispose {
                displayController.stop()
                externalDisplayActive = false
            }
        }
    }

    // Background "Stop" mode: pause when the app is sent to the background.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, backgroundMode) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && backgroundMode == BackgroundMode.STOP) {
                onPauseForBackground()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Keep the screen awake only while video is actively playing; restore the normal display
    // timeout when paused or when leaving the player. Without this the immersive screen dims and
    // sleeps on the system display-timeout, which pauses playback (via the ON_STOP observer above).
    DisposableEffect(state.isPlaying) {
        val window = context.findActivity()?.window
        if (state.isPlaying) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    // Go fully immersive while the player is shown: hide the system bars and let the video draw into
    // the display cutout, so it fills the entire physical screen. Restore both on leave.
    DisposableEffect(Unit) {
        val window = context.findActivity()?.window
        if (window == null) {
            onDispose { }
        } else {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            val originalCutoutMode = window.attributes.layoutInDisplayCutoutMode
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            onDispose {
                controller.show(WindowInsetsCompat.Type.systemBars())
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = originalCutoutMode
                    // Hand brightness control back to the system after leaving the player.
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            }
        }
    }

    // Rotation lock state survives recomposition and config-change (rotation does not recreate the
    // activity per the manifest configChanges).
    var isOrientationLocked by rememberSaveable { mutableStateOf(false) }

    // Capture the genuine pre-player orientation ONCE and restore it when leaving the player.
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        val original = activity?.requestedOrientation
        onDispose {
            activity?.requestedOrientation = original ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Apply the live orientation reactively whenever the lock toggles.
    LaunchedEffect(isOrientationLocked) {
        context.findActivity()?.requestedOrientation = if (isOrientationLocked) {
            ActivityInfo.SCREEN_ORIENTATION_LOCKED
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { containerSize = it }
            .pointerInput(state.tapToPause) {
                detectTapGestures(
                    // Double-tap the left/right third to skip back/forward; centre double-tap just
                    // toggles the controls.
                    onDoubleTap = { offset ->
                        val third = size.width / 3f
                        when {
                            // Unseekable file: side double-taps just show the controls (and the
                            // "no seek index" note) instead of a skip that would do nothing.
                            latestState.seekUnavailable -> toggleControls()
                            offset.x < third -> { onStepBack(); skipSide = -1; skipNonce++ }
                            offset.x > 2 * third -> { onStepForward(); skipSide = 1; skipNonce++ }
                            else -> toggleControls()
                        }
                    },
                    onTap = { offset ->
                        val third = size.width / 3f
                        val isCentre = offset.x in third..(2 * third)
                        if (isCentre && state.tapToPause) {
                            onPlayPause()
                            showPauseFlash = true
                            pauseNonce++
                        } else {
                            toggleControls()
                        }
                    },
                )
            }
            // Vertical drag: right half adjusts media volume, left half adjusts screen brightness.
            // Coexists with the tap detector above (taps fire without slop; this fires after the
            // vertical touch-slop is crossed).
            .pointerInput(Unit) {
                var isVolume = true
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        isVolume = offset.x > size.width / 2f
                        if (isVolume) {
                            // Seed from the live media volume so partial drags continue smoothly.
                            volumeFraction = if (maxVolume > 0) {
                                audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                    .toFloat() / maxVolume
                            } else 0f
                        } else {
                            val current = context.findActivity()
                                ?.window?.attributes?.screenBrightness ?: -1f
                            // A system-default (-1f) override has no concrete value; start mid-scale.
                            brightnessLevel = if (current < 0f) 0.5f else current
                        }
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        // Drag up (negative delta) increases; one full-height sweep covers the range.
                        val delta = -dragAmount / size.height
                        if (isVolume) {
                            volumeFraction = (volumeFraction + delta).coerceIn(0f, 1f)
                            audioManager.setStreamVolume(
                                AudioManager.STREAM_MUSIC,
                                (volumeFraction * maxVolume).roundToInt(),
                                0,
                            )
                            adjustFraction = volumeFraction
                            adjustKind = 0
                        } else {
                            brightnessLevel = (brightnessLevel + delta).coerceIn(0.01f, 1f)
                            context.findActivity()?.window?.let { window ->
                                window.attributes = window.attributes.apply {
                                    screenBrightness = brightnessLevel
                                }
                            }
                            adjustFraction = brightnessLevel
                            adjustKind = 1
                        }
                        adjustNonce++
                    },
                )
            },
    ) {
        // Video surface — inflated from XML so it uses a TextureView (app:surface_type), which
        // animates with the view tree during navigation transitions (a SurfaceView would leave a
        // frozen snapshot during the pop animation). Controls are disabled; we draw our own layer.
        //
        // RESIZE_MODE_FILL makes the content frame fill the whole view, so the TextureView always
        // maps the decoded buffer onto the full W×H surface. Every aspect-ratio mode is then a
        // single transform matrix applied to that TextureView (see computeAspectRatioMatrix).
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.view_player, null) as PlayerView).apply {
                    useController = false
                    setKeepContentOnPlayerReset(true)
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                    usePlainSubtitles()
                }.also { playerView = it }
            },
            // Release the local surface while the video is on an external display, so the two
            // PlayerViews don't fight over ExoPlayer's single video surface.
            update = { it.player = if (externalDisplayActive) null else player },
        )

        // While casting, the paused local surface would keep showing its last frame (content is
        // kept across player resets); cover it so the phone shows only the controls + message.
        if (state.isCasting) {
            Box(Modifier.fillMaxSize().background(Color.Black))
        }

        // Dual-screen placeholder: the phone keeps the controls; the video is on the external display.
        if (externalDisplayActive && !inPip) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(bottom = if (state.isControlsVisible) CenterInfoLift else 0.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cast,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(56.dp),
                )
                Text(
                    text = "Playing on external display",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }

        if ((state.isBuffering || player == null) && state.playbackError == null) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = MaterialTheme.colorScheme.secondary,
            )
        }

        // Playback failure notice — without it a failed video is an indistinguishable black screen.
        state.playbackError?.let { error ->
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(56.dp),
                )
                val friendly = friendlyPlaybackError(error)
                Text(
                    text = friendly,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 12.dp),
                )
                if (friendly != error) {
                    Text(
                        text = error,
                        color = Color.White.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        // --- Gesture feedback overlays (hidden in PIP) ----------------------------------------
        if (!inPip) {
            AnimatedVisibility(
                visible = showPauseFlash,
                modifier = Modifier.align(Alignment.Center),
                enter = fadeIn(springFloat) + scaleIn(springFloat, initialScale = 0.6f),
                exit = fadeOut(springFloat) + scaleOut(springFloat, targetScale = 0.6f),
            ) {
                GestureBadge(
                    icon = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    text = null,
                )
            }

            AnimatedVisibility(
                visible = skipSide != null,
                modifier = Modifier
                    .align(if (skipSide == -1) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 48.dp),
                enter = fadeIn(springFloat) + scaleIn(springFloat, initialScale = 0.6f),
                exit = fadeOut(springFloat) + scaleOut(springFloat, targetScale = 0.6f),
            ) {
                GestureBadge(
                    icon = if (skipSide == -1) Icons.Rounded.FastRewind else Icons.Rounded.FastForward,
                    text = if (skipSide == -1) "${state.skipBackwardSec}s" else "${state.skipForwardSec}s",
                )
            }

            // Volume / brightness level indicator, shown on the side where the swipe happens:
            // volume (kind 0) on the right, brightness (kind 1) on the left.
            AnimatedVisibility(
                visible = adjustKind != null,
                modifier = Modifier
                    .align(if (adjustKind == 1) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 32.dp),
                enter = fadeIn(springFloat) + scaleIn(springFloat, initialScale = 0.6f),
                exit = fadeOut(springFloat) + scaleOut(springFloat, targetScale = 0.6f),
            ) {
                VerticalAdjustBadge(isVolume = adjustKind == 0, fraction = adjustFraction)
            }
        }

        // Close button (top-left) — appears with the controls and pops back out of the player.
        AnimatedVisibility(
            visible = state.isControlsVisible && !inPip,
            modifier = Modifier.align(Alignment.TopStart),
            enter = fadeIn(springFloat) + scaleIn(springFloat, initialScale = 0.6f),
            exit = fadeOut(springFloat) + scaleOut(springFloat, targetScale = 0.6f),
        ) {
            Box(
                modifier = Modifier
                    .safeDrawingPadding()
                    .padding(8.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = Color.White,
                    )
                }
            }
        }

        // Top-right cluster — rotation lock, then Cast. Both mirror the Close button. Cast is only
        // present when available, and the MediaRouteButton hides itself further when no receiver
        // devices are on the network.
        AnimatedVisibility(
            visible = state.isControlsVisible && !inPip,
            modifier = Modifier.align(Alignment.TopEnd),
            enter = fadeIn(springFloat) + scaleIn(springFloat, initialScale = 0.6f),
            exit = fadeOut(springFloat) + scaleOut(springFloat, targetScale = 0.6f),
        ) {
            Row(Modifier.safeDrawingPadding()) {
                Box(
                    modifier = Modifier
                        .padding(8.dp)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    // The accent tint + lock glyph mark the locked state.
                    IconButton(onClick = { isOrientationLocked = !isOrientationLocked }) {
                        Icon(
                            imageVector = if (isOrientationLocked) {
                                Icons.Rounded.ScreenLockRotation
                            } else {
                                Icons.Rounded.ScreenRotation
                            },
                            contentDescription = if (isOrientationLocked) {
                                "Unlock orientation"
                            } else {
                                "Lock orientation"
                            },
                            tint = if (isOrientationLocked) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                Color.White
                            },
                        )
                    }
                }
                // Always shown: DLNA TVs need no Play Services, and the picker explains an empty
                // network instead of the button silently vanishing.
                Box(
                    modifier = Modifier
                        .padding(8.dp)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    IconButton(onClick = { showCastPicker = true }) {
                        Icon(
                            imageVector = if (state.isCasting) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                            contentDescription = if (state.isCasting) "Casting — change or stop" else "Cast to a TV",
                            tint = if (state.isCasting) MaterialTheme.colorScheme.primaryContainer else Color.White,
                        )
                    }
                }
            }
        }

        if (showCastPicker) {
            DisposableEffect(Unit) {
                onOpenCastPicker()
                onDispose { onCloseCastPicker() }
            }
            CastPickerDialog(
                targets = state.castTargets,
                scanning = state.isScanningCastTargets,
                isCasting = state.isCasting,
                onSelect = { onSelectCastTarget(it); showCastPicker = false },
                onDisconnect = { onDisconnectCast(); showCastPicker = false },
                onDismiss = { showCastPicker = false },
            )
        }

        // "Casting to <device>" overlay — shown whenever playback is on the remote receiver (the local
        // surface is paused/black), independent of the controls' visibility.
        AnimatedVisibility(
            visible = state.isCasting && !inPip,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = if (state.isControlsVisible) CenterInfoLift else 0.dp),
            enter = fadeIn(springFloat) + scaleIn(springFloat, initialScale = 0.6f),
            exit = fadeOut(springFloat) + scaleOut(springFloat, targetScale = 0.6f),
        ) {
            androidx.compose.foundation.layout.Column(
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cast,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(56.dp),
                )
                Text(
                    text = state.castDeviceName?.let { "Casting to $it" } ?: "Casting",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }

        // Cast incompatibility banner — shown until dismissed, independent of the controls.
        state.castWarning?.let { warning ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.88f))
                        .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                ) {
                    Text(
                        text = warning,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    IconButton(onClick = onDismissCastWarning) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = Color.White,
                        )
                    }
                }
            }
        }

        // Netflix-style centre transport: skip back · play/pause · skip forward. Hidden on a playback
        // error so it doesn't cover the failure notice.
        AnimatedVisibility(
            visible = state.isControlsVisible && !inPip && state.playbackError == null,
            modifier = Modifier.align(Alignment.Center),
            enter = fadeIn(springFloat) + scaleIn(springFloat, initialScale = 0.8f),
            exit = fadeOut(springFloat) + scaleOut(springFloat, targetScale = 0.8f),
        ) {
            CenterTransportControls(
                isPlaying = state.isPlaying,
                // The buffering spinner already occupies the centre; leave the slot empty meanwhile.
                showPlayPause = !(state.isBuffering || player == null),
                skipBackwardSec = state.skipBackwardSec,
                skipForwardSec = state.skipForwardSec,
                skipEnabled = !state.seekUnavailable,
                onSkipBack = { onStepBack(); controlsInteractionNonce++ },
                onPlayPause = { onPlayPause(); controlsInteractionNonce++ },
                onSkipForward = { onStepForward(); controlsInteractionNonce++ },
            )
        }

        // Spring-animated control overlay over a deep-black bottom gradient (no solid panel).
        AnimatedVisibility(
            visible = state.isControlsVisible && !inPip,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            enter = fadeIn(springFloat) +
                scaleIn(springFloat, initialScale = 0.92f) +
                slideInVertically(springInt) { it / 6 },
            exit = fadeOut(springFloat) +
                scaleOut(springFloat, targetScale = 0.92f) +
                slideOutVertically(springInt) { it / 6 },
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)),
                        ),
                    )
                    // Video fills the whole screen, but keep the controls clear of the cutout /
                    // gesture bar.
                    .safeDrawingPadding(),
            ) {
                PlayerControls(
                    state = state,
                    onSeek = onSeek,
                    onSpeedSelected = onSpeedSelected,
                    onAspectRatioSelected = onAspectRatioSelected,
                    onSelectAudio = onSelectAudio,
                    onSelectSubtitle = onSelectSubtitle,
                    onDisableSubtitle = onDisableSubtitle,
                    onSelectAudioOutput = onSelectAudioOutput,
                    onSelectEqualizerPreset = onSelectEqualizerPreset,
                    onSetEqualizerGains = onSetEqualizerGains,
                    onSetCastAudioDelay = onSetCastAudioDelay,
                    onSheetOpenChanged = { controlsSheetOpen = it },
                    firstControlFocusRequester = firstControlFocus,
                )
            }
        }
    }
}

/** A held remote direction skips on every Nth key repeat (~5 skips a second). */
private const val REMOTE_SKIP_REPEAT_EVERY = 4

/** How far centred info overlays (casting / external display) lift to clear the centre transport. */
private val CenterInfoLift = 200.dp

/**
 * Netflix-style centre transport row: a large play/pause flanked by skip-back (left) and
 * skip-forward (right) buttons, each a circular arrow showing the user's configured skip seconds.
 */
@Composable
private fun CenterTransportControls(
    isPlaying: Boolean,
    showPlayPause: Boolean,
    skipBackwardSec: Int,
    skipForwardSec: Int,
    skipEnabled: Boolean,
    onSkipBack: () -> Unit,
    onPlayPause: () -> Unit,
    onSkipForward: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(40.dp),
    ) {
        SkipButton(seconds = skipBackwardSec, forward = false, enabled = skipEnabled, onClick = onSkipBack)
        Box(modifier = Modifier.size(80.dp), contentAlignment = Alignment.Center) {
            if (showPlayPause) {
                IconButton(
                    onClick = onPlayPause,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.35f)),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = Color.White,
                        modifier = Modifier.size(56.dp),
                    )
                }
            }
        }
        SkipButton(seconds = skipForwardSec, forward = true, enabled = skipEnabled, onClick = onSkipForward)
    }
}

/**
 * Circular-arrow skip button with the skip length printed inside (the forward arrow is mirrored).
 * Dimmed and inert when [enabled] is false (the file can't be seeked).
 */
@Composable
private fun SkipButton(seconds: Int, forward: Boolean, enabled: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(60.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.35f)),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.Replay,
                contentDescription = if (forward) "Skip forward $seconds seconds" else "Skip back $seconds seconds",
                tint = Color.White,
                modifier = Modifier
                    .size(44.dp)
                    .graphicsLayer { scaleX = if (forward) -1f else 1f },
            )
            Text(
                text = "$seconds",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
}

/** Circular translucent badge used for tap-gesture feedback (centre pause flash + side skip). */
@Composable
private fun GestureBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String?) {
    Box(
        modifier = Modifier
            .size(if (text == null) 76.dp else 88.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
            if (text != null) {
                Text(text, color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/**
 * Vertical volume/brightness indicator: a translucent rounded pill with an icon, a vertical level
 * bar bound to [fraction] (0f..1f), and a percentage label. [isVolume] selects the volume vs
 * brightness icon set (the volume icon also reflects the current level).
 */
@Composable
private fun VerticalAdjustBadge(isVolume: Boolean, fraction: Float) {
    val icon = if (isVolume) {
        when {
            fraction <= 0f -> Icons.AutoMirrored.Rounded.VolumeOff
            fraction < 0.5f -> Icons.AutoMirrored.Rounded.VolumeDown
            else -> Icons.AutoMirrored.Rounded.VolumeUp
        }
    } else {
        if (fraction < 0.5f) Icons.Rounded.BrightnessLow else Icons.Rounded.BrightnessHigh
    }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(horizontal = 18.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
        Box(
            modifier = Modifier
                .padding(vertical = 12.dp)
                .width(12.dp)
                .height(120.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.White.copy(alpha = 0.25f)),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(fraction.coerceIn(0f, 1f))
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White),
            )
        }
        Text(
            text = "${(fraction.coerceIn(0f, 1f) * 100).roundToInt()}%",
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/**
 * A human-readable headline for a playback failure. [error] is a [androidx.media3.common.PlaybackException]
 * error-code name (e.g. `ERROR_CODE_DECODER_INIT_FAILED`) or a literal message set by the ViewModel.
 */
private fun friendlyPlaybackError(error: String): String = when {
    "DECODER" in error || "DECODING" in error ->
        "Can't play this video — its codec isn't supported by this device"
    "FILE_NOT_FOUND" in error -> "Can't play this video — the file was not found"
    "NO_PERMISSION" in error -> "Can't play this video — storage permission is missing"
    "IO_" in error || "NETWORK" in error -> "Can't play this video — the file could not be read"
    "PARSING" in error -> "Can't play this video — the file appears to be corrupt or unsupported"
    error.startsWith("ERROR_CODE") -> "Can't play this video"
    else -> error // literal messages (e.g. "No Wi-Fi connection for casting") pass through as-is
}

/** Lists DLNA TVs and Google Cast devices found on the network; offers "Stop casting" when casting. */
@Composable
private fun CastPickerDialog(
    targets: List<CastTarget>,
    scanning: Boolean,
    isCasting: Boolean,
    onSelect: (String) -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // The scan spinner lives in a fixed-size slot in the title so periodic rescans never resize
        // the dialog and shift its buttons under the user's finger.
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Cast to", modifier = Modifier.weight(1f))
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    if (scanning) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
        },
        text = {
            Column {
                targets.forEach { target ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !target.connected) { onSelect(target.id) }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                    ) {
                        Icon(
                            imageVector = when {
                                target.connected -> Icons.Rounded.CastConnected
                                target.kind == CastTarget.Kind.DLNA -> Icons.Rounded.Tv
                                else -> Icons.Rounded.Cast
                            },
                            contentDescription = null,
                            tint = if (target.connected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(target.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = when {
                                    target.connected -> "Connected"
                                    target.kind == CastTarget.Kind.DLNA -> "Smart TV (DLNA)"
                                    else -> "Google Cast"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (targets.isEmpty()) {
                    // Still searching ("Looking…") or nothing found yet. Rescans keep running, so a
                    // TV that powers on later still shows up while the picker is open.
                    Text(
                        text = "Looking for TVs on this Wi-Fi… Make sure the TV is on and connected " +
                            "to the same network.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            if (isCasting) TextButton(onClick = onDisconnect) { Text("Stop casting") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Builds the [Matrix] applied to the player's [TextureView] for the given [AspectRatioMode].
 *
 * The TextureView fills the whole `viewW × viewH` surface (RESIZE_MODE_FILL), so by default the
 * decoded buffer is stretched to that rectangle. We compute the desired on-screen size `(dw, dh)`
 * for the mode and remap the full view rect onto it, centred — content beyond the view bounds is
 * clipped, which gives the cropping behaviour required by Fill/Centre.
 *
 * Returns an identity matrix until both the view and video dimensions are known.
 */
private fun computeAspectRatioMatrix(
    mode: AspectRatioMode,
    viewW: Int,
    viewH: Int,
    rawVw: Int,
    rawVh: Int,
    par: Float,
): Matrix {
    val w = viewW.toFloat()
    val h = viewH.toFloat()
    val vw = rawVw * (if (par > 0f) par else 1f) // anamorphic-corrected native width
    val vh = rawVh.toFloat()
    if (w <= 0f || h <= 0f || vw <= 0f || vh <= 0f) return Matrix()

    val fitS = minOf(w / vw, h / vh)  // largest uniform scale that still fits (letterbox)
    val fillS = maxOf(w / vw, h / vh) // smallest uniform scale that covers (crops)

    val (dw, dh) = when (mode) {
        AspectRatioMode.FIT_SCREEN -> vw * fitS to vh * fitS
        AspectRatioMode.FILL -> vw * fillS to vh * fillS
        AspectRatioMode.RATIO_16_9 -> boxInside(w, h, 16f / 9f)
        AspectRatioMode.RATIO_4_3 -> boxInside(w, h, 4f / 3f)
        AspectRatioMode.CENTRE -> vw to vh // native pixels, no scaling
        AspectRatioMode.BEST_FIT -> {
            // Cover the screen when little is lost to cropping; otherwise letterbox.
            val cropFraction = 1f - fitS / fillS
            if (cropFraction <= 0.12f) vw * fillS to vh * fillS else vw * fitS to vh * fitS
        }
    }

    return Matrix().apply {
        setScale(dw / w, dh / h)
        postTranslate((w - dw) / 2f, (h - dh) / 2f)
    }
}

/** Largest rectangle of aspect [ratio] (w/h) that fits inside [w] × [h]. */
private fun boxInside(w: Float, h: Float, ratio: Float): Pair<Float, Float> =
    if (w / h > ratio) h * ratio to h else w to w / ratio
