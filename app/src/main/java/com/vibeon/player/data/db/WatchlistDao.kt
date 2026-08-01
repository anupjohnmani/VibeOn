package com.vibeon.player.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface WatchlistDao {

    @Upsert
    suspend fun upsert(entity: WatchlistEntity)

    /** Most-recently added first — drives the Watch List poster wall. */
    @Query("SELECT * FROM watchlist ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<WatchlistEntity>>

    /** Whole list as a plain list — read by the backup export. */
    @Query("SELECT * FROM watchlist")
    suspend fun all(): List<WatchlistEntity>

    @Query("DELETE FROM watchlist WHERE tmdbId = :tmdbId AND mediaType = :mediaType")
    suspend fun delete(tmdbId: Long, mediaType: String)
}
