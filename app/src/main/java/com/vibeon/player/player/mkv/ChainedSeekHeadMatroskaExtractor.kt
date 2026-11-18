package com.vibeon.player.player.mkv

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.DataReader
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.SubtitleParser
import java.io.FileInputStream
import java.nio.ByteBuffer

/**
 * A [MatroskaExtractor] that can still seek in MKVs whose Cues are only reachable through a chain
 * of SeekHeads (see [MkvCuesLocator]).
 *
 * It watches the SeekHead entries the base extractor reads. If the first Cluster starts and no Cues
 * entry or element has been seen, it looks the Cues up via [MkvCuesLocator] and hands the result to
 * the base extractor as one synthetic SeekHead entry, through the same protected hooks the EBML
 * reader uses. The base extractor then loads the Cues as usual and builds a normal seek map.
 * Files that list their Cues normally never reach the lookup.
 */
@UnstableApi
internal class ChainedSeekHeadMatroskaExtractor(
    subtitleParserFactory: SubtitleParser.Factory,
    flags: Int,
    private val context: Context,
    private val uri: Uri,
) : MatroskaExtractor(subtitleParserFactory, flags) {

    private var cuesKnown = false
    private var lookupDone = false

    override fun binaryElement(id: Int, contentSize: Int, input: ExtractorInput) {
        if (id != ID_SEEK_ID || contentSize !in 1..4) {
            super.binaryElement(id, contentSize, input)
            return
        }
        val bytes = ByteArray(contentSize)
        input.readFully(bytes, 0, contentSize)
        val seekId = bytes.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }
        if (seekId == ID_CUES.toLong()) cuesKnown = true
        super.binaryElement(id, contentSize, bytes.asExtractorInput())
    }

    override fun startMasterElement(id: Int, contentPosition: Long, contentSize: Long) {
        if (id == ID_CUES) cuesKnown = true
        if (id == ID_CLUSTER && !cuesKnown && !lookupDone) {
            lookupDone = true
            val cuesPosition = locateCues()
            if (cuesPosition != null) {
                Log.i(TAG, "Cues found via SeekHead chain at segment offset $cuesPosition")
                // A synthetic SeekHead entry: Seek { SeekID = Cues, SeekPosition = cuesPosition }.
                super.startMasterElement(ID_SEEK, C_UNSET, C_UNSET)
                super.binaryElement(ID_SEEK_ID, 4, CUES_ID_BYTES.asExtractorInput())
                super.integerElement(ID_SEEK_POSITION, cuesPosition)
                super.endMasterElement(ID_SEEK)
                cuesKnown = true
            }
        }
        super.startMasterElement(id, contentPosition, contentSize)
    }

    /** Runs on the loader thread, so blocking file reads are fine here. */
    private fun locateCues(): Long? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val length = pfd.statSize
            if (length <= 0) return@use null
            FileInputStream(pfd.fileDescriptor).channel.use { channel ->
                MkvCuesLocator.locate(
                    reader = { position, buffer, len ->
                        channel.read(ByteBuffer.wrap(buffer, 0, len), position)
                    },
                    fileLength = length,
                )
            }
        }
    }.onFailure { Log.w(TAG, "SeekHead chain lookup failed", it) }.getOrNull()

    private fun ByteArray.asExtractorInput(): ExtractorInput {
        val data = this
        val reader = object : DataReader {
            private var offset = 0
            override fun read(buffer: ByteArray, off: Int, length: Int): Int {
                if (offset >= data.size) return C_RESULT_END_OF_INPUT
                val n = minOf(length, data.size - offset)
                data.copyInto(buffer, off, offset, offset + n)
                offset += n
                return n
            }
        }
        return DefaultExtractorInput(reader, 0L, data.size.toLong())
    }

    private companion object {
        const val TAG = "ChainedSeekHeadMkv"
        // Matroska element IDs (private in MatroskaExtractor).
        const val ID_SEEK = 0x4DBB
        const val ID_SEEK_ID = 0x53AB
        const val ID_SEEK_POSITION = 0x53AC
        const val ID_CUES = 0x1C53BB6B
        const val ID_CLUSTER = 0x1F43B675
        val CUES_ID_BYTES = byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)
        const val C_UNSET = -1L
        const val C_RESULT_END_OF_INPUT = -1
    }
}
