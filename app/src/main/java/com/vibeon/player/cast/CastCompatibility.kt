package com.vibeon.player.cast

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/**
 * Pre-flight compatibility check run before handing a local file to the Cast receiver.
 *
 * The default Styled Media Receiver can't demux some containers (AVI) nor decode some audio codecs
 * (DTS family, Dolby TrueHD). Casting those "directly" (no transcoding) would just fail on the TV, so
 * we detect them up front from the file's container and the codecs the local player already parsed.
 */
@UnstableApi
object CastCompatibility {

    /** Shown verbatim to the user when a file can't be cast without transcoding. */
    const val TRANSCODE_WARNING = "This file format requires transcoding and cannot be cast directly."

    private val UNSUPPORTED_CONTAINER_EXT = setOf("avi", "divx")

    /** Returns [TRANSCODE_WARNING] if [uri]/[path] can't be cast directly, else null. */
    fun preflightWarning(path: String, uri: Uri, tracks: Tracks): String? {
        if (extensionOf(path, uri) in UNSUPPORTED_CONTAINER_EXT) return TRANSCODE_WARNING
        if (hasUnsupportedAudio(tracks)) return TRANSCODE_WARNING
        return null
    }

    private fun extensionOf(path: String, uri: Uri): String {
        val fromPath = path.substringAfterLast('.', "")
        val ext = fromPath.ifBlank { uri.lastPathSegment?.substringAfterLast('.', "").orEmpty() }
        return ext.lowercase()
    }

    private fun hasUnsupportedAudio(tracks: Tracks): Boolean =
        tracks.groups.any { group ->
            group.type == C.TRACK_TYPE_AUDIO &&
                (0 until group.length).any { isUnsupportedAudio(group.getTrackFormat(it).sampleMimeType) }
        }

    /** DTS (all variants) and Dolby TrueHD aren't decodable by the default receiver. */
    private fun isUnsupportedAudio(mime: String?): Boolean = when {
        mime == null -> false
        mime.startsWith("audio/vnd.dts") -> true // AUDIO_DTS / DTS_HD / DTS_EXPRESS / DTS_X
        mime == MimeTypes.AUDIO_TRUEHD -> true
        else -> false
    }
}
