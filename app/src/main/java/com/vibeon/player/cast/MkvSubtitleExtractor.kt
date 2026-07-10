package com.vibeon.player.cast

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Extracts text-based subtitle tracks from a Matroska (`.mkv`) file and converts each to WebVTT.
 *
 * Google Cast can't reliably pull embedded subtitles out of a streamed local MKV, so we parse the
 * container ourselves, lift the text tracks (SubRip / ASS / SSA / WebVTT), and emit standalone `.vtt`
 * that can be hosted alongside the video and injected as Cast `MediaTrack`s.
 *
 * This is a focused EBML reader: it walks Tracks + Clusters and only reads the payloads of subtitle
 * blocks (audio/video block bodies are skipped via seeking), so it stays fast on large files.
 * Limitations (best-effort): block lacing is not unpacked, image subtitles (VobSub/PGS) are ignored,
 * and `SimpleBlock` subtitles with no `BlockDuration` fall back to a fixed on-screen time.
 */
object MkvSubtitleExtractor {

    /** One extracted subtitle track, already converted to a full WebVTT document. */
    data class Subtitle(val language: String?, val name: String?, val vtt: String)

    // --- EBML / Matroska element IDs (with their leading marker bit kept) --------------------------
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_INFO = 0x1549A966L
    private const val ID_TIMESTAMP_SCALE = 0x2AD7B1L
    private const val ID_TRACKS = 0x1654AE6BL
    private const val ID_TRACK_ENTRY = 0xAEL
    private const val ID_TRACK_NUMBER = 0xD7L
    private const val ID_TRACK_TYPE = 0x83L
    private const val ID_CODEC_ID = 0x86L
    private const val ID_LANGUAGE = 0x22B59CL
    private const val ID_LANGUAGE_BCP47 = 0x22B59DL
    private const val ID_NAME = 0x536EL
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_CLUSTER_TIMESTAMP = 0xE7L
    private const val ID_SIMPLE_BLOCK = 0xA3L
    private const val ID_BLOCK_GROUP = 0xA0L
    private const val ID_BLOCK = 0xA1L
    private const val ID_BLOCK_DURATION = 0x9BL

    private const val TRACK_TYPE_SUBTITLE = 0x11L
    private const val DEFAULT_CUE_MS = 3000L
    private const val MAX_PAYLOAD = 8L * 1024 * 1024 // safety cap on a single subtitle cue

    private data class SubTrack(val codecId: String, val language: String?, val name: String?)
    private data class Cue(val startMs: Long, val endMs: Long, val text: String)
    private data class RawBlock(val trackNumber: Long, val relativeTime: Int, val payload: ByteArray)

    /** Returns the text subtitle tracks of the MKV at [uri] as VTT, or empty on any error / non-MKV. */
    fun extract(context: Context, uri: Uri): List<Subtitle> = runCatching {
        openChannel(context, uri).use { channel ->
            val reader = Reader(channel)
            val segmentEnd = reader.findSegment() ?: return@use emptyList()
            reader.parseSegment(segmentEnd)
        }
    }.getOrDefault(emptyList())

    private fun openChannel(context: Context, uri: Uri): FileChannel = when (uri.scheme) {
        "content" -> {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                ?: throw IllegalStateException("Cannot open $uri")
            ParcelFileDescriptor.AutoCloseInputStream(pfd).channel
        }
        else -> FileInputStream(File(requireNotNull(uri.path))).channel
    }

    /** Buffered cursor over the file using positional channel reads (channel position is unused). */
    private class Reader(private val channel: FileChannel) {
        private val buffer = ByteArray(1 shl 16)
        private var bufStart = 0L
        private var bufLen = 0
        var pos = 0L
        val size = channel.size()

        private fun fill() {
            bufLen = channel.read(ByteBuffer.wrap(buffer), pos).coerceAtLeast(0)
            bufStart = pos
        }

        fun readByte(): Int {
            if (pos < bufStart || pos >= bufStart + bufLen) {
                if (pos >= size) return -1
                fill()
                if (bufLen == 0) return -1
            }
            return (buffer[(pos++ - bufStart).toInt()].toInt() and 0xFF)
        }

