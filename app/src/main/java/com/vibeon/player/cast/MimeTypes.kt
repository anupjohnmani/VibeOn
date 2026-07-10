package com.vibeon.player.cast

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap

/**
 * Resolves a best-effort `Content-Type` for a local video so the Cast receiver knows what it's being
 * handed. The default receiver only decodes a subset of these (MP4/H.264, WebM/VP8-9, …); the rest
 * are passed through anyway and simply error on the TV — a deliberate "best-effort" choice.
 */
object CastMimeTypes {

    private const val DEFAULT = "video/mp4"

    // Extension -> Content-Type, covering the containers the local player accepts.
    private val BY_EXTENSION = mapOf(
        "mp4" to "video/mp4",
        "m4v" to "video/mp4",
        "mov" to "video/quicktime",
        "3gp" to "video/3gpp",
        "mkv" to "video/x-matroska",
        "webm" to "video/webm",
        "ogv" to "video/ogg",
        "avi" to "video/x-msvideo",
        "divx" to "video/x-msvideo",
        "wmv" to "video/x-ms-wmv",
        "asf" to "video/x-ms-asf",
        "flv" to "video/x-flv",
        "ts" to "video/mp2t",
        "mts" to "video/mp2t",
        "m2ts" to "video/mp2t",
        "mpg" to "video/mpeg",
        "mpeg" to "video/mpeg",
        "vob" to "video/mpeg",
        "rmvb" to "application/vnd.rn-realmedia-vbr",
    )

    fun resolve(context: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            context.contentResolver.getType(uri)?.let { return it }
        }
        val ext = (MimeTypeMap.getFileExtensionFromUrl(uri.toString())
            .ifBlank { uri.lastPathSegment?.substringAfterLast('.', "").orEmpty() })
            .lowercase()
        BY_EXTENSION[ext]?.let { return it }
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        return DEFAULT
    }
}
