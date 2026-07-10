package com.vibeon.player.data.network

/**
 * A remote media server the Browse tab can list and drill into, independent of protocol.
 *
 * Two implementations exist: [DlnaServer] (UPnP/DLNA ContentDirectory, auto-discovered via SSDP) and
 * [VMediaServer] (the custom "VMedia Server" HTTP/REST API, added manually). Both encode to an opaque
 * string for persistence; [decode] restores the right concrete type.
 */
sealed interface MediaServer {
    val friendlyName: String

    /** Stable unique identity — used as the list key and for removal. */
    val key: String

    /** Host (IP or name) this server lives on; lets the UI collapse one machine that exposes
     *  several protocols (e.g. the same box reachable over both VMedia REST and DLNA). */
    val host: String?

    /** Container id to open when the server itself is tapped (its root). */
    val rootId: String get() = "0"

    /** Opaque persistence form; round-trips through [MediaServer.decode]. */
    fun encode(): String

    companion object {
        internal const val TYPE_SEP = "|"
        internal const val TAG_DLNA = "dlna"
        internal const val TAG_VMEDIA = "vmedia"

        /** Inverse of [encode]; returns null for malformed or unknown input. */
        fun decode(value: String): MediaServer? {
            val parts = value.split(TYPE_SEP, limit = 2)
            if (parts.size != 2) return null
            val (tag, payload) = parts
            return when (tag) {
                TAG_DLNA -> DlnaServer.decodePayload(payload)
                TAG_VMEDIA -> VMediaServer.decodePayload(payload)
                else -> null
            }
        }
    }
}

/** A node inside a server's listing: either a browsable container or a playable item. */
sealed interface MediaNode {
    val title: String

    data class Container(val id: String, override val title: String, val server: MediaServer) : MediaNode

    data class Item(
        override val title: String,
        val streamUrl: String,
        val server: MediaServer,
        /** Optional remote poster image (e.g. a TMDB URL); null falls back to a generic icon. */
        val posterUrl: String? = null,
    ) : MediaNode
}
