package com.vibeon.player.ui.watchlist

import com.vibeon.player.data.WatchlistSort
import com.vibeon.player.data.db.WatchlistEntity

/** Header shown for titles TMDB gave no release date for. */
const val UNKNOWN_YEAR_LABEL = "Unknown year"

/**
 * One release-year bucket of the Watch List wall: a header plus the titles released that year.
 * A null [year] is the undated bucket, which always trails the real years.
 */
data class WatchlistSection(
    val year: Int?,
    val items: List<WatchlistEntity>,
) {
    val label: String get() = year?.toString() ?: UNKNOWN_YEAR_LABEL

    /** Stable key for the Lazy grid. */
    val key: String get() = "y:${year ?: "none"}"
}

/**
 * Buckets [titles] by release year, newest year first and undated titles last. Movies and series
 * share a section — [WatchlistEntity.year] is a movie's release year and a show's first-air year,
 * both snapshotted at add time — so a year reads as everything from that year regardless of kind.
 *
 * [sort] only orders titles *within* a section: every item in one shares its year, so ordering by
 * year there would be meaningless.
 */
fun groupByReleaseYear(
    titles: List<WatchlistEntity>,
    sort: WatchlistSort,
): List<WatchlistSection> {
    val withinSection: Comparator<WatchlistEntity> = when (sort) {
        WatchlistSort.DATE_ADDED -> compareByDescending { it.addedAt }
        WatchlistSort.A_Z -> compareBy { it.title.lowercase() }
    }
    return titles
        .groupBy { it.year }
        .map { (year, items) -> WatchlistSection(year, items.sortedWith(withinSection)) }
        .sortedWith(
            // Undated titles have no place on a year axis, so they follow every real year.
            compareBy<WatchlistSection> { it.year == null }.thenByDescending { it.year },
        )
}
