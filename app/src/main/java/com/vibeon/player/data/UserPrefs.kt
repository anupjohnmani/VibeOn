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

    private companion object {
        const val KEY_DISPLAY_MODE = "display_mode"
        const val KEY_SORT_ORDER = "sort_order"
    }
}
