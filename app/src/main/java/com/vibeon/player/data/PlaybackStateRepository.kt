package com.vibeon.player.data

import android.content.Context
import com.vibeon.player.data.db.PlaybackDao
import com.vibeon.player.data.db.PlaybackEntity
import com.vibeon.player.data.db.VibeOnDatabase
import kotlinx.coroutines.flow.Flow

/** Thin repository over [PlaybackDao] for resume positions + played flags. */
class PlaybackStateRepository(private val dao: PlaybackDao) {

    constructor(context: Context) : this(VibeOnDatabase.get(context).playbackDao())

    fun observeAll(): Flow<List<PlaybackEntity>> = dao.observeAll()

    suspend fun get(videoId: Long): PlaybackEntity? = dao.get(videoId)

    suspend fun savePosition(videoId: Long, positionMs: Long, durationMs: Long) {
        val existing = dao.get(videoId)
        dao.upsert(
            PlaybackEntity(
                videoId = videoId,
                positionMs = positionMs,
                durationMs = durationMs,
                isPlayed = existing?.isPlayed ?: false,
                // Preserve the saved track choice — only the position fields are being updated here.
                audioLanguage = existing?.audioLanguage,
                subtitleLanguage = existing?.subtitleLanguage,
                audioTrackIndex = existing?.audioTrackIndex,
                subtitleTrackIndex = existing?.subtitleTrackIndex,
                subtitlesDisabled = existing?.subtitlesDisabled ?: false,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * Persists the user's audio/subtitle track choice for [videoId], creating the row if needed and
     * preserving the existing resume position / played flag.
     */
    suspend fun saveTrackPreferences(
        videoId: Long,
        audioLanguage: String?,
        subtitleLanguage: String?,
        audioTrackIndex: Int?,
        subtitleTrackIndex: Int?,
        subtitlesDisabled: Boolean,
    ) {
        val existing = dao.get(videoId)
        dao.upsert(
            PlaybackEntity(
                videoId = videoId,
                positionMs = existing?.positionMs ?: 0L,
                durationMs = existing?.durationMs ?: 0L,
                isPlayed = existing?.isPlayed ?: false,
                audioLanguage = audioLanguage,
                subtitleLanguage = subtitleLanguage,
                audioTrackIndex = audioTrackIndex,
                subtitleTrackIndex = subtitleTrackIndex,
                subtitlesDisabled = subtitlesDisabled,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun setPlayed(videoId: Long, played: Boolean) {
        // Ensure a row exists, then flip the flag.
        if (dao.get(videoId) == null) {
            dao.upsert(PlaybackEntity(videoId = videoId, isPlayed = played, updatedAt = System.currentTimeMillis()))
        } else {
            dao.setPlayed(videoId, played, System.currentTimeMillis())
        }
    }

    suspend fun clear(videoId: Long) = dao.delete(videoId)
}
