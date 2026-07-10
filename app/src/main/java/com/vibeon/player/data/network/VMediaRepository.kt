package com.vibeon.player.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

/** A manually-added "VMedia Server" (custom HTTP/REST media server), addressed by its base URL. */
data class VMediaServer(
    override val friendlyName: String,
    /** Scheme + authority only, no trailing slash, e.g. `http://192.168.1.238:8088`. */
    val baseUrl: String,
) : MediaServer {
    override val key: String get() = baseUrl
    override val host: String? get() = runCatching { URI(baseUrl).host }.getOrNull()

    override fun encode(): String =
        MediaServer.TAG_VMEDIA + MediaServer.TYPE_SEP + friendlyName + FIELD_SEP + baseUrl

    companion object {
        private const val FIELD_SEP = ""

        internal fun decodePayload(payload: String): VMediaServer? =
            payload.split(FIELD_SEP).takeIf { it.size == 2 }?.let { VMediaServer(it[0], it[1]) }
    }
}

/**
 * Client for the "VMedia Server" HTTP API (the server VLC also sees on the LAN):
 *  - `GET /api/health`    → `{"ok":true,"name":...}` — used by [probe] to detect/identify a server.
 *  - `GET /api/libraries` → the server's libraries (shown as top-level containers).
 *  - `GET /api/media`     → every media item, each carrying its `libraryId`.
 *  - `GET /stream/{id}`   → the playable stream (HTTP range requests), handed to ExoPlayer as-is.
 */
class VMediaRepository {

    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    /**
     * Confirms a VMedia Server lives at [address] (a `host[:port]` or full URL) and returns a handle.
     * Returns null if the endpoint is missing or isn't a VMedia Server, so callers can fall back to DLNA.
     */
    suspend fun probe(address: String): VMediaServer? = withContext(Dispatchers.IO) {
        val base = normalizeBase(address) ?: return@withContext null
        val health = getObject("$base/api/health") ?: return@withContext null
        if (!health.optBoolean("ok", false)) return@withContext null
        VMediaServer(health.optString("name", "VMedia Server").ifBlank { "VMedia Server" }, base)
    }

    /**
     * Root browse jumps straight to items, only interposing a library level when the server has more
     * than one library; opening a library container then lists just that library's items.
     */
    suspend fun browse(server: VMediaServer, containerId: String): List<MediaNode> =
        withContext(Dispatchers.IO) {
            if (containerId != server.rootId) return@withContext mediaItems(server, containerId)
            val libraries = libraries(server)
            if (libraries.size > 1) libraries else mediaItems(server, libraryId = null)
        }

    private fun libraries(server: VMediaServer): List<MediaNode> {
        val libs = getArray("${server.baseUrl}/api/libraries") ?: return emptyList()
        return (0 until libs.length()).mapNotNull { i ->
            val obj = libs.optJSONObject(i) ?: return@mapNotNull null
            val id = obj.optString("id").ifBlank { return@mapNotNull null }
            MediaNode.Container(id, obj.optString("name").ifBlank { "Library" }, server)
        }
    }

    /** Lists video items, optionally narrowed to [libraryId] (null = every library). */
    private fun mediaItems(server: VMediaServer, libraryId: String?): List<MediaNode> {
        val media = getArray("${server.baseUrl}/api/media") ?: return emptyList()
        return (0 until media.length()).mapNotNull { i ->
            val obj = media.optJSONObject(i) ?: return@mapNotNull null
            if (libraryId != null && obj.optString("libraryId") != libraryId) return@mapNotNull null
            if (!obj.optString("type").equals("video", ignoreCase = true)) return@mapNotNull null
            val id = obj.optString("id").ifBlank { return@mapNotNull null }
            val title = obj.optString("title").ifBlank { "Video" }
            // optString coerces a JSON null to the literal "null"; guard with isNull first.
            val poster = if (obj.isNull("posterUrl")) null else obj.optString("posterUrl").ifBlank { null }
            MediaNode.Item(title, "${server.baseUrl}/stream/$id", server, posterUrl = poster)
        }
    }

    // ---- HTTP/JSON helpers ----------------------------------------------------------------------

    private fun normalizeBase(address: String): String? {
        val trimmed = address.trim().ifEmpty { return null }
        val withScheme = if (trimmed.startsWith("http", ignoreCase = true)) trimmed else "http://$trimmed"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val authority = uri.authority?.takeIf { it.isNotEmpty() } ?: return null
        return "${uri.scheme}://$authority"
    }

    private fun getString(url: String): String? = runCatching {
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }.getOrNull()

    private fun getObject(url: String): JSONObject? =
        getString(url)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun getArray(url: String): JSONArray? =
        getString(url)?.let { runCatching { JSONArray(it) }.getOrNull() }
}
