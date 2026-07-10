package com.vibeon.player.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One watched video, snapshotted at play time so it survives deletion of the underlying file.
 * Keyed by the MediaStore video id. [thumbPath] points at a locally-cached cover frame and
 * [posterUrl] at an (optional) remote movie poster — either keeps the artwork after the file is gone.
 */
@Entity(tableName = "watch_history")
data class WatchHistoryEntity(
    @PrimaryKey val videoId: Long,
    val title: String,
    val path: String,
    val posterUrl: String?,
    val thumbPath: String?,
    val durationMs: Long,
    val lastWatchedAt: Long,
)
