package com.vibeon.player.player

import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Foreground [MediaSessionService] that owns the universal [androidx.media3.exoplayer.ExoPlayer] and
 * exposes it through a [MediaSession]. The UI connects via a `MediaController`
 * (see [VideoPlayerViewModel]); the framework renders the media-style notification and lock-screen
 * controls, enabling true background playback.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = PlayerFactory.build(this).apply { playWhenReady = true }
        // Register the player for user-selectable audio output routing (speaker / TV / Bluetooth).
        AudioOutputController.attach(player)
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    /**
     * When the user swipes the app away, stop the service unless audio is still actively playing
     * (e.g. Background mode) — in which case the session keeps running with its notification.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        AudioOutputController.detach()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
