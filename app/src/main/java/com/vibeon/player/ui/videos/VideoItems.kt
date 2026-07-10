package com.vibeon.player.ui.videos

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibeon.player.ui.components.VideoThumbnail
import com.vibeon.player.ui.theme.Chartreuse
import com.vibeon.player.ui.theme.VideoTitleTextStyle

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoGridCard(
    model: VideoUiModel,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    // Plain item — no enclosing card and no selected-state fill; selection is shown by the badge.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(6.dp),
    ) {
        val isPoster = model.posterUrl != null
        Box {
            VideoThumbnail(
                uri = model.posterUrl ?: model.item.uri,
                isPoster = isPoster,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(20.dp))
                    .alpha(if (model.isPlayed) 0.55f else 1f),
            )
            PlayedBadge(model, Modifier.align(Alignment.TopEnd).padding(8.dp))
            SelectionBadge(selectionMode, selected, Modifier.align(Alignment.TopStart).padding(8.dp))
            if (model.resumeProgress > 0f) {
                LinearProgressIndicator(
                    progress = { model.resumeProgress },
                    color = Chartreuse,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                )
            }
        }
        Text(
            text = model.item.displayName,
            style = VideoTitleTextStyle,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp),
        )
        Text(
            text = model.item.formattedDuration,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, start = 2.dp, end = 2.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoListItem(
    model: VideoUiModel,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val isPoster = model.posterUrl != null
        // Uniform portrait 2:3 tiles for a consistent poster-wall look: posters fill edge-to-edge,
        // and unmatched video frames are centre-cropped into the same portrait shape.
        Box(
            Modifier
                .width(72.dp)
                .aspectRatio(2f / 3f),
        ) {
            VideoThumbnail(
                uri = model.posterUrl ?: model.item.uri,
                isPoster = isPoster,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(18.dp))
                    .alpha(if (model.isPlayed) 0.55f else 1f),
            )
            if (model.resumeProgress > 0f) {
                LinearProgressIndicator(
                    progress = { model.resumeProgress },
                    color = Chartreuse,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = model.item.displayName,
                style = VideoTitleTextStyle,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = model.item.formattedDuration,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (selectionMode) {
            SelectionBadge(selectionMode = true, selected = selected)
        } else if (model.isPlayed) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = "Played", tint = Chartreuse)
        }
    }
}

/**
 * Header for a collapsible series group. Shows the series' cover thumbnail, title and episode count
 * with a chevron that rotates when [expanded]; tapping toggles its episodes inline. Used in both the
 * list and grid layouts (full-width).
 */
@Composable
fun SeriesHeaderRow(
    row: VideoRow.Series,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val chevronRotation by animateFloatAsState(if (expanded) 180f else 0f, label = "seriesChevron")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val cover = row.cover
        Box(
            Modifier
                .width(72.dp)
                .aspectRatio(2f / 3f),
        ) {
            VideoThumbnail(
                uri = cover.posterUrl ?: cover.item.uri,
                isPoster = cover.posterUrl != null,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(18.dp)),
            )
            // Library glyph marks this tile as a group rather than a single video.
            Icon(
                imageVector = Icons.Rounded.VideoLibrary,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(18.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = row.title,
                style = VideoTitleTextStyle,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${row.count} episodes",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Icon(
            imageVector = Icons.Rounded.ExpandMore,
            contentDescription = if (expanded) "Collapse" else "Expand",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.rotate(chevronRotation),
        )
    }
}

@Composable
private fun PlayedBadge(model: VideoUiModel, modifier: Modifier = Modifier) {
    if (model.isPlayed) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = "Played",
            tint = Chartreuse,
            modifier = modifier.size(22.dp),
        )
    }
}

@Composable
private fun SelectionBadge(selectionMode: Boolean, selected: Boolean, modifier: Modifier = Modifier) {
    if (!selectionMode) return
    Box(modifier, contentAlignment = Alignment.Center) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = if (selected) "Selected" else "Not selected",
            tint = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(24.dp),
        )
    }
}
