package com.vibeon.player.ui.browse

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vibeon.player.data.FileSystemRepository
import com.vibeon.player.data.SettingsRepository
import com.vibeon.player.data.StorageVolume
import com.vibeon.player.data.network.MediaNode
import com.vibeon.player.data.network.MediaServer
import com.vibeon.player.data.network.MediaServerRepository
import com.vibeon.player.data.network.VMediaServer
import com.vibeon.player.data.poster.RemotePosterResolver
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** Where the Browse tab currently is. */
sealed interface BrowseLocation {
    /** The sectioned landing page: Favorites / Storage / Local Network. */
    data object Home : BrowseLocation

    /** A folder in local/SD storage. */
    data class Local(val dir: File) : BrowseLocation

    /** A container on a remote media server (DLNA ContentDirectory or VMedia library). */
    data class Network(
        val server: MediaServer,
        val containerId: String,
        val title: String,
    ) : BrowseLocation
}

data class BrowseUiState(
    val location: BrowseLocation = BrowseLocation.Home,
    // --- Home sections ---
    val favorites: List<File> = emptyList(),
    val volumes: List<StorageVolume> = emptyList(),
    val servers: List<MediaServer> = emptyList(),
    /** Keys of the servers in [servers] that were added manually (removable by the user). */
    val manualServerKeys: Set<String> = emptySet(),
    /** Keys of the servers in [servers] the user marked as favorite (sorted to the top). */
    val favoriteServerKeys: Set<String> = emptySet(),
    val isDiscovering: Boolean = false,
    val isAddingServer: Boolean = false,
    val addServerError: String? = null,
    // --- Local explorer ---
    val folders: List<File> = emptyList(),
    val videos: List<File> = emptyList(),
    // --- Network explorer ---
    val netContainers: List<MediaNode.Container> = emptyList(),
    val netItems: List<MediaNode.Item> = emptyList(),
    val isLoading: Boolean = false,
) {
    val isHome: Boolean get() = location is BrowseLocation.Home

    val title: String get() = when (val loc = location) {
        BrowseLocation.Home -> "Browse"
        // At a storage-volume root, show its friendly label (e.g. "Internal storage") instead of the
        // raw directory name (which for internal storage is just "0", from /storage/emulated/0).
        is BrowseLocation.Local ->
            volumes.firstOrNull { it.dir.absolutePath == loc.dir.absolutePath }?.label
                ?: loc.dir.name.ifEmpty { loc.dir.absolutePath }
        is BrowseLocation.Network -> loc.title
    }
}

class BrowseViewModel(application: Application) : AndroidViewModel(application) {

    private val fileRepo = FileSystemRepository(application)
    private val settingsRepo = SettingsRepository(application)
    private val serverRepo = MediaServerRepository(application)

    /** Visited locations below the current one; popped by [navigateUp]. */
    private val backStack = ArrayDeque<BrowseLocation>()

    /** Latest discovered and user-added servers; the Home list is their merged, de-duped union. */
    private var discoveredServers: List<MediaServer> = emptyList()
    private var manualServers: List<MediaServer> = emptyList()
    private var favoriteServerKeys: Set<String> = emptySet()

    /** Fills in TMDB artwork for the listing's items; cancelled whenever the location changes. */
    private var posterJob: Job? = null

    private val _state = MutableStateFlow(BrowseUiState())
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    init {
        go(BrowseLocation.Home, push = false)
        discover()
        // Keep Favorites and manually-added servers in sync with Settings, live — even while this VM
        // is retained across tab switches (so changes made elsewhere reflect here immediately).
        viewModelScope.launch {
            settingsRepo.settings.collect { settings ->
                val favs = settings.libraryFolders.map(::File)
                    .filter { it.exists() && it.isDirectory }
                    .sortedBy { it.name.lowercase() }
                manualServers = settings.manualServers.mapNotNull(MediaServer::decode)
                favoriteServerKeys = settings.favoriteServers
                _state.update { it.copy(favorites = favs) }
                publishServers()
            }
        }
    }

    /**
     * Recomputes the Home server list as manual ∪ discovered. When one machine answers on several
     * protocols (e.g. VMedia REST *and* DLNA on the same host), it collapses to a single row — the
     * VMedia entry wins because it carries poster art. Servers whose host can't be parsed stay distinct.
     */
    private fun publishServers() {
        // Collapse duplicate hosts first (VMedia wins for its poster art), then float favorites to the
        // top. Done in two passes so a favorite never gets dropped by [distinctBy] in favor of a
        // non-favorite twin on the same host.
        val merged = (manualServers + discoveredServers)
            .sortedByDescending { it is VMediaServer }
            .distinctBy { it.host ?: it.key }
            .sortedByDescending { it.key in favoriteServerKeys }
        _state.update {
            it.copy(
                servers = merged,
                manualServerKeys = manualServers.map { s -> s.key }.toSet(),
                favoriteServerKeys = favoriteServerKeys,
            )
        }
    }

    // --- Navigation -----------------------------------------------------------------------------

