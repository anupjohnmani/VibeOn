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

    /** Ids that already have a result (matched or no-match) — used to skip re-querying. */
    @Query("SELECT videoId FROM poster")
    suspend fun resolvedIds(): List<Long>

    /**
     * Drops every no-match row (status == [PosterEntity.STATUS_NO_MATCH], literal 1) so those videos
     * are looked up again — used once after the resolver logic improves. Matched rows are kept.
     */
    @Query("DELETE FROM poster WHERE status = 1")
    suspend fun clearNoMatches()

    @Query("DELETE FROM poster WHERE videoId = :videoId")
    suspend fun delete(videoId: Long)
}
