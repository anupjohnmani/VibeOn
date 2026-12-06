package com.vibeon.player.data

import android.content.Context
import android.content.SharedPreferences
import com.vibeon.player.player.AspectRatioMode
import com.vibeon.player.player.EqualizerPreset
import com.vibeon.player.player.HardwareAcceleration
import com.vibeon.player.ui.theme.AccentColor
import com.vibeon.player.ui.theme.ThemeMode
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** What the player does when the user leaves the app. */
enum class BackgroundMode { STOP, BACKGROUND, PIP }

/** Immutable snapshot of every user-configurable app setting. */
data class AppSettings(
    val skipForwardSec: Int = 10,
    val skipBackwardSec: Int = 10,
    val tapToPause: Boolean = false,
    val backgroundMode: BackgroundMode = BackgroundMode.STOP,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accent: AccentColor = AccentColor.INDIGO,
    /** Folder paths included in the library (each includes its subtree); empty means "all folders". */
    val libraryFolders: Set<String> = emptySet(),
    val autoScan: Boolean = true,
    val fetchPostersOnScan: Boolean = true,
    /** Real-time dialogue boost + loudness normalization on the audio output. */
    val audioEnhancer: Boolean = false,
    /** Movie-oriented graphic-equalizer preset applied live to the audio output. */
    val equalizerPreset: EqualizerPreset = EqualizerPreset.OFF,
    /** The user's own per-band curve (dB), used when [equalizerPreset] is [EqualizerPreset.CUSTOM]. */
    val equalizerCustomGains: List<Double> = EqualizerPreset.FLAT_GAINS,
    val controlsTimeoutSec: Int = 15,
    val hardwareAcceleration: HardwareAcceleration = HardwareAcceleration.AUTOMATIC,
    /** Global default video aspect-ratio mode; also the value the in-player picker reads/writes. */
    val defaultAspectRatio: AspectRatioMode = AspectRatioMode.FIT_SCREEN,
    /** Split video onto an external (HDMI/secondary) display while controls stay on the phone. */
    val enableDualScreen: Boolean = false,
    /** Keep the playback control overlay permanently on-screen (disable the auto-hide countdown). */
    val remoteControlPersistence: Boolean = false,
    /** What happens when an external display/Cast session drops abruptly. */
    val disconnectAction: DisconnectAction = DisconnectAction.PAUSE,
    /** Manually-added media servers, each an encoded [com.vibeon.player.data.network.MediaServer]. */
    val manualServers: Set<String> = emptySet(),
    /** Keys of media servers the user marked as favorite; favorites sort to the top of Local Network. */
    val favoriteServers: Set<String> = emptySet(),
    /** While casting with audio on the phone/headset: how far (ms) to delay the phone's audio. */
    val castAudioDelayMs: Int = 0,
) {
    /** The curve the equalizer actually applies: the preset's, or the custom bands for [EqualizerPreset.CUSTOM]. */
    val equalizerGains: List<Double>
        get() = if (equalizerPreset == EqualizerPreset.CUSTOM) equalizerCustomGains else equalizerPreset.gainsDb.toList()
}

/** Allowed skip durations and controls-timeout values, shared by the UI pickers. */
val SKIP_OPTIONS = listOf(10, 15, 30, 45, 60)
val CONTROLS_TIMEOUT_OPTIONS = listOf(10, 15, 20, 25, 30)

/**
 * Reactive wrapper over the shared `"vibeon_prefs"` SharedPreferences. Because SharedPreferences is
 * process-wide, every [SettingsRepository] instance observes the same store: writes from one are
 * seen by all collectors via the change listener. Exposes a cold [settings] flow plus typed setters.
 */
