package com.vibeon.player.player

import android.content.Context
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import com.vibeon.player.data.SettingsRepository

/**
 * Loads the saved [HardwareAcceleration] profile from persistent storage and centralises the
 * profile-driven wiring used when an [ExoPlayer] is built (see [PlayerFactory]).
 *
 * Because ExoPlayer fixes its renderers at construction, the profile is read once here, up front:
 * a change to the setting takes effect on the next player build (next playback session), not
 * mid-stream.
 */
@UnstableApi
class HardwareAccelerationController(private val context: Context) {

    private val settings = SettingsRepository(context)

    /** The profile currently persisted in settings. */
    fun profile(): HardwareAcceleration = settings.current().hardwareAcceleration

    /** A [RenderersFactory] configured for the current profile. */
    fun renderersFactory(): RenderersFactory = UniversalRenderersFactory(context, profile())

    /**
     * Applies the [HardwareAcceleration.DECODING] "no direct rendering" policy. Media3 has no flag to
     * disable zero-copy surface output, so we attach an (empty) video-effects chain: this forces
     * decoded frames through ExoPlayer's OpenGL frame-processor — a texture intermediate — instead of
     * straight to the surface. That is the accurate analog of VLC's `:no-mediacodec-dr` and is what
     * works around direct-rendering glitches on some chips (e.g. Rockchip / legacy MediaTek).
     *
     * A no-op for every other profile, which keep ExoPlayer's native direct-to-surface path.
     */
    fun applyDirectRenderingPolicy(player: ExoPlayer) {
        if (profile() == HardwareAcceleration.DECODING) {
            player.setVideoEffects(emptyList<Effect>())
        }
    }
}
