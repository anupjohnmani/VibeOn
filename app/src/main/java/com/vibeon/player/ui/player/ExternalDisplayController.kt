package com.vibeon.player.ui.player

import android.app.Activity
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * Drives dual-screen playback on an external (HDMI/secondary) display.
 *
 * Watches [DisplayManager] for presentation-capable displays and, while [dualScreenEnabled] is set,
 * shows a [VideoPresentation] that renders [player]'s video on the external display. The phone is
 * left to show the controls (the caller hides its own video surface via [onActiveChanged]).
 *
 * When the external display goes away (HDMI unplugged), [onDisconnected] fires so the caller can
 * apply the user's pause/continue [com.vibeon.player.data.DisconnectAction]. Mirroring (the OS
 * default when [dualScreenEnabled] is false) needs no special handling here.
 *
 * Lifecycle: call [start] when the player screen appears and [stop] when it leaves. The controller
 * is cheap to recreate, so the screen recreates it when [dualScreenEnabled] changes.
 */
@UnstableApi
class ExternalDisplayController(
    private val activity: Activity,
    private val player: Player,
    private val dualScreenEnabled: Boolean,
    private val onActiveChanged: (Boolean) -> Unit,
    private val onDisconnected: () -> Unit,
) {
    private val displayManager = activity.getSystemService(DisplayManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var presentation: VideoPresentation? = null
    private var hadExternal = false

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = reevaluate()
        override fun onDisplayRemoved(displayId: Int) = reevaluate()
        override fun onDisplayChanged(displayId: Int) = reevaluate()
    }

    fun start() {
        displayManager.registerDisplayListener(listener, handler)
        reevaluate()
    }

    fun stop() {
        displayManager.unregisterDisplayListener(listener)
        dismiss()
    }

    /** The first valid presentation display, or null when only the built-in screen is present. */
    private fun presentationDisplay(): Display? =
        displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .firstOrNull { it.isValid }

    private fun reevaluate() {
        val display = presentationDisplay()
        val hasExternal = display != null

        // Fire the disconnect callback on a genuine present -> absent transition (HDMI unplugged).
        if (hadExternal && !hasExternal) onDisconnected()
        hadExternal = hasExternal

        val shouldShow = hasExternal && dualScreenEnabled
        when {
            shouldShow && presentation == null -> show(display!!)
            !shouldShow && presentation != null -> dismiss()
        }
    }

    private fun show(display: Display) {
        val p = VideoPresentation(activity, display, player)
        // show() can throw if the display was removed between the query and here.
        runCatching { p.show() }
            .onSuccess { presentation = p; onActiveChanged(true) }
            .onFailure { runCatching { p.dismiss() } }
    }

    private fun dismiss() {
        presentation?.let {
            it.detachPlayer()
            runCatching { it.dismiss() }
        }
        if (presentation != null) {
            presentation = null
            onActiveChanged(false)
        }
    }
}
