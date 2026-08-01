package com.vibeon.player.data.poster

import android.content.Context
import android.content.SharedPreferences
import com.vibeon.player.data.LocalVideoItem
import com.vibeon.player.data.db.PosterDao
import com.vibeon.player.data.db.PosterEntity
import com.vibeon.player.data.db.VibeOnDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/**
 * Resolves and caches posters for local videos (movies via TMDB's movie search, series episodes via
 * its TV search). Wraps [PosterDao] (the cache) and [TmdbService] (the network lookup).
 * [ensurePosters] is the orchestration entry point called after a library scan; it queries videos
 * with no cached result or a filename that changed since their last lookup — or, on a forced
 * refresh, every video.
 */
class PosterRepository(
    private val dao: PosterDao,
    private val tmdb: TmdbService = TmdbService(),
    /** Optional store used only to run the one-time no-match purge; null in unit tests. */
    private val prefs: SharedPreferences? = null,
) {
    constructor(context: Context) : this(
        VibeOnDatabase.get(context).posterDao(),
        prefs = context.applicationContext
            .getSharedPreferences("vibeon_prefs", Context.MODE_PRIVATE),
    )

    fun observeAll(): Flow<List<PosterEntity>> = dao.observeAll()

    /**
     * For every video that needs one, parse its filename and query TMDB, storing either a matched
     * poster URL or a no-match marker. No-ops when no API key is configured. Runs sequentially with
     * a small delay to stay well under TMDB's rate limit.
     *
     * [force] is the user-triggered pull-to-refresh: it re-queries the *whole* list, cached rows
     * included, so both a missing poster and a wrong one get another chance. Unforced calls only
     * look up videos that have no cached row or were renamed since theirs was written.
     */
    suspend fun ensurePosters(videos: List<LocalVideoItem>, force: Boolean = false) {
        if (!tmdb.isEnabled) return
        purgeStaleNoMatchesOnce()
        val cached = dao.all().associateBy { it.videoId }
        for (video in videos) {
            val row = cached[video.id]
            // A null cached name predates rename tracking, so it is taken as still current.
            val cachedName = row?.fileName
            val renamed = cachedName != null && cachedName != video.displayName
            if (row != null && !force && !renamed) {
                // Stamp legacy rows with their current name so a later rename is detectable.
                if (cachedName == null) dao.setFileName(video.id, video.displayName)
                continue
            }
            val parsed = TitleParser.parse(video.displayName)
            val url = tmdb.searchPoster(parsed.title, parsed.year, parsed.isSeries)
            // An empty result can equally mean "no such title" or "the request failed" — TMDB can't
            // tell us which — so a re-query that finds nothing keeps the artwork already on the row
            // rather than wiping it. A renamed file is the exception: its old poster was resolved
            // from a name that no longer exists, so it goes regardless.
            val poster = url ?: row?.posterUrl?.takeUnless { renamed }
            dao.upsert(
                PosterEntity(
                    videoId = video.id,
                    posterUrl = poster,
                    title = when {
                        url != null -> parsed.title
                        poster != null -> row?.title
                        else -> null
                    },
                    status = if (poster != null) {
                        PosterEntity.STATUS_MATCHED
                    } else {
                        PosterEntity.STATUS_NO_MATCH
                    },
                    updatedAt = System.currentTimeMillis(),
                    fileName = video.displayName,
                ),
            )
            delay(REQUEST_SPACING_MS)
        }
    }

    /**
     * Clears cached no-match rows exactly once after the resolver version bumps, so videos that the
     * old logic failed to match (notably TV episodes, before TV search existed) are looked up again.
     * Matched rows are untouched. No-ops without a [prefs] store or once already migrated.
     */
    private suspend fun purgeStaleNoMatchesOnce() {
        val store = prefs ?: return
        if (store.getInt(KEY_RESOLVER_VERSION, 0) >= RESOLVER_VERSION) return
        dao.clearNoMatches()
        store.edit().putInt(KEY_RESOLVER_VERSION, RESOLVER_VERSION).apply()
    }

    private companion object {
        const val REQUEST_SPACING_MS = 150L

        /** Bump whenever matching logic improves to trigger a one-time re-query of no-match rows. */
        const val RESOLVER_VERSION = 1
        const val KEY_RESOLVER_VERSION = "poster_resolver_version"
    }
}
