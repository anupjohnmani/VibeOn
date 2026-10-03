package com.vibeon.player.data.db

import androidx.room.Entity

/**
 * One title the user wants to watch in future. These come from a TMDB search rather than the local
 * scan, so an entry need not exist on the device — [posterUrl] and [title] are snapshotted at add
 * time and are all the Watch List grid needs to render it.
 *
 * The date fields are filled by the tab's pull-to-refresh (ISO "yyyy-MM-dd", null until known):
 * [releaseDate] is a movie's theatrical date or a show's first-air date, [digitalReleaseDate] a
 * movie's streaming release, [nextEpisodeDate] / [nextEpisode] ("S2 E3") a show's next episode.
 * [status] is TMDB's ("Released", "Ended", …) and decides whether a title still needs re-checking.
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
    val releaseDate: String? = null,
    val digitalReleaseDate: String? = null,
    val nextEpisodeDate: String? = null,
    val nextEpisode: String? = null,
    val status: String? = null,
)

/**
 * Matches `TmdbTitle.key` so search results can be checked against what's already added. Kept as an
 * extension so Room only ever sees the persisted columns.
 */
val WatchlistEntity.key: String get() = "$mediaType:$tmdbId"
