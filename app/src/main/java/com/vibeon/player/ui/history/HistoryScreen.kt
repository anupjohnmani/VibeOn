package com.vibeon.player.ui.history

import android.content.ContentUris
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vibeon.player.data.db.WatchHistoryEntity
import com.vibeon.player.data.db.WatchedTitleEntity
import com.vibeon.player.data.db.toWatchlist
import com.vibeon.player.ui.ScrollToTopEffect
import com.vibeon.player.ui.components.VideoThumbnail
import com.vibeon.player.ui.theme.VideoTitleTextStyle
import com.vibeon.player.ui.watchlist.TitleDetailDialog
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Watch History: a poster-wall timeline of everything watched, grouped into time buckets. Entries
 * persist (with cached artwork) even after the source file is deleted; those are dimmed and tagged.
 */
@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel,
    onPlay: (WatchHistoryEntity) -> Unit,
    modifier: Modifier = Modifier,
    scrollToTopTick: Int = 0,
) {
    val sections by viewModel.sections.collectAsStateWithLifecycle()
    val totalWatchedMs by viewModel.totalWatchedMs.collectAsStateWithLifecycle()
    var showClearDialog by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<HistoryItem?>(null) }
    var detail by remember { mutableStateOf<WatchedTitleEntity?>(null) }
    val context = LocalContext.current

    Column(modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Watch history",
                style = MaterialTheme.typography.headlineLarge,
            )
            if (sections.isNotEmpty()) {
                Text(
                    text = "Clear history",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showClearDialog = true }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }

        // Centered hero stat: total time watched across the whole history. Hidden on the empty state.
        if (sections.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = formatWatchedTotal(totalWatchedMs),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "Total watched",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        pendingDelete?.let { item ->
            val title = when (item) {
                is PlayedItem -> item.entity.title
                is MarkedItem -> item.title.title
            }
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                title = { Text("Remove from history?") },
                text = { Text("\"$title\" will be removed from your watch history.") },
                confirmButton = {
                    TextButton(onClick = {
                        when (item) {
                            is PlayedItem -> viewModel.delete(item.entity)
                            is MarkedItem -> viewModel.delete(item.title)
                        }
                        pendingDelete = null
                    }) { Text("Remove") }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
                },
            )
        }

        detail?.let { entity ->
            TitleDetailDialog(
                entity = entity.toWatchlist(),
                primaryActionLabel = "Unwatched",
                onPrimaryAction = {
                    viewModel.markUnwatched(entity)
                    detail = null
                    Toast.makeText(
                        context,
                        "\"${entity.title}\" moved back to your watch list.",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                onRemove = { viewModel.delete(entity); detail = null },
                onDismiss = { detail = null },
                extraLine = "Marked watched: ${watchedDateFormat.format(Date(entity.watchedAt))}",
            )
        }

        if (showClearDialog) {
            AlertDialog(
                onDismissRequest = { showClearDialog = false },
                title = { Text("Clear watch history?") },
                text = { Text("This removes every entry from your watch history. This can't be undone.") },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.clearHistory()
                        showClearDialog = false
                    }) { Text("Clear") }
                },
                dismissButton = {
                    TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
                },
            )
        }

        if (sections.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Nothing watched yet.",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }
        val gridState = rememberLazyGridState()
        ScrollToTopEffect(scrollToTopTick) { gridState.animateScrollToItem(0) }
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(110.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            sections.forEach { section ->
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = section.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                    )
                }
                items(section.items, key = { it.key }) { item ->
                    when (item) {
                        is PlayedItem ->
                            HistoryCard(item, onPlay, onLongPress = { pendingDelete = item })
                        is MarkedItem -> MarkedCard(
                            item,
                            onClick = { detail = item.title },
                            onLongPress = { pendingDelete = item },
                        )
                    }
                }
            }
        }
    }
}

/** Compact human label for an aggregate watch total, e.g. "12h 34m", "45m", "0m". */
private fun formatWatchedTotal(ms: Long): String {
    val totalMin = (ms / 60_000).coerceAtLeast(0)
    val h = totalMin / 60
    val m = totalMin % 60
    return when {
        h > 0 -> "${h}h ${m}m"
        m > 0 -> "${m}m"
        else -> "0m"
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryCard(
    item: PlayedItem,
    onPlay: (WatchHistoryEntity) -> Unit,
    onLongPress: () -> Unit,
) {
    val entity = item.entity
    // Artwork priority: the TMDB movie poster first, then the cached frame, else decode the live video
    // via its MediaStore content URI (a raw File path isn't readable under scoped storage, so it must
    // be the content:// URI — the same source the Videos grid decodes from). isPoster is true for the
    // first two (still images loaded directly) and false for the content URI (a video frame to decode).
    val thumbFile = entity.thumbPath?.let(::File)?.takeIf { it.exists() }
    val contentUri = ContentUris.withAppendedId(
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        entity.videoId,
    )
    val art: Any
    val isPoster: Boolean
    when {
        entity.posterUrl != null -> { art = entity.posterUrl; isPoster = true }
        thumbFile != null -> { art = thumbFile; isPoster = true }
        else -> { art = contentUri; isPoster = false }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(
                onClick = { if (item.available) onPlay(entity) },
                onLongClick = onLongPress,
            )
            .padding(4.dp),
    ) {
        Box {
            VideoThumbnail(
                uri = art,
                isPoster = isPoster,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(18.dp))
                    .alpha(if (item.available) 1f else 0.45f),
            )
        }
        Text(
            text = entity.title,
            style = VideoTitleTextStyle,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
    }
}

private val watchedDateFormat: DateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)

/**
 * A Watch List title marked watched. Same footprint as [HistoryCard] so the wall stays even; a small
 * "Watched" tag on the poster tells it apart from something played in the app. Tap for details.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MarkedCard(
    item: MarkedItem,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    val entity = item.title
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(4.dp),
    ) {
        Box {
            VideoThumbnail(
                uri = entity.posterUrl.orEmpty(),
                isPoster = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(18.dp)),
            )
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = "Watched",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Text(
            text = entity.title,
            style = VideoTitleTextStyle,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
    }
}
