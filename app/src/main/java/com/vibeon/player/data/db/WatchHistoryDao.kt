package com.vibeon.player.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface WatchHistoryDao {

    @Upsert
    suspend fun upsert(entity: WatchHistoryEntity)

    @Query("SELECT * FROM watch_history WHERE videoId = :videoId")
    suspend fun get(videoId: Long): WatchHistoryEntity?

    /** Most-recent first — drives the Watch History timeline. */
    @Query("SELECT * FROM watch_history ORDER BY lastWatchedAt DESC")
    fun observeAll(): Flow<List<WatchHistoryEntity>>

    /** Whole timeline as a plain list — read by the backup export. */
    @Query("SELECT * FROM watch_history")
    suspend fun all(): List<WatchHistoryEntity>

    /** Sum of every entry's duration; used once to seed the persistent lifetime "total watched". */
    @Query("SELECT COALESCE(SUM(durationMs), 0) FROM watch_history")
    suspend fun totalDurationMs(): Long

    @Query("DELETE FROM watch_history WHERE videoId = :videoId")
    suspend fun delete(videoId: Long)

    @Query("DELETE FROM watch_history")
    suspend fun clearAll()
}
