package com.vibeon.player.cast

import android.content.Context
import com.google.android.gms.cast.framework.CastContext

/**
 * Safe accessor for the shared [CastContext].
 *
 * `getSharedInstance` throws when Google Play Services is missing or outdated, so we wrap it and
 * return null instead. Every caller treats Cast as unavailable when this is null (the Cast button is
 * never mounted), which keeps the app fully functional on non-Play devices.
 */
object CastContextProvider {

    fun get(context: Context): CastContext? = runCatching {
        CastContext.getSharedInstance(context.applicationContext)
    }.getOrNull()
}
