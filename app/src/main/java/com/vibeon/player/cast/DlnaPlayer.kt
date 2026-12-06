package com.vibeon.player.cast

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * A Media3 [Player] that plays on a DLNA [DlnaRenderer] by driving its AVTransport over SOAP, so the
 * rest of the player (controls, scrubber, position persistence) works exactly as with the local or
 * Google Cast player.
 *
 * All SOAP calls run serially on a private background thread; state lives on the main looper and is
 * refreshed by polling the renderer once a second ([POLL_MS]). Renderers report no events we rely on.
 *
 * [onSessionLost] fires (main thread) when the TV stops playback on its own (e.g. the user pressed
 * Back on the TV remote) or stops answering; the owner then hands playback back to the phone.
 */
@UnstableApi
class DlnaPlayer(
    val renderer: DlnaRenderer,
    private val onSessionLost: (reason: String?) -> Unit,
) : SimpleBasePlayer(Looper.getMainLooper()) {

    private val avt = DlnaAvTransport(renderer.avTransportUrl)
    private val rc = renderer.renderingControlUrl?.let(::DlnaRenderingControl)
    private var pollMs = POLL_MS

    /**
     * One poll of the TV: its transport state and whole-second position. The TV read its clock at
     * some instant within [requestStartMs, requestEndMs] (our elapsedRealtime); replies can take
     * seconds, so the full window is kept rather than guessing a point inside it.
     */
    class PositionSample(val state: String, val positionMs: Long, val requestStartMs: Long, val requestEndMs: Long) {
        val sampledAtElapsedMs: Long get() = (requestStartMs + requestEndMs) / 2
    }

    /** Receives every poll result on the main thread (used to sync phone audio to the TV). */
    var onPositionSample: ((PositionSample) -> Unit)? = null

    /** True when the TV exposes RenderingControl, so its speakers can be muted. */
    val canMute: Boolean get() = rc != null
    private val io = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "vibeon-dlna") }
    private val main = Handler(Looper.getMainLooper())
    private var pollTask: ScheduledFuture<*>? = null
    /** Bumped by [stopPolling]; a poll chain stops rescheduling once its generation is stale. */
    @Volatile private var pollGeneration = 0

    // ---- State (main thread only) ----------------------------------------------------------------
    private var mediaItem: MediaItem? = null
    private var playWhenReady = false
    private var playbackState = Player.STATE_IDLE
    private var positionMs = 0L
    private var durationMs = C.TIME_UNSET
    /** Duration known locally; used when the TV reports none (Hisense always says 00:00:00). */
    private var fallbackDurationMs = C.TIME_UNSET
    private var playing = false
    private var error: PlaybackException? = null

    /** Seek applied once the renderer first reports PLAYING (most TVs reject Seek while loading). */
    private var pendingStartSeekMs = 0L
    /** Start position still being confirmed: TVs may drop the first Seek while opening the stream. */
    private var startSeekTargetMs = 0L
    private var startSeekAttempts = 0
    private var sawPlaying = false
    private var loadStartedAt = 0L
    private var userCommandAt = 0L
    private var stoppedPolls = 0
    /** Play commands re-sent because the TV paused itself while opening the stream. */
    private var startResumeAttempts = 0
    private var failedPolls = 0
    private var released = false

    override fun getState(): State {
        val builder = State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder().addAll(
                    COMMAND_PLAY_PAUSE,
                    COMMAND_STOP,
                    COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    COMMAND_SEEK_BACK,
                    COMMAND_SEEK_FORWARD,
                    COMMAND_GET_CURRENT_MEDIA_ITEM,
                    COMMAND_GET_TIMELINE,
                    COMMAND_GET_METADATA,
                    COMMAND_RELEASE,
                ).build(),
            )
            .setPlayWhenReady(playWhenReady, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(playbackState)
            .setPlayerError(error)
        val item = mediaItem
        if (item != null) {
            builder.setPlaylist(
                listOf(
                    MediaItemData.Builder(UID)
                        .setMediaItem(item)
                        .setDurationUs(if (durationMs > 0) durationMs * 1000 else C.TIME_UNSET)
                        .setIsSeekable(true)
                        .build(),
                ),
            )
            builder.setContentPositionMs(
                if (playing) PositionSupplier.getExtrapolating(positionMs, 1f)
                else PositionSupplier.getConstant(positionMs),
            )
        } else if (playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED) {
            builder.setPlaybackState(Player.STATE_IDLE)
        }
        return builder.build()
    }

    /**
     * Hands [url] (served from the phone's LAN HTTP server) to the TV and starts playback, seeking to
     * [startPositionMs] once it begins. [knownDurationMs] (from the local player) stands in when the
     * TV doesn't report a duration. Main thread.
     */
    fun load(url: String, mime: String, title: String, startPositionMs: Long, knownDurationMs: Long) {
        mediaItem = MediaItem.Builder()
            .setUri(url)
            .setMimeType(mime)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
            .build()
        playWhenReady = true
        playbackState = Player.STATE_BUFFERING
        positionMs = startPositionMs.coerceAtLeast(0L)
        fallbackDurationMs = if (knownDurationMs > 0) knownDurationMs else C.TIME_UNSET
        durationMs = fallbackDurationMs
        playing = false
        error = null
        pendingStartSeekMs = startPositionMs.coerceAtLeast(0L)
        startSeekTargetMs = 0L
        startSeekAttempts = 0
        sawPlaying = false
        loadStartedAt = SystemClock.elapsedRealtime()
        stoppedPolls = 0
        failedPolls = 0
        startResumeAttempts = 0
        invalidateState()

        io.execute {
            runCatching { avt.stop() } // clear whatever the TV was showing; may legitimately fail
            // TVs can refuse a new URI while still tearing down the previous stream (or when the
            // request crosses a Wi-Fi blip): give it a moment and try once more before failing.
            var failure = runCatching { avt.setUri(url, mime, title); avt.play() }.exceptionOrNull()
            if (failure != null && !released) {
                Thread.sleep(LOAD_RETRY_DELAY_MS)
                failure = runCatching { avt.setUri(url, mime, title); avt.play() }.exceptionOrNull()
            }
            main.post {
                if (released) return@post
                if (failure != null) {
                    fail("The TV refused the video (${failure.message})")
                } else {
                    startPolling()
                }
            }
        }
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        this.playWhenReady = playWhenReady
        userCommandAt = SystemClock.elapsedRealtime()
        // Freeze the extrapolated position immediately on pause so the scrubber stops.
        if (!playWhenReady) {
            positionMs = currentPosition
            playing = false
        }
        return runOnIo { if (playWhenReady) avt.play() else avt.pause() }
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val target = positionMs.coerceAtLeast(0L)
        this.positionMs = target
        userCommandAt = SystemClock.elapsedRealtime()
        if (!sawPlaying) {
            // Still loading: defer until the TV starts, like the initial resume position.
            pendingStartSeekMs = target
            startSeekTargetMs = 0L
            return Futures.immediateVoidFuture()
        }
        startSeekTargetMs = 0L // an explicit user seek supersedes the start position
        return runOnIo { avt.seek(target) }
    }

    override fun handleStop(): ListenableFuture<*> {
        stopPolling()
        playWhenReady = false
        playing = false
        playbackState = Player.STATE_IDLE
        return runOnIo { avt.stop() }
    }

    override fun handleRelease(): ListenableFuture<*> {
        released = true
        stopPolling()
        main.removeCallbacksAndMessages(null)
        // Best-effort: stop the TV (our stream is about to disappear anyway), then end the thread.
        io.execute { runCatching { avt.stop() } }
        io.shutdown()
        return Futures.immediateVoidFuture()
    }

    /** Mutes/unmutes the TV's speakers (best effort, async). */
    fun setTvMuted(muted: Boolean) {
        val control = rc ?: return
        if (!released) io.execute { runCatching { control.setMute(muted) } }
    }

    /**
     * Polls the TV every 250 ms instead of every second. Needed while phone audio follows the TV:
     * the TV reports whole seconds only, so frequent polls pin down when each second ticks over.
     */
    fun setFastPolling(fast: Boolean) {
        val next = if (fast) FAST_POLL_MS else POLL_MS
        if (next == pollMs) return
        pollMs = next
        if (pollTask != null) startPolling()
    }

    // ---- Polling -----------------------------------------------------------------------------------

    private fun startPolling() {
        stopPolling()
        scheduleNextPoll(pollGeneration, 0L)
    }

    /**
     * Self-rescheduling poll chain. Fast polls get a random delay: with a fixed rhythm the polls
     * would stay phase-locked to the TV's one-second ticks and never pin down when a tick happens.
     */
    private fun scheduleNextPoll(generation: Int, delayMs: Long) {
        if (released || generation != pollGeneration) return
        pollTask = io.schedule({
            if (generation != pollGeneration) return@schedule
            pollOnce()
            val next = if (pollMs == FAST_POLL_MS) FAST_POLL_MIN_MS + Random.nextLong(FAST_POLL_JITTER_MS) else pollMs
            scheduleNextPoll(generation, next)
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun stopPolling() {
        pollGeneration++
        pollTask?.cancel(false)
        pollTask = null
    }

    /** Runs on [io]: reads transport state + position and posts them to the main thread. */
    private fun pollOnce() {
        val result = runCatching {
            val state = avt.transportState()
            val t0 = SystemClock.elapsedRealtime()
            val pos = avt.position()
            val t1 = SystemClock.elapsedRealtime()
            Triple(state, pos, t0 to t1)
        }
        main.post {
            if (released) return@post
            result.fold(
                onSuccess = { (state, pos, window) ->
                    onPositionSample?.invoke(PositionSample(state.uppercase(), pos.positionMs, window.first, window.second))
                    applyPoll(state, pos)
                },
                onFailure = {
                    if (++failedPolls * pollMs >= LOST_AFTER_MS) {
                        stopPolling()
                        onSessionLost("Lost connection to ${renderer.friendlyName}")
                    }
                },
            )
        }
    }

    private fun applyPoll(state: String, pos: DlnaAvTransport.Position) {
        failedPolls = 0
        val now = SystemClock.elapsedRealtime()
        val userGrace = now - userCommandAt < USER_COMMAND_GRACE_MS
        durationMs = if (pos.durationMs > 0) pos.durationMs else fallbackDurationMs

        when (state.uppercase()) {
            "PLAYING" -> {
                stoppedPolls = 0
                if (!sawPlaying) {
                    // Some TVs (Hisense VIDAA) say PLAYING while still opening the stream and ignore
                    // a Seek sent then; wait until the position actually moves.
                    if (pos.positionMs <= 0L && now - loadStartedAt < START_WAIT_MS) {
                        playbackState = Player.STATE_BUFFERING
                        invalidateState()
                        return
                    }
                    sawPlaying = true
                    val seek = pendingStartSeekMs
                    pendingStartSeekMs = 0L
                    if (seek > SEEK_THRESHOLD_MS) {
                        startSeekTargetMs = seek
                        startSeekAttempts = 1
                        positionMs = seek
                        userCommandAt = now
                        io.execute { runCatching { avt.seek(seek) } }
                        playbackState = Player.STATE_READY
                        playing = true
                        invalidateState()
                        return
                    }
                }
                playbackState = Player.STATE_READY
                if (!userGrace && startSeekTargetMs > 0) {
                    val target = startSeekTargetMs
                    if (pos.positionMs >= target - START_SEEK_TOLERANCE_MS) {
                        startSeekTargetMs = 0L // landed
                    } else if (startSeekAttempts < MAX_START_SEEK_ATTEMPTS) {
                        // The TV ignored it (still opening, or it answered with a stale position
                        // from its previous stream). Try again and keep showing the target.
                        startSeekAttempts++
                        userCommandAt = now
                        positionMs = target
                        playing = true
                        io.execute { runCatching { avt.seek(target) } }
                        invalidateState()
                        return
                    } else {
                        startSeekTargetMs = 0L // give up; play from wherever the TV is
                    }
                }
                if (!userGrace) {
                    playWhenReady = true
                    positionMs = pos.positionMs
                }
                playing = playWhenReady
            }
            "PAUSED_PLAYBACK", "PAUSED_RECORDING" -> {
                stoppedPolls = 0
                // The Hisense U6K occasionally comes up paused right after a load (seen 1 start in
                // 8, at the start position). Nobody asked for that, so nudge it back to playing
                // rather than adopting the pause — but only early on, so a pause from the TV's own
                // remote later in the film is still respected.
                if (playWhenReady && !userGrace && now - loadStartedAt < START_WAIT_MS &&
                    startResumeAttempts < MAX_START_RESUME_ATTEMPTS
                ) {
                    startResumeAttempts++
                    userCommandAt = now
                    io.execute { runCatching { avt.play() } }
                    playbackState = Player.STATE_BUFFERING
                    invalidateState()
                    return
                }
                playbackState = Player.STATE_READY
                if (!userGrace) {
                    playWhenReady = false
                    positionMs = pos.positionMs
                }
                playing = false
            }
            "TRANSITIONING" -> {
                playbackState = Player.STATE_BUFFERING
                playing = false
                if (!userGrace && sawPlaying) positionMs = pos.positionMs
            }
            else -> { // STOPPED / NO_MEDIA_PRESENT
                playing = false
                if (!sawPlaying) {
                    // Still loading. Give up if the TV never starts.
                    if (now - loadStartedAt > LOAD_TIMEOUT_MS) {
                        fail("${renderer.friendlyName} couldn't play this video")
                        return
                    }
                } else if (!userGrace && ++stoppedPolls >= STOPPED_POLLS_TO_END) {
                    val nearEnd = durationMs > 0 && positionMs >= durationMs - END_TOLERANCE_MS
                    if (nearEnd) {
                        stopPolling()
                        positionMs = durationMs
                        playbackState = Player.STATE_ENDED
                        playWhenReady = false
                    } else {
                        // Stopped on the TV itself — hand playback back to the phone.
                        stopPolling()
                        invalidateState()
                        onSessionLost(null)
                        return
                    }
                }
            }
        }
        invalidateState()
    }

    /** The TV couldn't play the item: hand back to the phone with [message] (owner shows it). */
    private fun fail(message: String) {
        stopPolling()
        playing = false
        invalidateState()
        onSessionLost(message)
    }

    /** Runs a SOAP [block] on [io]; the returned future completes (on main) when it's done. */
    private fun runOnIo(block: () -> Unit): ListenableFuture<*> {
        val future = SettableFuture.create<Unit>()
        io.execute {
            runCatching(block)
            main.post { future.set(Unit) }
        }
        return future
    }

    private companion object {
        const val UID = "dlna-item"
        const val POLL_MS = 1000L
        const val FAST_POLL_MS = 250L
        const val FAST_POLL_MIN_MS = 120L
        const val FAST_POLL_JITTER_MS = 260L
        /** Unanswered polls tolerated before giving up: rides out a Wi-Fi blip or roam. */
        const val LOST_AFTER_MS = 20_000L
        const val LOAD_RETRY_DELAY_MS = 1500L
        const val USER_COMMAND_GRACE_MS = 2500L
        const val LOAD_TIMEOUT_MS = 30_000L
        const val STOPPED_POLLS_TO_END = 2
        const val END_TOLERANCE_MS = 5000L
        const val SEEK_THRESHOLD_MS = 1500L
        const val START_WAIT_MS = 15_000L
        const val START_SEEK_TOLERANCE_MS = 8000L
        const val MAX_START_SEEK_ATTEMPTS = 4
        const val MAX_START_RESUME_ATTEMPTS = 3
    }
}
