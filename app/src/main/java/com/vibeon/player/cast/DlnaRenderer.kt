package com.vibeon.player.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A UPnP/DLNA MediaRenderer (a "DLNA TV") with the absolute URL of its AVTransport control endpoint.
 *
 * Many smart TVs that are not Google Cast receivers — Hisense/VIDAA, Samsung Tizen, LG webOS, Sony,
 * Panasonic, Philips — expose a DMR, so this is the fallback path that reaches them.
 */
data class DlnaRenderer(
    val friendlyName: String,
    val udn: String,
    val avTransportUrl: String,
    /** RenderingControl endpoint (volume/mute); null if the renderer doesn't expose one. */
    val renderingControlUrl: String? = null,
    /** Where its device description lives; lets a known TV be re-checked without SSDP. */
    val descriptionUrl: String = "",
) {
    val host: String? get() = runCatching { URI(avTransportUrl).host }.getOrNull()
}

/**
 * Finds [DlnaRenderer]s on the local network: SSDP search, plus a direct check of TVs cast to
 * before ([rememberedLocations]). The direct check matters: TVs skip SSDP replies now and then — a
 * Hisense U6K ignored about one search in seven even over wired Ethernet, and Wi-Fi multicast
 * loses more — and a missing reply used to mean the TV simply wasn't in the list.
 */
object DlnaRendererDiscovery {

    private const val ST_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
    private const val PREFS = "dlna_renderers"
    private const val KEY_LOCATIONS = "known_locations"
    private const val MAX_REMEMBERED = 5

    /** When each SSDP probe goes out (ms into the search): spaced, so one Wi-Fi hiccup can't eat all. */
    private val PROBE_AT_MS = longArrayOf(0L, 300L, 900L)

    internal val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    /** Short timeouts for re-checking a remembered TV, which is simply absent when switched off. */
    private val probeHttp: OkHttpClient = http.newBuilder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .build()

