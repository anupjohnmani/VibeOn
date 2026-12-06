package com.vibeon.player.ui.videos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Bottom-sheet menu shown on long-press of a video: Play (resume), Play from Start, Rename, Delete,
 * Mark as played / unplayed, Fix artwork (when TMDB is configured) — each with a leading icon.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoContextSheet(
    target: VideoUiModel,
    onPlay: () -> Unit,
    onPlayFromStart: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onTogglePlayed: () -> Unit,
    /** Null hides the entry (no TMDB key). */
    onFixArtwork: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(
                text = target.item.displayName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )

            ContextRow(Icons.Rounded.PlayArrow, "Play", onPlay)
            ContextRow(Icons.Rounded.Replay, "Play from Start", onPlayFromStart)
            ContextRow(Icons.Rounded.DriveFileRenameOutline, "Rename", onRename)
            ContextRow(Icons.Rounded.Delete, "Delete", onDelete)
            ContextRow(
                icon = if (target.isPlayed) Icons.Rounded.RadioButtonUnchecked else Icons.Rounded.CheckCircle,
                label = if (target.isPlayed) "Mark as unplayed" else "Mark as played",
                onClick = onTogglePlayed,
            )
            onFixArtwork?.let { ContextRow(Icons.Rounded.ImageSearch, "Fix artwork", it) }
        }
    }
}

@Composable
private fun ContextRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
        Text(label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
