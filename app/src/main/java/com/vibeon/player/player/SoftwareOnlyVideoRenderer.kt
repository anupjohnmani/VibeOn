package com.vibeon.player.player

import android.content.Context
import android.os.Handler
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil.DecoderQueryException
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * A [MediaCodecVideoRenderer] that decodes **only** with software codecs, used by the
 * [HardwareAcceleration.DISABLED] profile to force the platform to ignore hardware video chips
 * (e.g. for legacy / corrupt containers a HW decoder mishandles).
 *
 * It overrides [getDecoderInfos] to drop every hardware decoder from the candidate list, leaving
 * only Android's bundled software codecs (`c2.android.*` on newer devices, `OMX.google.*` on older
 * ones). The base list is already sorted by format support, so filtering in place preserves the
 * "best software match first" ordering.
 *
 * Caveat: this relies on a software codec existing for the track's MIME type. Exotic video codecs
 * with no bundled SW decoder will fail to play in this mode — that is the intended trade-off of
 * "software only". (The Media3 FFmpeg extension is audio-only and would not cover video here.)
 */
@UnstableApi
class SoftwareOnlyVideoRenderer(
    context: Context,
    codecAdapterFactory: MediaCodecAdapter.Factory,
    mediaCodecSelector: MediaCodecSelector,
    allowedJoiningTimeMs: Long,
    eventHandler: Handler?,
    eventListener: VideoRendererEventListener?,
    maxDroppedFramesToNotify: Int,
) : MediaCodecVideoRenderer(
    context,
    codecAdapterFactory,
    mediaCodecSelector,
    allowedJoiningTimeMs,
    // No fallback: if no software decoder exists we surface the error rather than silently
    // dropping back to a hardware decoder (which would defeat this profile).
    /* enableDecoderFallback = */ false,
    eventHandler,
    eventListener,
    maxDroppedFramesToNotify,
) {

    @Throws(DecoderQueryException::class)
    override fun getDecoderInfos(
        mediaCodecSelector: MediaCodecSelector,
        format: Format,
        requiresSecureDecoder: Boolean,
    ): List<MediaCodecInfo> =
        super.getDecoderInfos(mediaCodecSelector, format, requiresSecureDecoder)
            .filter { it.isSoftware() }

    /**
     * True for software-only codecs. [MediaCodecInfo.softwareOnly] is authoritative on API 29+
     * (populated from the platform); the name-prefix check is a fallback for older devices where
     * the flag is inferred rather than reported.
     */
    private fun MediaCodecInfo.isSoftware(): Boolean =
        softwareOnly ||
            name.startsWith("c2.android.", ignoreCase = true) ||
            name.startsWith("OMX.google.", ignoreCase = true)
}
