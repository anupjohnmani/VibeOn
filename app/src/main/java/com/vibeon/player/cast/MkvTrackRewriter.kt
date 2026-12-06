package com.vibeon.player.cast

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.CRC32

/** Bytes that replace the file's content starting at [offset] (same length, so no offsets move). */
class ByteRangePatch(val offset: Long, val bytes: ByteArray) {
    val end: Long get() = offset + bytes.size
}

/**
 * Makes a DLNA TV play a chosen audio track of a Matroska file.
 *
 * DLNA has no "select audio track" command; a TV plays whichever track the file's header marks as
 * its default. So, while streaming the file to the TV, we rewrite the `Tracks` header **in place,
 * at exactly the same size** (Cues, cluster offsets and HTTP Range maths stay valid):
 *  1. the chosen audio `TrackEntry` is moved to the first audio slot (a permutation of siblings);
 *  2. `FlagDefault` is set on it and cleared on the other audio tracks. A missing flag (which
 *     implicitly means "default") is inserted by trimming 3 bytes from that entry's `Name`, or by
 *     taking them from an EBML `Void`;
 *  3. when [HIDE_OTHER_AUDIO] is on, the other audio tracks are re-typed as metadata, so the TV
 *     sees a single audio track.
 * Any `CRC-32` elements covering the edited bytes are recomputed.
 */
object MkvTrackRewriter {

    /** Re-type non-selected audio tracks as metadata (strongest hint; see class doc step 3). */
    private const val HIDE_OTHER_AUDIO = true

    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEK_HEAD = 0x114D9B74L
    private const val ID_SEEK = 0x4DBBL
    private const val ID_SEEK_ID = 0x53ABL
    private const val ID_SEEK_POSITION = 0x53ACL
    private const val ID_TRACKS = 0x1654AE6BL
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_TRACK_ENTRY = 0xAEL
    private const val ID_TRACK_NUMBER = 0xD7L
    private const val ID_TRACK_TYPE = 0x83L
    private const val ID_FLAG_DEFAULT = 0x88L
    private const val ID_NAME = 0x536EL
    private const val ID_VOID = 0xECL
    private const val ID_CRC32 = 0xBFL

    private const val TYPE_AUDIO = 2L
    private const val TYPE_METADATA = 0x21
    private const val MAX_TRACKS_SIZE = 4L * 1024 * 1024
    private const val MAX_TOP_LEVEL_SCAN = 64

    /** An EBML element: [start] = first ID byte, [dataStart]..[end] = payload (absolute offsets). */
    private class Element(val id: Long, val start: Long, val dataStart: Long, val end: Long)

    private class TrackInfo(val element: Element, val number: Long, val type: Long)

    /** Matroska track numbers of the audio tracks, in header order; empty if not a readable MKV. */
    fun audioTrackNumbers(context: Context, uri: Uri): List<Long> = runCatching {
        open(context, uri).use { ch -> readTracks(ch)?.second?.filter { it.type == TYPE_AUDIO }?.map { it.number } }
    }.getOrNull().orEmpty()

    /**
     * Builds the header patch that makes [chosenTrackNumber] the file's only/first default audio
     * track, or null when the file isn't a readable MKV, has fewer than two audio tracks, or the
     * edit can't be made without changing the header's size.
     */
    fun buildAudioPatch(context: Context, uri: Uri, chosenTrackNumber: Long): ByteRangePatch? = runCatching {
        open(context, uri).use { ch -> buildPatch(ch, chosenTrackNumber) }
    }.getOrNull()

