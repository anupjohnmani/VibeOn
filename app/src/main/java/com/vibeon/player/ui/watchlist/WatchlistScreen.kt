package com.vibeon.player.ui.watchlist

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vibeon.player.data.WatchlistSort
import com.vibeon.player.data.db.WatchlistEntity
import com.vibeon.player.data.db.key
import com.vibeon.player.data.poster.TmdbTitle
import com.vibeon.player.ui.ScrollToTopEffect
import com.vibeon.player.ui.components.VideoThumbnail
import com.vibeon.player.ui.theme.VideoTitleTextStyle

/**
 * Watch List: a poster wall of movies and shows the user plans to watch. Unlike the Movies / TV Shows
 * tabs these aren't files on the device — they're TMDB titles added via the "+" search, stored with
 * their artwork so the wall renders the same way.
 */
@Composable
fun WatchlistScreen(
    viewModel: WatchlistViewModel,
    modifier: Modifier = Modifier,
    scrollToTopTick: Int = 0,
) {
    val titles by viewModel.items.collectAsStateWithLifecycle()
    val sections by viewModel.sections.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    var showSearch by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<WatchlistEntity?>(null) }
    var pendingRemove by remember { mutableStateOf<WatchlistEntity?>(null) }

    Column(modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Watch List",
                style = MaterialTheme.typography.headlineLarge,
            )
            IconButton(onClick = { showSearch = true }) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Add to watch list",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        if (titles.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "Nothing on your watch list yet.",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Tap + to search for a movie or show to watch later.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        } else {
            // Sorting only makes sense with something on the wall, so it rides with the grid.
            SortMenu(sort = sort, onSelect = viewModel::setSort)

            val gridState = rememberLazyGridState()
            ScrollToTopEffect(scrollToTopTick) { gridState.animateScrollToItem(0) }
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(110.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                sections.forEach { section ->
                    // Headers span the full row so posters keep flowing underneath them.
                    item(key = section.key, span = { GridItemSpan(maxLineSpan) }) {
                        YearHeader(section)
                    }
                    items(section.items, key = { it.key }) { entity ->
                        WatchlistCard(
                            entity = entity,
                            onClick = { detail = entity },
                            onLongPress = { pendingRemove = entity },
                        )
                    }
                }
            }
        }
    }

    if (showSearch) {
        AddTitleDialog(
            viewModel = viewModel,
            addedKeys = titles.map { it.key }.toSet(),
            onDismiss = { showSearch = false; viewModel.resetSearch() },
        )
    }

    detail?.let { entity ->
        DetailDialog(
            entity = entity,
            onRemove = { viewModel.remove(entity); detail = null },
            onDismiss = { detail = null },
        )
    }

    pendingRemove?.let { entity ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("Remove from watch list?") },
            text = { Text("\"${entity.title}\" will be removed from your watch list.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.remove(entity)
                    pendingRemove = null
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) { Text("Cancel") }
            },
        )
    }
}

/**
 * "Sort by" actionable text that drops down the within-year orders, matching the Movies / TV Shows
 * header. Year sections are fixed newest-first, so this only reorders titles inside a section.
 */
@Composable
private fun SortMenu(sort: WatchlistSort, onSelect: (WatchlistSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(start = 12.dp, bottom = 4.dp)) {
        TextButton(onClick = { open = true }) {
            Text("Sort by")
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            WatchlistSort.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    onClick = { onSelect(option); open = false },
                    trailingIcon = {
                        if (option == sort) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                )
            }
        }
    }
}

/** Divides the poster wall: the release year (or "Unknown year") and how many titles sit under it. */
@Composable
private fun YearHeader(section: WatchlistSection) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 2.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = section.label,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "${section.items.size}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 2.dp),
        )
    }
}

/** Human label for an entry's kind + year, e.g. "Movie · 1999" or "Series". */
private fun subtitleOf(mediaType: String, year: Int?): String {
    val kind = if (mediaType == TmdbTitle.MEDIA_TYPE_TV) "Series" else "Movie"
    return if (year != null) "$kind · $year" else kind
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WatchlistCard(
    entity: WatchlistEntity,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(4.dp),
    ) {
        VideoThumbnail(
            uri = entity.posterUrl.orEmpty(),
            isPoster = true,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(18.dp)),
        )
        Text(
            text = entity.title,
            style = VideoTitleTextStyle,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
        Text(
            text = subtitleOf(entity.mediaType, entity.year),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(top = 2.dp, start = 2.dp, end = 2.dp),
        )
    }
}

/** Tap-through detail: the artwork and plot summary plus a direct way off the list. */
@Composable
private fun DetailDialog(
    entity: WatchlistEntity,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entity.title) },
        text = {
            // Scrolls on its own — poster plus a full TMDB overview outruns the dialog on a phone.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // Entries added before TMDB had artwork for them keep the text-only layout rather
                // than showing a poster-shaped placeholder.
                entity.posterUrl?.takeIf { it.isNotBlank() }?.let { poster ->
                    VideoThumbnail(
                        uri = poster,
                        isPoster = true,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(150.dp)
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(16.dp)),
                    )
                }
                Text(
                    text = subtitleOf(entity.mediaType, entity.year),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Text(
                    text = entity.overview.ifBlank { "No description available." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = { TextButton(onClick = onRemove) { Text("Remove") } },
    )
}

/** Search TMDB for a movie or show and add it to the list. Results update as you type. */
@Composable
private fun AddTitleDialog(
    viewModel: WatchlistViewModel,
    addedKeys: Set<String>,
    onDismiss: () -> Unit,
) {
    val search by viewModel.search.collectAsStateWithLifecycle()

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text("Add to watch list") },
        text = {
            Column {
                if (!viewModel.isSearchEnabled) {
                    Text(
                        "Title search needs a TMDB API key. Add TMDB_API_KEY to local.properties and " +
                            "rebuild to enable it.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    return@Column
                }
                OutlinedTextField(
                    value = search.query,
                    onValueChange = viewModel::onQueryChange,
                    label = { Text("Movie or TV show") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth(),
                )
                // Taller cap than the text-sized rows needed, so ~4 poster rows stay in view.
                Box(Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 420.dp).padding(top = 8.dp)) {
                    when {
                        search.isSearching ->
                            CircularProgressIndicator(Modifier.align(Alignment.Center))

                        search.results.isNotEmpty() -> LazyColumn {
                            items(search.results, key = { it.key }) { result ->
                                SearchResultRow(
                                    result = result,
                                    added = result.key in addedKeys,
                                    onAdd = { viewModel.add(result) },
                                )
                            }
                        }

                        search.searched -> Hint("No matches for \"${search.query}\".")
                        else -> Hint("Search by title to find something to watch later.")
                    }
                }
            }
        },
    )
}

@Composable
private fun Hint(text: String) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SearchResultRow(
    result: TmdbTitle,
    added: Boolean,
    onAdd: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Big enough to read as artwork rather than an icon — the poster is how you recognise a
        // title at a glance, and it's the same image the wall will show once added.
        Box(Modifier.width(64.dp).aspectRatio(2f / 3f)) {
            VideoThumbnail(
                uri = result.posterUrl.orEmpty(),
                isPoster = true,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = result.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitleOf(result.mediaType, result.year),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (added) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Already on watch list",
                tint = MaterialTheme.colorScheme.primary,
            )
        } else {
            IconButton(onClick = onAdd) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Add ${result.title}",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
