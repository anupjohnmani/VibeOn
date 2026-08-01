package com.vibeon.player.ui.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vibeon.player.data.StorageVolume
import com.vibeon.player.data.network.MediaNode
import com.vibeon.player.data.network.MediaServer
import com.vibeon.player.ui.ScrollToTopEffect
import com.vibeon.player.ui.components.SettingsAction
import com.vibeon.player.ui.components.VideoThumbnail
import com.vibeon.player.ui.theme.VideoTitleTextStyle
import java.io.File

/**
 * Browse tab in three sections — Favorites (autoscan folders), Storage (internal + SD), and Local
 * Network (DLNA servers) — that drill into a local file explorer or a network ContentDirectory.
 */
@Composable
fun BrowseScreen(
    viewModel: BrowseViewModel,
    onPlayFile: (File) -> Unit,
    onPlayStream: (url: String, title: String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    scrollToTopTick: Int = 0,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // Hardware back navigates up the tree before leaving the tab.
    BackHandler(enabled = !state.isHome) { viewModel.navigateUp() }

    Column(modifier.fillMaxSize()) {
        // Header: title + up control (hidden at Home), with Settings pinned to the right.
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!state.isHome) {
                Icon(
                    imageVector = Icons.Rounded.ArrowUpward,
                    contentDescription = "Up",
                    modifier = Modifier.clickable { viewModel.navigateUp() }.size(24.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = state.title,
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            SettingsAction(onOpenSettings)
        }

        Box(Modifier.fillMaxSize()) {
            when {
                state.isLoading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.isHome -> HomeSections(state, viewModel, onPlayFile, scrollToTopTick)
                state.location is BrowseLocation.Network ->
                    NetworkListing(state, viewModel, onPlayStream, scrollToTopTick)
                else -> LocalListing(state, viewModel, onPlayFile, scrollToTopTick)
            }
        }
    }
}

@Composable
private fun HomeSections(
    state: BrowseUiState,
    viewModel: BrowseViewModel,
    onPlayFile: (File) -> Unit,
    scrollToTopTick: Int,
) {
    var showAddServer by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    ScrollToTopEffect(scrollToTopTick) { listState.animateScrollToItem(0) }

    if (showAddServer) {
        AddServerDialog(
            state = state,
            onAdd = { address -> viewModel.addManualServer(address) { ok -> if (ok) showAddServer = false } },
            onDismiss = {
                showAddServer = false
                viewModel.dismissAddServerError()
            },
        )
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // --- Section 1: Favorites ---------------------------------------------------------------
        item { SectionHeader("Favorites") }
        if (state.favorites.isEmpty()) {
            item { Hint("Choose favorite folders in Settings → Media library.") }
        } else {
            items(state.favorites, key = { it.absolutePath }) { folder ->
                FolderRow(folder.name, onClick = { viewModel.openLocal(folder) })
            }
        }

        // --- Section 2: Storage -----------------------------------------------------------------
        item { SectionHeader("Storage") }
        items(state.volumes, key = { it.dir.absolutePath }) { vol ->
            VolumeRow(vol, onClick = { viewModel.openLocal(vol.dir) })
        }

        // --- Section 3: Local Network -----------------------------------------------------------
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionHeader("Local Network", Modifier.weight(1f))
                TextButton(onClick = { showAddServer = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("  Add")
                }
                TextButton(onClick = { viewModel.discover() }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("  Scan")
                }
            }
        }
        when {
            state.isDiscovering -> item {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                    Text("  Scanning Wi-Fi…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            state.servers.isEmpty() -> item {
                Hint("No media servers found on your Wi-Fi yet. Use Add to enter one manually.")
            }
            else -> items(state.servers, key = { it.key }) { server ->
                ServerRow(
                    server = server,
                    isFavorite = server.key in state.favoriteServerKeys,
                    onClick = { viewModel.openServer(server) },
                    onToggleFavorite = { viewModel.toggleFavoriteServer(server) },
                    onRemove = if (server.key in state.manualServerKeys) {
                        { viewModel.removeManualServer(server) }
                    } else null,
                )
            }
        }
    }
}

/** Prompts for a media-server address (description URL or `host:port`) and adds it on confirm. */
@Composable
private fun AddServerDialog(
    state: BrowseUiState,
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var address by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!state.isAddingServer) onDismiss() },
        title = { Text("Add media server") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Enter the server's address — an IP and port (e.g. 192.168.1.238:8088), or a full " +
                        "URL. Works with VMedia and DLNA servers.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    singleLine = true,
                    enabled = !state.isAddingServer,
                    placeholder = { Text("192.168.1.238:8088") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    isError = state.addServerError != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                state.addServerError?.let { error ->
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAdd(address) },
                enabled = address.isNotBlank() && !state.isAddingServer,
            ) {
                if (state.isAddingServer) {
                    CircularProgressIndicator(Modifier.size(18.dp))
                } else {
                    Text("Add")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.isAddingServer) { Text("Cancel") }
        },
    )
}

