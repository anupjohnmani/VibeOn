package com.vibeon.player.player

/**
 * A selectable audio or subtitle track. [id] encodes the track's location in the player's full
 * track list as "groupIndex:trackIndex"; [selected] reflects the currently active track.
 */
data class TrackOption(val id: String, val label: String, val selected: Boolean)

/**
 * A selectable audio output route for the in-player picker. [id] is the system
 * [android.media.AudioDeviceInfo] id, or null for the "Auto" entry (automatic system routing).
 */
data class AudioOutputOption(val id: Int?, val label: String, val selected: Boolean)

/**
 * A device in the "Cast to" picker. [id] is a DLNA renderer's UDN/control URL (prefixed `dlna:`) or
 * a Google Cast MediaRouter route id (prefixed `gcast:`); [connected] marks the current target.
 */
data class CastTarget(
    val id: String,
    val name: String,
    val kind: Kind,
    val connected: Boolean = false,
) {
    enum class Kind { DLNA, GOOGLE_CAST }
}

/**
 * Immutable snapshot of everything the player UI needs to render. Exposed from
 * [VideoPlayerViewModel] as a single observable state object so Compose recomposes cleanly.
 */
data class PlayerUiState(
    val isPlaying: Boolean = false,
    val currentPosition: Long = 0L,
    val duration: Long = 0L,
    val isControlsVisible: Boolean = true,
    val isBuffering: Boolean = false,
    /**
     * True when the loaded file is ready but the player can't seek in it (e.g. an MKV with no seek
     * index). The scrubber and skip controls are disabled and a short note explains why.
     */
    val seekUnavailable: Boolean = false,
    val playbackSpeed: Float = 1f,
    val title: String = "",
    val playbackError: String? = null,
    val aspectRatioMode: AspectRatioMode = AspectRatioMode.FIT_SCREEN,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    /** Anamorphic pixel width/height ratio reported by the decoder (1f for square pixels). */
    val pixelAspectRatio: Float = 1f,
    // --- Playback settings mirrored from SettingsRepository (drive controls + gestures) ---------
    val skipForwardSec: Int = 10,
    val skipBackwardSec: Int = 10,
    val tapToPause: Boolean = false,
    val controlsTimeoutSec: Int = 15,
    /** When true the control overlay never auto-hides (KEY_REMOTE_CONTROL_PERSISTENCE). */
    val controlsAlwaysOn: Boolean = false,
    /** When true, video is split onto an external display while the phone keeps the controls. */
    val enableDualScreen: Boolean = false,
    // --- Embedded tracks exposed for the audio / subtitle pickers ------------------------------
    val audioTracks: List<TrackOption> = emptyList(),
    val subtitleTracks: List<TrackOption> = emptyList(),
    /** Where local audio plays: "Auto" plus every connected output (speaker / TV / Bluetooth). */
    val audioOutputs: List<AudioOutputOption> = emptyList(),
    /** Active equalizer preset and the curve it applies (mirrored from settings). */
    val equalizerPreset: EqualizerPreset = EqualizerPreset.OFF,
    val equalizerGains: List<Double> = EqualizerPreset.FLAT_GAINS,
    // --- Google Cast ---------------------------------------------------------------------------
    /** True once a [com.google.android.gms.cast.framework.CastContext] exists (Play Services present). */
    val castAvailable: Boolean = false,
    /** True while a Cast session is active and playback is on the remote receiver. */
    val isCasting: Boolean = false,
    /** Friendly name of the connected Cast device, shown in the casting overlay. */
    val castDeviceName: String? = null,
    /** Set when a file can't be cast directly (unsupported container/codec); shown as a banner. */
    val castWarning: String? = null,
    // --- Cast device picker (DLNA TVs + Google Cast) -----------------------------------------------
    /** Devices offered by the "Cast to" picker while it's open. */
    val castTargets: List<CastTarget> = emptyList(),
    /** True while the picker is actively scanning the network. */
    val isScanningCastTargets: Boolean = false,
    // --- DLNA audio (while casting to a DLNA TV) ------------------------------------------------------
    /** True while casting to a DLNA TV (vs Google Cast); enables TV audio language/output options. */
    val isDlnaCasting: Boolean = false,
    /** Where cast audio plays: null = the TV's speakers, else the phone output device id. */
    val castAudioDeviceId: Int? = null,
    /** User lip-sync offset for phone audio while casting (ms; + delays the phone's audio). */
    val castAudioDelayMs: Int = 0,
) {
    /** Subtitles are off when no subtitle track is currently selected. */
    val subtitlesOff: Boolean get() = subtitleTracks.none { it.selected }

    /** Fraction in 0f..1f for scrubbers; guards against unknown/zero duration. */
    val progress: Float
        get() = if (duration > 0L) (currentPosition.toFloat() / duration).coerceIn(0f, 1f) else 0f
}
