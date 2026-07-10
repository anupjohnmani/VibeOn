package com.vibeon.player.player

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import com.vibeon.player.data.AppSettings
import com.vibeon.player.data.SettingsRepository
import kotlinx.coroutines.flow.Flow

/**
 * Centralised, player-facing facade over the persistent [SettingsRepository]. Rather than introducing
 * a second store, this composes the canonical reactive settings store with the
 * [HardwareAccelerationController] so all "read the saved playback preferences and apply them to the
 * player" logic lives in one place.
 *
 * Used by [PlayerFactory] to configure the renderer stack at construction time (the lifecycle point
 * where hardware-acceleration choices must be applied), and available to the UI layer for observing
 * the playback-relevant preferences.
 */
@UnstableApi
class PlayerSettingsManager(context: Context) {

    private val settings = SettingsRepository(context)
    private val hardwareAcceleration = HardwareAccelerationController(context)

    /** Reactive stream of all settings; collectors react live to changes. */
    fun observe(): Flow<AppSettings> = settings.settings

    /** One-shot synchronous snapshot — for reads at player-construction time. */
    fun current(): AppSettings = settings.current()

    /** A [RenderersFactory] configured for the saved hardware-acceleration profile. */
    fun renderersFactory(): RenderersFactory = hardwareAcceleration.renderersFactory()

    /**
     * Applies post-build player policy that can't be expressed through the renderers factory —
     * currently the [HardwareAcceleration.DECODING] "no direct rendering" GL-texture path.
     */
    fun applyDirectRenderingPolicy(player: ExoPlayer) =
        hardwareAcceleration.applyDirectRenderingPolicy(player)
}
