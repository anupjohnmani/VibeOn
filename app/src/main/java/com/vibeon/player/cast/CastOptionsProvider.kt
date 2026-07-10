package com.vibeon.player.cast

import android.content.Context
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions

/**
 * Supplies the Cast framework with its [CastOptions]. Referenced by class name from the manifest
 * (`OPTIONS_PROVIDER_CLASS_NAME` meta-data), so it must be public with a no-arg constructor.
 *
 * Targets Google's default Styled Media Receiver — no custom receiver app is hosted; the phone
 * streams each file to the receiver over the LAN (see [LocalMediaHttpServer]).
 */
class CastOptionsProvider : OptionsProvider {

    override fun getCastOptions(context: Context): CastOptions =
        CastOptions.Builder()
            .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            .setCastMediaOptions(CastMediaOptions.Builder().build())
            .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}
