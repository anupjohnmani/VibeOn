package com.vibeon.player.data.db

import androidx.room.Entity

/**
 * A Watch List title the user marked as watched. It leaves the `watchlist` table and lands here,
 * carrying every field it had there (artwork, dates, original [addedAt]) so marking it unwatched
 * restores it to the Watch List exactly as it was. [watchedAt] places it on the History timeline.
 *
 * Unlike [WatchHistoryEntity] these aren't files on the device, so there's nothing to play — the
 * History tab shows them with a detail dialog instead.
 */
@Entity(tableName = "watched_title", primaryKeys = ["tmdbId", "mediaType"])
data class WatchedTitleEntity(
    val tmdbId: Long,
    val mediaType: String,
    val title: String,
    val year: Int?,
    val posterUrl: String?,
    val overview: String,
    val addedAt: Long,
    val releaseDate: String?,
    val digitalReleaseDate: String?,
    val nextEpisodeDate: String?,
    val nextEpisode: String?,
    val status: String?,
    val watchedAt: Long,
)

/** Same shape as [WatchlistEntity.key], so the two tables can be matched against each other. */
val WatchedTitleEntity.key: String get() = "$mediaType:$tmdbId"

fun WatchlistEntity.toWatched(watchedAt: Long): WatchedTitleEntity = WatchedTitleEntity(
    tmdbId = tmdbId,
    mediaType = mediaType,
    title = title,
    year = year,
    posterUrl = posterUrl,
    overview = overview,
    addedAt = addedAt,
    releaseDate = releaseDate,
    digitalReleaseDate = digitalReleaseDate,
    nextEpisodeDate = nextEpisodeDate,
    nextEpisode = nextEpisode,
    status = status,
    watchedAt = watchedAt,
)

/** Back to a Watch List entry, keeping the original date added so it returns to its old spot. */
fun WatchedTitleEntity.toWatchlist(): WatchlistEntity = WatchlistEntity(
    tmdbId = tmdbId,
    mediaType = mediaType,
    title = title,
    year = year,
    posterUrl = posterUrl,
    overview = overview,
    addedAt = addedAt,
    releaseDate = releaseDate,
    digitalReleaseDate = digitalReleaseDate,
    nextEpisodeDate = nextEpisodeDate,
    nextEpisode = nextEpisode,
    status = status,
)
