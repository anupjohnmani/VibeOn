package com.vibeon.player.player

import android.content.Context
import com.vibeon.player.data.AppSettings
import com.vibeon.player.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Process-wide bridge between the persisted equalizer settings and the live
 * [EqualizerAudioProcessor] running inside the audio sink — the same pattern as
 * [AudioEnhancerController].
 *
 * The processor is fixed into the player's audio chain at construction and cannot be swapped
 * mid-stream, so it instead reads [gains] once per audio buffer and reloads its filter coefficients
 * when the array instance changes. Picking a preset or dragging a band slider therefore takes effect
 * within one buffer (~10 ms) with no player rebuild or A/V resync.
 *
 * [SettingsRepository] (SharedPreferences) remains the source of truth; [start] seeds the curve and
 * keeps it synced with every change, regardless of which screen made it. The effective curve is the
 * chosen preset's, or the user's custom bands when the preset is [EqualizerPreset.CUSTOM].
 */
object EqualizerController {

    /**
     * The effective per-band gain curve (dB, aligned with [EqualizerPreset.BAND_HZ]). Treated as
     * immutable: a change always publishes a new array instance, which is what the processor
     * detects. Read on the audio thread; written from [start]'s collector.
     */
    @Volatile
    var gains: DoubleArray = EqualizerPreset.OFF.gainsDb
        private set

    /**
     * Seeds [gains] from saved settings and collects future changes. Call once at app startup
     * (from [com.vibeon.player.VibeOnApp]) on a long-lived application scope.
     */
    fun start(context: Context, scope: CoroutineScope) {
        val repo = SettingsRepository(context)
        apply(repo.current())
        scope.launch { repo.settings.collect { apply(it) } }
    }

    /** Publishes a new curve only when it actually differs, so unrelated setting writes don't reset the filters. */
    private fun apply(settings: AppSettings) {
        val next = settings.equalizerGains.toDoubleArray()
        if (!next.contentEquals(gains)) gains = next
    }
}
