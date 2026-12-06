package com.vibeon.player.player

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import java.util.Locale
import com.vibeon.player.cast.CastCompatibility
import com.vibeon.player.cast.CastContextProvider
import com.vibeon.player.cast.CastMimeTypes
import com.vibeon.player.cast.DlnaCastService
import com.vibeon.player.cast.DlnaPlayer
import com.vibeon.player.cast.DlnaRenderer
import com.vibeon.player.cast.DlnaRendererDiscovery
import com.vibeon.player.cast.LocalMediaHttpServer
import com.vibeon.player.cast.MkvTrackRewriter
import com.vibeon.player.cast.RemoteAudioSync
import com.vibeon.player.cast.MkvSubtitleExtractor
import com.vibeon.player.cast.VibeOnMediaItemConverter
import com.vibeon.player.data.PlaybackStateRepository
import com.vibeon.player.data.db.PlaybackEntity
import com.vibeon.player.data.DisconnectAction
import com.vibeon.player.data.SettingsRepository
import com.vibeon.player.data.WatchHistoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Connects to the [PlaybackService] via a [MediaController] and exposes a clean, observable
 * [PlayerUiState]. The actual [androidx.media3.exoplayer.ExoPlayer] lives in the service (enabling
 * background / lock-screen playback); a [MediaController] implements [Player], so the control surface
 * is unchanged from the UI's point of view.
 *
 * The controller connects asynchronously: [player] is null until ready, and any [open] request made
 * before connection is queued and applied on connect.
 */
@UnstableApi
class VideoPlayerViewModel(application: Application) : AndroidViewModel(application) {

    private val playbackRepo = PlaybackStateRepository(application)
    private val historyRepo = WatchHistoryRepository(application)
    private val settingsRepo = SettingsRepository(application)

    private var controller: MediaController? = null

    // --- Google Cast -------------------------------------------------------------------------------
    private var castContext: CastContext? = null
    private var castPlayer: CastPlayer? = null
    private val httpServer = LocalMediaHttpServer(application)

    // --- DLNA casting (smart TVs that aren't Google Cast receivers, e.g. Hisense VIDAA) --------
    /** Non-null while playback is on a DLNA renderer. */
    private var dlnaPlayer: DlnaPlayer? = null
    private var dlnaRenderers: List<DlnaRenderer> = emptyList()
    private var castScanJob: Job? = null
    private var castPickerOpen = false
    private val mediaRouter: MediaRouter by lazy { MediaRouter.getInstance(application) }

    /** Matroska track number of the audio track the TV was loaded with (null: header untouched). */
    private var tvAudioTrackNumber: Long? = null

    // "Listen on phone" while casting: the TV shows the video muted, the phone plays the audio.
    /** Phone output device the cast audio plays on; null = the TV's own speakers. */
    private var castAudioDeviceId: Int? = null
    /** The phone's output pin before headset mode, restored when audio goes back to the TV. */
    private var outputBeforeCastAudio: Int? = null
    private var audioSync: RemoteAudioSync? = null

    /** Google Cast session active (the Cast receiver owns tracks/audio; local overrides don't apply). */
    private val googleCasting: Boolean get() = _ui.value.isCasting && dlnaPlayer == null

