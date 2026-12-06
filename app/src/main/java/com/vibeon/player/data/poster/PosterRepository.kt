package com.vibeon.player.data.poster

import android.content.Context
import com.vibeon.player.data.LocalVideoItem
import com.vibeon.player.data.db.PosterDao
import com.vibeon.player.data.db.PosterEntity
import com.vibeon.player.data.db.VibeOnDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/**
 * Resolves and caches posters for local videos (movies via TMDB's movie search, series episodes via
 * its TV search). Wraps [PosterDao] (the cache) and [TmdbService] (the network lookup).
 * [ensurePosters] is the orchestration entry point called after a library scan; [setManual] and
 * [resetToAutomatic] back the "Fix artwork" sheet.
 */
class PosterRepository(
    private val dao: PosterDao,
    private val tmdb: TmdbService = TmdbService(),
) {
    constructor(context: Context) : this(VibeOnDatabase.get(context).posterDao())

    val isEnabled: Boolean get() = tmdb.isEnabled

    fun observeAll(): Flow<List<PosterEntity>> = dao.observeAll()

    /**
     * For every video that needs one, parse its filename and query TMDB, storing either a matched
     * poster URL or a no-match marker. No-ops when no API key is configured. Runs sequentially with
     * a small delay to stay well under TMDB's rate limit.
     *
     * A video needs a lookup when it has no cached row, was renamed since, or was resolved by an
     * older [PosterMatcher.VERSION]. [force] (pull-to-refresh) re-queries every automatic row too.
     * Manual picks are never re-queried, and a new episode of a show whose artwork was picked by hand
     * inherits that pick.
     */
    suspend fun ensurePosters(videos: List<LocalVideoItem>, force: Boolean = false) {
        if (!tmdb.isEnabled) return
        val cached = dao.all().associateBy { it.videoId }
        val manualBySeries = HashMap<String, PosterEntity>()
        for (video in videos) {
            val row = cached[video.id]?.takeIf { it.isManual } ?: continue
            seriesKey(video.displayName)?.let { manualBySeries.putIfAbsent(it, row) }
        }

        for (video in videos) {
            val row = cached[video.id]
            // A null cached name predates rename tracking, so it is taken as still current.
            val cachedName = row?.fileName
            val renamed = cachedName != null && cachedName != video.displayName

            if (row?.isManual == true) {
                // The user's pick describes the video, not its filename: keep it through renames.
                if (cachedName != video.displayName) dao.setFileName(video.id, video.displayName)
                continue
            }
            val showPick = seriesKey(video.displayName)?.let { manualBySeries[it] }
            if (showPick != null) {
                dao.upsert(manualRow(video, showPick.posterUrl, showPick.title))
                continue
            }
            val stale = row != null && row.resolverVersion < PosterMatcher.VERSION
            if (row != null && !force && !renamed && !stale) {
                // Stamp legacy rows with their current name so a later rename is detectable.
                if (cachedName == null) dao.setFileName(video.id, video.displayName)
                continue
            }

            val parsed = TitleParser.parse(video.displayName)
            // A failed request (offline, rate-limited) says nothing about the title: leave the row as
            // it is — or absent — so the next scan tries again.
            val url = tmdb.searchPoster(parsed).getOrElse {
                delay(REQUEST_SPACING_MS)
                continue
            }
            // TMDB having nothing keeps any artwork already on the row, except for a renamed file:
            // its old poster was resolved from a name that no longer exists.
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
                    resolverVersion = PosterMatcher.VERSION,
                ),
            )
            delay(REQUEST_SPACING_MS)
        }
    }

    /**
     * Pins [title]'s artwork on [videos] (one movie, or every episode of a show) so automatic
     * lookups leave it alone.
     */
    suspend fun setManual(videos: List<LocalVideoItem>, title: TmdbTitle) {
        videos.forEach { dao.upsert(manualRow(it, title.posterUrl, title.title)) }
    }

    /** Drops the manual pick on [videos] and looks their artwork up automatically again. */
    suspend fun resetToAutomatic(videos: List<LocalVideoItem>) {
        videos.forEach { dao.delete(it.id) }
        ensurePosters(videos)
    }

    /** TMDB movies and shows matching [query], for picking artwork by hand. */
    suspend fun searchTitles(query: String): List<TmdbTitle> = tmdb.searchTitles(query)

    /** Whether [video]'s artwork was picked by hand. */
    suspend fun isManual(video: LocalVideoItem): Boolean = dao.get(video.id)?.isManual == true

    private fun manualRow(video: LocalVideoItem, posterUrl: String?, title: String?) = PosterEntity(
        videoId = video.id,
        posterUrl = posterUrl,
        title = title,
        status = if (posterUrl != null) PosterEntity.STATUS_MATCHED else PosterEntity.STATUS_NO_MATCH,
        updatedAt = System.currentTimeMillis(),
        fileName = video.displayName,
        isManual = true,
        resolverVersion = PosterMatcher.VERSION,
    )

    private companion object {
        const val REQUEST_SPACING_MS = 150L

        /** Same-show key for an episode filename (null for a movie), shared by all its episodes. */
        fun seriesKey(displayName: String): String? =
            TitleParser.parse(displayName).takeIf { it.isSeries }?.title?.lowercase()
    }
}
