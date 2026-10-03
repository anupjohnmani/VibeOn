package com.vibeon.player.player

import android.view.KeyEvent

/**
 * Bridges hardware key presses (Bluetooth remotes such as the Apple TV Siri Remote, keyboards) from
 * [com.vibeon.player.MainActivity] to the player screen, the same way [PlayerPipState] bridges PiP.
 *
 * The player screen installs a [handler] while it's on screen and clears it when it leaves. The
 * Activity offers every key to it first; returning true consumes the key. Menus, bottom sheets and
 * dialogs live in their own windows, so their keys never pass through here — the remote navigates
 * them normally.
 */
object RemoteKeyRouter {
    @Volatile
    var handler: ((KeyEvent) -> Boolean)? = null
}
