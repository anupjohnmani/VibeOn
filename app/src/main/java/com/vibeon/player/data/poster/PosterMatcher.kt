package com.vibeon.player.data.poster

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.ln

/**
 * Picks the TMDB result that best fits a parsed filename, instead of trusting TMDB's own order.
 *
 * TMDB ranks search hits largely by popularity, so a small regional film loses to a Hollywood title
 * that merely contains the same word ("Titans" → *Clash of the Titans*). Each candidate is scored
 * on how closely its title matches, how close its year is, and whether its original language is one
 * the filename names; popularity only breaks near-ties.
 */
object PosterMatcher {

    /**
     * Bump whenever matching improves: rows resolved by an older version are looked up once more
     * (manual picks excepted) — see [com.vibeon.player.data.db.PosterEntity.resolverVersion].
     */
    const val VERSION = 2

    /** The parts of a TMDB hit (movie or show) that matching looks at. */
    data class Candidate(
        val title: String,
        val originalTitle: String?,
        val year: Int?,
        val originalLanguage: String?,
        val popularity: Double,
        val posterPath: String?,
    )

    /**
     * Best candidate with a poster for [parsed], or null when none has one. When no candidate shares
     * a single word with the title, TMDB's own first pick is kept: it also searches alternative and
     * translated titles, which this scorer can't see.
     */
    fun best(parsed: ParsedTitle, candidates: List<Candidate>): Candidate? {
        val withPoster = candidates.filter { !it.posterPath.isNullOrBlank() }
        return withPoster
            .filter { titleScore(parsed.title, it) > 0 }
            .maxByOrNull { score(parsed, it) }
            ?: withPoster.firstOrNull()
    }

    /** Sorts [candidates] best-first for [parsed]; used to rank the manual "Fix artwork" list. */
    fun <T> rank(parsed: ParsedTitle, candidates: List<T>, toCandidate: (T) -> Candidate): List<T> =
        candidates
            .withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<T>> { score(parsed, toCandidate(it.value)) }
                    .thenBy { it.index },
            )
            .map { it.value }

    fun score(parsed: ParsedTitle, c: Candidate): Double {
        var score = titleScore(parsed.title, c)

        if (parsed.year != null && c.year != null) {
            score += when (abs(parsed.year - c.year)) {
                0 -> 40.0
                1 -> 20.0 // festival vs. general release, or a late-December premiere
                else -> -30.0
            }
        }
        // A tagged language is a bonus, never a penalty: "Avatar 2009 Hindi" is a dub of an
        // English-language film and must still match it.
        if (c.originalLanguage != null && c.originalLanguage in parsed.languages) score += 30.0
        // Near-ties only: log-scaled and capped well below any of the signals above.
        score += minOf(ln(1.0 + c.popularity), 8.0)
        return score
    }

    /**
     * 100 for an exact (normalised) match on the localised or original title; otherwise up to 60 by
     * the share of words the two titles have in common.
     */
    private fun titleScore(query: String, c: Candidate): Double {
        val q = normalise(query)
        if (q.isEmpty()) return 0.0
        return listOfNotNull(c.title, c.originalTitle).maxOf { candidate ->
            val t = normalise(candidate)
            if (t == q) {
                100.0
            } else {
                val qWords = q.split(' ').toSet()
                val tWords = t.split(' ').toSet()
                val shared = (qWords intersect tWords).size
                if (shared == 0) 0.0 else 60.0 * shared / (qWords union tWords).size
            }
        }
    }

    // Marks count as word characters: Indic vowel signs are spacing marks (Mc), not letters.
    private val NON_WORD = Regex("""[^\p{L}\p{M}\p{N}]+""")
    private val DIACRITICS = Regex("""\p{Mn}+""")

    /** Lowercase, accents stripped, "&" read as "and", punctuation collapsed to single spaces. */
    private fun normalise(s: String): String =
        Normalizer.normalize(s.lowercase().replace("&", " and "), Normalizer.Form.NFD)
            .replace(DIACRITICS, "")
            .replace(NON_WORD, " ")
            .trim()
}