    private fun buildPatch(ch: FileChannel, chosen: Long): ByteRangePatch? {
        val (tracks, entries) = readTracks(ch) ?: return null
        val audio = entries.filter { it.type == TYPE_AUDIO }
        if (audio.size < 2 || audio.none { it.number == chosen }) return null

        val base = tracks.dataStart
        val body = readBytes(ch, base, (tracks.end - base).toInt())

        // Rewrite each audio entry (same size), keyed by its original position.
        val rewritten = HashMap<Long, ByteArray>()
        for (t in audio) {
            val e = t.element
            val raw = body.copyOfRange((e.start - base).toInt(), (e.end - base).toInt())
            rewritten[e.start] = rewriteEntry(raw, isChosen = t.number == chosen) ?: return null
        }

        // Permute: the chosen entry takes the first audio slot, the others follow in order.
        val order = listOf(audio.first { it.number == chosen }) + audio.filter { it.number != chosen }
        val out = body.copyOf()
        val sizes = audio.map { it.element.end - it.element.start }
        when {
            // Back-to-back entries: rewrite the span they occupy in the new order (any sizes).
            audio.zipWithNext().all { (a, b) -> a.element.end == b.element.start } -> {
                var cursor = (audio.first().element.start - base).toInt()
                for (t in order) {
                    val bytes = rewritten.getValue(t.element.start)
                    System.arraycopy(bytes, 0, out, cursor, bytes.size)
                    cursor += bytes.size
                }
            }
            // Scattered but equal-sized: swap into each other's slots.
            sizes.distinct().size == 1 -> audio.zip(order).forEach { (slot, t) ->
                val bytes = rewritten.getValue(t.element.start)
                System.arraycopy(bytes, 0, out, (slot.element.start - base).toInt(), bytes.size)
            }
            // Otherwise keep positions; the flag/type edits alone still steer the TV.
            else -> for (t in audio) {
                val bytes = rewritten.getValue(t.element.start)
                System.arraycopy(bytes, 0, out, (t.element.start - base).toInt(), bytes.size)
            }
        }

        // Recompute a Tracks-level CRC-32 if present (it covers every other child of Tracks).
        recomputeCrc(out, 0, out.size)
        return ByteRangePatch(base, out)
    }

    /**
     * Rewrites one TrackEntry (bytes including its own ID + size header) at the same length: sets
     * FlagDefault to [isChosen] and, for non-chosen tracks, optionally re-types them as metadata.
     */
    private fun rewriteEntry(raw: ByteArray, isChosen: Boolean): ByteArray? {
        val dataStart = payloadStart(raw) ?: return null
        val children = children(raw, dataStart, raw.size)
        var out = raw.copyOf()

        val flag = children.firstOrNull { it.id == ID_FLAG_DEFAULT }
        when {
            flag != null -> setUint(out, flag, if (isChosen) 1 else 0)
            isChosen -> Unit // absent == default 1
            else -> {
                val inserted = insertFlagDefaultZero(out, dataStart, children)
                // No room to add the flag: re-typing (below) still hides the track from the TV.
                if (inserted != null) out = inserted else if (!HIDE_OTHER_AUDIO) return null
            }
        }
        if (!isChosen && HIDE_OTHER_AUDIO) {
            val type = children(out, dataStart, out.size).firstOrNull { it.id == ID_TRACK_TYPE } ?: return null
            setUint(out, type, TYPE_METADATA.toLong())
        }
        recomputeCrc(out, dataStart, out.size)
        return out
    }

    /**
     * Inserts `FlagDefault = 0` (3 bytes: 88 81 00) into an entry without changing its size, by
     * shrinking a `Void` or the `Name` string by 3 bytes. Returns null when neither is possible.
     */
    private fun insertFlagDefaultZero(raw: ByteArray, dataStart: Int, children: List<Element>): ByteArray? {
        val flag = byteArrayOf(0x88.toByte(), 0x81.toByte(), 0x00)
        val donor = children.firstOrNull { it.id == ID_VOID && voidCanGive(it) }
            ?: children.firstOrNull { it.id == ID_NAME && (it.end - it.dataStart) >= 3 }
            ?: return null
        val bos = ByteArrayOutputStream(raw.size)
        bos.write(raw, 0, dataStart)
        for (c in children) {
            val s = c.start.toInt(); val e = c.end.toInt()
            if (c !== donor) { bos.write(raw, s, e - s); continue }
            if (c.id == ID_VOID) {
                val total = e - s
                bos.write(flag)
                if (total > 3) bos.write(voidElement(total - 3))
            } else {
                val sizeLen = (c.dataStart - s).toInt() - 2 // Name ID is 2 bytes
                val newLen = (e - c.dataStart.toInt()) - 3
                bos.write(raw, s, 2)
                bos.write(encodeSize(newLen.toLong(), sizeLen))
                bos.write(trimUtf8(raw.copyOfRange(c.dataStart.toInt(), c.dataStart.toInt() + newLen)))
                bos.write(flag)
            }
        }
        val out = bos.toByteArray()
        return out.takeIf { it.size == raw.size }
    }

    /** A Void can lend 3 bytes if what's left is empty or still a valid (>= 2 byte) Void. */
    private fun voidCanGive(v: Element): Boolean {
        val total = v.end - v.start
        return total == 3L || total >= 5L
    }

