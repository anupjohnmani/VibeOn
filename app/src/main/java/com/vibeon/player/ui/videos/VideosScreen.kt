package com.vibeon.player.ui.videos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vibeon.player.data.DisplayMode
import com.vibeon.player.data.LocalVideoItem
import com.vibeon.player.data.SortOrder
import com.vibeon.player.ui.ScrollToTopEffect
import com.vibeon.player.ui.components.SettingsAction

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideosScreen(
    viewModel: VideosViewModel,
    title: String,
    emptyMessage: String,
    onPlay: (LocalVideoItem, Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    scrollToTopTick: Int = 0,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val dialog by viewModel.dialog.collectAsStateWithLifecycle()
    val contextTarget by viewModel.contextTarget.collectAsStateWithLifecycle()
    val fixArtwork by viewModel.fixArtwork.collectAsStateWithLifecycle()

    Column(modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.weight(1f),
            )
            SettingsAction(onOpenSettings)
        }
        VideosHeader(
            state = state,
            onSelectMode = { viewModel.enterSelection() },
            onExitSelection = viewModel::exitSelection,
            onDisplayMode = viewModel::setDisplayMode,
            onSortOrder = viewModel::setSortOrder,
            onMoveSelected = { viewModel.showMoveTo(state.selectedItems()) },
            onDeleteSelected = { viewModel.showDelete(state.selectedItems()) },
        )

        // Pull down anywhere in the content to rescan device storage for new videos and re-run the
        // artwork lookup for every one of them, fixing missing and mis-matched posters alike
        // (e.g. after correcting a filename).
        PullToRefreshBox(
            isRefreshing = state.isLoading && state.videos.isNotEmpty(),
            onRefresh = { viewModel.refresh(forcePosterRefresh = true) },
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) {
            when {
                state.isLoading && state.videos.isEmpty() ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))

                state.videos.isEmpty() ->
                    // Scrollable so the pull-to-refresh gesture is available even when empty.
                    Box(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            emptyMessage,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                state.displayMode == DisplayMode.GRID ->
                    VideosGrid(state, viewModel, onPlay, scrollToTopTick)
                else -> VideosList(state, viewModel, onPlay, scrollToTopTick)
            }
        }
    }

    // Long-press context sheet.
    contextTarget?.let { target ->
        VideoContextSheet(
            target = target,
            onPlay = { viewModel.closeContext(); onPlay(target.item, true) },
            onPlayFromStart = { viewModel.closeContext(); onPlay(target.item, false) },
            onRename = { viewModel.showRename(target.item) },
            onDelete = { viewModel.showDelete(listOf(target.item)) },
            onTogglePlayed = { viewModel.markPlayed(target.item, !target.isPlayed) },
            onFixArtwork = if (viewModel.canFixArtwork) {
                { viewModel.showFixArtwork(target) }
            } else {
                null
            },
            onDismiss = viewModel::closeContext,
        )
    }

    fixArtwork?.let { state ->
        FixArtworkSheet(
            state = state,
            onQueryChange = viewModel::onArtworkQueryChange,
            onPick = viewModel::pickArtwork,
            onReset = viewModel::resetArtwork,
            onDismiss = viewModel::closeFixArtwork,
        )
    }

    // Dialogs.
    when (val d = dialog) {
        VideosDialog.CreateFolder -> CreateFolderDialog(
            onConfirm = viewModel::createFolder,
            onDismiss = viewModel::dismissDialog,
        )
        is VideosDialog.Rename -> RenameDialog(
            item = d.target,
            onConfirm = { viewModel.rename(d.target, it) },
            onDismiss = viewModel::dismissDialog,
        )
        is VideosDialog.ConfirmDelete -> ConfirmDeleteDialog(
            count = d.targets.size,
            onConfirm = { viewModel.delete(d.targets) },
            onDismiss = viewModel::dismissDialog,
        )
        is VideosDialog.MoveTo -> {
            val folders = remember(d) { viewModel.moveDestinations() }
            MoveToSheet(
                folders = folders,
                onPick = { viewModel.move(d.targets, it) },
                onDismiss = viewModel::dismissDialog,
            )
        }
        null -> Unit
    }
}

@Composable
private fun VideosHeader(
    state: VideosUiState,
    onSelectMode: () -> Unit,
    onExitSelection: () -> Unit,
    onDisplayMode: (DisplayMode) -> Unit,
    onSortOrder: (SortOrder) -> Unit,
    onMoveSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
) {
    // Fixed height in BOTH modes so toggling Select never shifts the list below it.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.selectionMode) {
            IconButton(onClick = onExitSelection) {
                Icon(Icons.Rounded.Close, contentDescription = "Exit selection")
            }
            Text(
                text = "${state.selectedCount} selected",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // Themed, actionable text — Move sits to the left of Delete.
            TextButton(onClick = onMoveSelected, enabled = state.selectedCount > 0) {
                Text("Move")
            }
            TextButton(onClick = onDeleteSelected, enabled = state.selectedCount > 0) {
                Text("Delete")
            }
        } else {
            // "View" picks list/grid; "Sort by" picks the ordering — both as actionable text menus.
            ViewMenu(displayMode = state.displayMode, onSelect = onDisplayMode)
            SortMenu(sortOrder = state.sortOrder, onSelect = onSortOrder)
            Spacer(Modifier.weight(1f))
            // Select as a themed, actionable text at the top-right.
            TextButton(onClick = onSelectMode) {
                Text("Select")
            }
        }
    }
}

