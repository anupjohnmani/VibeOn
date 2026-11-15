package com.vibeon.player.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface WatchedTitleDao {

    @Upsert
    suspend fun upsert(entity: WatchedTitleEntity)

    /** Most-recently marked first — merged into the History timeline. */
    @Query("SELECT * FROM watched_title ORDER BY watchedAt DESC")
    fun observeAll(): Flow<List<WatchedTitleEntity>>

    /** Every marked title as a plain list — read by the backup export. */
    @Query("SELECT * FROM watched_title")
    suspend fun all(): List<WatchedTitleEntity>

    @Query("DELETE FROM watched_title WHERE tmdbId = :tmdbId AND mediaType = :mediaType")
    suspend fun delete(tmdbId: Long, mediaType: String)

    @Query("DELETE FROM watched_title")
    suspend fun clearAll()
}
