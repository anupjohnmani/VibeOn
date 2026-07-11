package com.vibeon.player.player

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A selectable audio output sink, identified by its [AudioDeviceInfo] id. */
data class AudioOutputDevice(val id: Int, val label: String)

/**
 * Process-wide bridge that lets the user pin media audio to a specific output device — the phone
 * speaker, a connected TV (HDMI/USB-C), a Bluetooth device, wired or USB audio — instead of the
 * system's automatic routing.
 *
 * The ExoPlayer lives in [PlaybackService] while the UI only holds a `MediaController`, which
 * doesn't expose `setPreferredAudioDevice`; since both run in the same process, the service
 * [attach]es its player here and the player screen calls [select] directly (same pattern as
 * [AudioEnhancerController]). Selection is per-process and resets to automatic routing on restart,
 * matching how the system treats transient routes.
 *
 * All methods run on the main thread — the player's application thread — so the ExoPlayer call is
 * thread-safe, and the [AudioDeviceCallback] is registered on a main-looper handler for the same
 * reason.
 */
@UnstableApi
object AudioOutputController {

    private var audioManager: AudioManager? = null
    private var player: ExoPlayer? = null

    /** Media-capable output devices currently available, deduped for display. */
    private val _devices = MutableStateFlow<List<AudioOutputDevice>>(emptyList())
    val devices: StateFlow<List<AudioOutputDevice>> = _devices.asStateFlow()

    /** The pinned device id, or null for automatic system routing ("Auto"). */
    private val _selectedId = MutableStateFlow<Int?>(null)
    val selectedId: StateFlow<Int?> = _selectedId.asStateFlow()

    /** Seeds the device list and starts watching for connect/disconnect. Call once at app startup. */
    fun start(context: Context) {
        if (audioManager != null) return
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager = am
        am.registerAudioDeviceCallback(
            object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
            },
            Handler(Looper.getMainLooper()),
        )
        refresh()
    }

    /** Adopts the service's player and re-applies any pinned device (e.g. after a service restart). */
    fun attach(player: ExoPlayer) {
        this.player = player
        applySelection()
    }

    /** Drops the player reference when the service is destroyed. The selection itself is kept. */
    fun detach() {
        player = null
    }

    /** Pins audio to [deviceId], or restores automatic routing when null. Takes effect mid-stream. */
    fun select(deviceId: Int?) {
        _selectedId.value = deviceId
        applySelection()
    }

    private fun applySelection() {
        val p = player ?: return
        val id = _selectedId.value
        val info = id?.let { wanted -> mediaSinks().firstOrNull { it.id == wanted } }
        // The pinned device is gone — fall back to automatic routing rather than silence.
        if (id != null && info == null) _selectedId.value = null
        p.setPreferredAudioDevice(info)
    }

    private fun refresh() {
        // Dedupe by label: some devices enumerate twice (e.g. wired headset as HEADSET + HEADPHONES);
        // routing to either entry reaches the same physical sink.
        _devices.value = mediaSinks().map { AudioOutputDevice(it.id, it.label()) }.distinctBy { it.label }
        // Re-resolve the pinned id against the new list (clears it if the device disappeared).
        applySelection()
    }

    private fun mediaSinks(): List<AudioDeviceInfo> =
        audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.filter { it.isSink && it.type in MEDIA_SINK_TYPES }
            .orEmpty()

    private fun AudioDeviceInfo.label(): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        -> "Wired headphones"
        AudioDeviceInfo.TYPE_HDMI,
        AudioDeviceInfo.TYPE_HDMI_ARC,
        AudioDeviceInfo.TYPE_HDMI_EARC,
        -> "HDMI / TV"
        AudioDeviceInfo.TYPE_HEARING_AID -> "Hearing aid"
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_ACCESSORY,
        AudioDeviceInfo.TYPE_DOCK,
        -> productName.toString().ifBlank { "USB audio" }
        // Bluetooth (A2DP / LE): the paired device's own name.
        else -> productName.toString().ifBlank { "Bluetooth audio" }
    }

    /** Output types that make sense for movie audio; excludes earpiece/telephony/remote-submix. */
    private val MEDIA_SINK_TYPES = setOf(
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_HDMI,
        AudioDeviceInfo.TYPE_HDMI_ARC,
        AudioDeviceInfo.TYPE_HDMI_EARC,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_ACCESSORY,
        AudioDeviceInfo.TYPE_DOCK,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_HEARING_AID,
    )
}
