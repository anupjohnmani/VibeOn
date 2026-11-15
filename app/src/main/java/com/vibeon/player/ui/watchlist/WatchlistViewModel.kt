package com.vibeon.player.ui.watchlist

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vibeon.player.data.UserPrefs
import com.vibeon.player.data.WatchlistRepository
import com.vibeon.player.data.WatchlistSort
import com.vibeon.player.data.db.WatchlistEntity
import com.vibeon.player.data.poster.TmdbTitle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** State of the "add a title" search sheet. [searched] gates the "no results" message. */
data class WatchlistSearchState(
    val query: String = "",
    val isSearching: Boolean = false,
    val results: List<TmdbTitle> = emptyList(),
    val searched: Boolean = false,
)

/** Drives the Watch List tab: the saved poster wall plus its debounced TMDB title search. */
class WatchlistViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = WatchlistRepository(application)
    private val prefs = UserPrefs(application)

    val items: StateFlow<List<WatchlistEntity>> =
        repo.observeAll()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Order applied inside each year section; persisted so the tab reopens the way it was left. */
    val sort: StateFlow<WatchlistSort> get() = _sort.asStateFlow()
    private val _sort = MutableStateFlow(prefs.watchlistSort)

    /** [items] split into release-year sections — what the poster wall actually renders. */
    val sections: StateFlow<List<WatchlistSection>> =
        combine(items, _sort) { titles, sort -> groupByReleaseYear(titles, sort) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setSort(value: WatchlistSort) {
        prefs.watchlistSort = value
        _sort.value = value
    }

    val isSearchEnabled: Boolean get() = repo.isSearchEnabled

    private val _search = MutableStateFlow(WatchlistSearchState())
    val search: StateFlow<WatchlistSearchState> = _search.asStateFlow()

    private var searchJob: Job? = null

    /** Types into the search box; the query is debounced so we don't hit TMDB on every keystroke. */
    fun onQueryChange(query: String) {
        _search.update { it.copy(query = query) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _search.update { it.copy(isSearching = false, results = emptyList(), searched = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            _search.update { it.copy(isSearching = true) }
            val results = repo.search(query)
            // Guard against a stale response overwriting a newer query's results.
            _search.update { current ->
                if (current.query != query) current
                else current.copy(results = results, isSearching = false, searched = true)
            }
        }
    }

    /** Clears the search when the sheet is dismissed, so it opens empty next time. */
    fun resetSearch() {
        searchJob?.cancel()
        _search.value = WatchlistSearchState()
    }

    fun add(title: TmdbTitle) = viewModelScope.launch { repo.add(title) }

    fun remove(entity: WatchlistEntity) = viewModelScope.launch { repo.remove(entity) }

    /** Moves [entity] to the History tab; the toast says where it went, since it leaves the wall. */
    fun markWatched(entity: WatchlistEntity) = viewModelScope.launch {
        repo.markWatched(entity)
        _message.value = "\"${entity.title}\" moved to history."
    }

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    /** One-shot outcome of the last pull-to-refresh, shown once then cleared via [messageShown]. */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Pull-to-refresh: fills in missing artwork / descriptions / dates and re-checks upcoming ones. */
    fun refresh() {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            val result = repo.refreshDetails()
            _isRefreshing.value = false
            _message.value = when {
                result == null -> "Add a TMDB API key to refresh title details."
                result.checked == 0 -> "Everything is already up to date."
                result.failed == result.checked -> "Couldn't reach TMDB. Check your connection."
                result.updated == 0 -> "No new details found."
                else -> "Updated ${result.updated} ${if (result.updated == 1) "title" else "titles"}."
            }
        }
    }

    fun messageShown() {
        _message.value = null
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 350L
    }
}