class SettingsRepository(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences("vibeon_prefs", Context.MODE_PRIVATE)

    /** Emits the current [AppSettings] immediately and again on every preference change. */
    val settings: Flow<AppSettings> = callbackFlow {
        trySend(read())
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(read()) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    /** One-shot synchronous read. */
    fun current(): AppSettings = read()

    private fun read() = AppSettings(
        skipForwardSec = prefs.getInt(KEY_SKIP_FWD, 10),
        skipBackwardSec = prefs.getInt(KEY_SKIP_BACK, 10),
        tapToPause = prefs.getBoolean(KEY_TAP_PAUSE, false),
        backgroundMode = prefs.getEnum(KEY_BACKGROUND, BackgroundMode.STOP),
        themeMode = prefs.getEnum(KEY_THEME, ThemeMode.SYSTEM),
        accent = prefs.getEnum(KEY_ACCENT, AccentColor.INDIGO),
        libraryFolders = prefs.getStringSet(KEY_FOLDERS, emptySet())?.toSet() ?: emptySet(),
        autoScan = prefs.getBoolean(KEY_AUTO_SCAN, true),
        fetchPostersOnScan = prefs.getBoolean(KEY_FETCH_POSTERS, true),
        audioEnhancer = prefs.getBoolean(KEY_AUDIO_ENHANCER, false),
        equalizerPreset = prefs.getEnum(KEY_EQUALIZER, EqualizerPreset.OFF),
        equalizerCustomGains = EqualizerPreset.decodeGains(prefs.getString(KEY_EQUALIZER_GAINS, null)),
        controlsTimeoutSec = prefs.getInt(KEY_TIMEOUT, 15),
        hardwareAcceleration = HardwareAcceleration.fromValue(prefs.getInt(KEY_HWACCEL, 0)),
        defaultAspectRatio = prefs.getEnum(KEY_ASPECT_RATIO, AspectRatioMode.FIT_SCREEN),
        enableDualScreen = prefs.getBoolean(KEY_DUAL_SCREEN, false),
        remoteControlPersistence = prefs.getBoolean(KEY_REMOTE_PERSIST, false),
        disconnectAction = prefs.getEnum(KEY_DISCONNECT, DisconnectAction.PAUSE),
        manualServers = prefs.getStringSet(KEY_MANUAL_SERVERS, emptySet())?.toSet() ?: emptySet(),
        favoriteServers = prefs.getStringSet(KEY_FAVORITE_SERVERS, emptySet())?.toSet() ?: emptySet(),
        castAudioDelayMs = prefs.getInt(KEY_CAST_AUDIO_DELAY, 0),
    )

    fun setSkipForwardSec(value: Int) = prefs.edit().putInt(KEY_SKIP_FWD, value).apply()
    fun setSkipBackwardSec(value: Int) = prefs.edit().putInt(KEY_SKIP_BACK, value).apply()
    fun setTapToPause(value: Boolean) = prefs.edit().putBoolean(KEY_TAP_PAUSE, value).apply()
    fun setBackgroundMode(value: BackgroundMode) = prefs.edit().putString(KEY_BACKGROUND, value.name).apply()
    fun setThemeMode(value: ThemeMode) = prefs.edit().putString(KEY_THEME, value.name).apply()
    fun setAccent(value: AccentColor) = prefs.edit().putString(KEY_ACCENT, value.name).apply()
    fun setLibraryFolders(value: Set<String>) = prefs.edit().putStringSet(KEY_FOLDERS, value).apply()
    fun setAutoScan(value: Boolean) = prefs.edit().putBoolean(KEY_AUTO_SCAN, value).apply()
    fun setFetchPostersOnScan(value: Boolean) = prefs.edit().putBoolean(KEY_FETCH_POSTERS, value).apply()
    fun setAudioEnhancer(value: Boolean) = prefs.edit().putBoolean(KEY_AUDIO_ENHANCER, value).apply()
    /**
     * Picks an equalizer preset. Choosing [EqualizerPreset.CUSTOM] while the custom curve is still
     * flat seeds it from the preset being left, so the user starts editing from a sensible curve.
     */
    fun setEqualizerPreset(value: EqualizerPreset) {
        val edit = prefs.edit().putString(KEY_EQUALIZER, value.name)
        if (value == EqualizerPreset.CUSTOM) {
            val current = read()
            if (current.equalizerPreset != EqualizerPreset.CUSTOM &&
                current.equalizerCustomGains == EqualizerPreset.FLAT_GAINS
            ) {
                edit.putString(KEY_EQUALIZER_GAINS, EqualizerPreset.encodeGains(current.equalizerPreset.gainsDb.toList()))
            }
        }
        edit.apply()
    }
    /** Stores a custom curve and switches to [EqualizerPreset.CUSTOM] in the same write. */
    fun setEqualizerCustomGains(gains: List<Double>) = prefs.edit()
        .putString(KEY_EQUALIZER, EqualizerPreset.CUSTOM.name)
        .putString(KEY_EQUALIZER_GAINS, EqualizerPreset.encodeGains(gains))
        .apply()
    fun setControlsTimeoutSec(value: Int) = prefs.edit().putInt(KEY_TIMEOUT, value).apply()
    /** Persists the profile as its integer [HardwareAcceleration.value] (0..3). */
    fun setHardwareAcceleration(value: HardwareAcceleration) =
        prefs.edit().putInt(KEY_HWACCEL, value.value).apply()
    fun setDefaultAspectRatio(value: AspectRatioMode) =
        prefs.edit().putString(KEY_ASPECT_RATIO, value.name).apply()
    fun setEnableDualScreen(value: Boolean) = prefs.edit().putBoolean(KEY_DUAL_SCREEN, value).apply()
    fun setRemoteControlPersistence(value: Boolean) =
        prefs.edit().putBoolean(KEY_REMOTE_PERSIST, value).apply()
    fun setDisconnectAction(value: DisconnectAction) =
        prefs.edit().putString(KEY_DISCONNECT, value.name).apply()
    fun setManualServers(value: Set<String>) =
        prefs.edit().putStringSet(KEY_MANUAL_SERVERS, value).apply()
    fun setFavoriteServers(value: Set<String>) =
        prefs.edit().putStringSet(KEY_FAVORITE_SERVERS, value).apply()
    fun setCastAudioDelayMs(value: Int) = prefs.edit().putInt(KEY_CAST_AUDIO_DELAY, value).apply()

    private inline fun <reified T : Enum<T>> SharedPreferences.getEnum(key: String, default: T): T =
        runCatching { enumValueOf<T>(getString(key, null) ?: "") }.getOrDefault(default)

    private companion object {
        const val KEY_SKIP_FWD = "skip_forward_sec"
        const val KEY_SKIP_BACK = "skip_backward_sec"
        const val KEY_TAP_PAUSE = "tap_to_pause"
        const val KEY_BACKGROUND = "background_mode"
        const val KEY_THEME = "theme_mode"
        const val KEY_ACCENT = "accent_color"
        const val KEY_FOLDERS = "library_folders"
        const val KEY_AUTO_SCAN = "auto_scan"
        const val KEY_FETCH_POSTERS = "fetch_posters_on_scan"
        const val KEY_AUDIO_ENHANCER = "audio_enhancer"
        const val KEY_EQUALIZER = "equalizer_preset"
        const val KEY_EQUALIZER_GAINS = "equalizer_custom_gains"
        const val KEY_TIMEOUT = "controls_timeout_sec"
        const val KEY_HWACCEL = "hw_acceleration"
        const val KEY_ASPECT_RATIO = "default_aspect_ratio"
        const val KEY_DUAL_SCREEN = "enable_dual_screen"
        const val KEY_REMOTE_PERSIST = "remote_control_persistence"
        const val KEY_DISCONNECT = "disconnect_action"
        const val KEY_MANUAL_SERVERS = "manual_servers"
        const val KEY_FAVORITE_SERVERS = "favorite_servers"
        const val KEY_CAST_AUDIO_DELAY = "cast_audio_delay_ms"
    }
}
