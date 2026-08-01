package com.vibeon.player.ui.videos

import android.app.Application
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vibeon.player.data.DisplayMode
import com.vibeon.player.data.FileSystemRepository
import com.vibeon.player.data.LocalMediaScannerRepository
import com.vibeon.player.data.LocalVideoItem
import com.vibeon.player.data.PlaybackStateRepository
import com.vibeon.player.data.SettingsRepository
import com.vibeon.player.data.SortOrder
import com.vibeon.player.data.WatchHistoryRepository
import com.vibeon.player.data.poster.PosterRepository
import com.vibeon.player.data.UserPrefs
import com.vibeon.player.data.VideoFolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * Which half of the local video library a tab shows. Files carrying an episode marker in their
 * name (SxxExx / NxNN — the same rule [seriesNameFromFilename] uses for grouping) are TV shows;
 * everything else is a movie.
 */
enum class LibrarySection { MOVIES, TV_SHOWS }

/** A video joined with its persisted playback state and (optional) fetched movie poster. */
data class VideoUiModel(
    val item: LocalVideoItem,
    val resumeProgress: Float,
    val isPlayed: Boolean,
    val posterUrl: String? = null,
)

/** Long-press context-sheet / dialog targets. */
sealed interface VideosDialog {
    data object CreateFolder : VideosDialog
    data class Rename(val target: LocalVideoItem) : VideosDialog
    data class ConfirmDelete(val targets: List<LocalVideoItem>) : VideosDialog
    data class MoveTo(val targets: List<LocalVideoItem>) : VideosDialog
}

data class VideosUiState(
    val videos: List<VideoUiModel> = emptyList(),
    /** [videos] grouped into standalone items and collapsible series; drives what the list renders. */
    val rows: List<VideoRow> = emptyList(),
    /** Ids of the series groups currently expanded inline. */
    val expandedSeries: Set<String> = emptySet(),
    val displayMode: DisplayMode = DisplayMode.GRID,
    val sortOrder: SortOrder = SortOrder.DATE_ADDED,
    val isLoading: Boolean = true,
    val selectionMode: Boolean = false,
    val selectedIds: Set<Long> = emptySet(),
) {
    val selectedCount: Int get() = selectedIds.size
    fun selectedItems(): List<LocalVideoItem> =
        videos.filter { it.item.id in selectedIds }.map { it.item }
}

