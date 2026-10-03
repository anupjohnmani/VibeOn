package com.vibeon.player

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import androidx.media3.common.util.UnstableApi
import com.vibeon.player.player.AudioEnhancerController
import com.vibeon.player.player.AudioOutputController
import com.vibeon.player.player.EqualizerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Application entry point. Provides the app-wide Coil [ImageLoader] with a [VideoFrameDecoder] so
 * `AsyncImage(model = videoUri)` renders a real frame from each video as its thumbnail, and starts
 * the [AudioEnhancerController] so the audio sink's enhancer reflects the saved setting live.
 */
class VibeOnApp : Application(), ImageLoaderFactory {

    /** Long-lived scope for app-wide background work (e.g. observing settings for the audio enhancer). */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @androidx.annotation.OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        AudioEnhancerController.start(this, appScope)
        // Same pattern for the equalizer preset: the processor reads it live per audio buffer.
        EqualizerController.start(this, appScope)
        // Watches audio output devices (speaker / HDMI / Bluetooth) for the player's output picker.
        AudioOutputController.start(this)
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components { add(VideoFrameDecoder.Factory()) }
            .crossfade(true)
            .build()
}