    private fun voidElement(total: Int): ByteArray {
        // ID (1) + 1-byte size + payload, or ID + 8-byte size for large voids.
        return if (total - 2 <= 126) {
            byteArrayOf(0xEC.toByte(), (0x80 or (total - 2)).toByte()) + ByteArray(total - 2)
        } else {
            byteArrayOf(0xEC.toByte()) + encodeSize((total - 9).toLong(), 8) + ByteArray(total - 9)
        }
    }

    /** Keeps the byte count but replaces a trailing partial UTF-8 sequence with spaces. */
    private fun trimUtf8(bytes: ByteArray): ByteArray {
        var i = bytes.size - 1
        var cont = 0
        while (i >= 0 && (bytes[i].toInt() and 0xC0) == 0x80) { cont++; i-- }
        if (i >= 0) {
            val lead = bytes[i].toInt() and 0xFF
            val need = when { lead >= 0xF0 -> 3; lead >= 0xE0 -> 2; lead >= 0xC0 -> 1; else -> 0 }
            if (need != cont) for (k in i until bytes.size) bytes[k] = ' '.code.toByte()
        }
        return bytes
    }

    // ---- CRC ------------------------------------------------------------------------------------

    /** If the element body in [buf] [from, to) has a CRC-32 child, recomputes it over the rest. */
    private fun recomputeCrc(buf: ByteArray, from: Int, to: Int) {
        val kids = children(buf, from, to)
        val crcEl = kids.firstOrNull { it.id == ID_CRC32 && it.end - it.dataStart == 4L } ?: return
        val crc = CRC32()
        for (k in kids) if (k !== crcEl) crc.update(buf, k.start.toInt(), (k.end - k.start).toInt())
        val v = crc.value
        val p = crcEl.dataStart.toInt()
        for (i in 0 until 4) buf[p + i] = ((v ushr (8 * i)) and 0xFF).toByte() // little-endian
    }

    // ---- Locating Tracks ------------------------------------------------------------------------

    /** Returns the Tracks element and its entries, or null when not found. */
    private fun readTracks(ch: FileChannel): Pair<Element, List<TrackInfo>>? {
        val size = ch.size()
        val ebml = readElementAt(ch, 0, size) ?: return null
        if (ebml.id != ID_EBML) return null
        val segment = readElementAt(ch, ebml.end, size) ?: return null
        if (segment.id != ID_SEGMENT) return null
        val segEnd = segment.end.coerceAtMost(size)

        var tracks: Element? = null
        var seekTracksPos: Long? = null
        var pos = segment.dataStart
        var scanned = 0
        while (pos < segEnd && scanned++ < MAX_TOP_LEVEL_SCAN) {
            val el = readElementAt(ch, pos, segEnd) ?: break
            when (el.id) {
                ID_TRACKS -> { tracks = el; break }
                ID_SEEK_HEAD -> if (seekTracksPos == null) {
                    seekTracksPos = seekPositionOf(ch, el, ID_TRACKS)?.let { segment.dataStart + it }
                }
                ID_CLUSTER -> break
            }
            if (el.end <= pos) break
            pos = el.end
        }
        if (tracks == null && seekTracksPos != null) {
            tracks = readElementAt(ch, seekTracksPos, segEnd)?.takeIf { it.id == ID_TRACKS }
        }
        val t = tracks ?: return null
        if (t.end - t.dataStart > MAX_TRACKS_SIZE || t.end > size) return null

        val body = readBytes(ch, t.dataStart, (t.end - t.dataStart).toInt())
        val entries = children(body, 0, body.size).filter { it.id == ID_TRACK_ENTRY }.mapNotNull { e ->
            val fields = children(body, e.dataStart.toInt(), e.end.toInt())
            val number = fields.firstOrNull { it.id == ID_TRACK_NUMBER }?.let { readUint(body, it) } ?: return@mapNotNull null
            val type = fields.firstOrNull { it.id == ID_TRACK_TYPE }?.let { readUint(body, it) } ?: return@mapNotNull null
            TrackInfo(Element(e.id, t.dataStart + e.start, t.dataStart + e.dataStart, t.dataStart + e.end), number, type)
        }
        return t to entries
    }

    private fun seekPositionOf(ch: FileChannel, seekHead: Element, wantedId: Long): Long? {
        val len = (seekHead.end - seekHead.dataStart).coerceAtMost(64 * 1024).toInt()
        val body = readBytes(ch, seekHead.dataStart, len)
        for (seek in children(body, 0, body.size).filter { it.id == ID_SEEK }) {
            val f = children(body, seek.dataStart.toInt(), seek.end.toInt())
            val id = f.firstOrNull { it.id == ID_SEEK_ID }?.let { readUint(body, it) }
            if (id == wantedId) return f.firstOrNull { it.id == ID_SEEK_POSITION }?.let { readUint(body, it) }
        }
        return null
    }

