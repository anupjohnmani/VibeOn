package com.vibeon.player.data.network

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** A UPnP/DLNA MediaServer with the absolute URL of its ContentDirectory control endpoint. */
data class DlnaServer(
    override val friendlyName: String,
    val controlUrl: String,
    override val rootId: String = "0",
) : MediaServer {
    override val key: String get() = controlUrl
    override val host: String? get() = runCatching { URI(controlUrl).host }.getOrNull()

    /** Fields are joined by a control char that can't appear in them; tagged for [MediaServer.decode]. */
    override fun encode(): String =
        MediaServer.TAG_DLNA + MediaServer.TYPE_SEP +
            listOf(friendlyName, controlUrl, rootId).joinToString(FIELD_SEP)

    companion object {
        private const val FIELD_SEP = ""

        /** Restores a [DlnaServer] from the payload portion produced by [encode]. */
        internal fun decodePayload(payload: String): DlnaServer? =
            payload.split(FIELD_SEP).takeIf { it.size == 3 }?.let { DlnaServer(it[0], it[1], it[2]) }
    }
}

/**
 * Dependency-light DLNA/UPnP client built on the project's existing OkHttp plus a UDP socket:
 *  - [discover] sends an SSDP `M-SEARCH` for MediaServers and resolves each device's ContentDirectory.
 *  - [browse] issues a ContentDirectory `Browse` (BrowseDirectChildren) and parses DIDL-Lite into nodes.
 *
 * Items expose plain HTTP `res` URLs, which ExoPlayer streams directly — no extra playback code.
 */
