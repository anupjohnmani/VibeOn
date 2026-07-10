package com.vibeon.player.data.network

import android.content.Context

/**
 * Single entry point the Browse tab uses for remote media, hiding the protocol behind [MediaServer].
 *
 * Discovery stays DLNA-only (VMedia Servers don't announce themselves over SSDP), but [resolveManual]
 * detects either kind from a typed address, and [browse] dispatches to the right backend by server type.
 */
class MediaServerRepository(context: Context) {

    private val dlna = DlnaRepository(context)
    private val vmedia = VMediaRepository()

    /** SSDP scan for DLNA MediaServers on the Wi-Fi. */
    suspend fun discover(): List<MediaServer> = dlna.discover()

    /**
     * Resolves a manually-entered [address] into a server. A VMedia Server is probed first (its
     * `/api/health` check is cheap and unambiguous); failing that, a DLNA description is resolved.
     */
    suspend fun resolveManual(address: String): MediaServer? =
        vmedia.probe(address) ?: dlna.resolveManual(address)

    /** Lists the children of [containerId] on [server], dispatching by concrete server type. */
    suspend fun browse(server: MediaServer, containerId: String): List<MediaNode> = when (server) {
        is VMediaServer -> vmedia.browse(server, containerId)
        is DlnaServer -> dlna.browse(server, containerId)
    }
}
