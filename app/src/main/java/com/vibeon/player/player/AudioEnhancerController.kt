package com.vibeon.player.player

import android.content.Context
import com.vibeon.player.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Process-wide bridge between the persisted "Audio Enhancer" setting and the live
 * [DialogueEnhancerAudioProcessor] running inside the audio sink.
 *
 * The audio processor is created deep in the renderer stack (in [PlaybackService]'s player) and
 * cannot be reconfigured mid-stream, so instead of rebuilding the player on toggle it reads
 * [enabled] once per audio buffer. Flipping this volatile flag therefore takes effect within ~one
 * buffer (~10 ms) — effectively instant — with no player rebuild or A/V resync.
 *
 * The [SettingsRepository] (SharedPreferences) remains the source of truth; [start] seeds the flag
 * and keeps it synced with every change, regardless of which screen toggled it.
 */
object AudioEnhancerController {

    /** Read by [DialogueEnhancerAudioProcessor] on the audio thread; written from [start]'s collector. */
    @Volatile
    var enabled: Boolean = false
        private set

    /**
     * Seeds [enabled] from saved settings and collects future changes. Call once at app startup
     * (from [com.vibeon.player.VibeOnApp]) on a long-lived application scope.
     */
    fun start(context: Context, scope: CoroutineScope) {
        val repo = SettingsRepository(context)
        enabled = repo.current().audioEnhancer
        scope.launch { repo.settings.collect { enabled = it.audioEnhancer } }
    }
}