    // ---- EBML primitives --------------------------------------------------------------------------

    private fun readElementAt(ch: FileChannel, pos: Long, limit: Long): Element? {
        val head = readBytes(ch, pos, 12)
        val (id, idLen) = readId(head, 0) ?: return null
        val (sz, szLen) = readVint(head, idLen) ?: return null
        val dataStart = pos + idLen + szLen
        val end = if (sz < 0) limit else dataStart + sz
        return Element(id, pos, dataStart, end)
    }

    /** Children of [buf] within [from, to); offsets are relative to [buf]. */
    private fun children(buf: ByteArray, from: Int, to: Int): List<Element> {
        val out = mutableListOf<Element>()
        var p = from
        while (p < to) {
            val (id, idLen) = readId(buf, p) ?: break
            val (sz, szLen) = readVint(buf, p + idLen) ?: break
            if (sz < 0) break
            val ds = p + idLen + szLen
            val end = ds + sz
            if (end > to) break
            out += Element(id, p.toLong(), ds.toLong(), end)
            p = end.toInt()
        }
        return out
    }

    /** Offset of the payload of the element whose header starts at [buf][0]. */
    private fun payloadStart(buf: ByteArray): Int? {
        val (_, idLen) = readId(buf, 0) ?: return null
        val (_, szLen) = readVint(buf, idLen) ?: return null
        return idLen + szLen
    }

    private fun readId(buf: ByteArray, p: Int): Pair<Long, Int>? {
        if (p >= buf.size) return null
        val first = buf[p].toInt() and 0xFF
        var len = 1; var mask = 0x80
        while (len <= 4 && first and mask == 0) { mask = mask ushr 1; len++ }
        if (len > 4 || p + len > buf.size) return null
        var v = first.toLong()
        for (i in 1 until len) v = (v shl 8) or (buf[p + i].toLong() and 0xFF)
        return v to len
    }

    /** Size vint; returns -1 as the value for the "unknown size" sentinel. */
    private fun readVint(buf: ByteArray, p: Int): Pair<Long, Int>? {
        if (p >= buf.size) return null
        val first = buf[p].toInt() and 0xFF
        var len = 1; var mask = 0x80
        while (len <= 8 && first and mask == 0) { mask = mask ushr 1; len++ }
        if (len > 8 || p + len > buf.size) return null
        var v = (first and (mask - 1)).toLong()
        var allOnes = v == (mask - 1).toLong()
        for (i in 1 until len) {
            val b = buf[p + i].toLong() and 0xFF
            if (b != 0xFFL) allOnes = false
            v = (v shl 8) or b
        }
        return (if (allOnes) -1L else v) to len
    }

    private fun encodeSize(value: Long, len: Int): ByteArray {
        val out = ByteArray(len)
        var v = value
        for (i in len - 1 downTo 0) { out[i] = (v and 0xFF).toByte(); v = v ushr 8 }
        out[0] = (out[0].toInt() or (0x80 ushr (len - 1))).toByte()
        return out
    }

    private fun readUint(buf: ByteArray, e: Element): Long {
        var v = 0L
        for (i in e.dataStart.toInt() until e.end.toInt()) v = (v shl 8) or (buf[i].toLong() and 0xFF)
        return v
    }

    /** Writes [value] into a uint element's existing payload width (big-endian, zero-padded). */
    private fun setUint(buf: ByteArray, e: Element, value: Long) {
        var v = value
        for (i in e.end.toInt() - 1 downTo e.dataStart.toInt()) { buf[i] = (v and 0xFF).toByte(); v = v ushr 8 }
    }

    private fun readBytes(ch: FileChannel, pos: Long, len: Int): ByteArray {
        val bb = ByteBuffer.allocate(len)
        var p = pos
        while (bb.hasRemaining()) {
            val n = ch.read(bb, p)
            if (n <= 0) break
            p += n
        }
        return bb.array().copyOf(bb.position())
    }

    private fun open(context: Context, uri: Uri): FileChannel = when (uri.scheme) {
        "content" -> {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("Cannot open $uri")
            ParcelFileDescriptor.AutoCloseInputStream(pfd).channel
        }
        else -> FileInputStream(File(requireNotNull(uri.path))).channel
    }
}
