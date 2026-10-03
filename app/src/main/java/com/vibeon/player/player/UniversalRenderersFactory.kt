package com.vibeon.player.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.text.TextOutput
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
     * Routes every subtitle cue through [PlainCueTextOutput], which strips the background boxes
     * subtitle files can carry, so subtitles always render as plain text (see `PlainSubtitles.kt`
     * for the view-side style that removes the default caption box).
     */
    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        super.buildTextRenderers(
            context,
            PlainCueTextOutput(output),
            outputLooper,
            extensionRendererMode,
            out,
        )
    }

    /**
     * Builds the audio sink with our [EqualizerAudioProcessor] and [DialogueEnhancerAudioProcessor] at
     * the head of the chain so the "Equalizer" and "Audio Enhancer" settings can process the decoded
     * PCM. The EQ runs first so the enhancer's limiter also catches any peaks it adds. Both processors
     * stay in place permanently and bypass themselves (bit-exact passthrough) when their setting is
     * off/flat — changes are applied live via [EqualizerController] / [AudioEnhancerController],
     * avoiding any player rebuild.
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
            .setAudioProcessors(arrayOf(EqualizerAudioProcessor(), DialogueEnhancerAudioProcessor()))
            .build()
}
