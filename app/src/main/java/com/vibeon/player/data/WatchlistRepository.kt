package com.vibeon.player.data

import android.content.Context
import androidx.room.withTransaction
import com.vibeon.player.data.db.VibeOnDatabase
import com.vibeon.player.data.db.WatchedTitleEntity
import com.vibeon.player.data.db.WatchlistEntity
import com.vibeon.player.data.db.toWatched
import com.vibeon.player.data.db.toWatchlist
import com.vibeon.player.data.poster.TmdbDetails
import com.vibeon.player.data.poster.TmdbService
import com.vibeon.player.data.poster.TmdbTitle
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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

    private val db = VibeOnDatabase.get(context)
    private val dao = db.watchlistDao()
    private val watchedDao = db.watchedTitleDao()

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

    /** Titles marked watched, newest first — shown on the History tab rather than the Watch List. */
    fun observeWatched(): Flow<List<WatchedTitleEntity>> = watchedDao.observeAll()

    /** Moves a title off the Watch List and onto the History timeline, in one transaction. */
    suspend fun markWatched(entity: WatchlistEntity) = withContext(Dispatchers.IO) {
        db.withTransaction {
            watchedDao.upsert(entity.toWatched(watchedAt = System.currentTimeMillis()))
            dao.delete(entity.tmdbId, entity.mediaType)
        }
    }

    /** Undoes [markWatched]: back onto the Watch List with its original details and date added. */
    suspend fun markUnwatched(entity: WatchedTitleEntity) = withContext(Dispatchers.IO) {
        db.withTransaction {
            dao.upsert(entity.toWatchlist())
            watchedDao.delete(entity.tmdbId, entity.mediaType)
        }
    }

    /** Drops a watched title from History altogether (it does not go back on the Watch List). */
    suspend fun removeWatched(entity: WatchedTitleEntity) = withContext(Dispatchers.IO) {
        watchedDao.delete(entity.tmdbId, entity.mediaType)
    }

    /** Part of "Clear history": forgets every title marked watched. */
    suspend fun clearWatched() = withContext(Dispatchers.IO) { watchedDao.clearAll() }

    /**
     * Pull-to-refresh: re-fetches TMDB details for every title that is missing artwork, description
     * or dates, or whose dates may still change (see [needsRefresh]), and fills them in. Dates are
     * for the phone's region, falling back to the US. Returns null when TMDB isn't configured.
     */
    suspend fun refreshDetails(): RefreshResult? = withContext(Dispatchers.IO) {
        if (!tmdb.isEnabled) return@withContext null
        val today = LocalDate.now()
        val region = Locale.getDefault().country.ifBlank { "US" }
        val candidates = dao.all().filter { needsRefresh(it, today) }
        // A few lookups at a time — quick for a long list without tripping TMDB's rate limit.
        val gate = Semaphore(MAX_PARALLEL_LOOKUPS)
        val outcomes = coroutineScope {
            candidates.map { entity ->
                async {
                    gate.withPermit {
                        val details = tmdb.fetchDetails(entity.tmdbId, entity.mediaType, region)
                            ?: return@withPermit Outcome.FAILED
                        val merged = entity.mergedWith(details)
                        if (merged == entity) {
                            Outcome.UNCHANGED
                        } else {
                            dao.upsert(merged)
                            Outcome.UPDATED
                        }
                    }
                }
            }.awaitAll()
        }
        RefreshResult(
            checked = candidates.size,
            updated = outcomes.count { it == Outcome.UPDATED },
            failed = outcomes.count { it == Outcome.FAILED },
        )
    }

    /**
     * Whether a title is worth a lookup: anything missing, anything not yet released, a movie whose
     * streaming date is unknown or upcoming (unless it's been out over a year — by then TMDB isn't
     * going to add one), and any show that hasn't ended (its next episode can be announced anytime).
     */
    private fun needsRefresh(e: WatchlistEntity, today: LocalDate): Boolean {
        if (e.posterUrl.isNullOrBlank() || e.overview.isBlank()) return true
        val released = e.releaseDate.toLocalDate() ?: return true
        if (released.isAfter(today)) return true
        return if (e.mediaType == TmdbTitle.MEDIA_TYPE_TV) {
            e.status !in FINISHED_SHOW_STATUSES
        } else {
            val digital = e.digitalReleaseDate.toLocalDate()
            if (digital == null) !released.plusYears(1).isBefore(today) else digital.isAfter(today)
        }
    }

    /**
     * Applies fresh [details] without losing what's already known: blank / missing values keep the
     * stored ones. The next episode is the exception — TMDB dropping it means none is scheduled.
     */
    private fun WatchlistEntity.mergedWith(details: TmdbDetails): WatchlistEntity {
        val release = details.releaseDate ?: releaseDate
        return copy(
            posterUrl = details.posterUrl ?: posterUrl,
            overview = details.overview.ifBlank { overview },
            releaseDate = release,
            // Keep the year section in step with the (possibly moved) release date.
            year = release?.take(4)?.toIntOrNull() ?: year,
            digitalReleaseDate = details.digitalReleaseDate ?: digitalReleaseDate,
            nextEpisodeDate = details.nextEpisodeDate,
            nextEpisode = details.nextEpisode,
            status = details.status ?: status,
        )
    }

    private fun String?.toLocalDate(): LocalDate? =
        this?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /** How a pull-to-refresh went: titles looked up, how many changed, and how many lookups failed. */
    data class RefreshResult(val checked: Int, val updated: Int, val failed: Int)

    private enum class Outcome { UPDATED, UNCHANGED, FAILED }

    private companion object {
        const val MAX_PARALLEL_LOOKUPS = 4
        val FINISHED_SHOW_STATUSES = setOf("Ended", "Canceled")
    }
}
