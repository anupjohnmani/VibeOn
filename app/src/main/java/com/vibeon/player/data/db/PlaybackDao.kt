package com.vibeon.player.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaybackDao {

    @Upsert
    suspend fun upsert(entity: PlaybackEntity)

    @Query("SELECT * FROM playback_state WHERE videoId = :videoId")
    suspend fun get(videoId: Long): PlaybackEntity?

    /** Observed by the library so resume bars / played badges update live. */
    @Query("SELECT * FROM playback_state")
    fun observeAll(): Flow<List<PlaybackEntity>>

    @Query("UPDATE playback_state SET isPlayed = :played, updatedAt = :now WHERE videoId = :videoId")
    suspend fun setPlayed(videoId: Long, played: Boolean, now: Long)

    @Query("DELETE FROM playback_state WHERE videoId = :videoId")
    suspend fun delete(videoId: Long)
}
