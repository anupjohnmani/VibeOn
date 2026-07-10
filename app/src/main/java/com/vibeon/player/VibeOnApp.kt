package com.vibeon.player

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import com.vibeon.player.player.AudioEnhancerController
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

    override fun onCreate() {
        super.onCreate()
        AudioEnhancerController.start(this, appScope)
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components { add(VideoFrameDecoder.Factory()) }
            .crossfade(true)
            .build()
}
