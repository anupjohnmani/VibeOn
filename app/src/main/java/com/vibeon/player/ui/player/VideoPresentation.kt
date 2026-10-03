package com.vibeon.player.ui.player

import android.app.Presentation
import android.content.Context
import android.os.Bundle
import android.view.Display
import android.view.LayoutInflater
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.vibeon.player.R

/**
 * A [Presentation] that renders [player]'s video on an external [display] (dual-screen mode).
 *
 * It hosts a [PlayerView] (from `view_external_player.xml`) bound to the player. Because ExoPlayer
 * renders to a single surface at a time, binding the player here re-targets video output to the
 * external display; the caller is responsible for clearing the phone's PlayerView so the two do not
 * fight over the surface.
 */
@UnstableApi
class VideoPresentation(
    context: Context,
    display: Display,
    private val player: Player,
) : Presentation(context, display) {

    private var playerView: PlayerView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = LayoutInflater.from(context)
            .inflate(R.layout.view_external_player, null) as PlayerView
        view.useController = false
        view.usePlainSubtitles()
        view.player = player
        setContentView(view)
        playerView = view
    }

    /** Detach the player from the external surface before dismissing, so it can rebind elsewhere. */
    fun detachPlayer() {
        playerView?.player = null
    }
}
