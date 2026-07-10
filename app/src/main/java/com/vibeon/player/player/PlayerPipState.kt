package com.vibeon.player.player

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Tiny process-wide bridge between the immersive player screen (which knows whether playback is
 * active and the video's size) and [com.vibeon.player.MainActivity] (which must decide, in
 * `onUserLeaveHint`, whether to enter Picture-in-Picture). Plain volatile fields are enough — they
 * are written from the main thread by the player screen and read on the main thread by the Activity.
 */
object PlayerPipState {
    /** True while the immersive player screen is on-screen. */
    @Volatile var active: Boolean = false

    /** True while playback is currently running (used to decide whether PIP is worthwhile). */
    @Volatile var playing: Boolean = false

    @Volatile var videoWidth: Int = 0
    @Volatile var videoHeight: Int = 0

    /** True while playback is on a Cast receiver — PIP is pointless then (local surface is paused). */
    @Volatile var isCasting: Boolean = false

    /** Observable so the player screen can hide its overlay controls while in PIP. */
    val inPip = MutableStateFlow(false)
}
