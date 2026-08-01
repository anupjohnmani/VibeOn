package com.vibeon.player.data.db

import androidx.room.Entity

/**
 * One title the user wants to watch in future. These come from a TMDB search rather than the local
 * scan, so an entry need not exist on the device — [posterUrl] and [title] are snapshotted at add
 * time and are all the Watch List grid needs to render it.
 *
 * Keyed by TMDB id *and* media type, because movie and TV ids are separate sequences and can collide.
 */
@Entity(tableName = "watchlist", primaryKeys = ["tmdbId", "mediaType"])
data class WatchlistEntity(
    val tmdbId: Long,
    val mediaType: String,
    val title: String,
    val year: Int?,
    val posterUrl: String?,
    val overview: String,
    val addedAt: Long,
)

/**
 * Matches `TmdbTitle.key` so search results can be checked against what's already added. Kept as an
 * extension so Room only ever sees the seven persisted columns.
 */
val WatchlistEntity.key: String get() = "$mediaType:$tmdbId"