        fun readBytes(len: Int): ByteArray {
            val out = ByteArray(len)
            var i = 0
            while (i < len) {
                val b = readByte(); if (b < 0) return out.copyOf(i)
                out[i++] = b.toByte()
            }
            return out
        }

        fun skipTo(target: Long) { pos = target }

        /** Reads an element ID keeping its marker bits (so it matches the ID_* constants). */
        fun readId(): Long {
            val first = readByte(); if (first < 0) return -1
            var len = 1; var mask = 0x80
            while (len <= 4 && (first and mask) == 0) { mask = mask ushr 1; len++ }
            var value = first.toLong()
            repeat(len - 1) { value = (value shl 8) or readByte().toLong() }
            return value
        }

        /** Reads a size/uint vint, stripping the marker. Returns -1 for the "unknown size" sentinel. */
        fun readSize(): Long {
            val first = readByte(); if (first < 0) return -1
            var len = 1; var mask = 0x80
            while (len <= 8 && (first and mask) == 0) { mask = mask ushr 1; len++ }
            var value = (first and (mask - 1)).toLong()
            var allOnes = value == (mask - 1).toLong()
            repeat(len - 1) {
                val b = readByte()
                if (b != 0xFF) allOnes = false
                value = (value shl 8) or b.toLong()
            }
            return if (allOnes) -1 else value
        }

        fun readUInt(len: Int): Long {
            var value = 0L
            repeat(len) { value = (value shl 8) or readByte().toLong() }
            return value
        }

        fun findSegment(): Long? {
            while (pos < size) {
                val id = readId(); if (id < 0) return null
                val len = readSize()
                if (id == ID_SEGMENT) return if (len < 0) size else pos + len
                if (len < 0) return null
                skipTo(pos + len)
            }
            return null
        }

        fun parseSegment(end: Long): List<Subtitle> {
            var scaleNs = 1_000_000L // default: 1ms per tick
            val tracks = HashMap<Long, SubTrack>()
            val cues = HashMap<Long, MutableList<Cue>>()
            while (pos < end && pos < size) {
                val id = readId(); if (id < 0) break
                val len = readSize(); if (len < 0) break
                val childEnd = pos + len
                when (id) {
                    ID_INFO -> scaleNs = parseInfo(childEnd, scaleNs)
                    ID_TRACKS -> parseTracks(childEnd, tracks)
                    ID_CLUSTER -> if (tracks.isNotEmpty()) parseCluster(childEnd, tracks, scaleNs, cues)
                }
                skipTo(childEnd)
            }
            return tracks.entries.mapNotNull { (num, track) ->
                val list = cues[num]?.sortedBy { it.startMs }?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val vtt = VttWriter.build(list.map { VttWriter.TimedCue(it.startMs, it.endMs, it.text) })
                Subtitle(track.language, track.name, vtt)
            }
        }

        private fun parseInfo(end: Long, current: Long): Long {
            var scale = current
            while (pos < end) {
                val id = readId(); if (id < 0) break
                val len = readSize(); if (len < 0) break
                if (id == ID_TIMESTAMP_SCALE) scale = readUInt(len.toInt()) else skipTo(pos + len)
            }
            return scale
        }

        private fun parseTracks(end: Long, out: MutableMap<Long, SubTrack>) {
            while (pos < end) {
                val id = readId(); if (id < 0) break
                val len = readSize(); if (len < 0) break
                val childEnd = pos + len
                if (id == ID_TRACK_ENTRY) parseTrackEntry(childEnd, out)
                skipTo(childEnd)
            }
        }

        private fun parseTrackEntry(end: Long, out: MutableMap<Long, SubTrack>) {
            var number = -1L
            var type = -1L
            var codecId = ""
            var language: String? = null
            var name: String? = null
            while (pos < end) {
                val id = readId(); if (id < 0) break
                val len = readSize(); if (len < 0) break
                val childEnd = pos + len
                when (id) {
                    ID_TRACK_NUMBER -> number = readUInt(len.toInt())
                    ID_TRACK_TYPE -> type = readUInt(len.toInt())
                    ID_CODEC_ID -> codecId = String(readBytes(len.toInt()), Charsets.US_ASCII).trim { it <= ' ' }
                    ID_LANGUAGE, ID_LANGUAGE_BCP47 -> language = String(readBytes(len.toInt()), Charsets.US_ASCII).trim()
                    ID_NAME -> name = String(readBytes(len.toInt()), Charsets.UTF_8).trim()
                }
                skipTo(childEnd)
            }
            if (number >= 0 && type == TRACK_TYPE_SUBTITLE && codecId.isTextSubtitle()) {
                out[number] = SubTrack(
                    codecId,
                    language?.takeIf { it != "und" && it.isNotBlank() },
                    name?.ifBlank { null },
                )
            }
        }

