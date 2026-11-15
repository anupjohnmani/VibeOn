package com.vibeon.player.data.backup

import kotlinx.serialization.Serializable

/**
 * On-disk shape of a VibeOn backup. Deliberately its own set of types rather than the Room entities:
 * the file outlives schema changes, so it carries defaults for every field and is read back with
 * `ignoreUnknownKeys`, letting a newer app read an older file and vice versa.
 *
 * [version] is bumped only for a change old readers could not survive.
 */
@Serializable
data class BackupFile(
    val version: Int = CURRENT_VERSION,
    val exportedAt: Long = 0L,
    /** Lifetime "total watched" accumulator, which lives in prefs rather than the timeline. */
    val totalWatchedMs: Long = 0L,
    val history: List<HistoryBackup> = emptyList(),
    val watchlist: List<WatchlistBackup> = emptyList(),
    /** Watch List titles marked watched. Older backups lack it; older readers ignore it. */
    val watched: List<WatchedTitleBackup> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

/**
 * One watch-history entry. `thumbPath` is intentionally absent — it points at a JPEG in this
 * device's private cache, so it means nothing anywhere else; restored entries fall back to
 * [posterUrl] (or the placeholder) for artwork.
 */
@Serializable
data class HistoryBackup(
    val videoId: Long,
    val title: String,
    val path: String = "",
    val posterUrl: String? = null,
    val durationMs: Long = 0L,
    val lastWatchedAt: Long = 0L,
)

/** One Watch List title. Keyed by TMDB id + media type, which is stable across devices. */
@Serializable
data class WatchlistBackup(
    val tmdbId: Long,
    val mediaType: String,
    val title: String,
    val year: Int? = null,
    val posterUrl: String? = null,
    val overview: String = "",
    val addedAt: Long = 0L,
    val releaseDate: String? = null,
    val digitalReleaseDate: String? = null,
    val nextEpisodeDate: String? = null,
    val nextEpisode: String? = null,
    val status: String? = null,
)

/** One Watch List title marked watched: the title as it was on the list, plus when it was marked. */
@Serializable
data class WatchedTitleBackup(
    val tmdbId: Long,
    val mediaType: String,
    val title: String,
    val year: Int? = null,
    val posterUrl: String? = null,
    val overview: String = "",
    val addedAt: Long = 0L,
    val releaseDate: String? = null,
    val digitalReleaseDate: String? = null,
    val nextEpisodeDate: String? = null,
    val nextEpisode: String? = null,
    val status: String? = null,
    val watchedAt: Long = 0L,
)

/** What a backup or restore actually moved, for the confirmation line in Settings. */
data class BackupSummary(
    val historyCount: Int,
    val watchlistCount: Int,
) {
    /** e.g. "34 history entries, 12 watch list titles". */
    val label: String
        get() = "$historyCount history ${"entry".pluralized(historyCount)}, " +
            "$watchlistCount watch list ${"title".pluralized(watchlistCount)}"

    private fun String.pluralized(count: Int): String = when {
        count == 1 -> this
        this == "entry" -> "entries"
        else -> this + "s"
    }
}
