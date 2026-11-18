package com.vibeon.player.player.mkv

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser

/**
 * Wraps a [DefaultExtractorsFactory] and, for local files, swaps its [MatroskaExtractor] for a
 * [ChainedSeekHeadMatroskaExtractor] so MKVs with chained SeekHeads stay seekable.
 *
 * The subtitle settings ExoPlayer pushes into the factory are forwarded to [delegate] and mirrored
 * here so the replacement extractor is built exactly as the default one would be (matching
 * [DefaultExtractorsFactory]'s defaults and its Matroska flags of 0).
 */
@UnstableApi
class SeekableMkvExtractorsFactory(
    context: Context,
    private val delegate: DefaultExtractorsFactory,
) : ExtractorsFactory {

    private val appContext = context.applicationContext
    private var subtitleParserFactory: SubtitleParser.Factory = DefaultSubtitleParserFactory()
    private var textTrackTranscodingEnabled = true

    override fun experimentalSetTextTrackTranscodingEnabled(enabled: Boolean): ExtractorsFactory {
        textTrackTranscodingEnabled = enabled
        delegate.experimentalSetTextTrackTranscodingEnabled(enabled)
        return this
    }

    override fun setSubtitleParserFactory(factory: SubtitleParser.Factory): ExtractorsFactory {
        subtitleParserFactory = factory
        delegate.setSubtitleParserFactory(factory)
        return this
    }

    override fun createExtractors(): Array<Extractor> = delegate.createExtractors()

    override fun createExtractors(
        uri: Uri,
        responseHeaders: Map<String, List<String>>,
    ): Array<Extractor> {
        val extractors = delegate.createExtractors(uri, responseHeaders)
        if (uri.scheme != ContentResolver.SCHEME_CONTENT && uri.scheme != ContentResolver.SCHEME_FILE) {
            return extractors
        }
        val flags = if (textTrackTranscodingEnabled) 0 else MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA
        return Array(extractors.size) { i ->
            val e = extractors[i]
            if (e.javaClass == MatroskaExtractor::class.java) {
                ChainedSeekHeadMatroskaExtractor(subtitleParserFactory, flags, appContext, uri)
            } else {
                e
            }
        }
    }
}
