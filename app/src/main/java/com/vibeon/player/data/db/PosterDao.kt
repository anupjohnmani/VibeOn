package com.vibeon.player.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PosterDao {

    @Upsert
    suspend fun upsert(entity: PosterEntity)

    @Query("SELECT * FROM poster WHERE videoId = :videoId")
    suspend fun get(videoId: Long): PosterEntity?

    /** Observed by the library so a freshly fetched poster appears live. */
    @Query("SELECT * FROM poster")
    fun observeAll(): Flow<List<PosterEntity>>

    /**
     * Every cached row (matched and no-match alike) — the resolver reads it to decide which videos
     * still need a lookup and which have been renamed since theirs.
     */
    @Query("SELECT * FROM poster")
    suspend fun all(): List<PosterEntity>

    /**
     * Stamps the filename onto a row cached before filenames were tracked, so a *later* rename is
     * detectable without spending a lookup on it now.
     */
    @Query("UPDATE poster SET fileName = :fileName WHERE videoId = :videoId")
    suspend fun setFileName(videoId: Long, fileName: String)

    /**
     * Drops every no-match row (status == [PosterEntity.STATUS_NO_MATCH], literal 1) so those videos
     * are looked up again — used once after the resolver logic improves. Matched rows are kept.
     */
    @Query("DELETE FROM poster WHERE status = 1")
    suspend fun clearNoMatches()

    @Query("DELETE FROM poster WHERE videoId = :videoId")
    suspend fun delete(videoId: Long)
}
