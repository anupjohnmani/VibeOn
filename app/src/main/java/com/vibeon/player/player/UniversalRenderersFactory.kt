package com.vibeon.player.player

import android.content.Context
import android.os.Handler
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * A [DefaultRenderersFactory] tuned for maximum format coverage, parameterised by the user's
 * [HardwareAcceleration] profile.
 *
 * - [EXTENSION_RENDERER_MODE_PREFER] makes ExoPlayer prefer software extension decoders (the
 *   bundled FFmpeg AUDIO decoder, when present on the classpath) so that obscure / legacy audio
 *   codecs the device cannot decode in hardware fall back to FFmpeg software decoding on the fly.
 * - The video renderer is selected per [profile]:
 *   - [HardwareAcceleration.DISABLED] swaps in a [SoftwareOnlyVideoRenderer] (HW codecs filtered out).
 *   - all other tiers use the default HW-preferred [MediaCodecVideoRenderer][androidx.media3.exoplayer.video.MediaCodecVideoRenderer].
 * - Decoder fallback is enabled only for [HardwareAcceleration.AUTOMATIC] (HW first, auto-retry on a
 *   lower-priority/software decoder); the explicit FULL/DECODING tiers keep the chosen path strict.
 *
 * NOTE: the "decoding only" (no direct/zero-copy rendering) behaviour of [HardwareAcceleration.DECODING]
 * is NOT a renderer-level concern — Media3 has no public flag to disable direct surface output. It is
 * applied at the player level by [HardwareAccelerationController.applyDirectRenderingPolicy], which
 * routes frames through the OpenGL frame-processor. This factory treats DECODING like FULL.
 *
 * The official Media3 FFmpeg extension is an AUDIO-only software decoder; truly exotic *video* codecs
 * may have no software fallback. If the FFmpeg module is absent the reflection lookup simply finds no
 * extension renderer and playback proceeds with platform codecs only.
 */
@UnstableApi
class UniversalRenderersFactory(
    context: Context,
    private val profile: HardwareAcceleration = HardwareAcceleration.AUTOMATIC,
) : DefaultRenderersFactory(context) {

    init {
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_PREFER)
        setEnableDecoderFallback(profile == HardwareAcceleration.AUTOMATIC)
    }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        if (profile != HardwareAcceleration.DISABLED) {
            super.buildVideoRenderers(
                context,
                extensionRendererMode,
                mediaCodecSelector,
                enableDecoderFallback,
                eventHandler,
                eventListener,
                allowedVideoJoiningTimeMs,
                out,
            )
            return
        }

        // DISABLED: software decoders only — add our filtered renderer and nothing else, so a
        // hardware decoder is never even a candidate.
        out.add(
            SoftwareOnlyVideoRenderer(
                context,
                getCodecAdapterFactory(),
                mediaCodecSelector,
                allowedVideoJoiningTimeMs,
                eventHandler,
                eventListener,
                MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY,
            ),
        )
    }

    /**
     * Builds the audio sink with our [DialogueEnhancerAudioProcessor] at the head of the chain so the
     * "Audio Enhancer" setting can process the decoded PCM. The processor stays in place permanently
     * and bypasses itself (bit-exact passthrough) when the setting is off — toggling is handled live
     * via [AudioEnhancerController], avoiding any player rebuild.
     *
     * Media3's [DefaultAudioSink] still appends its own silence-skipping and Sonic processors after
     * ours, so playback speed/pitch ([androidx.media3.common.Player.setPlaybackSpeed]) keeps working.
     */
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink =
        DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessors(arrayOf(DialogueEnhancerAudioProcessor()))
            .build()
}