@Composable
private fun LocalListing(
    state: BrowseUiState,
    viewModel: BrowseViewModel,
    onPlayFile: (File) -> Unit,
    scrollToTopTick: Int,
) {
    if (state.folders.isEmpty() && state.videos.isEmpty()) {
        EmptyHere()
        return
    }
    val listState = rememberLazyListState()
    ScrollToTopEffect(scrollToTopTick) { listState.animateScrollToItem(0) }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(state.folders, key = { it.absolutePath }) { folder ->
            FolderRow(folder.name, onClick = { viewModel.openLocal(folder) })
        }
        items(state.videos, key = { it.absolutePath }) { video ->
            FileRow(video, onClick = { onPlayFile(video) })
        }
    }
}

@Composable
private fun NetworkListing(
    state: BrowseUiState,
    viewModel: BrowseViewModel,
    onPlayStream: (String, String) -> Unit,
    scrollToTopTick: Int,
) {
    if (state.netContainers.isEmpty() && state.netItems.isEmpty()) {
        EmptyHere()
        return
    }
    val listState = rememberLazyListState()
    ScrollToTopEffect(scrollToTopTick) { listState.animateScrollToItem(0) }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(state.netContainers, key = { it.id }) { container ->
            FolderRow(container.title, onClick = { viewModel.openContainer(container) })
        }
        items(state.netItems, key = { it.streamUrl }) { item ->
            val onClick = { onPlayStream(item.streamUrl, item.title) }
            if (item.posterUrl != null) {
                NetworkItemRow(item, onClick)
            } else {
                IconRow(item.title, Icons.Rounded.Movie, onClick)
            }
        }
    }
}

/** A streamable item rendered with its remote poster (portrait 2:3), matching the Videos tab. */
@Composable
private fun NetworkItemRow(item: MediaNode.Item, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.width(72.dp).aspectRatio(2f / 3f)) {
            VideoThumbnail(
                uri = item.posterUrl ?: "",
                isPoster = true,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)),
            )
        }
        Text(
            text = item.title,
            style = VideoTitleTextStyle,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

// ---- Rows ---------------------------------------------------------------------------------------

@Composable
private fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}

/** A folder row whose icon follows the chosen accent color. */
@Composable
private fun FolderRow(name: String, onClick: () -> Unit) =
    IconRow(name, Icons.Rounded.Folder, onClick)

@Composable
private fun VolumeRow(volume: StorageVolume, onClick: () -> Unit) =
    IconRow(volume.label, if (volume.removable) Icons.Rounded.SdCard else Icons.Rounded.Storage, onClick)

/**
 * A DLNA server row. Long-press toggles favorite (a star shows when set); manually-added servers
 * carry a trailing button that forgets them.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ServerRow(
    server: MediaServer,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onToggleFavorite()
                },
            )
            .padding(vertical = 14.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(Icons.Rounded.Lan, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(
            text = server.friendlyName,
            style = VideoTitleTextStyle,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isFavorite) {
            Icon(
                Icons.Rounded.Star,
                contentDescription = "Favorite",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        if (onRemove != null) {
            IconButton(onClick = onRemove) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Remove server",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Shared leading-icon row; the icon is tinted with the accent (primary) color. */
@Composable
private fun IconRow(title: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(title, style = VideoTitleTextStyle, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun FileRow(file: File, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.width(120.dp).aspectRatio(16f / 9f)) {
            VideoThumbnail(
                uri = file,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)),
            )
        }
        Text(
            text = file.name,
            style = VideoTitleTextStyle,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EmptyHere() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("Empty folder.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
