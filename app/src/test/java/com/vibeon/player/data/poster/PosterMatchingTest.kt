package com.vibeon.player.data.poster

import org.junit.Assert.assertEquals
import org.junit.Test

class TitleParserTest {

    @Test fun `language tag after the year`() {
        assertEquals(
            ParsedTitle("Titans", 2026, languages = setOf("ml")),
            TitleParser.parse("Titans 2026 Malayalam.mkv"),
        )
    }

    @Test fun `language tag before the year still yields the year`() {
        assertEquals(
            ParsedTitle("Titans", 2026, languages = setOf("ml")),
            TitleParser.parse("Titans.Malayalam.2026.1080p.WEB-DL.mkv"),
        )
    }

    @Test fun `short language tags inside brackets`() {
        val parsed = TitleParser.parse("Leo (2023) [Tam + Tel + Hin] 1080p.mkv")
        assertEquals("Leo", parsed.title)
        assertEquals(2023, parsed.year)
        assertEquals(setOf("ta", "te", "hi"), parsed.languages)
    }

    @Test fun `a language word leading the title is part of it`() {
        val parsed = TitleParser.parse("English.Vinglish.2012.mkv")
        assertEquals("English Vinglish", parsed.title)
        assertEquals(emptySet<String>(), parsed.languages)
    }

    @Test fun `year in parentheses`() {
        assertEquals(ParsedTitle("Inception", 2010), TitleParser.parse("Inception (2010) [1080p].mkv"))
    }

    @Test fun `plain release name is unchanged`() {
        assertEquals(
            ParsedTitle("The Matrix", 1999),
            TitleParser.parse("The.Matrix.1999.1080p.BluRay.x264-GROUP.mkv"),
        )
    }

    @Test fun `episode keeps show name and picks up language`() {
        val parsed = TitleParser.parse("Kerala.Crime.Files.S02E03.Malayalam.720p.mkv")
        assertEquals(ParsedTitle("Kerala Crime Files", null, isSeries = true, languages = setOf("ml")), parsed)
    }
}

class PosterMatcherTest {

    private fun c(title: String, year: Int?, lang: String = "en", pop: Double = 1.0, original: String? = null) =
        PosterMatcher.Candidate(title, original, year, lang, pop, "/$title-$year.jpg")

    // What TMDB actually returned for "Titans" with year=2026, in its order.
    private val titansResults = listOf(
        c("Clash of the Titans", 2010, pop = 8.3),
        c("Wrath of the Titans", 2012, pop = 6.9),
        c("Titans", 2026, lang = "ml", pop = 2.5, original = "ടൈറ്റൻസ്"),
        c("Path of Titans 4 - DUCK DYNASTY", 2026, pop = 0.3),
    )

    @Test fun `regional film beats a more popular title containing the same word`() {
        val best = PosterMatcher.best(TitleParser.parse("Titans 2026 Malayalam.mkv"), titansResults)
        assertEquals("Titans", best?.title)
        assertEquals(2026, best?.year)
    }

    @Test fun `exact title wins even without year or language`() {
        val best = PosterMatcher.best(TitleParser.parse("Titans.mkv"), titansResults)
        assertEquals("Titans", best?.title)
    }

    @Test fun `year picks between remakes`() {
        val results = listOf(c("Clash of the Titans", 1981, pop = 7.0), c("Clash of the Titans", 2010, pop = 8.3))
        assertEquals(1981, PosterMatcher.best(TitleParser.parse("Clash.of.the.Titans.1981.mkv"), results)?.year)
        assertEquals(2010, PosterMatcher.best(TitleParser.parse("Clash.of.the.Titans.2010.mkv"), results)?.year)
    }

    @Test fun `a dubbed release still matches the original-language film`() {
        val results = listOf(c("Avatar", 2009, lang = "en", pop = 20.0), c("Avatar Hindi Special", 2015, lang = "hi"))
        assertEquals(2009, PosterMatcher.best(TitleParser.parse("Avatar 2009 Hindi.mkv"), results)?.year)
    }

    @Test fun `off-by-one year still matches`() {
        val results = listOf(c("Titans", 2026, lang = "ml"), c("Remember the Titans", 2000, pop = 7.0))
        assertEquals(2026, PosterMatcher.best(TitleParser.parse("Titans 2025.mkv"), results)?.year)
    }

    @Test fun `original-script title counts as an exact match`() {
        val results = listOf(c("Clash of the Titans", 2010, pop = 8.3), c("Titans", 2026, lang = "ml", original = "ടൈറ്റൻസ്"))
        assertEquals(2026, PosterMatcher.best(ParsedTitle("ടൈറ്റൻസ്", null), results)?.year)
    }

    @Test fun `no shared words falls back to TMDB's first result`() {
        val results = listOf(c("Dilwale Dulhania Le Jayenge", 1995), c("Something Else", 1995))
        assertEquals("Dilwale Dulhania Le Jayenge", PosterMatcher.best(ParsedTitle("DDLJ", 1995), results)?.title)
    }
}