class VideosViewModel(
    application: Application,
    private val section: LibrarySection,
) : AndroidViewModel(application) {

    companion object {
        /** Factory for a tab-scoped instance showing only the given [section] of the library. */
        fun factory(section: LibrarySection): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY])
                VideosViewModel(app, section)
            }
        }
    }

    private val scanner = LocalMediaScannerRepository(application.contentResolver)
    private val playbackRepo = PlaybackStateRepository(application)
    private val fileRepo = FileSystemRepository(application)
    private val prefs = UserPrefs(application)
    private val settingsRepo = SettingsRepository(application)
    private val posterRepo = PosterRepository(application)
    private val historyRepo = WatchHistoryRepository(application)

    // Raw scan result; bumped by [refresh] after file operations.
    private val rawVideos = MutableStateFlow<List<LocalVideoItem>>(emptyList())
    private val loading = MutableStateFlow(true)

    // UI-only state (selection, display mode, sort order, open dialog).
    private val _ui = MutableStateFlow(
        VideosUiState(displayMode = prefs.displayMode, sortOrder = prefs.sortOrder),
    )

    /** Folders the user created this session but that may not yet contain videos. */
    private val createdFolders = MutableStateFlow<List<File>>(emptyList())

    val dialog: StateFlow<VideosDialog?> get() = _dialog.asStateFlow()
    private val _dialog = MutableStateFlow<VideosDialog?>(null)

    /** The video currently shown in the long-press context sheet (null = closed). */
    val contextTarget: StateFlow<VideoUiModel?> get() = _contextTarget.asStateFlow()
    private val _contextTarget = MutableStateFlow<VideoUiModel?>(null)

    // Playback state + fetched posters joined into one source (keeps the outer combine at 5 args).
    private val playbackAndPosters =
        combine(playbackRepo.observeAll(), posterRepo.observeAll()) { playback, posters ->
            playback to posters
        }

    val state: StateFlow<VideosUiState> =
        combine(
            rawVideos,
            playbackAndPosters,
            _ui,
            loading,
            settingsRepo.settings,
        ) { videos, (playback, posters), ui, isLoading, settings ->
            val sectioned = videos.inSection(settings.libraryFolders)
            // Apply the chosen sort order (A-Z by name, else newest / largest first).
            val sorted = when (ui.sortOrder) {
                SortOrder.A_Z -> sectioned.sortedBy { it.displayName.lowercase() }
                SortOrder.DATE_ADDED -> sectioned.sortedByDescending { it.dateAddedSec }
                SortOrder.FILE_SIZE -> sectioned.sortedByDescending { it.sizeBytes }
            }
            val byId = playback.associateBy { it.videoId }
            val posterById = posters.associateBy { it.videoId }
            val models = sorted.map { v ->
                val p = byId[v.id]
                VideoUiModel(
                    item = v,
                    resumeProgress = p?.progress ?: 0f,
                    isPlayed = p?.isPlayed ?: false,
                    posterUrl = posterById[v.id]?.posterUrl,
                )
            }
            ui.copy(
                isLoading = isLoading,
                videos = models,
                rows = groupVideosIntoRows(models),
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), VideosUiState())

    /**
     * Called when the Videos tab appears. Always scans on first load; on subsequent visits it only
     * re-scans when Auto scan is enabled, so new files are picked up automatically when requested.
     */
    fun onAppear() {
        if (settingsRepo.current().autoScan || rawVideos.value.isEmpty()) refresh()
    }

    /**
     * Rescans device storage. [forcePosterRefresh] — the pull-to-refresh gesture — additionally
     * re-runs the artwork lookup for every video on this tab, so a missing *or* wrong poster gets
     * corrected, and holds the refresh indicator until that finishes, since updating artwork is half
     * the point of the gesture. Renamed files are re-looked-up on any refresh.
     */
    fun refresh(forcePosterRefresh: Boolean = false) {
        loading.value = true
        viewModelScope.launch {
            scanner.scanVideos().collect { list ->
                rawVideos.value = list
                // Fetch movie posters for any new videos (cached + throttled; no-op without API key).
                val settings = settingsRepo.current()
                if (!settings.fetchPostersOnScan) {
                    loading.value = false
                } else if (forcePosterRefresh) {
                    try {
                        // Re-query only what this tab shows: a whole-device pass would be far
                        // slower and would touch videos excluded from the library folders. The
                        // unforced pass that follows still gives anything new its first lookup.
                        posterRepo.ensurePosters(list.inSection(settings.libraryFolders), force = true)
                        posterRepo.ensurePosters(list)
                    } finally {
                        loading.value = false
                    }
                } else {
                    loading.value = false
                    viewModelScope.launch { posterRepo.ensurePosters(list) }
                }
            }
        }
    }

    /**
     * The slice of a scan this tab owns: inside the chosen library folders (empty selection = all
     * folders; a checked folder includes its whole subtree, since downloaded videos typically arrive
     * in a sub-folder such as Download/Telegram/) and on this tab's side of the movie/episode split.
     */
    private fun List<LocalVideoItem>.inSection(libraryFolders: Set<String>): List<LocalVideoItem> =
        filter { video ->
            val included = libraryFolders.isEmpty() ||
                libraryFolders.any { root -> video.path.isInsideFolder(root) }
            val isEpisode = seriesNameFromFilename(video.displayName) != null
            included && isEpisode == (section == LibrarySection.TV_SHOWS)
        }

    // --- Display mode ---------------------------------------------------------------------------
    fun setDisplayMode(mode: DisplayMode) {
        prefs.displayMode = mode
        _ui.update { it.copy(displayMode = mode) }
    }

    // --- Sort order -----------------------------------------------------------------------------
    fun setSortOrder(order: SortOrder) {
        prefs.sortOrder = order
        _ui.update { it.copy(sortOrder = order) }
    }

    // --- Selection ------------------------------------------------------------------------------
    fun enterSelection(initialId: Long? = null) = _ui.update {
        it.copy(selectionMode = true, selectedIds = setOfNotNull(initialId))
    }

    fun exitSelection() = _ui.update { it.copy(selectionMode = false, selectedIds = emptySet()) }

    // --- Series groups --------------------------------------------------------------------------
    /** Expands/collapses a series group inline. */
    fun toggleSeries(id: String) = _ui.update {
        val next = if (id in it.expandedSeries) it.expandedSeries - id else it.expandedSeries + id
        it.copy(expandedSeries = next)
    }

    fun toggleSelected(id: Long) = _ui.update {
        val next = if (id in it.selectedIds) it.selectedIds - id else it.selectedIds + id
        it.copy(selectedIds = next)
    }

    // --- Long-press context sheet ---------------------------------------------------------------
    fun openContext(model: VideoUiModel) { _contextTarget.value = model }
    fun closeContext() { _contextTarget.value = null }

    // --- Dialogs --------------------------------------------------------------------------------
    fun showCreateFolder() { _dialog.value = VideosDialog.CreateFolder }
    fun showRename(item: LocalVideoItem) { _dialog.value = VideosDialog.Rename(item) }
    fun showDelete(items: List<LocalVideoItem>) { _dialog.value = VideosDialog.ConfirmDelete(items) }
    fun showMoveTo(items: List<LocalVideoItem>) { _dialog.value = VideosDialog.MoveTo(items) }
    fun dismissDialog() { _dialog.value = null }

    /** Destinations for the Move-to sheet: existing video folders + any folders created this session. */
    fun moveDestinations(): List<VideoFolder> {
        val fromVideos = rawVideos.value
            .mapNotNull { File(it.path).parentFile }
            .groupingBy { it.absolutePath }
            .eachCount()
            .map { (path, count) -> VideoFolder(File(path), count) }
        val fromCreated = createdFolders.value.map { VideoFolder(it, 0) }
        return (fromVideos + fromCreated)
            .distinctBy { it.path }
            .sortedBy { it.name.lowercase() }
    }

    // --- File operations ------------------------------------------------------------------------
    fun createFolder(name: String) = viewModelScope.launch {
        val parent = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        fileRepo.createFolder(parent, name).onSuccess { folder ->
            createdFolders.update { it + folder }
        }
        dismissDialog()
    }

    fun rename(item: LocalVideoItem, newName: String) = viewModelScope.launch {
        fileRepo.rename(File(item.path), newName)
        dismissDialog()
        closeContext()
        refresh()
    }

    fun delete(items: List<LocalVideoItem>) = viewModelScope.launch {
        fileRepo.delete(items.map { File(it.path) })
        items.forEach { playbackRepo.clear(it.id) }
        dismissDialog()
        closeContext()
        exitSelection()
        refresh()
    }

    fun move(items: List<LocalVideoItem>, dest: VideoFolder) = viewModelScope.launch {
        fileRepo.move(items.map { File(it.path) }, dest.dir)
        dismissDialog()
        exitSelection()
        refresh()
    }

    /** Manual "mark as played": records a watch in history, mirroring a full-completion watch. */
    fun markPlayed(item: LocalVideoItem, played: Boolean) = viewModelScope.launch {
        playbackRepo.setPlayed(item.id, played)
        if (played) historyRepo.recordWatch(item)
        closeContext()
    }
}

/** True when this file path sits inside [root] or any of its sub-folders. */
private fun String.isInsideFolder(root: String): Boolean {
    val normalizedRoot = root.trimEnd(File.separatorChar)
    return startsWith(normalizedRoot + File.separatorChar)
}
