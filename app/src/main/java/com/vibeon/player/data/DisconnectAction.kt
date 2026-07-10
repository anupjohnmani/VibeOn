package com.vibeon.player.data

/**
 * What playback does when an external sink drops abruptly — an HDMI/secondary display is unplugged
 * or a Google Cast session ends. Carries a user-facing [label] and [description] for the settings UI.
 */
enum class DisconnectAction(val label: String, val description: String) {
    /** Safe default: stop playback immediately so nothing keeps playing unattended. */
    PAUSE("Pause playback", "Pause immediately when the external display or Cast session drops."),

    /** Keep playing, falling back to the phone screen. */
    CONTINUE("Continue on phone", "Fall back to the phone screen and keep playing."),
}