    /**
     * Searches for MediaRenderers for [timeoutMs]. [onFound] (called on a background thread) gets
     * each renderer as soon as it is resolved, so the picker can list it without waiting for the
     * whole search; the full, de-duplicated list is returned at the end.
     */
    suspend fun discover(
        context: Context,
        timeoutMs: Int = 3000,
        onFound: (DlnaRenderer) -> Unit = {},
    ): List<DlnaRenderer> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, DlnaRenderer>()
        val tried = HashSet<String>()
        fun consider(location: String, client: OkHttpClient) {
            if (!synchronized(tried) { tried.add(location) }) return
            val renderer = runCatching { resolve(location, client) }.getOrNull() ?: return
            val key = renderer.udn.ifBlank { renderer.avTransportUrl }
            if (synchronized(found) { found.putIfAbsent(key, renderer) == null }) onFound(renderer)
        }
        coroutineScope {
            // Alongside the search: a switched-off TV costs its connect timeout, not search time.
            rememberedLocations(context).forEach { launch { consider(it, probeHttp) } }
            ssdpSearch(context, timeoutMs) { location -> launch { consider(location, http) } }
        }
        synchronized(found) { found.values.sortedBy { it.friendlyName.lowercase() } }
    }

    /** Remembers [renderer] (most recent first) so later scans check it directly. */
    fun remember(context: Context, renderer: DlnaRenderer) {
        if (renderer.descriptionUrl.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val next = (listOf(renderer.descriptionUrl) + rememberedLocations(context))
            .distinct()
            .take(MAX_REMEMBERED)
        prefs.edit().putString(KEY_LOCATIONS, next.joinToString("\n")).apply()
    }

    private fun rememberedLocations(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LOCATIONS, null)
            ?.split('\n')
            ?.filter { it.startsWith("http", ignoreCase = true) }
            .orEmpty()

    /** The Wi-Fi network, so the search goes out over it even when mobile data is the default. */
    private fun wifiNetwork(context: Context): Network? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    private fun ssdpSearch(context: Context, timeoutMs: Int, onLocation: (String) -> Unit) {
        val message = buildString {
            append("M-SEARCH * HTTP/1.1\r\n")
            append("HOST: 239.255.255.250:1900\r\n")
            append("MAN: \"ssdp:discover\"\r\n")
            append("MX: 2\r\n")
            append("ST: $ST_RENDERER\r\n")
            append("\r\n")
        }.toByteArray()

        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("vibeon-ssdp-dmr")?.apply { setReferenceCounted(true); acquire() }
        try {
            DatagramSocket().use { socket ->
                socket.reuseAddress = true
                socket.soTimeout = 100
                wifiNetwork(context)?.let { runCatching { it.bindSocket(socket) } }
                val group = InetAddress.getByName("239.255.255.250")

                val buf = ByteArray(2048)
                val start = System.currentTimeMillis()
                var probesSent = 0
                while (System.currentTimeMillis() - start < timeoutMs) {
                    if (probesSent < PROBE_AT_MS.size && System.currentTimeMillis() - start >= PROBE_AT_MS[probesSent]) {
                        runCatching { socket.send(DatagramPacket(message, message.size, group, 1900)) }
                        probesSent++
                    }
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    } catch (_: IOException) {
                        break
                    }
                    val response = String(packet.data, 0, packet.length)
                    response.lineSequence()
                        .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                        ?.substringAfter(':', "")?.trim()
                        ?.takeIf { it.startsWith("http", ignoreCase = true) }
                        ?.let(onLocation)
                }
            }
        } catch (_: Exception) {
            // Network unavailable — keep whatever was already reported.
        } finally {
            runCatching { lock?.release() }
        }
    }

    /** Fetches a device description and extracts its name, UDN and AVTransport control URL. */
    private fun resolve(descriptionUrl: String, client: OkHttpClient): DlnaRenderer? {
        val xml = client.newCall(Request.Builder().url(descriptionUrl).build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string().orEmpty()
        }
        val root = DlnaXml.parse(xml) ?: return null
        val name = DlnaXml.firstText(root, "friendlyName") ?: "TV"
        val udn = DlnaXml.firstText(root, "UDN").orEmpty()
        val base = DlnaXml.firstText(root, "URLBase")?.trim()?.takeIf { it.isNotEmpty() } ?: descriptionUrl
        var avTransport: String? = null
        var renderingControl: String? = null
        val services = root.getElementsByTagName("service")
        for (i in 0 until services.length) {
            val service = services.item(i) as? Element ?: continue
            val type = DlnaXml.firstText(service, "serviceType").orEmpty()
            val controlPath = DlnaXml.firstText(service, "controlURL")?.trim() ?: continue
            val url = URI(base).resolve(controlPath).toString()
            when {
                type.contains("AVTransport", ignoreCase = true) -> avTransport = avTransport ?: url
                type.contains("RenderingControl", ignoreCase = true) -> renderingControl = renderingControl ?: url
            }
        }
        return avTransport?.let { DlnaRenderer(name, udn, it, renderingControl, descriptionUrl) }
    }
}

/**
 * Minimal blocking SOAP client for a renderer's `AVTransport:1` service (instance 0).
 * Every call does network I/O — never invoke on the main thread.
 */
class DlnaAvTransport(private val controlUrl: String) {

    class SoapException(message: String) : IOException(message)

    /** Playback position and track duration as reported by `GetPositionInfo`. */
    data class Position(val positionMs: Long, val durationMs: Long)

    fun setUri(url: String, mime: String, title: String) {
        val meta = didl(url, mime, title)
        call(
            "SetAVTransportURI",
            "<CurrentURI>${esc(url)}</CurrentURI><CurrentURIMetaData>${esc(meta)}</CurrentURIMetaData>",
        )
    }

    fun play() { call("Play", "<Speed>1</Speed>") }
    fun pause() { call("Pause", "") }
    fun stop() { call("Stop", "") }

    fun seek(positionMs: Long) {
        call("Seek", "<Unit>REL_TIME</Unit><Target>${formatTime(positionMs)}</Target>")
    }

    fun transportState(): String =
        call("GetTransportInfo", "")?.let { DlnaXml.firstText(it, "CurrentTransportState") }.orEmpty()

    fun position(): Position {
        val root = call("GetPositionInfo", "")
        val pos = root?.let { DlnaXml.firstText(it, "RelTime") }?.let(::parseTime) ?: 0L
        val dur = root?.let { DlnaXml.firstText(it, "TrackDuration") }?.let(::parseTime) ?: 0L
        return Position(pos, dur)
    }