class DlnaRepository(private val context: Context) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    /** Description paths probed when a manual address gives only a host (server brand → path varies). */
    private val COMMON_DESCRIPTION_PATHS = listOf(
        "/rootDesc.xml",            // MiniDLNA / ReadyMedia
        "/description.xml",
        "/DeviceDescription.xml",
        "/dms/description.xml",
        "/MediaServer/rootDesc.xml",
        "/upnp/description.xml",
    )

    /** Broadcasts an SSDP search and resolves responders into [DlnaServer]s. Safe to call repeatedly. */
    suspend fun discover(timeoutMs: Int = 3000): List<DlnaServer> = withContext(Dispatchers.IO) {
        val locations = ssdpSearch(timeoutMs)
        locations.mapNotNull { runCatching { resolveServer(it) }.getOrNull() }
            .distinctBy { it.controlUrl }
    }

    /**
     * Resolves a manually-entered address into a [DlnaServer].
     *
     * Accepts either a full device-description URL — the SSDP `LOCATION`, e.g.
     * `http://192.168.1.50:8200/rootDesc.xml` — or a bare `host[:port]`, in which case a handful of
     * common MediaServer description paths are probed. Returns null when nothing resolvable is found.
     */
    suspend fun resolveManual(address: String): DlnaServer? = withContext(Dispatchers.IO) {
        val trimmed = address.trim()
        if (trimmed.isEmpty()) return@withContext null
        val withScheme = if (trimmed.startsWith("http", ignoreCase = true)) trimmed else "http://$trimmed"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return@withContext null

        val candidates = buildList {
            // If the address already names a path (a description file), trust it verbatim first.
            if (!uri.path.isNullOrEmpty() && uri.path != "/") add(withScheme)
            // Otherwise — or as a fallback — probe well-known description locations on the host.
            uri.authority?.let { authority ->
                for (path in COMMON_DESCRIPTION_PATHS) add("${uri.scheme}://$authority$path")
            }
        }
        candidates.firstNotNullOfOrNull { runCatching { resolveServer(it) }.getOrNull() }
    }

    /** Lists the direct children of [containerId] on [server]. */
    suspend fun browse(server: DlnaServer, containerId: String): List<MediaNode> =
        withContext(Dispatchers.IO) {
            val soap = """
                <?xml version="1.0" encoding="utf-8"?>
                <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
                  <s:Body>
                    <u:Browse xmlns:u="urn:schemas-upnp-org:service:ContentDirectory:1">
                      <ObjectID>$containerId</ObjectID>
                      <BrowseFlag>BrowseDirectChildren</BrowseFlag>
                      <Filter>*</Filter>
                      <StartingIndex>0</StartingIndex>
                      <RequestedCount>500</RequestedCount>
                      <SortCriteria></SortCriteria>
                    </u:Browse>
                  </s:Body>
                </s:Envelope>
            """.trimIndent()

            val request = Request.Builder()
                .url(server.controlUrl)
                .addHeader(
                    "SOAPACTION",
                    "\"urn:schemas-upnp-org:service:ContentDirectory:1#Browse\"",
                )
                .post(soap.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
                .build()

            val body = http.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                resp.body?.string().orEmpty()
            }
            // The SOAP <Result> holds escaped DIDL-Lite; the XML parser un-escapes it as text content.
            val didl = parseXml(body)?.let { firstText(it, "Result") } ?: return@withContext emptyList()
            parseDidl(didl, server)
        }

    // ---- SSDP discovery -------------------------------------------------------------------------

    private fun ssdpSearch(timeoutMs: Int): Set<String> {
        val message = buildString {
            append("M-SEARCH * HTTP/1.1\r\n")
            append("HOST: 239.255.255.250:1900\r\n")
            append("MAN: \"ssdp:discover\"\r\n")
            append("MX: 2\r\n")
            append("ST: urn:schemas-upnp-org:device:MediaServer:1\r\n")
            append("\r\n")
        }.toByteArray()

        val wifi = context.applicationContext
            .getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("vibeon-ssdp")?.apply { setReferenceCounted(true); acquire() }
        val locations = linkedSetOf<String>()
        try {
            DatagramSocket().use { socket ->
                socket.reuseAddress = true
                socket.soTimeout = timeoutMs
                val group = InetAddress.getByName("239.255.255.250")
                socket.send(DatagramPacket(message, message.size, group, 1900))

                val buf = ByteArray(2048)
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (_: Exception) {
                        break // soTimeout reached or socket closed
                    }
                    val response = String(packet.data, 0, packet.length)
                    locationHeader(response)?.let { locations += it }
                }
            }
        } catch (_: Exception) {
            // Network unavailable / permission — return whatever we gathered.
        } finally {
            runCatching { lock?.release() }
        }
        return locations
    }

    private fun locationHeader(response: String): String? =
        response.lineSequence()
            .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
            ?.substringAfter(':', "")
            ?.trim()
            ?.takeIf { it.startsWith("http", ignoreCase = true) }

    /** Fetches a device description and extracts its friendly name + ContentDirectory control URL. */
    private fun resolveServer(descriptionUrl: String): DlnaServer? {
        val xml = http.newCall(Request.Builder().url(descriptionUrl).build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string().orEmpty()
        }
        val root = parseXml(xml) ?: return null
        val friendlyName = firstText(root, "friendlyName") ?: "Media server"

        // Find the <service> whose serviceType is a ContentDirectory, then read its <controlURL>.
        val services = root.getElementsByTagName("service")
        for (i in 0 until services.length) {
            val service = services.item(i) as? Element ?: continue
            val type = firstText(service, "serviceType").orEmpty()
            if (type.contains("ContentDirectory", ignoreCase = true)) {
                val controlPath = firstText(service, "controlURL")?.trim() ?: continue
                val base = firstText(root, "URLBase")?.trim()?.takeIf { it.isNotEmpty() } ?: descriptionUrl
                val controlUrl = URI(base).resolve(controlPath).toString()
                return DlnaServer(friendlyName, controlUrl)
            }
        }
        return null
    }

    // ---- DIDL-Lite parsing ----------------------------------------------------------------------

    private fun parseDidl(didl: String, server: DlnaServer): List<MediaNode> {
        val root = parseXml(didl) ?: return emptyList()
        val nodes = mutableListOf<MediaNode>()

        val containers = root.getElementsByTagName("container")
        for (i in 0 until containers.length) {
            val el = containers.item(i) as? Element ?: continue
            val id = el.getAttribute("id")?.takeIf { it.isNotEmpty() } ?: continue
            nodes += MediaNode.Container(id, firstText(el, "title") ?: "Folder", server)
        }

        val items = root.getElementsByTagName("item")
        for (i in 0 until items.length) {
            val el = items.item(i) as? Element ?: continue
            val upnpClass = firstText(el, "class").orEmpty()
            // Keep video items (or anything with a usable res when the class is absent).
            if (upnpClass.isNotEmpty() && !upnpClass.contains("video", ignoreCase = true)) continue
            val res = firstText(el, "res")?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: continue
            // Servers like Jellyfin, Plex, Emby and MiniDLNA publish artwork as upnp:albumArtURI.
            val art = firstText(el, "albumArtURI")?.trim()
                ?.takeIf { it.startsWith("http", ignoreCase = true) }
            nodes += MediaNode.Item(firstText(el, "title") ?: "Video", res, server, posterUrl = art)
        }
        return nodes
    }

    // ---- XML helpers ----------------------------------------------------------------------------

    private fun parseXml(xml: String): Element? = runCatching {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        factory.newDocumentBuilder()
            .parse(ByteArrayInputStream(xml.toByteArray()))
            .documentElement
    }.getOrNull()

    /** First descendant element with [localName] (namespace-prefix tolerant), as trimmed text. */
    private fun firstText(scope: Element, localName: String): String? {
        val direct = scope.getElementsByTagName(localName)
        if (direct.length > 0) return direct.item(0).textContent?.trim()
        // Fall back to a prefixed form like dc:title / upnp:class.
        val all = scope.getElementsByTagName("*")
        for (i in 0 until all.length) {
            val el = all.item(i)
            if (el.nodeName.substringAfter(':') == localName) return el.textContent?.trim()
        }
        return null
    }
}