/** "View" actionable text that drops down a List / Grid choice. */
@Composable
private fun ViewMenu(displayMode: DisplayMode, onSelect: (DisplayMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Text("View")
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("List") },
                onClick = { onSelect(DisplayMode.LIST); open = false },
                trailingIcon = { if (displayMode == DisplayMode.LIST) SelectedTick() },
            )
            DropdownMenuItem(
                text = { Text("Grid") },
                onClick = { onSelect(DisplayMode.GRID); open = false },
                trailingIcon = { if (displayMode == DisplayMode.GRID) SelectedTick() },
            )
        }
    }
}

/** "Sort by" actionable text that drops down A-Z / Date added / File size. */
@Composable
private fun SortMenu(sortOrder: SortOrder, onSelect: (SortOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Text("Sort by")
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SortOrder.entries.forEach { order ->
                DropdownMenuItem(
                    text = { Text(order.label) },
                    onClick = { onSelect(order); open = false },
                    trailingIcon = { if (order == sortOrder) SelectedTick() },
                )
            }
        }
    }
}

@Composable
private fun SelectedTick() {
    Icon(
        Icons.Rounded.Check,
        contentDescription = "Selected",
        tint = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun VideosGrid(
    state: VideosUiState,
    viewModel: VideosViewModel,
    onPlay: (LocalVideoItem, Boolean) -> Unit,
    scrollToTopTick: Int,
) {
    val gridState = rememberLazyGridState()
    ScrollToTopEffect(scrollToTopTick) { gridState.animateScrollToItem(0) }
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(180.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        state.rows.forEach { row ->
            when (row) {
                is VideoRow.Single -> item(key = row.key) {
                    VideoGridCard(
                        model = row.model,
                        selectionMode = state.selectionMode,
                        selected = row.model.item.id in state.selectedIds,
                        onClick = { onItemClick(state, viewModel, row.model, onPlay) },
                        onLongPress = { onItemLongPress(state, viewModel, row.model) },
                    )
                }
                is VideoRow.Series -> {
                    val expanded = row.id in state.expandedSeries
                    // Header spans the full row; episodes flow as normal cards while expanded.
                    item(key = row.key, span = { GridItemSpan(maxLineSpan) }) {
                        SeriesHeaderRow(row, expanded) { viewModel.toggleSeries(row.id) }
                    }
                    if (expanded) {
                        items(row.episodes, key = { "ep:${it.item.id}" }) { model ->
                            VideoGridCard(
                                model = model,
                                selectionMode = state.selectionMode,
                                selected = model.item.id in state.selectedIds,
                                onClick = { onItemClick(state, viewModel, model, onPlay) },
                                onLongPress = { onItemLongPress(state, viewModel, model) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VideosList(
    state: VideosUiState,
    viewModel: VideosViewModel,
    onPlay: (LocalVideoItem, Boolean) -> Unit,
    scrollToTopTick: Int,
) {
    val listState = rememberLazyListState()
    ScrollToTopEffect(scrollToTopTick) { listState.animateScrollToItem(0) }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.rows.forEach { row ->
            when (row) {
                is VideoRow.Single -> item(key = row.key) {
                    VideoListItem(
                        model = row.model,
                        selectionMode = state.selectionMode,
                        selected = row.model.item.id in state.selectedIds,
                        onClick = { onItemClick(state, viewModel, row.model, onPlay) },
                        onLongPress = { onItemLongPress(state, viewModel, row.model) },
                    )
                }
                is VideoRow.Series -> {
                    val expanded = row.id in state.expandedSeries
                    item(key = row.key) {
                        SeriesHeaderRow(row, expanded) { viewModel.toggleSeries(row.id) }
                    }
                    if (expanded) {
                        items(row.episodes, key = { "ep:${it.item.id}" }) { model ->
                            // Indented under the series header to read as nested episodes.
                            Box(Modifier.padding(start = 16.dp)) {
                                VideoListItem(
                                    model = model,
                                    selectionMode = state.selectionMode,
                                    selected = model.item.id in state.selectedIds,
                                    onClick = { onItemClick(state, viewModel, model, onPlay) },
                                    onLongPress = { onItemLongPress(state, viewModel, model) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun onItemClick(
    state: VideosUiState,
    viewModel: VideosViewModel,
    model: VideoUiModel,
    onPlay: (LocalVideoItem, Boolean) -> Unit,
) {
    if (state.selectionMode) {
        viewModel.toggleSelected(model.item.id)
    } else {
        onPlay(model.item, true) // tap = resume; history is logged on full completion by the player
    }
}

private fun onItemLongPress(
    state: VideosUiState,
    viewModel: VideosViewModel,
    model: VideoUiModel,
) {
    if (state.selectionMode) viewModel.toggleSelected(model.item.id)
    else viewModel.openContext(model) // long-press = context menu
}
