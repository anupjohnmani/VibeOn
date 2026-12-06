package com.vibeon.player.data

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.vibeon.player.data.db.PosterEntity
import com.vibeon.player.data.db.VibeOnDatabase
import com.vibeon.player.data.db.WatchHistoryEntity
import com.vibeon.player.data.poster.PosterMatcher
import com.vibeon.player.data.poster.TitleParser
import com.vibeon.player.data.poster.TmdbService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Records the Watch History timeline. Each watch is snapshotted at play time — including a locally
 * cached cover frame — so the entry (and its artwork) survive deletion of the original file.
 */
class WatchHistoryRepository(
    private val context: Context,
    private val tmdb: TmdbService = TmdbService(),
) {

    private val db = VibeOnDatabase.get(context)
    private val dao = db.watchHistoryDao()
    private val posterDao = db.posterDao()

    // Process-wide store (same singleton instance the settings use), so the lifetime counter written
    // by the player is observed live by the History screen via the change listener below.
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences("vibeon_prefs", Context.MODE_PRIVATE)

    fun observeAll(): Flow<List<WatchHistoryEntity>> = dao.observeAll()

    /**
     * Lifetime total time watched, in milliseconds. This is a persistent accumulator — it grows as
     * videos are watched and is deliberately independent of the timeline, so removing entries (single
     * delete or "Clear history") never reduces it. Emits the current value immediately, then again on
     * every change.
     */
    fun observeTotalWatchedMs(): Flow<Long> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == KEY_TOTAL_WATCHED_MS) {
                trySend(prefs.getLong(KEY_TOTAL_WATCHED_MS, 0L))
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(prefs.getLong(KEY_TOTAL_WATCHED_MS, 0L))
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    /**
     * Seeds the lifetime total from the existing timeline the first time only, so users upgrading from
     * the history-derived stat keep their accumulated time instead of resetting to zero. Idempotent.
     */
    suspend fun ensureTotalSeeded() = withContext(Dispatchers.IO) {
        if (prefs.contains(KEY_TOTAL_WATCHED_MS)) return@withContext
        val seed = dao.totalDurationMs()
        synchronized(prefs) {
            if (!prefs.contains(KEY_TOTAL_WATCHED_MS)) {
                prefs.edit().putLong(KEY_TOTAL_WATCHED_MS, seed).apply()
            }
        }
    }

    /** Adds a freshly-watched duration to the persistent lifetime total. */
    private fun addToTotalWatched(durationMs: Long) {
        if (durationMs <= 0) return
        synchronized(prefs) {
            val current = prefs.getLong(KEY_TOTAL_WATCHED_MS, 0L)
            prefs.edit().putLong(KEY_TOTAL_WATCHED_MS, current + durationMs).apply()
        }
    }

    /** Logs (or refreshes) a watch for a local video. No-op for non-MediaStore items (videoId < 0). */
    suspend fun recordWatch(item: LocalVideoItem) =
        recordWatch(item.id, item.displayName, item.path, item.uri, item.durationMs)

    /**
     * Logs (or refreshes) a watch from explicit fields — used by the player on full completion, where
     * only these values are on hand (not a full [LocalVideoItem]). No-op for non-MediaStore items
     * (videoId < 0, e.g. streams / browsed files).
     */
    suspend fun recordWatch(
        videoId: Long,
        title: String,
        path: String,
        uri: Uri,
        durationMs: Long,
    ) = withContext(Dispatchers.IO) {
        if (videoId < 0) return@withContext
        // Seed before touching the timeline so the seed reflects prior history, not this new watch.
        ensureTotalSeeded()
        val existing = dao.get(videoId)
        // Artwork priority: a TMDB movie poster (resolved from the title) takes precedence; the
        // decoded video frame is only the fallback when there's no poster match.
        val poster = resolvePoster(videoId, title) ?: existing?.posterUrl
        val thumb = existing?.thumbPath?.takeIf { File(it).exists() }
            ?: if (poster == null) captureThumb(videoId, uri) else null
        dao.upsert(
            WatchHistoryEntity(
                videoId = videoId,
                title = title,
                path = path,
                posterUrl = poster,
                thumbPath = thumb,
                durationMs = durationMs,
                lastWatchedAt = System.currentTimeMillis(),
            ),
        )
        // Accumulate into the lifetime total. Independent of the timeline, so later deletes/clears
        // never reduce it.
        addToTotalWatched(durationMs)
    }

    /**
     * Returns the TMDB poster URL for the video [videoId] titled [displayName]. Uses the cached lookup
     * when a row already exists (matched or no-match — authoritative, never re-queried), otherwise
     * queries TMDB by the title parsed from the filename. Only a positive match is cached here: a null
     * can mean either "no match" OR a transient network failure (TMDB can't tell us which), and caching
     * that as a permanent no-match from this opportunistic watch-time path could block a real poster
     * forever. Negative caching is left to the deliberate library scan
     * ([PosterRepository.ensurePosters]). Fails soft to null.
     */
    private suspend fun resolvePoster(videoId: Long, displayName: String): String? {
        posterDao.get(videoId)?.let { return it.posterUrl }
        if (!tmdb.isEnabled) return null
        val parsed = TitleParser.parse(displayName)
        val url = tmdb.searchPoster(parsed).getOrNull() ?: return null
        posterDao.upsert(
            PosterEntity(
                videoId = videoId,
                posterUrl = url,
                title = parsed.title,
                status = PosterEntity.STATUS_MATCHED,
                updatedAt = System.currentTimeMillis(),
                // Stamp the name this matched, so a later rename re-triggers the library lookup.
                fileName = displayName,
                resolverVersion = PosterMatcher.VERSION,
            ),
        )
        return url
    }

    /** Removes a single timeline entry and its cached cover frame. */
    suspend fun delete(entity: WatchHistoryEntity) = withContext(Dispatchers.IO) {
        dao.delete(entity.videoId)
        entity.thumbPath?.let { File(it).delete() }
    }

    /** Clears the entire timeline and discards every cached cover frame. */
    suspend fun clearAll() = withContext(Dispatchers.IO) {
        dao.clearAll()
        File(context.filesDir, "history_thumbs").deleteRecursively()
    }

    /**
     * Decodes a representative frame and caches it as a JPEG under filesDir; returns its path or null.
     *
     * A single fixed grab can come back null for some codecs/short clips, which would leave the entry
     * permanently artwork-less once the source file is deleted. So we try progressively: a few sync
     * frames, then the nearest decoded frame, then any frame the decoder will hand back, and finally
     * the container's embedded cover art.
     */
    private fun captureThumb(videoId: Long, uri: Uri): String? = runCatching {
        val retriever = MediaMetadataRetriever()
        val bitmap = try {
            retriever.setDataSource(context, uri)
            retriever.bestEffortFrame()
        } finally {
            retriever.release()
        } ?: return null

        val dir = File(context.filesDir, "history_thumbs").apply { mkdirs() }
        val file = File(dir, "$videoId.jpg")
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out) }
        bitmap.recycle()
        file.absolutePath
    }.getOrNull()

    /** Tries several decode strategies in order of preference, returning the first frame that works. */
    private fun MediaMetadataRetriever.bestEffortFrame(): Bitmap? {
        // Prefer a keyframe a little into the clip (avoids black intro frames), with earlier/other
        // timestamps as fallbacks for very short videos.
        for (timeUs in longArrayOf(1_000_000L, 0L, 3_000_000L)) {
            runCatching { getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) }
                .getOrNull()?.let { return it }
        }
        // Nearest decoded (non-sync) frame, then whatever representative frame the decoder picks.
        runCatching { getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST) }
            .getOrNull()?.let { return it }
        runCatching { getFrameAtTime() }.getOrNull()?.let { return it }
        // Last resort: cover art embedded in the container, if any.
        return runCatching {
            embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        }.getOrNull()
    }

    companion object {
        /** Shared with the backup export/import, which carries the lifetime total across devices. */
        internal const val KEY_TOTAL_WATCHED_MS = "stats_total_watched_ms"
    }
}
