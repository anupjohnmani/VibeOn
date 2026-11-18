package com.vibeon.player.player.mkv

/**
 * Finds a Matroska file's Cues (seek index) by following its chain of SeekHead elements.
 *
 * Media3's `MatroskaExtractor` only honours a Cues entry listed in the SeekHead(s) it meets while
 * reading linearly from the start. Some muxers instead write a short SeekHead at the start that
 * points to another SeekHead (often at the end of the file), which may point to yet another, with
 * the Cues listed only at the end of that chain. Media3 never follows those links and treats the
 * file as unseekable. This locator walks the chain with a handful of small random-access reads.
 */
internal object MkvCuesLocator {

    /** Random access into the file: fill [buffer] from [position]; returns bytes read, or -1 at EOF. */
    fun interface Reader {
        fun read(position: Long, buffer: ByteArray, length: Int): Int
    }

    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEK_HEAD = 0x114D9B74L
    private const val ID_SEEK = 0x4DBBL
    private const val ID_SEEK_ID = 0x53ABL
    private const val ID_SEEK_POSITION = 0x53ACL
    private const val ID_CUES = 0x1C53BB6BL
    private const val ID_CLUSTER = 0x1F43B675L

    private const val MAX_SEEK_HEADS = 16
    private const val MAX_LEVEL1_SCAN = 64
    private const val MAX_SEEK_HEAD_BYTES = 64 * 1024

    private class Header(val id: Long, val dataPosition: Long, val size: Long?)

    /**
     * Returns the Cues position relative to the start of the Segment's data (the form a SeekHead
     * `SeekPosition` uses), or null when there is no SeekHead chain leading to a Cues element.
     * Never throws on malformed input; any parse problem yields null.
     */
    fun locate(reader: Reader, fileLength: Long): Long? = runCatching {
        val ebml = readHeader(reader, 0L, fileLength) ?: return null
        if (ebml.id != ID_EBML || ebml.size == null) return null
        val segment = readHeader(reader, ebml.dataPosition + ebml.size, fileLength) ?: return null
        if (segment.id != ID_SEGMENT) return null
        val segmentStart = segment.dataPosition

        // SeekHeads met before the first Cluster: the ones Media3 itself reads.
        val queue = ArrayDeque<Long>()
        var pos = segmentStart
        var scanned = 0
        while (scanned++ < MAX_LEVEL1_SCAN) {
            val h = readHeader(reader, pos, fileLength) ?: break
            if (h.id == ID_CLUSTER) break
            if (h.id == ID_CUES) return null // Cues before the first Cluster: Media3 handles it.
            if (h.id == ID_SEEK_HEAD) queue.addLast(pos)
            pos = h.dataPosition + (h.size ?: break)
        }
        followChain(reader, fileLength, segmentStart, queue)
    }.getOrNull()

    private fun followChain(
        reader: Reader,
        fileLength: Long,
        segmentStart: Long,
        queue: ArrayDeque<Long>,
    ): Long? {
        val visited = HashSet<Long>()
        while (queue.isNotEmpty() && visited.size < MAX_SEEK_HEADS) {
            val at = queue.removeFirst()
            if (!visited.add(at)) continue
            val head = readHeader(reader, at, fileLength) ?: continue
            val size = head.size ?: continue
            if (head.id != ID_SEEK_HEAD || size > MAX_SEEK_HEAD_BYTES) continue
            val data = readExactly(reader, head.dataPosition, size.toInt()) ?: continue
            for ((targetId, relative) in parseSeekEntries(data)) {
                val absolute = segmentStart + relative
                if (absolute < 0 || absolute >= fileLength) continue
                when (targetId) {
                    // Confirm a real Cues element sits there before trusting the entry.
                    ID_CUES -> if (readHeader(reader, absolute, fileLength)?.id == ID_CUES) return relative
                    ID_SEEK_HEAD -> queue.addLast(absolute)
                }
            }
        }
        return null
    }

    /** Parses the Seek entries of a SeekHead's content into (SeekID, SeekPosition) pairs. */
    private fun parseSeekEntries(data: ByteArray): List<Pair<Long, Long>> {
        val out = mutableListOf<Pair<Long, Long>>()
        var p = 0
        while (p < data.size) {
            val (id, idLen) = readVint(data, p, stripMarker = false) ?: break
            val (size, sizeLen) = readVint(data, p + idLen, stripMarker = true) ?: break
            val start = p + idLen + sizeLen
            val end = start + size
            if (size < 0 || end > data.size) break
            if (id == ID_SEEK) {
                var targetId: Long? = null
                var position: Long? = null
                var q = start
                while (q < end) {
                    val (cid, cidLen) = readVint(data, q, stripMarker = false) ?: break
                    val (csize, csizeLen) = readVint(data, q + cidLen, stripMarker = true) ?: break
                    val cstart = q + cidLen + csizeLen
                    if (csize < 0 || cstart + csize > end || csize > 8) break
                    val value = (0 until csize.toInt())
                        .fold(0L) { acc, i -> (acc shl 8) or (data[cstart + i].toLong() and 0xFF) }
                    when (cid) {
                        ID_SEEK_ID -> targetId = value
                        ID_SEEK_POSITION -> position = value
                    }
                    q = cstart + csize.toInt()
                }
                if (targetId != null && position != null) out += targetId to position
            }
            p = end.toInt()
        }
        return out
    }

    /** Reads the element header (ID + size) at [position]; size is null when "unknown". */
    private fun readHeader(reader: Reader, position: Long, fileLength: Long): Header? {
        if (position < 0 || position >= fileLength) return null
        val buf = ByteArray(16)
        val n = reader.read(position, buf, minOf(16L, fileLength - position).toInt())
        if (n <= 0) return null
        val bytes = if (n < 16) buf.copyOf(n) else buf
        val (id, idLen) = readVint(bytes, 0, stripMarker = false) ?: return null
        val sizeLen = vintLength(bytes, idLen) ?: return null
        val (size, _) = readVint(bytes, idLen, stripMarker = true) ?: return null
        val unknown = size == (1L shl (7 * sizeLen)) - 1
        return Header(id, position + idLen + sizeLen, if (unknown) null else size)
    }

    private fun vintLength(b: ByteArray, p: Int): Int? {
        if (p >= b.size) return null
        val first = b[p].toInt() and 0xFF
        for (len in 1..8) if (first and (0x80 ushr (len - 1)) != 0) return len
        return null
    }

    /** Reads an EBML variable-length integer at [p]; returns (value, byteLength). */
    private fun readVint(b: ByteArray, p: Int, stripMarker: Boolean): Pair<Long, Int>? {
        val len = vintLength(b, p) ?: return null
        if (p + len > b.size) return null
        val first = b[p].toInt() and 0xFF
        var value = (if (stripMarker) first and (0xFF ushr len) else first).toLong()
        for (i in 1 until len) value = (value shl 8) or (b[p + i].toLong() and 0xFF)
        return value to len
    }

    private fun readExactly(reader: Reader, position: Long, length: Int): ByteArray? {
        val buf = ByteArray(length)
        var done = 0
        while (done < length) {
            val chunk = ByteArray(length - done)
            val n = reader.read(position + done, chunk, chunk.size)
            if (n <= 0) return null
            chunk.copyInto(buf, done, 0, n)
            done += n
        }
        return buf
    }
}
