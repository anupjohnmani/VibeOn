package com.vibeon.player.cast

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A tiny LAN HTTP server that streams the currently-cast file — and any extracted sidecar `.vtt`
 * subtitles — to the Cast receiver, which cannot read the phone's `content://` / `file://` URIs.
 *
 * Binds to an ephemeral port on all interfaces and serves each registered resource at `/<token>`.
 * The media file supports HTTP `Range` requests (206 Partial Content) for seeking; small in-memory
 * subtitle blobs are served whole. `serve()` runs on NanoHTTPD worker threads — it must not touch
 * ViewModel/UI state.
 */
class LocalMediaHttpServer(
    private val context: Context,
) : NanoHTTPD(0 /* ephemeral port */) {

    private sealed interface Res
    private class FileRes(val uri: Uri, val mime: String, val patch: ByteRangePatch?) : Res
    private data class BytesRes(val bytes: ByteArray, val mime: String) : Res

    private val resources = ConcurrentHashMap<String, Res>()

    /**
     * Registers [uri] as the served media file and returns its path token. Clears prior resources.
     * [patch] (same-length bytes, e.g. a rewritten MKV header) is overlaid on everything served.
     */
    fun register(uri: Uri, mime: String, patch: ByteRangePatch? = null): String {
        resources.clear()
        return UUID.randomUUID().toString().replace("-", "").also { resources[it] = FileRes(uri, mime, patch) }
    }

    /** Registers an in-memory blob (e.g. a `.vtt` subtitle) and returns its path token. */
    fun registerText(bytes: ByteArray, mime: String): String =
        UUID.randomUUID().toString().replace("-", "").also { resources[it] = BytesRes(bytes, mime) }

    /** Starts the server if not already running. Returns false if it couldn't bind. */
    fun startIfNeeded(): Boolean = runCatching {
        // isAlive, not wasStarted(): the latter stays true after stop(), so a second cast session
        // would otherwise hand the receiver a URL on a closed socket.
        if (!isAlive) start(SOCKET_READ_TIMEOUT, false)
        true
    }.getOrDefault(false)

    fun shutdown() {
        resources.clear()
        runCatching { stop() }
    }

    override fun serve(session: IHTTPSession): Response {
        val path = session.uri.trimStart('/')
        return when (val res = resources[path]) {
            is BytesRes -> serveBytes(res)
            is FileRes -> serveFile(session, res)
            null -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not found")
        }
    }

    private fun serveBytes(res: BytesRes): Response =
        newFixedLengthResponse(
            Response.Status.OK,
            res.mime,
            ByteArrayInputStream(res.bytes),
            res.bytes.size.toLong(),
        ).apply { addHeader("Access-Control-Allow-Origin", "*") } // receiver fetches subs cross-origin

    private fun serveFile(session: IHTTPSession, res: FileRes): Response =
        serveFileRaw(session, res).apply {
            // DLNA renderers (smart TVs) expect these; Chromecast ignores them.
            addHeader("transferMode.dlna.org", "Streaming")
            addHeader("contentFeatures.dlna.org", DlnaAvTransport.DLNA_FEATURES)
        }

    private fun serveFileRaw(session: IHTTPSession, res: FileRes): Response {
        val total = lengthOf(res.uri)
        // Unknown length (some content providers report -1): stream the whole thing, no seeking.
        if (total <= 0L) {
            val stream = openStream(res, 0L)
                ?: return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Open failed")
            return newChunkedResponse(Response.Status.OK, res.mime, stream)
                .apply { addHeader("Accept-Ranges", "none") }
        }

        val range = session.headers["range"]?.takeIf { it.startsWith("bytes=") }
        if (range == null) {
            val stream = openStream(res, 0L)
                ?: return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Open failed")
            return newFixedLengthResponse(Response.Status.OK, res.mime, stream, total)
                .apply { addHeader("Accept-Ranges", "bytes") }
        }

        // Parse "bytes=start-end" (end optional).
        val spec = range.removePrefix("bytes=").substringBefore(',')
        val start = spec.substringBefore('-').toLongOrNull() ?: 0L
        val end = spec.substringAfter('-').toLongOrNull()?.coerceAtMost(total - 1) ?: (total - 1)
        if (start < 0 || start > end || start >= total) {
            return newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
                .apply { addHeader("Content-Range", "bytes */$total") }
        }

        val length = end - start + 1
        val stream = openStream(res, start)
            ?: return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Open failed")
        return newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, res.mime, stream, length).apply {
            addHeader("Accept-Ranges", "bytes")
            addHeader("Content-Range", "bytes $start-$end/$total")
        }
    }

    /** Total byte length of [uri], or -1 when unknown. */
    private fun lengthOf(uri: Uri): Long = runCatching {
        when (uri.scheme) {
            "content" -> context.contentResolver.openFileDescriptor(uri, "r")
                ?.use { it.statSize } ?: -1L
            else -> uri.toFile()?.length() ?: -1L
        }
    }.getOrDefault(-1L)

    /** Opens [res] at [start] with its patch (if any) overlaid. Caller (NanoHTTPD) closes it. */
    private fun openStream(res: FileRes, start: Long): InputStream? =
        openRaw(res.uri, start)?.let { raw -> res.patch?.let { PatchedInputStream(raw, start, it) } ?: raw }

    /** Opens [uri] as a stream positioned at [start]. */
    private fun openRaw(uri: Uri, start: Long): InputStream? = runCatching {
        when (uri.scheme) {
            "content" -> {
                val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
                ParcelFileDescriptor.AutoCloseInputStream(pfd).also { seek(it, start) }
            }
            else -> {
                val file = uri.toFile() ?: return null
                FileInputStream(file).also { seek(it, start) }
            }
        }
    }.getOrNull()

    private fun seek(stream: FileInputStream, start: Long) {
        if (start > 0) stream.channel.position(start)
    }

    private fun Uri.toFile(): File? =
        path?.let { File(it) }.takeIf { scheme == null || scheme == "file" }

    /** Replaces the bytes of [patch] as they stream past; [position] is the file offset of the next byte. */
    private class PatchedInputStream(
        inner: InputStream,
        private var position: Long,
        private val patch: ByteRangePatch,
    ) : java.io.FilterInputStream(inner) {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n <= 0) return n
            val from = maxOf(position, patch.offset)
            val to = minOf(position + n, patch.end)
            if (from < to) {
                System.arraycopy(patch.bytes, (from - patch.offset).toInt(), b, off + (from - position).toInt(), (to - from).toInt())
            }
            position += n
            return n
        }

        override fun skip(n: Long): Long = super.skip(n).also { position += it }
    }

    companion object {
        /** The first non-loopback site-local IPv4 address (prefers Wi-Fi), or null on cellular-only. */
        fun deviceLanIp(): String? {
            val candidates = runCatching {
                NetworkInterface.getNetworkInterfaces().toList().flatMap { nif ->
                    if (!nif.isUp || nif.isLoopback) emptyList()
                    else nif.inetAddresses.toList()
                        .filterIsInstance<Inet4Address>()
                        .filter { !it.isLoopbackAddress && it.isSiteLocalAddress }
                        .map { nif.name to it.hostAddress }
                }
            }.getOrDefault(emptyList())
            // Prefer wlan/ap interfaces, then any other site-local IPv4.
            return candidates.firstOrNull { (name, _) -> name.startsWith("wlan") || name.startsWith("ap") }?.second
                ?: candidates.firstOrNull()?.second
        }

        fun buildUrl(ip: String, port: Int, token: String): String = "http://$ip:$port/$token"
    }
}
