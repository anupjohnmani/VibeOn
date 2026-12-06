package com.vibeon.player.data.poster

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Finds TMDB posters for media-server items that arrive without artwork, by parsing the item's
 * title the same way local filenames are parsed ([TitleParser]).
 *
 * Results — misses included, failed requests not — are cached for the life of the process, keyed by the parsed title,
 * so re-opening a folder is instant and every episode of one show shares a single lookup.
 */
object RemotePosterResolver {

    private val tmdb = TmdbService()

    /** Parsed title → poster URL, or [NO_MATCH] once TMDB has nothing for it. */
    private val cache = ConcurrentHashMap<ParsedTitle, String>()

    /** A few lookups at a time — quick for a big folder without tripping TMDB's rate limit. */
    private val gate = Semaphore(MAX_PARALLEL_LOOKUPS)

    private const val NO_MATCH = ""
    private const val MAX_PARALLEL_LOOKUPS = 4

    val isEnabled: Boolean get() = tmdb.isEnabled

    /** Poster URL for an item titled [title], or null when TMDB has no match (or isn't configured). */
    suspend fun posterFor(title: String): String? {
        if (!tmdb.isEnabled) return null
        val parsed = TitleParser.parse(title)
        cache[parsed]?.let { return it.ifEmpty { null } }
        return gate.withPermit {
            // Another lookup for the same title may have finished while this one waited.
            cache[parsed]?.let { return@withPermit it.ifEmpty { null } }
            val url = tmdb.searchPoster(parsed).getOrElse { return@withPermit null }
            cache[parsed] = url ?: NO_MATCH
            url
        }
    }
}
