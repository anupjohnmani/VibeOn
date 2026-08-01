package com.vibeon.player.data

import android.content.Context

/** How the Videos tab lays out its items. */
enum class DisplayMode { LIST, GRID }

/** How the Videos tab orders its items. */
enum class SortOrder(val label: String) {
    A_Z("A-Z"),
    DATE_ADDED("Date added"),
    FILE_SIZE("File size"),
}

/**
 * How the Watch List orders titles *within* a release-year section. The sections themselves are
 * always newest-year-first, so ordering by year is not one of the choices here.
 */
enum class WatchlistSort(val label: String) {
    DATE_ADDED("Date added"),
    A_Z("A-Z"),
}

/** Tiny SharedPreferences wrapper for lightweight UI preferences (no extra dependency). */
class UserPrefs(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("vibeon_prefs", Context.MODE_PRIVATE)

    var displayMode: DisplayMode
        get() = runCatching { DisplayMode.valueOf(prefs.getString(KEY_DISPLAY_MODE, null) ?: "") }
            .getOrDefault(DisplayMode.GRID)
        set(value) = prefs.edit().putString(KEY_DISPLAY_MODE, value.name).apply()

    var sortOrder: SortOrder
        get() = runCatching { SortOrder.valueOf(prefs.getString(KEY_SORT_ORDER, null) ?: "") }
            .getOrDefault(SortOrder.DATE_ADDED)
        set(value) = prefs.edit().putString(KEY_SORT_ORDER, value.name).apply()

    var watchlistSort: WatchlistSort
        get() = runCatching {
            WatchlistSort.valueOf(prefs.getString(KEY_WATCHLIST_SORT, null) ?: "")
        }.getOrDefault(WatchlistSort.DATE_ADDED)
        set(value) = prefs.edit().putString(KEY_WATCHLIST_SORT, value.name).apply()

    /**
     * When the last successful backup ran (epoch millis), or 0 when there has never been one. Where
     * it went isn't recorded — the system save dialog owns that choice, and the app never sees more
     * than the document URI it was handed.
     */
    var lastBackupAt: Long
        get() = prefs.getLong(KEY_LAST_BACKUP_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_BACKUP_AT, value).apply()

    private companion object {
        const val KEY_DISPLAY_MODE = "display_mode"
        const val KEY_SORT_ORDER = "sort_order"
        const val KEY_WATCHLIST_SORT = "watchlist_sort"
        const val KEY_LAST_BACKUP_AT = "last_backup_at"
    }
}
