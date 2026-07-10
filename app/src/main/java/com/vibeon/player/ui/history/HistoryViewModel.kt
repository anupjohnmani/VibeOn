package com.vibeon.player.ui.history

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vibeon.player.data.WatchHistoryRepository
import com.vibeon.player.data.db.WatchHistoryEntity
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar

/** A watched video plus whether its file is still on the device (false = deleted but kept in history). */
data class HistoryItem(val entity: WatchHistoryEntity, val available: Boolean)

/** A time bucket of watched videos, e.g. "Today". */
data class HistorySection(val title: String, val items: List<HistoryItem>)

/** Maps the persisted watch history into a time-bucketed timeline, newest first. */
class HistoryViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = WatchHistoryRepository(application)

    val sections: StateFlow<List<HistorySection>> =
        repo.observeAll()
            .map { entries -> groupByBucket(entries) }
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

    /** Wipes the entire watch-history timeline and its cached artwork. */
    fun clearHistory() = viewModelScope.launch { repo.clearAll() }

    private fun groupByBucket(entries: List<WatchHistoryEntity>): List<HistorySection> {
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
            .map { HistoryItem(it, available = File(it.path).exists()) }
            .groupBy { bucket(it.entity.lastWatchedAt) }
        return order.mapNotNull { title ->
            grouped[title]?.let { HistorySection(title, it) }
        }
    }
}