    /**
     * While DLNA-casting, the local controller (prepared on the same file, paused) is the source of
     * truth for the track list: the DLNA player itself knows no tracks.
     */
    private val localTracksListener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            if (dlnaPlayer == null) return
            currentTracks = tracks
            _ui.update { it.copy(audioTracks = tracks.toOptions(C.TRACK_TYPE_AUDIO), subtitleTracks = emptyList()) }
            restorePendingTrackSelections(tracks)
        }
    }

    /** Keeps the picker's Google Cast entries live while it's open. */
    private val routerCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = publishCastTargets()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = publishCastTargets()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = publishCastTargets()
        override fun onRouteSelected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) =
            publishCastTargets()
        override fun onRouteUnselected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) =
            publishCastTargets()
    }

    /**
     * The player currently driving the UI + controls: the local [controller] normally, or the
     * [castPlayer] while a Cast session is active. All transport commands route here.
     */
    private var activePlayer: Player? = null

    /** The active player, exposed as a [Player] for the `PlayerView`; null until ready. */
    private val _player = MutableStateFlow<Player?>(null)
    val player: StateFlow<Player?> = _player.asStateFlow()

    private val _ui = MutableStateFlow(PlayerUiState(aspectRatioMode = settingsRepo.current().defaultAspectRatio))
    val ui: StateFlow<PlayerUiState> = _ui.asStateFlow()

    /** One-shot signal emitted when playback reaches its natural end, so the UI can auto-close. */
    private val _finished = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val finished: SharedFlow<Unit> = _finished.asSharedFlow()

    private var positionTicker: Job? = null
    private var currentVideoId: Long = -1L
    private var currentTitle: String = ""
    private var currentPath: String = ""
    private var currentUri: Uri? = null
    private var pendingOpen: OpenRequest? = null
    private var currentTracks: Tracks = Tracks.EMPTY

    // The user's current audio/subtitle choice for the playing video, mirrored to the DB so resume
    // can restore it. Persisted as a language code plus the track's position within its type: the
    // language survives re-muxes, while the position restores untagged tracks (language null/"und",
    // common in MKVs) and disambiguates same-language duplicates. Reset on each open.
    private var selectedAudioLanguage: String? = null
    private var selectedSubtitleLanguage: String? = null
    private var selectedAudioIndex: Int? = null
    private var selectedSubtitleIndex: Int? = null
    private var subtitlesDisabled: Boolean = false

    /** A persisted track choice queued until the opened item's tracks are read. */
    private data class SavedTrack(val language: String?, val index: Int?)

    // Saved choices waiting to be applied as explicit overrides once onTracksChanged delivers the
    // item's tracks. Cleared after the first resolution attempt (or by a manual user selection).
    private var pendingAudioRestore: SavedTrack? = null
    private var pendingSubtitleRestore: SavedTrack? = null

    /**
     * One-shot guard so the end-of-playback handler runs exactly once per video. It also tells
     * [persistPosition] to stand down afterwards: the completion write already reset the position and
     * set the played flag, and a racing position save (e.g. from [onCleared]) would re-read the stale
     * `isPlayed` and clobber it back to false. Reset when a new video is opened.
     */
    private var completionHandled = false

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _ui.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) startPositionTicker() else stopPositionTicker()
        }

        override fun onPlaybackStateChanged(state: Int) {
            val c = activePlayer
            _ui.update {
                it.copy(
                    isBuffering = state == Player.STATE_BUFFERING,
                    duration = (c?.duration ?: 0L).coerceAtLeast(0L),
                )
            }
            refreshSeekable()
            if (state == Player.STATE_ENDED) handleCompletion()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) = refreshSeekable()

        override fun onPlayerError(error: PlaybackException) {
            _ui.update { it.copy(playbackError = error.errorCodeName) }
        }

        override fun onVideoSizeChanged(size: VideoSize) {
            _ui.update {
                it.copy(
                    videoWidth = size.width,
                    videoHeight = size.height,
                    pixelAspectRatio = size.pixelWidthHeightRatio,
                )
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (activePlayer is DlnaPlayer) return // tracks come from the local controller then
            currentTracks = tracks
            _ui.update {
                it.copy(
                    audioTracks = tracks.toOptions(C.TRACK_TYPE_AUDIO),
                    subtitleTracks = tracks.toOptions(C.TRACK_TYPE_TEXT),
                )
            }
            restorePendingTrackSelections(tracks)
        }
    }

    /** Fires when a Cast session connects/disconnects — drives the local⇄remote player swap. */
    private val sessionAvailabilityListener = object : SessionAvailabilityListener {
        override fun onCastSessionAvailable() = startCasting()
        override fun onCastSessionUnavailable() = stopCasting()
    }

    /**
     * Tracks Cast session lifecycle for the device's friendly name (shown in the casting overlay).
     * The actual player swap is handled by [sessionAvailabilityListener]; this only refreshes UI.
     */
    private val sessionListener = object : SessionManagerListener<CastSession> {
        private fun refreshName(session: CastSession) =
            _ui.update { it.copy(castDeviceName = session.castDevice?.friendlyName) }

        override fun onSessionStarted(session: CastSession, sessionId: String) = refreshName(session)
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = refreshName(session)
        override fun onSessionStarting(session: CastSession) = Unit
        override fun onSessionStartFailed(session: CastSession, error: Int) = Unit
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionEnded(session: CastSession, error: Int) = Unit
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
        override fun onSessionResumeFailed(session: CastSession, error: Int) = Unit
        override fun onSessionSuspended(session: CastSession, reason: Int) = Unit
    }

    /**
     * Makes [next] the active player: moves the [listener] across, republishes [_player] so the
     * `PlayerView` rebinds, and re-syncs the UI snapshot (play state, speed, position, tracks) from it.
     */
    private fun setActivePlayer(next: Player) {
        if (activePlayer === next) return
        activePlayer?.removeListener(listener)
        activePlayer = next
        next.addListener(listener)
        _player.value = next
        // A DLNA TV knows no tracks; list the local controller's (same file) so language stays switchable.
        val dlna = next is DlnaPlayer
        val trackSource = if (dlna) controller ?: next else next
        currentTracks = trackSource.currentTracks
        _ui.update {
            it.copy(
                isPlaying = next.isPlaying,
                playbackSpeed = next.playbackParameters.speed,
                duration = next.duration.coerceAtLeast(0L),
                currentPosition = next.currentPosition.coerceAtLeast(0L),
                audioTracks = trackSource.currentTracks.toOptions(C.TRACK_TYPE_AUDIO),
                subtitleTracks = if (dlna) emptyList() else trackSource.currentTracks.toOptions(C.TRACK_TYPE_TEXT),
            )
        }
        refreshSeekable()
        if (next.isPlaying) startPositionTicker()
    }

    /**
     * Mirrors whether the active player can seek in the current item. Only judged once the item is
     * READY: before that the timeline is a placeholder that always reads as unseekable.
     */
    private fun refreshSeekable() {
        val c = activePlayer ?: return
        val unavailable = c.playbackState == Player.STATE_READY && !c.isCurrentMediaItemSeekable
        if (_ui.value.seekUnavailable != unavailable) _ui.update { it.copy(seekUnavailable = unavailable) }
    }

    /** Cast session connected: hand the current position to the receiver and pause locally. */
    private fun startCasting() {
        val cp = castPlayer ?: return
        val uri = currentUri
        // Pre-flight: refuse files the receiver can't play directly, and stay local with a warning.
        if (uri != null) {
            val warning = CastCompatibility.preflightWarning(currentPath, uri, currentTracks)
            if (warning != null) {
                _ui.update { it.copy(castWarning = warning) }
                castContext?.sessionManager?.endCurrentSession(true)
                return
            }
        }
        // Switching from a DLNA TV straight to a Cast device: carry its position over.
        val startPos = (dlnaPlayer?.currentPosition ?: controller?.currentPosition)?.coerceAtLeast(0L) ?: 0L
        releaseDlnaPlayer()
        controller?.pause()
        setActivePlayer(cp)
        _ui.update {
            it.copy(
                isCasting = true,
                castWarning = null,
                castDeviceName = castContext?.sessionManager?.currentCastSession?.castDevice?.friendlyName,
            )
        }
        if (uri != null) loadOntoCast(startPos)
    }

    /** Dismisses the "cannot cast directly" warning banner. */
    fun dismissCastWarning() = _ui.update { it.copy(castWarning = null) }

    /**
     * Cast session ended: hand playback back to the local player at the receiver's last position.
     * Whether it then keeps playing or pauses follows the user's [DisconnectAction] preference.
     */
    private fun stopCasting() {
        // A DLNA session may have taken over from this Cast session already; leave it alone.
        if (dlnaPlayer != null) return
        val resumePos = castPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
        controller?.let { local ->
            setActivePlayer(local)
            local.seekTo(resumePos)
            if (settingsRepo.current().disconnectAction == DisconnectAction.CONTINUE) local.play()
            else local.pause()
        }
        _ui.update { it.copy(isCasting = false, castDeviceName = null) }
        httpServer.shutdown()
    }

    /**
     * An external (HDMI/secondary) display was disconnected. Applies the same [DisconnectAction]
     * policy as a Cast drop: pause on the phone (safe default) or keep playing. Called by the
     * external-display controller in the player screen.
     */
    fun onExternalDisplayDisconnected() {
        val local = controller ?: return
        if (settingsRepo.current().disconnectAction == DisconnectAction.PAUSE) local.pause()
    }

    /**
     * Serves [currentUri] (plus any extracted MKV subtitles) over the LAN and loads it onto the
     * receiver at [startPositionMs]. [VibeOnMediaItemConverter] turns this [MediaItem] — including its
     * subtitle configurations — into a Cast `MediaInfo` with `MediaTrack`s driven via `RemoteMediaClient`.
     */
    private fun loadOntoCast(startPositionMs: Long) {
        val cp = castPlayer ?: return
        val uri = currentUri ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val mime = withContext(Dispatchers.IO) { CastMimeTypes.resolve(app, uri) }
            val ip = withContext(Dispatchers.IO) { LocalMediaHttpServer.deviceLanIp() }
            if (ip == null) {
                _ui.update { it.copy(playbackError = "No Wi-Fi connection for casting") }
                return@launch
            }
            val (url, subtitles) = withContext(Dispatchers.IO) {
                val token = httpServer.register(uri, mime)
                httpServer.startIfNeeded()
                val mediaUrl = LocalMediaHttpServer.buildUrl(ip, httpServer.listeningPort, token)
                // Lift embedded MKV text subtitles into sidecar .vtt files hosted on the same server.
                mediaUrl to hostMkvSubtitles(app, uri, mime, ip)
            }
            val item = MediaItem.Builder()
                .setUri(url)
                .setMimeType(mime)
                .setSubtitleConfigurations(subtitles)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(currentTitle).build())
                .build()
            cp.setMediaItem(item, startPositionMs.coerceAtLeast(0L))
            cp.prepare()
            cp.play()
            if (subtitles.isNotEmpty()) activateFirstSubtitle()
        }
    }

    /** Extracts text subtitle tracks from an MKV, hosts each as a `.vtt`, and returns their configs. */
    private fun hostMkvSubtitles(
        app: Application,
        uri: Uri,
        mime: String,
        ip: String,
    ): List<MediaItem.SubtitleConfiguration> {
        val isMkv = mime == "video/x-matroska" ||
            currentPath.substringAfterLast('.', "").lowercase() == "mkv"
        if (!isMkv) return emptyList()
        return MkvSubtitleExtractor.extract(app, uri).mapIndexed { i, sub ->
            val token = httpServer.registerText(sub.vtt.toByteArray(Charsets.UTF_8), "text/vtt")
            val subUrl = LocalMediaHttpServer.buildUrl(ip, httpServer.listeningPort, token)
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(subUrl))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(sub.language)
                .setLabel(sub.name ?: sub.language ?: "Subtitle ${i + 1}")
                .setSelectionFlags(if (i == 0) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
    }

    /** Best-effort: tell the receiver to show the first text track once the load completes. */
    private fun activateFirstSubtitle() {
        val rmc = castContext?.sessionManager?.currentCastSession?.remoteMediaClient ?: return
        rmc.registerCallback(object : RemoteMediaClient.Callback() {
            override fun onStatusUpdated() {
                if (rmc.mediaStatus?.mediaInfo?.mediaTracks?.isNotEmpty() == true) {
                    runCatching { rmc.setActiveMediaTracks(longArrayOf(1L)) }
                    rmc.unregisterCallback(this)
                }
            }
        })
    }

    // --- "Cast to" picker ------------------------------------------------------------------------

    /**
     * Opens the device picker: scans for DLNA TVs (repeating while open, since SSDP is lossy) and
     * asks MediaRouter to actively discover Google Cast devices. Main thread.
     */
    fun openCastPicker() {
        if (castPickerOpen) return
        castPickerOpen = true
        castContext?.mergedSelector?.let { selector ->
            mediaRouter.addCallback(selector, routerCallback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
        }
        publishCastTargets()
        val app = getApplication<Application>()
        castScanJob = viewModelScope.launch {
            while (isActive) {
                _ui.update { it.copy(isScanningCastTargets = true) }
                val found = DlnaRendererDiscovery.discover(app) { renderer ->
                    // List each TV the moment it answers rather than after the whole search.
                    viewModelScope.launch { mergeDlnaRenderers(listOf(renderer)) }
                }
                mergeDlnaRenderers(found)
                _ui.update { it.copy(isScanningCastTargets = false) }
                publishCastTargets()
                delay(CAST_RESCAN_MS)
            }
        }
    }

    /** Merges [found] in, so a device that missed one SSDP round doesn't flicker out of the list. */
    private fun mergeDlnaRenderers(found: List<DlnaRenderer>) {
        if (!castPickerOpen) return
        dlnaRenderers = (found + dlnaRenderers).distinctBy { it.key }.sortedBy { it.friendlyName.lowercase() }
        publishCastTargets()
    }

    fun closeCastPicker() {
        if (!castPickerOpen) return
        castPickerOpen = false
        castScanJob?.cancel()
        castScanJob = null
        runCatching { mediaRouter.removeCallback(routerCallback) }
        _ui.update { it.copy(isScanningCastTargets = false) }
    }

    /** True when [id] (a picker entry) is a DLNA TV, which streams from this phone. */
    fun isDlnaTarget(id: String): Boolean = id.startsWith(DLNA_PREFIX)

    /** Starts casting to the picked device (DLNA TV or Google Cast route). */
    fun selectCastTarget(id: String) {
        when {
            id.startsWith(DLNA_PREFIX) -> {
                val key = id.removePrefix(DLNA_PREFIX)
                dlnaRenderers.firstOrNull { it.key == key }?.let(::startDlnaCasting)
            }
            id.startsWith(GCAST_PREFIX) -> {
                val routeId = id.removePrefix(GCAST_PREFIX)
                val route = mediaRouter.routes.firstOrNull { it.id == routeId } ?: return
                // Hand off from a DLNA TV (paused locally); the Cast session takes over in startCasting().
                stopDlnaCasting(resumeLocally = false)
                mediaRouter.selectRoute(route) // the Cast framework starts the session from this
            }
        }
        closeCastPicker()
    }

    /** Stops casting (either kind) and resumes on the phone per the disconnect preference. */
    fun disconnectCast() {
        if (dlnaPlayer != null) {
            stopDlnaCasting()
        } else {
            castContext?.sessionManager?.endCurrentSession(true) // → onCastSessionUnavailable
        }
        closeCastPicker()
    }

    private fun publishCastTargets() {
        val connectedDlna = dlnaPlayer?.renderer
        val dlna = (listOfNotNull(connectedDlna) + dlnaRenderers)
            .distinctBy { it.key }
            .map {
                CastTarget(DLNA_PREFIX + it.key, it.friendlyName, CastTarget.Kind.DLNA, it.key == connectedDlna?.key)
            }
        val selector = castContext?.mergedSelector
        val google = if (selector == null) emptyList() else mediaRouter.routes
            .filter { !it.isDefaultOrBluetooth && it.isEnabled && it.matchesSelector(selector) }
            .map {
                CastTarget(GCAST_PREFIX + it.id, it.name, CastTarget.Kind.GOOGLE_CAST, it.isSelected && dlnaPlayer == null)
            }
        _ui.update { it.copy(castTargets = dlna + google) }
    }

    private val DlnaRenderer.key: String get() = udn.ifBlank { avTransportUrl }

    // --- DLNA session -----------------------------------------------------------------------------

    private fun startDlnaCasting(renderer: DlnaRenderer) {
        if (dlnaPlayer?.renderer?.key == renderer.key) return
        val startPos = (activePlayer?.currentPosition ?: 0L).coerceAtLeast(0L)
        // Only one remote target at a time. stopCasting() stands down while dlnaPlayer is set, so
        // ending the Cast session here doesn't bounce playback back to the phone.
        val endGoogleCast = castPlayer?.isCastSessionAvailable == true
        releaseDlnaPlayer()
        controller?.pause()
        val p = DlnaPlayer(renderer) { reason -> onDlnaSessionLost(reason) }
        dlnaPlayer = p
        // Keeps streaming to the TV (and polling it) while the phone is locked or backgrounded.
        DlnaCastService.start(getApplication(), renderer.friendlyName)
        // Checked directly on later scans, so it's listed even when it skips an SSDP reply.
        DlnaRendererDiscovery.remember(getApplication(), renderer)
        setActivePlayer(p)
        _ui.update {
            it.copy(
                isCasting = true,
                isDlnaCasting = true,
                castDeviceName = renderer.friendlyName,
                castWarning = null,
                playbackError = null,
            )
        }
        if (endGoogleCast) castContext?.sessionManager?.endCurrentSession(true)
        publishCastTargets()
        loadOntoDlna(startPos)
    }

    /**
     * Serves [currentUri] over the LAN and hands it to the DLNA TV at [startPositionMs].
     *
     * For an MKV with several audio tracks, the served header is rewritten so the TV plays
     * [audioTrackNumber] (the phone's current choice by default) — DLNA itself can't pick tracks.
     * With [requireAudioSwitch], nothing is reloaded if that rewrite isn't possible (a banner says
     * why), so a failed language switch doesn't interrupt playback.
     */
    private fun loadOntoDlna(
        startPositionMs: Long,
        audioTrackNumber: Long? = selectedAudioTrackNumber(),
        requireAudioSwitch: Boolean = false,
    ) {
        val p = dlnaPlayer ?: return
        val uri = currentUri ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val mime = withContext(Dispatchers.IO) { CastMimeTypes.resolve(app, uri) }
            val patch = audioTrackNumber?.let { n ->
                withContext(Dispatchers.IO) { MkvTrackRewriter.buildAudioPatch(app, uri, n) }
            }
            if (requireAudioSwitch && patch == null) {
                _ui.update { it.copy(castWarning = TV_LANGUAGE_UNSUPPORTED) }
                return@launch
            }
            val ip = withContext(Dispatchers.IO) { LocalMediaHttpServer.deviceLanIp() }
            if (ip == null) {
                onDlnaSessionLost("No Wi-Fi connection for casting")
                return@launch
            }
            val url = withContext(Dispatchers.IO) {
                // A fresh token per load: TVs may cache by URL and ignore an identical one.
                val token = httpServer.register(uri, mime, patch)
                httpServer.startIfNeeded()
                LocalMediaHttpServer.buildUrl(ip, httpServer.listeningPort, token)
            }
            if (dlnaPlayer !== p) return@launch
            tvAudioTrackNumber = if (patch != null) audioTrackNumber else null
            val knownDuration = controller?.duration?.takeIf { it > 0 } ?: 0L
            audioSync?.onTvSeek()
            p.load(url, mime, currentTitle, startPositionMs, knownDuration)
        }
    }

    /** Matroska track number of the local controller's selected audio track (Format.id), if any. */
    private fun selectedAudioTrackNumber(): Long? {
        val tracks = controller?.currentTracks ?: return null
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                if (group.isTrackSelected(i)) return group.getTrackFormat(i).id?.toLongOrNull()
            }
        }
        return null
    }

    /** Matroska track number for a "groupIndex:trackIndex" option id (Media3 uses it as Format.id). */
    private fun trackNumberOf(id: String): Long? {
        val (groupIndex, trackIndex) = id.split(":").let { it[0].toInt() to it[1].toInt() }
        return currentTracks.groups.getOrNull(groupIndex)?.getTrackFormat(trackIndex)?.id?.toLongOrNull()
    }

    /** A language was picked while DLNA-casting: reload the TV in it, unless audio is on the phone. */
    private fun onDlnaAudioTrackChosen(id: String) {
        val p = dlnaPlayer ?: return
        if (castAudioDeviceId != null) return // phone audio: the local override already switched it
        val number = trackNumberOf(id)
        if (number == null) {
            _ui.update { it.copy(castWarning = TV_LANGUAGE_UNSUPPORTED) }
            return
        }
        if (number == tvAudioTrackNumber) return
        loadOntoDlna(p.currentPosition.coerceAtLeast(0L), number, requireAudioSwitch = true)
    }

    // --- Cast audio output: TV speakers <-> phone/headset -----------------------------------------------

    /**
     * Routes cast audio to the TV ([deviceId] null) or to a phone output (e.g. a Bluetooth headset).
     * Phone audio mutes the TV and plays the local player (video disabled) kept in sync with the TV.
     */
    private fun setCastAudioOutput(deviceId: Int?) {
        val p = dlnaPlayer ?: return
        val c = controller ?: return
        if (deviceId == castAudioDeviceId) return
        if (deviceId == null) {
            exitPhoneAudio(unmuteTv = true, restoreTvLanguage = true)
            return
        }
        if (castAudioDeviceId == null) {
            outputBeforeCastAudio = AudioOutputController.selectedId.value
            p.setTvMuted(true)
            c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true) // audio only: saves decoding + battery
                .build()
            val sync = RemoteAudioSync(c) { _ui.value.castAudioDelayMs.toLong() }
            audioSync = sync
            sync.start()
            p.onPositionSample = { sample -> audioSync?.onSample(sample) }
            p.setFastPolling(true)
            if (!p.canMute) {
                _ui.update { it.copy(castWarning = "This TV can't be muted from the app. Turn its volume down.") }
            }
        }
        AudioOutputController.select(deviceId)
        castAudioDeviceId = deviceId
        _ui.update { it.copy(castAudioDeviceId = deviceId) }
    }

    /**
     * Leaves "listen on phone": stops the local audio, re-enables its video, restores the phone's
     * previous output and (optionally) unmutes the TV and reloads it in the language chosen meanwhile.
     */
    private fun exitPhoneAudio(unmuteTv: Boolean, restoreTvLanguage: Boolean) {
        if (castAudioDeviceId == null) return
        val p = dlnaPlayer
        audioSync?.stop()
        audioSync = null
        p?.onPositionSample = null
        p?.setFastPolling(false)
        controller?.let { c ->
            c.pause()
            c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                .build()
        }
        AudioOutputController.select(outputBeforeCastAudio)
        castAudioDeviceId = null
        _ui.update { it.copy(castAudioDeviceId = null) }
        if (p != null && unmuteTv) p.setTvMuted(false)
        if (p != null && restoreTvLanguage) {
            val chosen = selectedAudioTrackNumber()
            if (tvAudioTrackNumber != null && chosen != null && chosen != tvAudioTrackNumber) {
                loadOntoDlna(p.currentPosition.coerceAtLeast(0L), chosen, requireAudioSwitch = true)
            }
        }
    }

    /** Lip-sync offset for phone audio while casting; persisted, applied live by the sync engine. */
    fun setCastAudioDelay(ms: Int) = settingsRepo.setCastAudioDelayMs(ms)

    /** The TV stopped on its own or became unreachable: come back to the phone. */
    private fun onDlnaSessionLost(reason: String?) {
        stopDlnaCasting()
        if (reason != null) _ui.update { it.copy(castWarning = reason) }
    }

    /**
     * Ends DLNA casting and moves back to the phone at the TV's last position. Playback continues
     * there per [DisconnectAction] unless [resumeLocally] is false (handing off to another device).
     */
    private fun stopDlnaCasting(resumeLocally: Boolean = true) {
        val p = dlnaPlayer ?: return
        val resumePos = p.currentPosition.coerceAtLeast(0L)
        exitPhoneAudio(unmuteTv = true, restoreTvLanguage = false)
        releaseDlnaPlayer()
        controller?.let { local ->
            setActivePlayer(local)
            local.seekTo(resumePos)
            if (resumeLocally && settingsRepo.current().disconnectAction == DisconnectAction.CONTINUE) local.play()
            else local.pause()
        }
        _ui.update {
            it.copy(
                isCasting = false,
                isDlnaCasting = false,
                castDeviceName = null,
                // Back to the local player: its own track list (incl. subtitles) applies again.
                subtitleTracks = currentTracks.toOptions(C.TRACK_TYPE_TEXT),
            )
        }
        tvAudioTrackNumber = null
        httpServer.shutdown()
        publishCastTargets()
    }

    /** Releases the DLNA player (which also stops the TV) without touching the local player. */
    private fun releaseDlnaPlayer() {
        val p = dlnaPlayer ?: return
        // Unmute is queued on the DLNA thread ahead of release()'s Stop, so the TV isn't left muted.
        exitPhoneAudio(unmuteTv = true, restoreTvLanguage = false)
        dlnaPlayer = null
        if (activePlayer === p) {
            p.removeListener(listener)
            activePlayer = null
        }
        p.release()
        DlnaCastService.stop(getApplication())
    }

    init {
        // Cast support is optional — null when Google Play Services is unavailable (no crash).
        val ctx = CastContextProvider.get(application)
        castContext = ctx
        if (ctx != null) {
            // Custom converter so externally-hosted .vtt subtitles ride along as Cast MediaTracks.
            castPlayer = CastPlayer(ctx, VibeOnMediaItemConverter()).apply {
                setSessionAvailabilityListener(sessionAvailabilityListener)
            }
            ctx.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
            _ui.update { it.copy(castAvailable = true) }
        }

        // "Stop casting" from the casting notification.
        viewModelScope.launch { DlnaCastService.stopRequests.collect { if (dlnaPlayer != null) disconnectCast() } }

        // Connect to the playback service (starting/binding it as needed).
        val token = SessionToken(application, ComponentName(application, PlaybackService::class.java))
        val future = MediaController.Builder(application, token).buildAsync()
        future.addListener({
            val c = future.get()
            controller = c
            c.addListener(localTracksListener)
            c.playWhenReady = true
            // Adopt the controller as the active player unless a Cast session is already running.
            if (castPlayer?.isCastSessionAvailable != true) setActivePlayer(c)
            pendingOpen?.let { req -> applyOpen(req); pendingOpen = null }
        }, ContextCompat.getMainExecutor(application))

        // Mirror the available audio output devices + the pinned choice into the UI state, with a
        // leading "Auto" entry for automatic system routing. Reacts live to connect/disconnect.
        viewModelScope.launch {
            combine(
                AudioOutputController.devices,
                AudioOutputController.selectedId,
            ) { devices, selected ->
                buildList {
                    add(AudioOutputOption(id = null, label = "Auto", selected = selected == null))
                    devices.forEach { add(AudioOutputOption(it.id, it.label, it.id == selected)) }
                }
            }.collect { outputs ->
                _ui.update { it.copy(audioOutputs = outputs) }
                // The phone output used for cast audio vanished (headset off/out of range): back to TV.
                val castOut = castAudioDeviceId
                if (castOut != null && outputs.none { it.id == castOut }) {
                    exitPhoneAudio(unmuteTv = true, restoreTvLanguage = true)
                    _ui.update { it.copy(castWarning = "Headset disconnected. Audio is back on the TV.") }
                }
            }
        }

        // Mirror playback-related settings into the UI state so the controls + gestures react live.
        viewModelScope.launch {
            settingsRepo.settings.collect { s ->
                _ui.update {
                    it.copy(
                        skipForwardSec = s.skipForwardSec,
                        skipBackwardSec = s.skipBackwardSec,
                        tapToPause = s.tapToPause,
                        controlsTimeoutSec = s.controlsTimeoutSec,
                        aspectRatioMode = s.defaultAspectRatio,
                        controlsAlwaysOn = s.remoteControlPersistence,
                        enableDualScreen = s.enableDualScreen,
                        equalizerPreset = s.equalizerPreset,
                        equalizerGains = s.equalizerGains,
                        castAudioDelayMs = s.castAudioDelayMs,
                    )
                }
            }
        }
    }

    /**
     * Loads a local video. When [resume] is true, seeks to the last saved position for [videoId]
     * ("Play"); otherwise starts from 0 ("Play from Start").
     */
    fun open(uri: Uri, title: String, videoId: Long, resume: Boolean, path: String) {
        val req = OpenRequest(uri, title, videoId, resume, path)
        if (controller == null) {
            pendingOpen = req
            _ui.update { it.copy(title = title, playbackError = null, currentPosition = 0L) }
        } else {
            applyOpen(req)
        }
    }

    private fun applyOpen(req: OpenRequest) {
        val c = controller ?: return
        currentVideoId = req.videoId
        currentTitle = req.title
        currentPath = req.path
        currentUri = req.uri
        currentTracks = Tracks.EMPTY
        completionHandled = false
        selectedAudioLanguage = null
        selectedSubtitleLanguage = null
        selectedAudioIndex = null
        selectedSubtitleIndex = null
        subtitlesDisabled = false
        pendingAudioRestore = null
        pendingSubtitleRestore = null
        _ui.update {
            it.copy(
                title = req.title,
                playbackError = null,
                currentPosition = 0L,
                seekUnavailable = false,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
            )
        }
        viewModelScope.launch {
            // Read the saved state once; used both for the resume position and the track choice.
            val saved = if (req.resume) playbackRepo.get(req.videoId) else null
            // Set the resume position atomically with the media item so it can't be raced by the
            // auto-play that the connected MediaController kicks off.
            val startMs = (saved?.positionMs ?: 0L).coerceAtLeast(0L)
            applySavedTrackPreferences(c, saved)
            // Always prime the local controller so a later Cast disconnect can resume locally.
            val item = MediaItem.Builder()
                .setUri(req.uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(req.title).build())
                .build()
            c.setMediaItem(item, startMs)
            c.prepare()
            if (dlnaPlayer != null) {
                // Already casting to a DLNA TV — keep local paused and send the new video there.
                c.pause()
                loadOntoDlna(startMs)
            } else if (_ui.value.isCasting && castPlayer != null) {
                // A Cast session is already active — keep local paused and play on the receiver.
                c.pause()
                loadOntoCast(startMs)
            } else {
                c.play()
            }
        }
    }

    fun playPause() {
        val c = activePlayer ?: return
        if (c.isPlaying) {
            if (castAudioDeviceId != null) controller?.pause() // don't wait for the next TV poll
            c.pause()
            persistPosition()
        } else {
            c.play()
        }
    }

    /** Pauses when the app is backgrounded under the "Stop" background mode. No-op while casting. */
    fun pauseForBackground() {
        if (_ui.value.isCasting) return
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
            persistPosition()
        }
    }

    fun markPlayed(videoId: Long, played: Boolean) {
        viewModelScope.launch { playbackRepo.setPlayed(videoId, played) }
    }

    /**
     * Runs once when playback reaches its natural end: reset the resume position, mark the video
     * played, log the watch, and signal the screen to auto-close. The position reset and the played
     * flag are written in a single coroutine (played last) so they can't race each other; the
     * [completionHandled] guard then keeps [persistPosition] from re-reading and clobbering them.
     */
    private fun handleCompletion() {
        if (completionHandled) return
        completionHandled = true
        if (currentVideoId >= 0) {
            val dur = (activePlayer?.duration ?: 0L).coerceAtLeast(0L)
            val id = currentVideoId
            val title = currentTitle
            val path = currentPath
            val uri = currentUri
            // NonCancellable so these writes survive the auto-close that cancels viewModelScope.
            // A watch is logged into history only here, on full completion.
            viewModelScope.launch(NonCancellable) {
                playbackRepo.savePosition(id, 0L, dur)
                playbackRepo.setPlayed(id, true)
                if (uri != null) historyRepo.recordWatch(id, title, path, uri, dur)
            }
        }
        // Signal the screen to close once the video finishes.
        _finished.tryEmit(Unit)
    }

    private fun persistPosition() {
        val c = activePlayer ?: return
        if (currentVideoId < 0) return
        // Completion already saved the reset position and the played flag; a save here would re-read
        // the stale isPlayed and clobber it back to false, so stand down.
        if (completionHandled) return
        // When playback has reached the end, persist a reset-to-start so "resume" begins fresh next
        // time rather than re-saving the end position (which would otherwise clobber the reset).
        val pos = if (c.playbackState == Player.STATE_ENDED) 0L else c.currentPosition
        val dur = c.duration.coerceAtLeast(0L)
        // NonCancellable so the final save in onCleared completes even as viewModelScope cancels.
        viewModelScope.launch(NonCancellable) { playbackRepo.savePosition(currentVideoId, pos, dur) }
    }

    fun seekTo(positionMs: Long) {
        // The player would ignore it, and the optimistic position update below would make the
        // scrubber jump and snap back.
        if (_ui.value.seekUnavailable) return
        activePlayer?.seekTo(positionMs)
        audioSync?.onTvSeek()
        _ui.update { it.copy(currentPosition = positionMs) }
    }

    fun seekForward() {
        val c = activePlayer ?: return
        val step = _ui.value.skipForwardSec * 1000L
        seekTo((c.currentPosition + step).coerceAtMost(c.duration.coerceAtLeast(0L)))
    }

    fun seekBack() {
        val c = activePlayer ?: return
        val step = _ui.value.skipBackwardSec * 1000L
        seekTo((c.currentPosition - step).coerceAtLeast(0L))
    }

    fun setSpeed(speed: Float) {
        activePlayer?.setPlaybackSpeed(speed)
        _ui.update { it.copy(playbackSpeed = speed) }
    }

    /**
     * Selects how the video surface fills the screen and persists the choice as the global default.
     * The settings store is the single source of truth; the `settings` collector below mirrors the
     * new value back into [_ui], so the in-player picker and the Settings screen stay in lock-step.
     */
    fun setAspectRatioMode(mode: AspectRatioMode) {
        settingsRepo.setDefaultAspectRatio(mode)
    }

    /** Picks an equalizer preset; the audio sink applies it live via [EqualizerController]. */
    fun selectEqualizerPreset(preset: EqualizerPreset) = settingsRepo.setEqualizerPreset(preset)

    /** Stores a custom equalizer curve (switching to the Custom preset); applied live. */
    fun setEqualizerCustomGains(gains: List<Double>) = settingsRepo.setEqualizerCustomGains(gains)

    /**
     * Pins local audio to an output device (phone speaker, HDMI/TV, Bluetooth, …), or restores
     * automatic system routing when [deviceId] is null. No-op while casting — the receiver plays
     * the audio there, not the phone.
     */
    fun selectAudioOutput(deviceId: Int?) {
        // DLNA: null = the TV's speakers, an id = listen on that phone output (e.g. a headset).
        if (dlnaPlayer != null) return setCastAudioOutput(deviceId)
        if (_ui.value.isCasting) return
        AudioOutputController.select(deviceId)
    }

    /** Switches the active audio track. [id] is a "groupIndex:trackIndex" from [TrackOption]. */
    fun selectAudioTrack(id: String) {
        if (googleCasting) return
        pendingAudioRestore = null // a manual pick always beats a queued restore
        applyOverride(id, C.TRACK_TYPE_AUDIO)
        selectedAudioLanguage = taggedLanguageForTrack(id)
        selectedAudioIndex = _ui.value.audioTracks.indexOfFirst { it.id == id }.takeIf { it >= 0 }
        persistTrackPreferences()
        if (dlnaPlayer != null) onDlnaAudioTrackChosen(id)
    }

    /** Switches the active subtitle track (and enables text rendering). */
    fun selectSubtitleTrack(id: String) {
        if (_ui.value.isCasting) return
        pendingSubtitleRestore = null
        applyOverride(id, C.TRACK_TYPE_TEXT)
        selectedSubtitleLanguage = taggedLanguageForTrack(id)
        selectedSubtitleIndex = _ui.value.subtitleTracks.indexOfFirst { it.id == id }.takeIf { it >= 0 }
        subtitlesDisabled = false
        persistTrackPreferences()
    }

    /** Turns subtitles off. No-op while casting (the receiver manages its own tracks). */
    fun disableSubtitles() {
        if (_ui.value.isCasting) return
        val c = controller ?: return
        pendingSubtitleRestore = null
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        selectedSubtitleLanguage = null
        selectedSubtitleIndex = null
        subtitlesDisabled = true
        persistTrackPreferences()
    }

    private fun applyOverride(id: String, type: Int) {
        if (googleCasting) return
        val c = controller ?: return
        val (groupIndex, trackIndex) = id.split(":").let { it[0].toInt() to it[1].toInt() }
        val group = currentTracks.groups.getOrNull(groupIndex) ?: return
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
            .setTrackTypeDisabled(type, false)
            .build()
    }

    /**
     * The language code of the track referenced by a "groupIndex:trackIndex" id, or null when the
     * track is untagged ("und"/blank) — those selections are persisted by position instead.
     */
    private fun taggedLanguageForTrack(id: String): String? {
        val (groupIndex, trackIndex) = id.split(":").let { it[0].toInt() to it[1].toInt() }
        return currentTracks.groups.getOrNull(groupIndex)?.getTrackFormat(trackIndex)?.language
            ?.takeIf { Util.normalizeLanguageCode(it) != C.LANGUAGE_UNDETERMINED }
    }

    /**
     * On a freshly opened item, clears any stale per-track overrides from the previous video, then
     * (when resuming) restores the user's saved audio/subtitle choice two ways: the saved languages
     * are set as preferred-language parameters (an immediate hint Media3 honours for tagged tracks),
     * and the full choices are queued in [pendingAudioRestore]/[pendingSubtitleRestore] to be applied
     * as explicit overrides in [restorePendingTrackSelections] once the item's tracks are read —
     * which also covers untagged tracks and same-language duplicates that the language parameters
     * alone cannot restore. Also mirrors the choice into the in-memory state so a later
     * [persistTrackPreferences] keeps it.
     */
    private fun applySavedTrackPreferences(c: MediaController, saved: PlaybackEntity?) {
        selectedAudioLanguage = saved?.audioLanguage
        selectedSubtitleLanguage = saved?.subtitleLanguage
        selectedAudioIndex = saved?.audioTrackIndex
        selectedSubtitleIndex = saved?.subtitleTrackIndex
        subtitlesDisabled = saved?.subtitlesDisabled == true
        pendingAudioRestore =
            if (saved != null && (saved.audioLanguage != null || saved.audioTrackIndex != null)) {
                SavedTrack(saved.audioLanguage, saved.audioTrackIndex)
            } else null
        pendingSubtitleRestore =
            if (saved != null && !subtitlesDisabled &&
                (saved.subtitleLanguage != null || saved.subtitleTrackIndex != null)
            ) {
                SavedTrack(saved.subtitleLanguage, saved.subtitleTrackIndex)
            } else null
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setPreferredAudioLanguage(selectedAudioLanguage)
            .setPreferredTextLanguage(if (subtitlesDisabled) null else selectedSubtitleLanguage)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, subtitlesDisabled)
            .build()
    }

    /**
     * Applies queued saved track choices as explicit overrides once the opened item's tracks are
     * known. Each choice resolves to a concrete track by language first (normalized comparison),
     * falling back to the saved position within the type; unresolvable choices leave Media3's
     * default selection in place. Runs at most once per type per opened item.
     */
    private fun restorePendingTrackSelections(tracks: Tracks) {
        if (googleCasting) return
        pendingAudioRestore?.let { saved ->
            val candidates = supportedTracksOf(tracks, C.TRACK_TYPE_AUDIO)
            if (candidates.isNotEmpty()) {
                pendingAudioRestore = null
                resolveSavedTrack(candidates, saved)?.let { applyOverride(it, C.TRACK_TYPE_AUDIO) }
            }
        }
        pendingSubtitleRestore?.let { saved ->
            val candidates = supportedTracksOf(tracks, C.TRACK_TYPE_TEXT)
            if (candidates.isNotEmpty()) {
                pendingSubtitleRestore = null
                resolveSavedTrack(candidates, saved)?.let { applyOverride(it, C.TRACK_TYPE_TEXT) }
            }
        }
    }

    /** All supported tracks of [type] as ("groupIndex:trackIndex" id, format), in option order. */
    private fun supportedTracksOf(tracks: Tracks, type: Int): List<Pair<String, Format>> {
        val out = mutableListOf<Pair<String, Format>>()
        tracks.groups.forEachIndexed { groupIndex, group ->
            if (group.type != type) return@forEachIndexed
            for (trackIndex in 0 until group.length) {
                if (!group.isTrackSupported(trackIndex)) continue
                out += "$groupIndex:$trackIndex" to group.getTrackFormat(trackIndex)
            }
        }
        return out
    }

    /** Resolves a [SavedTrack] against [candidates]: language match first, else saved position. */
    private fun resolveSavedTrack(candidates: List<Pair<String, Format>>, saved: SavedTrack): String? {
        val wanted = saved.language?.let(::normalizeLanguage)
            ?.takeIf { it != C.LANGUAGE_UNDETERMINED }
        if (wanted != null) {
            candidates.firstOrNull { it.second.language?.let(::normalizeLanguage) == wanted }
                ?.let { return it.first }
        }
        return saved.index?.let { candidates.getOrNull(it)?.first }
    }

    /**
     * Declared-type wrapper for [Util.normalizeLanguageCode]. Kotlin 2.4 rejects inferring its
     * `@PolyNull` (checker-framework, not on the compile classpath) into call-site types.
     */
    private fun normalizeLanguage(code: String): String? = Util.normalizeLanguageCode(code)

    /** Persists the current audio/subtitle choice for the playing video (survives screen close). */
    private fun persistTrackPreferences() {
        if (currentVideoId < 0) return
        val id = currentVideoId
        val audio = selectedAudioLanguage
        val subtitle = selectedSubtitleLanguage
        val audioIndex = selectedAudioIndex
        val subtitleIndex = selectedSubtitleIndex
        val disabled = subtitlesDisabled
        viewModelScope.launch(NonCancellable) {
            playbackRepo.saveTrackPreferences(id, audio, subtitle, audioIndex, subtitleIndex, disabled)
        }
    }

    /** Toggles the immersive control overlay visibility. */
    fun toggleControls() = _ui.update { it.copy(isControlsVisible = !it.isControlsVisible) }

    fun setControlsVisible(visible: Boolean) =
        _ui.update { it.copy(isControlsVisible = visible) }

    private fun startPositionTicker() {
        if (positionTicker?.isActive == true) return
        positionTicker = viewModelScope.launch {
            var ticks = 0
            while (isActive) {
                val c = activePlayer
                if (c != null) {
                    _ui.update {
                        it.copy(
                            currentPosition = c.currentPosition,
                            duration = c.duration.coerceAtLeast(0L),
                        )
                    }
                    if (++ticks % SAVE_EVERY_N_TICKS == 0) persistPosition()
                }
                delay(POSITION_POLL_MS)
            }
        }
    }

    private fun stopPositionTicker() {
        positionTicker?.cancel()
        positionTicker = null
    }

    override fun onCleared() {
        persistPosition()
        stopPositionTicker()
        activePlayer?.removeListener(listener)
        // Tear down Cast: release the CastPlayer and stop the LAN stream. The Cast session itself
        // lives in CastContext; v1 stops streaming to the receiver when the player screen is left.
        closeCastPicker()
        releaseDlnaPlayer()
        controller?.removeListener(localTracksListener)
        castPlayer?.setSessionAvailabilityListener(null)
        castContext?.sessionManager?.removeSessionManagerListener(sessionListener, CastSession::class.java)
        castPlayer?.release()
        castPlayer = null
        httpServer.shutdown()
        // Leaving the player ends playback: stop so the service goes idle and tears down its
        // notification, then release the controller (the ExoPlayer itself is owned by the service).
        controller?.stop()
        controller?.clearMediaItems()
        controller?.release()
        controller = null
        activePlayer = null
        _player.value = null
        super.onCleared()
    }

    private data class OpenRequest(
        val uri: Uri,
        val title: String,
        val videoId: Long,
        val resume: Boolean,
        val path: String,
    )

    /** Maps every supported track of [type] to a [TrackOption], keyed by its full-list position. */
    private fun Tracks.toOptions(type: Int): List<TrackOption> {
        val found = mutableListOf<Pair<String, Format>>()
        groups.forEachIndexed { groupIndex, group ->
            if (group.type != type) return@forEachIndexed
            for (trackIndex in 0 until group.length) {
                if (!group.isTrackSupported(trackIndex)) continue
                found += "$groupIndex:$trackIndex" to group.getTrackFormat(trackIndex)
            }
        }
        val selected = groups.flatMapIndexed { gi, g -> (0 until g.length).filter { g.isTrackSelected(it) }.map { "$gi:$it" } }.toSet()
        // Name tracks by language; only when two share a name, add what tells them apart.
        val base = found.mapIndexed { i, (_, f) -> f.trackLabel(i + 1) }
        return found.mapIndexed { i, (id, f) ->
            val label = if (base.count { it == base[i] } > 1) "${base[i]} · ${f.trackDetail(type, i + 1)}" else base[i]
            TrackOption(id = id, label = label, selected = id in selected)
        }
    }

    /**
     * A human-friendly track name: the language's display name, else the file's own track label,
     * else a number. Language comes first because release groups often stamp the same label (e.g. a
     * channel name) on every track, which would make the choices indistinguishable.
     */
    private fun Format.trackLabel(ordinal: Int): String {
        val lang = language
        if (lang != null && lang != "und") {
            runCatching { Locale.forLanguageTag(lang).displayLanguage }
                .getOrNull()?.takeIf { it.isNotBlank() && it != lang }?.let { return it }
            runCatching { Locale(lang).displayLanguage }
                .getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
            return lang
        }
        label?.takeIf { it.isNotBlank() }?.let { return it }
        return "Track $ordinal"
    }

    /** Distinguishes same-language tracks: codec + channels for audio, the file's label for others. */
    private fun Format.trackDetail(type: Int, ordinal: Int): String {
        if (type == C.TRACK_TYPE_AUDIO) {
            val codec = when (sampleMimeType) {
                MimeTypes.AUDIO_AC3 -> "Dolby Digital"
                MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital+"
                MimeTypes.AUDIO_TRUEHD -> "TrueHD"
                MimeTypes.AUDIO_AAC -> "AAC"
                MimeTypes.AUDIO_OPUS -> "Opus"
                MimeTypes.AUDIO_FLAC -> "FLAC"
                MimeTypes.AUDIO_MPEG -> "MP3"
                else -> sampleMimeType?.takeIf { it.startsWith("audio/vnd.dts") }?.let { "DTS" }
            }
            val channels = when (channelCount) {
                1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"
                Format.NO_VALUE -> null
                else -> "$channelCount ch"
            }
            listOfNotNull(codec, channels).joinToString(" ").takeIf { it.isNotEmpty() }?.let { return it }
        }
        return label?.takeIf { it.isNotBlank() } ?: "Track $ordinal"
    }

    private companion object {
        const val POSITION_POLL_MS = 500L
        const val SAVE_EVERY_N_TICKS = 10 // ~5s at 500ms ticks
        const val CAST_RESCAN_MS = 5000L
        const val DLNA_PREFIX = "dlna:"
        const val GCAST_PREFIX = "gcast:"
        const val TV_LANGUAGE_UNSUPPORTED =
            "The TV can't switch language for this file. Pick your phone or headset under Output to hear it."
    }
}
