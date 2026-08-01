package com.vibeon.player.data

import android.content.Context
import com.vibeon.player.data.db.VibeOnDatabase
import com.vibeon.player.data.db.WatchlistEntity
import com.vibeon.player.data.poster.TmdbService
import com.vibeon.player.data.poster.TmdbTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Backs the Watch List: titles the user plans to watch, sourced from a TMDB search rather than the
 * local scan. The poster URL and title are stored at add time, so the list renders offline even
 * though it's populated online.
 */
class WatchlistRepository(
    context: Context,
    private val tmdb: TmdbService = TmdbService(),
) {

    private val dao = VibeOnDatabase.get(context).watchlistDao()

    /** False when no TMDB key is configured — the search UI says so instead of returning nothing. */
    val isSearchEnabled: Boolean get() = tmdb.isEnabled

    fun observeAll(): Flow<List<WatchlistEntity>> = dao.observeAll()

    suspend fun search(query: String): List<TmdbTitle> = tmdb.searchTitles(query)

    /** Adds (or refreshes) a title. Re-adding an existing entry just updates its snapshot. */
    suspend fun add(title: TmdbTitle) = withContext(Dispatchers.IO) {
        dao.upsert(
            WatchlistEntity(
                tmdbId = title.tmdbId,
                mediaType = title.mediaType,
                title = title.title,
                year = title.year,
                posterUrl = title.posterUrl,
                overview = title.overview,
                addedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun remove(entity: WatchlistEntity) = withContext(Dispatchers.IO) {
        dao.delete(entity.tmdbId, entity.mediaType)
    }
}
