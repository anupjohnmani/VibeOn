package com.vibeon.player.ui.history

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vibeon.player.data.WatchHistoryRepository
import com.vibeon.player.data.WatchlistRepository
import com.vibeon.player.data.db.WatchHistoryEntity
import com.vibeon.player.data.db.WatchedTitleEntity
import com.vibeon.player.data.db.key
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar

/** One entry on the History timeline: a video played in the app, or a Watch List title marked watched. */
sealed interface HistoryItem {
    /** Unique across both kinds, for the Lazy grid. */
    val key: String
    val watchedAt: Long
}

/** A watched video plus whether its file is still on the device (false = deleted but kept in history). */
data class PlayedItem(val entity: WatchHistoryEntity, val available: Boolean) : HistoryItem {
    override val key: String get() = "video:${entity.videoId}"
    override val watchedAt: Long get() = entity.lastWatchedAt
}

/** A Watch List title the user marked watched. There's no file behind it, so it can't be played. */
data class MarkedItem(val title: WatchedTitleEntity) : HistoryItem {
    override val key: String get() = "title:${title.key}"
    override val watchedAt: Long get() = title.watchedAt
}

/** A time bucket of watched videos, e.g. "Today". */
data class HistorySection(val title: String, val items: List<HistoryItem>)

/**
 * Merges played videos and titles marked watched from the Watch List into one time-bucketed timeline,
 * newest first.
 */
class HistoryViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = WatchHistoryRepository(application)
    private val watchlistRepo = WatchlistRepository(application)

    val sections: StateFlow<List<HistorySection>> =
        combine(repo.observeAll(), watchlistRepo.observeWatched()) { played, marked ->
            groupByBucket(
                played.map { PlayedItem(it, available = File(it.path).exists()) } +
                    marked.map(::MarkedItem),
            )
        }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Total time watched: a persistent lifetime accumulator that grows as videos are watched and is
     * independent of the timeline, so deleting or clearing history never reduces it.
     */
    val totalWatchedMs: StateFlow<Long> =
        repo.observeTotalWatchedMs()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    init {
        // One-time migration for users upgrading from the history-derived stat: seed the lifetime
        // total from existing history so it doesn't reset to zero.
        viewModelScope.launch { repo.ensureTotalSeeded() }
    }

    /** Removes a single entry (and its cached artwork) from the timeline. */
    fun delete(entity: WatchHistoryEntity) = viewModelScope.launch { repo.delete(entity) }

    /** Drops a marked-watched title from History without putting it back on the Watch List. */
    fun delete(entity: WatchedTitleEntity) = viewModelScope.launch { watchlistRepo.removeWatched(entity) }

    /** Moves a marked-watched title back onto the Watch List. */
    fun markUnwatched(entity: WatchedTitleEntity) =
        viewModelScope.launch { watchlistRepo.markUnwatched(entity) }

    /** Wipes the entire timeline — played videos with their cached artwork, and marked titles. */
    fun clearHistory() = viewModelScope.launch {
        repo.clearAll()
        watchlistRepo.clearWatched()
    }

    private fun groupByBucket(entries: List<HistoryItem>): List<HistorySection> {
        val startOfToday = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val day = 24L * 60 * 60 * 1000
        val startOfYesterday = startOfToday - day
        val startOfWeek = startOfToday - 6 * day
        val startOfMonth = startOfToday - 29 * day

        fun bucket(ts: Long): String = when {
            ts >= startOfToday -> "Today"
            ts >= startOfYesterday -> "Yesterday"
            ts >= startOfWeek -> "This week"
            ts >= startOfMonth -> "This month"
            else -> "Earlier"
        }

        val order = listOf("Today", "Yesterday", "This week", "This month", "Earlier")
        val grouped = entries
            .sortedByDescending { it.watchedAt }
            .groupBy { bucket(it.watchedAt) }
        return order.mapNotNull { title ->
            grouped[title]?.let { HistorySection(title, it) }
        }
    }
}
