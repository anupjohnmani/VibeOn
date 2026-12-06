package com.vibeon.player.cast

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlin.math.abs

/**
 * Keeps the phone's local player (audio only, e.g. into a Bluetooth headset) in step with a DLNA TV
 * that is showing the video muted.
 *
 * The TV only reports whole seconds (`RelTime`), so its exact position is estimated from the moments
 * the reported second **ticks over**: a tick seen between two polls at times `a` and `b` (our clock)
 * means `second * 1000 + offset` lies in `(a, b]`. Intersecting those windows across ticks narrows
 * the TV's clock offset to a few tens of ms within several seconds. While the windows are still wide
 * the estimate is only used for coarse (> [COARSE_SEEK_MS]) corrections.
 *
 * The local position is steered to `tvPosition - audioDelayMs`: a big error seeks, a small one nudges
 * playback speed (±[MAX_SPEED_NUDGE]) so it converges without audible jumps. Fed from
 * [DlnaPlayer.onPositionSample] on the main thread.
 */
@UnstableApi
class RemoteAudioSync(
    private val local: Player,
    private val audioDelayMs: () -> Long,
) {
    // Offset windows from observed second ticks: tvPos = now - offset, offset in [lo, hi].
    private val windows = ArrayDeque<Pair<Long, Long>>()
    private var lastSecond = -1L
    /** Request start of the latest poll, which reported [lastSecond]. */
    private var lastRequestStart = 0L
    private var lastSeekAt = 0L
    private var running = false

    fun start() {
        running = true
        reset()
    }

    fun stop() {
        running = false
        reset()
        runCatching { local.setPlaybackParameters(PlaybackParameters.DEFAULT) }
    }

    /** The TV was told to seek: drop the stale clock estimate and re-sync on the next ticks. */
    fun onTvSeek() = reset()

    fun onSample(sample: DlnaPlayer.PositionSample) {
        if (!running) return
        if (sample.state != "PLAYING") {
            // Paused / buffering / stopped on the TV: hold the local audio too.
            if (local.playWhenReady) local.pause()
            reset()
            return
        }
        observeTick(sample)
        val now = SystemClock.elapsedRealtime()
        // Best estimate of the TV's position: the tick windows' midpoint once any exist (their width
        // is the uncertainty), else the reported second plus half a second (±500 ms).
        val window = intersection()
        val width = window?.let { it.second - it.first } ?: Long.MAX_VALUE
        val tvNow = window?.let { now - (it.first + it.second) / 2 }
            ?: (sample.positionMs + HALF_SECOND + (now - sample.sampledAtElapsedMs))
        val precise = width <= PRECISE_WINDOW_MS
        val target = (tvNow - audioDelayMs()).coerceAtLeast(0L)

        if (!local.playWhenReady) {
            seekLocal(target + START_LEAD_MS, now)
            local.play()
            return
        }
        // Let a seek settle (re-buffer, audio sink restart) before judging the error again.
        if (now - lastSeekAt < SETTLE_MS || local.playbackState != Player.STATE_READY) return

        val error = local.currentPosition - target // > 0: phone audio is ahead of the picture
        // Don't chase errors smaller than what the estimate itself can't tell apart.
        val tolerance = if (window == null) COARSE_SEEK_MS else maxOf(FINE_SEEK_MS, width / 2 + DEADBAND_MS)
        when {
            abs(error) > tolerance -> seekLocal(target + START_LEAD_MS, now)
            !precise -> setSpeed(1f) // only coarse corrections until the clock is pinned down
            abs(error) > DEADBAND_MS -> setSpeed((1f - error / NUDGE_DIVISOR).coerceIn(1f - MAX_SPEED_NUDGE, 1f + MAX_SPEED_NUDGE))
            else -> setSpeed(1f)
        }
        if (DEBUG) {
            val w = intersection()?.let { it.second - it.first }
            Log.d(TAG, "tv=$tvNow target=$target local=${local.currentPosition} err=$error width=$w windows=${windows.size} speed=${local.playbackParameters.speed}")
        }
    }

    private fun observeTick(sample: DlnaPlayer.PositionSample) {
        val second = sample.positionMs / 1000
        val start = sample.requestStartMs
        val end = sample.requestEndMs
        if (lastSecond >= 0 && second != lastSecond) {
            val elapsed = end - lastRequestStart
            val advanced = (second - lastSecond) * 1000
            if (advanced < 0 || advanced > elapsed + SEEK_SLACK_MS) {
                windows.clear() // moved more than time allows: a seek / reload, start over
            } else if (end - start <= MAX_USEFUL_RTT_MS) {
                // The TV reached `second` after the previous read began and before this reply
                // returned: offset (= instant of second*1000) lies in (lastRequestStart, end].
                windows.addLast((lastRequestStart - second * 1000) to (end - second * 1000))
                while (windows.size > MAX_WINDOWS) windows.removeFirst()
                if (intersection() == null) { // clocks drifted: keep only the newest window
                    val newest = windows.last()
                    windows.clear(); windows.addLast(newest)
                }
            }
        }
        // The latest read still showing a second is the tightest "not yet ticked" bound.
        lastSecond = second
        lastRequestStart = start
    }

    private fun intersection(): Pair<Long, Long>? {
        if (windows.isEmpty()) return null
        val lo = windows.maxOf { it.first }
        val hi = windows.minOf { it.second }
        return if (lo <= hi) lo to hi else null
    }

    private fun seekLocal(positionMs: Long, now: Long) {
        lastSeekAt = now
        setSpeed(1f)
        local.seekTo(positionMs.coerceAtLeast(0L))
    }

    private fun setSpeed(speed: Float) {
        if (abs(local.playbackParameters.speed - speed) > 0.001f) {
            local.setPlaybackParameters(PlaybackParameters(speed))
        }
    }

    private fun reset() {
        windows.clear()
        lastSecond = -1L
        lastRequestStart = 0L
    }

    private companion object {
        const val TAG = "RemoteAudioSync"
        const val DEBUG = true
        const val HALF_SECOND = 500L
        const val MAX_WINDOWS = 20
        /** Replies slower than this say too little about when the TV read its clock. */
        const val MAX_USEFUL_RTT_MS = 400L
        const val SEEK_SLACK_MS = 1500L
        const val PRECISE_WINDOW_MS = 150L
        const val COARSE_SEEK_MS = 700L
        const val FINE_SEEK_MS = 250L
        const val DEADBAND_MS = 40L
        const val SETTLE_MS = 1500L
        /** Seeks land slightly ahead: the audio pipeline takes a moment to restart after a seek. */
        const val START_LEAD_MS = 150L
        const val MAX_SPEED_NUDGE = 0.02f
        /** Error (ms) per unit of speed change: 100 ms off → 5% would be too much, so ±2% cap. */
        const val NUDGE_DIVISOR = 5000f
    }
}