        private fun parseCluster(
            end: Long,
            tracks: Map<Long, SubTrack>,
            scaleNs: Long,
            cues: MutableMap<Long, MutableList<Cue>>,
        ) {
            var clusterTs = 0L
            while (pos < end) {
                val id = readId(); if (id < 0) break
                val len = readSize(); if (len < 0) break
                val childEnd = pos + len
                when (id) {
                    ID_CLUSTER_TIMESTAMP -> clusterTs = readUInt(len.toInt())
                    ID_SIMPLE_BLOCK -> addBlock(readBlock(childEnd, tracks), null, clusterTs, scaleNs, tracks, cues)
                    ID_BLOCK_GROUP -> parseBlockGroup(childEnd, clusterTs, scaleNs, tracks, cues)
                }
                skipTo(childEnd)
            }
        }

        private fun parseBlockGroup(
            end: Long,
            clusterTs: Long,
            scaleNs: Long,
            tracks: Map<Long, SubTrack>,
            cues: MutableMap<Long, MutableList<Cue>>,
        ) {
            var block: RawBlock? = null
            var durationTicks: Long? = null
            while (pos < end) {
                val id = readId(); if (id < 0) break
                val len = readSize(); if (len < 0) break
                val childEnd = pos + len
                when (id) {
                    ID_BLOCK -> block = readBlock(childEnd, tracks)
                    ID_BLOCK_DURATION -> durationTicks = readUInt(len.toInt())
                }
                skipTo(childEnd)
            }
            addBlock(block, durationTicks, clusterTs, scaleNs, tracks, cues)
        }

        /**
         * Reads a (Simple)Block header (track-number vint, int16 relative time, flags), returning the
         * payload ONLY for subtitle tracks; non-subtitle blocks return null so the caller seeks past
         * their (potentially large) payload instead of reading it.
         */
        private fun readBlock(end: Long, tracks: Map<Long, SubTrack>): RawBlock? {
            val trackNumber = readSize(); if (trackNumber < 0) return null
            val hi = readByte(); val lo = readByte()
            if (hi < 0 || lo < 0) return null
            val relative = (((hi shl 8) or lo).toShort()).toInt() // signed 16-bit
            readByte() // flags (lacing ignored — subtitles are unlaced in practice)
            if (trackNumber !in tracks) return null
            val payloadLen = end - pos
            if (payloadLen <= 0 || payloadLen > MAX_PAYLOAD) return null
            return RawBlock(trackNumber, relative, readBytes(payloadLen.toInt()))
        }

        private fun addBlock(
            block: RawBlock?,
            durationTicks: Long?,
            clusterTs: Long,
            scaleNs: Long,
            tracks: Map<Long, SubTrack>,
            cues: MutableMap<Long, MutableList<Cue>>,
        ) {
            block ?: return
            val track = tracks[block.trackNumber] ?: return
            val startMs = (clusterTs + block.relativeTime) * scaleNs / 1_000_000L
            val endMs = startMs + (durationTicks?.let { it * scaleNs / 1_000_000L } ?: DEFAULT_CUE_MS)
            val text = SubtitleText.toPlainCue(track.codecId, block.payload)
            if (text.isNotBlank()) {
                cues.getOrPut(block.trackNumber) { mutableListOf() }
                    .add(Cue(startMs, endMs.coerceAtLeast(startMs + 1), text))
            }
        }
    }

    private fun String.isTextSubtitle(): Boolean =
        this == "S_TEXT/UTF8" || this == "S_TEXT/ASS" || this == "S_TEXT/SSA" || this == "S_TEXT/WEBVTT"
}
