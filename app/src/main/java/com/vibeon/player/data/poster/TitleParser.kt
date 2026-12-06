package com.vibeon.player.data.poster

/**
 * A title cleaned from a filename, plus an optional release year. [isSeries] is true when an episode
 * marker (SxxExx / NxNN) was detected, signalling the caller to query TMDB's TV endpoint instead of
 * the movie one. [languages] holds the ISO 639-1 codes of any language tags in the name
 * ("Malayalam", "Tam", …) — a strong hint for regional releases whose titles collide with
 * better-known films.
 */
data class ParsedTitle(
    val title: String,
    val year: Int?,
    val isSeries: Boolean = false,
    val languages: Set<String> = emptySet(),
)

/**
 * Best-effort cleanup of a messy release filename into a searchable title + year.
 *
 * e.g. `The.Matrix.1999.1080p.BluRay.x264-GROUP.mkv` -> ParsedTitle("The Matrix", 1999)
 *      `Inception (2010) [1080p].mkv`                 -> ParsedTitle("Inception", 2010)
 *      `Show.Name.S01E02.1080p.WEB.mkv`              -> ParsedTitle("Show Name", null, isSeries = true)
 *      `Titans 2026 Malayalam.mkv`                    -> ParsedTitle("Titans", 2026, languages = {"ml"})
 */
object TitleParser {

    // Common release/quality tags that signal "everything after here is metadata, not title".
    private val NOISE = setOf(
        "1080p", "720p", "2160p", "480p", "4k", "uhd", "hd",
        "bluray", "blu-ray", "brrip", "bdrip", "webrip", "web-dl", "webdl", "web",
        "hdrip", "dvdrip", "dvdscr", "hdtv", "cam", "ts", "remux",
        "x264", "x265", "h264", "h265", "hevc", "avc", "xvid", "divx",
        "aac", "ac3", "dts", "truehd", "atmos", "ddp5", "dd5", "mp3",
        "10bit", "8bit", "hdr", "sdr", "proper", "repack", "extended", "unrated",
        "imax", "remastered",
    )

    private val YEAR = Regex("""(19|20)\d{2}""")
    private val EXT = Regex("""\.[a-z0-9]{2,4}$""", RegexOption.IGNORE_CASE)

    // An episode marker (S01E02 / s1 e2 / 1x02); everything from here on is episode metadata, not title.
    private val EPISODE = Regex("""(?i)\bs\d{1,2}\s*e\d{1,3}\b|\b\d{1,2}x\d{1,3}\b""")

    /**
     * Language words seen in release names → TMDB's `original_language` code. Full names may also
     * end the title ("Titans Malayalam 2026"); the short forms are only trusted outside the title,
     * where they can't be mistaken for a word of it.
     */
    private val LANGUAGE_NAMES = mapOf(
        "malayalam" to "ml", "tamil" to "ta", "telugu" to "te", "kannada" to "kn",
        "hindi" to "hi", "bengali" to "bn", "marathi" to "mr", "punjabi" to "pa",
        "gujarati" to "gu", "english" to "en", "korean" to "ko", "japanese" to "ja",
        "chinese" to "zh", "mandarin" to "zh", "cantonese" to "cn", "spanish" to "es",
        "french" to "fr", "german" to "de", "italian" to "it", "russian" to "ru",
        "thai" to "th", "turkish" to "tr", "arabic" to "ar", "portuguese" to "pt",
        "indonesian" to "id",
    )
    private val LANGUAGE_SHORT = mapOf(
        "mal" to "ml", "tam" to "ta", "tel" to "te", "kan" to "kn", "hin" to "hi", "eng" to "en",
    )

    private val BRACKETED = Regex("""[\[(]([^\])]*)[\])]""")
    private val SEPARATORS = Regex("""[._\-]+""")
    private val WHITESPACE = Regex("""\s+""")

    fun parse(fileName: String): ParsedTitle {
        // Drop extension, drop bracketed groups, normalise separators to spaces. Bracket contents
        // are kept aside: "[Tam + Mal]" carries language tags even though it isn't title.
        var s = fileName.replace(EXT, "")
        val bracketWords = BRACKETED.findAll(s)
            .flatMap { it.groupValues[1].replace(SEPARATORS, " ").split(WHITESPACE) }
            .toList()
        s = s.replace(BRACKETED, " ")
        s = s.replace(SEPARATORS, " ")

        // TV episode: the show name is everything before the marker; a year there (rare) is the
        // first-air year. Searching by name alone is what TMDB's /search/tv expects.
        EPISODE.find(s)?.let { marker ->
            val before = s.substring(0, marker.range.first)
            val year = YEAR.find(before)?.value?.toIntOrNull()
            val name = before.replace(YEAR, "").replace(WHITESPACE, " ").trim()
            val after = s.substring(marker.range.last + 1).split(WHITESPACE)
            return ParsedTitle(
                name.ifBlank { fileName }, year, isSeries = true,
                languages = languagesIn(after + bracketWords),
            )
        }

        val tokens = s.split(WHITESPACE).filter { it.isNotBlank() }

        // Find the first year token; the title is everything before it. Also strip any noise tag.
        var year: Int? = null
        val titleTokens = mutableListOf<String>()
        for (token in tokens) {
            val lower = token.lowercase()
            if (year == null && token.matches(YEAR) && titleTokens.isNotEmpty()) {
                year = token.toInt()
                break
            }
            if (lower in NOISE) break
            // "Titans Malayalam 2026": a language name after the first word ends the title.
            if (lower in LANGUAGE_NAMES && titleTokens.isNotEmpty()) break
            titleTokens.add(token)
        }

        val title = titleTokens.joinToString(" ").trim()
        val rest = tokens.drop(titleTokens.size)
        // A language tag can sit before the year ("Titans Malayalam 2026"); look past it.
        if (year == null) {
            year = rest.firstOrNull { it.lowercase() !in LANGUAGE_NAMES }
                ?.takeIf { it.matches(YEAR) }
                ?.toInt()
        }
        // "Inception (2010) [1080p]": the year was in brackets, which were set aside above.
        if (year == null) year = bracketWords.firstOrNull { it.matches(YEAR) }?.toInt()
        return ParsedTitle(
            if (title.isNotEmpty()) title else fileName,
            year,
            languages = languagesIn(rest + bracketWords),
        )
    }

    /** Language codes named by [words] (full names or the common short forms). */
    private fun languagesIn(words: List<String>): Set<String> =
        words.mapNotNullTo(LinkedHashSet()) { word ->
            val lower = word.lowercase()
            LANGUAGE_NAMES[lower] ?: LANGUAGE_SHORT[lower]
        }
}
