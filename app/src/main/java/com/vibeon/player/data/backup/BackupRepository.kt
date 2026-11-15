package com.vibeon.player.data.backup

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.vibeon.player.data.WatchHistoryRepository
import com.vibeon.player.data.db.VibeOnDatabase
import androidx.room.withTransaction
import com.vibeon.player.data.db.WatchHistoryEntity
import com.vibeon.player.data.db.WatchedTitleEntity
import com.vibeon.player.data.db.WatchlistEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Reads and writes VibeOn backups: the Watch History timeline (plus its lifetime "total watched"
 * counter) and the Watch List, as one JSON document.
 *
 * Restores **merge** rather than replace — an entry is written only when the backup's copy is newer
 * than what's already on the device — so importing the same file twice is a no-op and a restore can
 * never lose data the device has but the backup doesn't.
 *
 * The destination is deliberately not this class's business: [export] and [import] work on strings,
 * with [writeTo]/[readFrom] adapting them to whatever document the system picker returns — local
 * storage, an SD card, or a cloud provider's folder.
 */
class BackupRepository(private val context: Context) {

    private val db = VibeOnDatabase.get(context)
    private val historyDao = db.watchHistoryDao()
    private val watchlistDao = db.watchlistDao()
    private val watchedDao = db.watchedTitleDao()

    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences("vibeon_prefs", Context.MODE_PRIVATE)

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // --- Serialization ---------------------------------------------------------------------------

    /** The current library state as a JSON document, with a count of what went into it. */
    suspend fun export(): Pair<String, BackupSummary> = withContext(Dispatchers.IO) {
        val history = historyDao.all()
        val watchlist = watchlistDao.all()
        val watched = watchedDao.all()
        val file = BackupFile(
            exportedAt = System.currentTimeMillis(),
            totalWatchedMs = prefs.getLong(WatchHistoryRepository.KEY_TOTAL_WATCHED_MS, 0L),
            history = history.map {
                HistoryBackup(
                    videoId = it.videoId,
                    title = it.title,
                    path = it.path,
                    posterUrl = it.posterUrl,
                    durationMs = it.durationMs,
                    lastWatchedAt = it.lastWatchedAt,
                )
            },
            watchlist = watchlist.map {
                WatchlistBackup(
                    tmdbId = it.tmdbId,
                    mediaType = it.mediaType,
                    title = it.title,
                    year = it.year,
                    posterUrl = it.posterUrl,
                    overview = it.overview,
                    addedAt = it.addedAt,
                    releaseDate = it.releaseDate,
                    digitalReleaseDate = it.digitalReleaseDate,
                    nextEpisodeDate = it.nextEpisodeDate,
                    nextEpisode = it.nextEpisode,
                    status = it.status,
                )
            },
            watched = watched.map {
                WatchedTitleBackup(
                    tmdbId = it.tmdbId,
                    mediaType = it.mediaType,
                    title = it.title,
                    year = it.year,
                    posterUrl = it.posterUrl,
                    overview = it.overview,
                    addedAt = it.addedAt,
                    releaseDate = it.releaseDate,
                    digitalReleaseDate = it.digitalReleaseDate,
                    nextEpisodeDate = it.nextEpisodeDate,
                    nextEpisode = it.nextEpisode,
                    status = it.status,
                    watchedAt = it.watchedAt,
                )
            },
        )
        // Marked titles are History entries, so they count towards the history total.
        json.encodeToString(file) to BackupSummary(history.size + watched.size, watchlist.size)
    }

    /**
     * Merges a backup document into the database and returns how much of it was actually applied —
     * restoring an already-restored file reports zero, which is the honest answer.
     *
     * Throws [BackupFormatException] when [text] isn't a VibeOn backup or was written by a newer
     * version of the app than this one can read.
     */
    suspend fun import(text: String): BackupSummary = withContext(Dispatchers.IO) {
        val parsed = runCatching { json.decodeFromString<BackupFile>(text) }
            .getOrElse { throw BackupFormatException("This file isn't a VibeOn backup.") }
        // A JSON file that isn't ours parses into an all-defaults object rather than failing.
        if (parsed.exportedAt == 0L && parsed.history.isEmpty() && parsed.watchlist.isEmpty() &&
            parsed.watched.isEmpty()
        ) {
            throw BackupFormatException("This file isn't a VibeOn backup.")
        }
        if (parsed.version > BackupFile.CURRENT_VERSION) {
            throw BackupFormatException(
                "This backup was made by a newer version of VibeOn. Update the app and try again.",
            )
        }

        val historyWritten = mergeHistory(parsed.history)
        // Watched before watchlist: a title lives in only one of the two, and the watchlist merge
        // needs the final watched set to tell which side is newer.
        val (watchedWritten, watchlistWritten) = db.withTransaction {
            mergeWatched(parsed.watched) to mergeWatchlist(parsed.watchlist)
        }
        // The lifetime counter only ever grows, so a restore takes whichever side saw more — that
        // also keeps repeat restores from inflating it.
        val currentTotal = prefs.getLong(WatchHistoryRepository.KEY_TOTAL_WATCHED_MS, 0L)
        if (parsed.totalWatchedMs > currentTotal) {
            prefs.edit()
                .putLong(WatchHistoryRepository.KEY_TOTAL_WATCHED_MS, parsed.totalWatchedMs)
                .apply()
        }
        BackupSummary(historyWritten + watchedWritten, watchlistWritten)
    }

