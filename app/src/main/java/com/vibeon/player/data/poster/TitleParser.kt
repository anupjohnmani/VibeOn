package com.vibeon.player.data.poster

/**
 * A title cleaned from a filename, plus an optional release year. [isSeries] is true when an episode
 * marker (SxxExx / NxNN) was detected, signalling the caller to query TMDB's TV endpoint instead of
 * the movie one.
 */
data class ParsedTitle(val title: String, val year: Int?, val isSeries: Boolean = false)

/**
 * Best-effort cleanup of a messy release filename into a searchable title + year.
 *
 * e.g. `The.Matrix.1999.1080p.BluRay.x264-GROUP.mkv` -> ParsedTitle("The Matrix", 1999)
 *      `Inception (2010) [1080p].mkv`                 -> ParsedTitle("Inception", 2010)
 *      `Show.Name.S01E02.1080p.WEB.mkv`              -> ParsedTitle("Show Name", null, isSeries = true)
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

    fun parse(fileName: String): ParsedTitle {
        // Drop extension, drop bracketed groups, normalise separators to spaces.
        var s = fileName.replace(EXT, "")
        s = s.replace(Regex("""[\[(][^\])]*[\])]"""), " ")
        s = s.replace(Regex("""[._\-]+"""), " ")

        // TV episode: the show name is everything before the marker; a year there (rare) is the
        // first-air year. Searching by name alone is what TMDB's /search/tv expects.
        EPISODE.find(s)?.let { marker ->
            val before = s.substring(0, marker.range.first)
            val year = YEAR.find(before)?.value?.toIntOrNull()
            val name = before.replace(YEAR, "").replace(Regex("""\s+"""), " ").trim()
            return ParsedTitle(name.ifBlank { fileName }, year, isSeries = true)
        }

        val tokens = s.split(Regex("""\s+""")).filter { it.isNotBlank() }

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
            titleTokens.add(token)
        }

        val title = titleTokens.joinToString(" ").trim()
        return ParsedTitle(if (title.isNotEmpty()) title else fileName, year)
    }
}
