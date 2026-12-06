package com.vibeon.player.ui.videos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibeon.player.data.poster.TmdbTitle
import com.vibeon.player.ui.components.VideoThumbnail
import java.util.Locale

/**
 * "Fix artwork": search TMDB and tap the right title to pin its poster on this video (or, for an
 * episode, on the whole show). Opens pre-searched with the title parsed from the filename, best
 * guesses first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FixArtworkSheet(
    state: FixArtworkState,
    onQueryChange: (String) -> Unit,
    onPick: (TmdbTitle) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp).imePadding()) {
            Text("Fix artwork", style = MaterialTheme.typography.titleLarge)
            Text(
                text = if (state.isSeries) {
                    "Applies to all ${state.targets.size} episodes of this show"
                } else {
                    state.fileName
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChange,
                label = { Text(if (state.isSeries) "TV show" else "Movie") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth(),
            )
            Box(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 460.dp).padding(top = 8.dp)) {
                when {
                    state.isSearching -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    state.results.isNotEmpty() -> LazyColumn {
                        items(state.results, key = { it.key }) { result ->
                            ArtworkResultRow(
                                result = result,
                                current = result.posterUrl != null &&
                                    result.posterUrl == state.currentPosterUrl,
                                onClick = { onPick(result) },
                            )
                        }
                    }
                    state.searched -> Hint("No matches for \"${state.query}\".")
                    else -> Hint("Search by title to find the right artwork.")
                }
            }
            if (state.isManual) {
                TextButton(onClick = onReset, modifier = Modifier.align(Alignment.End)) {
                    Text("Use automatic match")
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ArtworkResultRow(result: TmdbTitle, current: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
            // The original-script title tells same-named films apart ("Titans" vs "ടൈറ്റൻസ്").
            result.originalTitle?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = subtitleOf(result),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (current) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Current artwork",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** e.g. "Movie · 2026 · Malayalam". */
private fun subtitleOf(result: TmdbTitle): String = listOfNotNull(
    if (result.mediaType == TmdbTitle.MEDIA_TYPE_TV) "Series" else "Movie",
    result.year?.toString(),
    result.originalLanguage
        ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }
        ?.takeIf { it.isNotBlank() },
).joinToString(" · ")