    fun openLocal(dir: File) = go(BrowseLocation.Local(dir), push = true)

    /** Opens a server at its root container. */
    fun openServer(server: MediaServer) =
        go(BrowseLocation.Network(server, server.rootId, server.friendlyName), push = true)

    fun openContainer(container: MediaNode.Container) =
        go(BrowseLocation.Network(container.server, container.id, container.title), push = true)

    /** Navigate up. Returns false at Home so the system handles the back press. */
    fun navigateUp(): Boolean {
        val prev = backStack.removeLastOrNull() ?: return false
        go(prev, push = false)
        return true
    }

    private fun go(location: BrowseLocation, push: Boolean) {
        posterJob?.cancel()
        if (push) backStack.addLast(_state.value.location)
        when (location) {
            BrowseLocation.Home -> {
                _state.update {
                    it.copy(
                        location = BrowseLocation.Home,
                        volumes = fileRepo.storageVolumes(),
                        favorites = favoriteFolders(),
                        isLoading = false,
                    )
                }
            }

            is BrowseLocation.Local -> {
                _state.update { it.copy(location = location, isLoading = true) }
                viewModelScope.launch {
                    val listing = fileRepo.listChildren(location.dir)
                    _state.update {
                        it.copy(folders = listing.folders, videos = listing.videos, isLoading = false)
                    }
                }
            }

            is BrowseLocation.Network -> {
                _state.update { it.copy(location = location, isLoading = true) }
                viewModelScope.launch {
                    val children = serverRepo.browse(location.server, location.containerId)
                    val items = children.filterIsInstance<MediaNode.Item>()
                    _state.update {
                        it.copy(
                            netContainers = children.filterIsInstance<MediaNode.Container>(),
                            netItems = items,
                            isLoading = false,
                        )
                    }
                    resolveMissingPosters(location, items)
                }
            }
        }
    }

    /**
     * Looks up a TMDB poster for every item the server sent without artwork, publishing each one as
     * it arrives so the list fills in progressively. Results only apply while [location] is still
     * the one on screen.
     */
    private fun resolveMissingPosters(location: BrowseLocation.Network, items: List<MediaNode.Item>) {
        posterJob?.cancel()
        val missing = items.filter { it.posterUrl == null }
        if (missing.isEmpty() || !RemotePosterResolver.isEnabled) return
        posterJob = viewModelScope.launch {
            missing.map { item ->
                async {
                    val poster = RemotePosterResolver.posterFor(item.title) ?: return@async
                    _state.update { state ->
                        if (state.location != location) return@update state
                        state.copy(
                            netItems = state.netItems.map {
                                if (it.streamUrl == item.streamUrl) it.copy(posterUrl = poster) else it
                            },
                        )
                    }
                }
            }.awaitAll()
        }
    }

    /** Re-scan the Wi-Fi network for DLNA media servers (Section 3). */
    fun discover() {
        if (_state.value.isDiscovering) return
        _state.update { it.copy(isDiscovering = true) }
        viewModelScope.launch {
            discoveredServers = serverRepo.discover()
            publishServers()
            _state.update { it.copy(isDiscovering = false) }
        }
    }

    /**
     * Resolves [address] (a VMedia/DLNA URL or `host[:port]`) and, on success, persists it as a manual
     * server. [onResult] runs on the main thread with whether a server was reached, so the caller can
     * dismiss its dialog; failures surface via [BrowseUiState.addServerError].
     */
    fun addManualServer(address: String, onResult: (Boolean) -> Unit = {}) {
        if (_state.value.isAddingServer) return
        _state.update { it.copy(isAddingServer = true, addServerError = null) }
        viewModelScope.launch {
            val server = serverRepo.resolveManual(address)
            if (server == null) {
                _state.update {
                    it.copy(
                        isAddingServer = false,
                        addServerError = "Couldn't reach a media server at that address.",
                    )
                }
                onResult(false)
                return@launch
            }
            // Persist; the settings collector re-derives manualServers and republishes the list.
            settingsRepo.setManualServers(settingsRepo.current().manualServers + server.encode())
            _state.update { it.copy(isAddingServer = false, addServerError = null) }
            onResult(true)
        }
    }

    /** Forgets a previously added manual server (no effect on discovered ones). */
    fun removeManualServer(server: MediaServer) {
        val remaining = settingsRepo.current().manualServers
            .filterNot { MediaServer.decode(it)?.key == server.key }
            .toSet()
        settingsRepo.setManualServers(remaining)
    }

    /** Toggles a server's favorite mark; favorites are persisted by key and sort to the top. */
    fun toggleFavoriteServer(server: MediaServer) {
        val current = settingsRepo.current().favoriteServers
        val updated = if (server.key in current) current - server.key else current + server.key
        settingsRepo.setFavoriteServers(updated)
    }

    fun dismissAddServerError() = _state.update { it.copy(addServerError = null) }

    private fun favoriteFolders(): List<File> =
        settingsRepo.current().libraryFolders
            .map(::File)
            .filter { it.exists() && it.isDirectory }
            .sortedBy { it.name.lowercase() }
}