    private fun call(action: String, args: String): Element? = upnpCall(controlUrl, SERVICE, action, args)

    private fun didl(url: String, mime: String, title: String): String =
        """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">""" +
            """<item id="0" parentID="-1" restricted="1"><dc:title>${esc(title.ifBlank { "Video" })}</dc:title>""" +
            """<upnp:class>object.item.videoItem</upnp:class>""" +
            """<res protocolInfo="http-get:*:$mime:${DLNA_FEATURES}">${esc(url)}</res></item></DIDL-Lite>"""

    companion object {
        private const val SERVICE = "urn:schemas-upnp-org:service:AVTransport:1"

        /** DLNA.ORG_OP=01: byte seeking supported. FLAGS: streaming transfer + DLNA 1.5. */
        const val DLNA_FEATURES = "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

        private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;")

        fun formatTime(ms: Long): String {
            val total = (ms / 1000).coerceAtLeast(0)
            return "%02d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
        }

        /** Parses `H+:MM:SS[.fff]` (also tolerates `NOT_IMPLEMENTED`, returning null). */
        fun parseTime(s: String): Long? {
            val parts = s.trim().split(':')
            if (parts.size != 3) return null
            val h = parts[0].toLongOrNull() ?: return null
            val m = parts[1].toLongOrNull() ?: return null
            val sec = parts[2].toDoubleOrNull() ?: return null
            return h * 3_600_000 + m * 60_000 + (sec * 1000).toLong()
        }
    }
}

/** Minimal blocking SOAP client for a renderer's `RenderingControl:1` service (instance 0). */
class DlnaRenderingControl(private val controlUrl: String) {
    fun setMute(muted: Boolean) {
        upnpCall(controlUrl, SERVICE, "SetMute", "<Channel>Master</Channel><DesiredMute>${if (muted) 1 else 0}</DesiredMute>")
    }

    fun isMuted(): Boolean =
        upnpCall(controlUrl, SERVICE, "GetMute", "<Channel>Master</Channel>")
            ?.let { DlnaXml.firstText(it, "CurrentMute") }
            ?.let { it == "1" || it.equals("true", ignoreCase = true) } == true

    private companion object {
        const val SERVICE = "urn:schemas-upnp-org:service:RenderingControl:1"
    }
}

/** Sends one UPnP SOAP [action] (instance 0) to [controlUrl]; throws on an HTTP/UPnP error. */
internal fun upnpCall(controlUrl: String, service: String, action: String, args: String): Element? {
    val body = """<?xml version="1.0" encoding="utf-8"?>""" +
        """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">""" +
        """<s:Body><u:$action xmlns:u="$service"><InstanceID>0</InstanceID>$args</u:$action></s:Body></s:Envelope>"""
    val request = Request.Builder()
        .url(controlUrl)
        .addHeader("SOAPACTION", "\"$service#$action\"")
        .post(body.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
        .build()
    DlnaRendererDiscovery.http.newCall(request).execute().use { resp ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
            val code = DlnaXml.parse(text)?.let { DlnaXml.firstText(it, "errorCode") }
            throw DlnaAvTransport.SoapException("$action failed: HTTP ${resp.code}${code?.let { " (UPnP $it)" }.orEmpty()}")
        }
        return DlnaXml.parse(text)
    }
}

internal object DlnaXml {
    fun parse(xml: String): Element? = runCatching {
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
            .newDocumentBuilder()
            .parse(ByteArrayInputStream(xml.toByteArray()))
            .documentElement
    }.getOrNull()

    /** First descendant element with [localName] (namespace-prefix tolerant), as trimmed text. */
    fun firstText(scope: Element, localName: String): String? {
        val direct = scope.getElementsByTagName(localName)
        if (direct.length > 0) return direct.item(0).textContent?.trim()
        val all = scope.getElementsByTagName("*")
        for (i in 0 until all.length) {
            val el = all.item(i)
            if (el.nodeName.substringAfter(':') == localName) return el.textContent?.trim()
        }
        return null
    }
}