    /**
     * Newest-watch-wins per video id. The device's own cached cover frame is carried over, since the
     * backup can't contain one — otherwise a same-device restore would blank artwork it already has.
     */
    private suspend fun mergeHistory(entries: List<HistoryBackup>): Int {
        val existing = historyDao.all().associateBy { it.videoId }
        var written = 0
        for (entry in entries) {
            val current = existing[entry.videoId]
            if (current != null && current.lastWatchedAt >= entry.lastWatchedAt) continue
            historyDao.upsert(
                WatchHistoryEntity(
                    videoId = entry.videoId,
                    title = entry.title,
                    path = entry.path,
                    posterUrl = entry.posterUrl ?: current?.posterUrl,
                    thumbPath = current?.thumbPath,
                    durationMs = entry.durationMs,
                    lastWatchedAt = entry.lastWatchedAt,
                ),
            )
            written++
        }
        return written
    }

    /**
     * Newest-mark-wins per TMDB id + media type. A title is on the Watch List *or* marked watched, so
     * one marked after the device last added it also comes off the device's Watch List — and one the
     * device re-added since is left alone.
     */
    private suspend fun mergeWatched(entries: List<WatchedTitleBackup>): Int {
        val existing = watchedDao.all().associateBy { it.tmdbId to it.mediaType }
        val onList = watchlistDao.all().associateBy { it.tmdbId to it.mediaType }
        var written = 0
        for (entry in entries) {
            val id = entry.tmdbId to entry.mediaType
            val current = existing[id]
            if (current != null && current.watchedAt >= entry.watchedAt) continue
            val listed = onList[id]
            if (listed != null && listed.addedAt > entry.watchedAt) continue
            watchedDao.upsert(
                WatchedTitleEntity(
                    tmdbId = entry.tmdbId,
                    mediaType = entry.mediaType,
                    title = entry.title,
                    year = entry.year,
                    posterUrl = entry.posterUrl,
                    overview = entry.overview,
                    addedAt = entry.addedAt,
                    releaseDate = entry.releaseDate,
                    digitalReleaseDate = entry.digitalReleaseDate,
                    nextEpisodeDate = entry.nextEpisodeDate,
                    nextEpisode = entry.nextEpisode,
                    status = entry.status,
                    watchedAt = entry.watchedAt,
                ),
            )
            if (listed != null) watchlistDao.delete(entry.tmdbId, entry.mediaType)
            written++
        }
        return written
    }

    /**
     * Newest-added-wins per TMDB id + media type. Skips titles the device has since marked watched,
     * so a restore doesn't put them back on the list.
     */
    private suspend fun mergeWatchlist(entries: List<WatchlistBackup>): Int {
        val existing = watchlistDao.all().associateBy { it.tmdbId to it.mediaType }
        val watched = watchedDao.all().associateBy { it.tmdbId to it.mediaType }
        var written = 0
        for (entry in entries) {
            val current = existing[entry.tmdbId to entry.mediaType]
            if (current != null && current.addedAt >= entry.addedAt) continue
            val marked = watched[entry.tmdbId to entry.mediaType]
            if (marked != null && marked.watchedAt >= entry.addedAt) continue
            watchlistDao.upsert(
                WatchlistEntity(
                    tmdbId = entry.tmdbId,
                    mediaType = entry.mediaType,
                    title = entry.title,
                    year = entry.year,
                    posterUrl = entry.posterUrl,
                    overview = entry.overview,
                    addedAt = entry.addedAt,
                    releaseDate = entry.releaseDate,
                    digitalReleaseDate = entry.digitalReleaseDate,
                    nextEpisodeDate = entry.nextEpisodeDate,
                    nextEpisode = entry.nextEpisode,
                    status = entry.status,
                ),
            )
            written++
        }
        return written
    }

    // --- On-device file (Storage Access Framework) -----------------------------------------------

    /** Writes a backup to a document the user picked. */
    suspend fun writeTo(uri: Uri): BackupSummary = withContext(Dispatchers.IO) {
        val (text, summary) = export()
        // "wt" truncates: without it, overwriting a longer existing backup leaves a tail of old JSON.
        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw BackupIoException("Couldn't open that location for writing.")
        stream.use { it.write(text.toByteArray()) }
        summary
    }

    /** Reads and merges a backup document the user picked. */
    suspend fun readFrom(uri: Uri): BackupSummary = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)
            ?.use { it.readBytes().decodeToString() }
            ?: throw BackupIoException("Couldn't open that file.")
        import(text)
    }
}

/** The document isn't a readable VibeOn backup. Message is user-facing. */
class BackupFormatException(message: String) : Exception(message)

/** The document couldn't be read or written. Message is user-facing. */
class BackupIoException(message: String) : Exception(message)
