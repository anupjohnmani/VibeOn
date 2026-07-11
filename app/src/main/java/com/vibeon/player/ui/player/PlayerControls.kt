package com.vibeon.player.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenLockRotation
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibeon.player.player.AspectRatioMode
import com.vibeon.player.player.AudioOutputOption
import com.vibeon.player.player.PlayerUiState
import com.vibeon.player.player.TrackOption

private val speedPresets = listOf(0.5f, 1f, 1.25f, 1.5f, 2f)

/** Small inner-icon size shared by every control so the cluster stays compact. */
private val ControlIconSize = 18.dp

/** Compact circular icon-button footprint for the transport controls. */
private val ControlButtonSize = 36.dp

/**
 * The control cluster shown inside the immersive bottom overlay. Below the title + scrubber, the
 * transport row holds, left → right:
 *
 * 1. Audio / Subtitle language picker (single button, one menu split into two sections).
 * 2. Auto-rotate lock toggle.
 * 3. Play / Pause.
 * 4. Aspect-ratio picker.
 * 5. Overflow (3-dot) menu — playback speed now, plus room for future features.
 *
 * The whole transport row is centered horizontally and reflows for both portrait and landscape.
 */
@Composable
fun PlayerControls(
    state: PlayerUiState,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSpeedSelected: (Float) -> Unit,
    isOrientationLocked: Boolean,
    onToggleOrientationLock: () -> Unit,
    onAspectRatioSelected: (AspectRatioMode) -> Unit,
    onSelectAudio: (String) -> Unit,
    onSelectSubtitle: (String) -> Unit,
    onDisableSubtitle: () -> Unit,
    onSelectAudioOutput: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Title + precise "current / total" timestamp, on a single compact line.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = state.title,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                text = "${formatTime(state.currentPosition)} / ${formatTime(state.duration)}",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.85f),
                maxLines = 1,
            )
        }

        // Scrubber bound to position / duration (bare overload — stable across material3 alphas).
        Slider(
            value = state.progress,
            onValueChange = { fraction ->
                if (state.duration > 0L) onSeek((fraction * state.duration).toLong())
            },
            modifier = Modifier.fillMaxWidth(),
        )

        // Transport cluster, in the requested left → right order — spread evenly across the width.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 1. Audio / Subtitle languages.
            AudioSubtitleButton(
                audioTracks = state.audioTracks,
                subtitleTracks = state.subtitleTracks,
                subtitlesOff = state.subtitlesOff,
                onSelectAudio = onSelectAudio,
                onSelectSubtitle = onSelectSubtitle,
                onDisableSubtitle = onDisableSubtitle,
            )

            // 2. Auto-rotate lock toggle — a toggle so the locked state shows via checked colors
            // (the icon stays visible against the container) AND by switching to the lock glyph.
            FilledIconToggleButton(
                checked = isOrientationLocked,
                onCheckedChange = { onToggleOrientationLock() },
                modifier = Modifier.size(ControlButtonSize),
            ) {
                Icon(
                    imageVector = if (isOrientationLocked) {
                        Icons.Rounded.ScreenLockRotation
                    } else {
                        Icons.Rounded.ScreenRotation
                    },
                    contentDescription = if (isOrientationLocked) "Unlock orientation" else "Lock orientation",
                    modifier = Modifier.size(ControlIconSize),
                )
            }

            // 3. Play / Pause.
            FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(ControlButtonSize)) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    modifier = Modifier.size(ControlIconSize),
                )
            }

            // 4. Aspect-ratio selector.
            AspectRatioControl(
                current = state.aspectRatioMode,
                onSelected = onAspectRatioSelected,
            )

            // 5. Overflow menu (playback speed, audio output + future features).
            OverflowMenuButton(
                speed = state.playbackSpeed,
                onSpeedSelected = onSpeedSelected,
                audioOutputs = state.audioOutputs,
                isCasting = state.isCasting,
                onSelectAudioOutput = onSelectAudioOutput,
            )
        }
    }
}

/** A small section header used inside the control dropdown menus. */
@Composable
private fun MenuHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

/**
 * Single button opening one menu with two sections — **Audio** (track languages) and **Subtitles**
 * (Off + track languages). Track labels are shown in full (no truncation) so the user can read as
 * much of each language name as possible; the active entry carries a trailing check.
 */
@Composable
private fun AudioSubtitleButton(
    audioTracks: List<TrackOption>,
    subtitleTracks: List<TrackOption>,
    subtitlesOff: Boolean,
    onSelectAudio: (String) -> Unit,
    onSelectSubtitle: (String) -> Unit,
    onDisableSubtitle: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilledIconButton(onClick = { expanded = true }, modifier = Modifier.size(ControlButtonSize)) {
            Icon(
                Icons.Rounded.Translate,
                contentDescription = "Audio and subtitles",
                modifier = Modifier.size(ControlIconSize),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            MenuHeader("Audio")
            if (audioTracks.isEmpty()) {
                DropdownMenuItem(text = { Text("None") }, enabled = false, onClick = {})
            } else {
                audioTracks.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        trailingIcon = { if (option.selected) Icon(Icons.Rounded.Check, contentDescription = "Selected") },
                        onClick = { onSelectAudio(option.id); expanded = false },
                    )
                }
            }

            HorizontalDivider()

            MenuHeader("Subtitles")
            DropdownMenuItem(
                text = { Text("Off") },
                trailingIcon = { if (subtitlesOff) Icon(Icons.Rounded.Check, contentDescription = "Selected") },
                onClick = { onDisableSubtitle(); expanded = false },
            )
            subtitleTracks.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    trailingIcon = { if (option.selected) Icon(Icons.Rounded.Check, contentDescription = "Selected") },
                    onClick = { onSelectSubtitle(option.id); expanded = false },
                )
            }
        }
    }
}

/**
 * Aspect-ratio button (a screen outline with crop marks) that opens a modern bottom sheet listing
 * every [AspectRatioMode]. The active mode is marked with a trailing check.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AspectRatioControl(
    current: AspectRatioMode,
    onSelected: (AspectRatioMode) -> Unit,
) {
    var sheetOpen by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState()

    FilledIconButton(onClick = { sheetOpen = true }, modifier = Modifier.size(ControlButtonSize)) {
        Icon(
            Icons.Rounded.AspectRatio,
            contentDescription = "Aspect ratio",
            modifier = Modifier.size(ControlIconSize),
        )
    }

    if (sheetOpen) {
        ModalBottomSheet(onDismissRequest = { sheetOpen = false }, sheetState = sheetState) {
            Text(
                text = "Aspect ratio",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
            AspectRatioMode.entries.forEach { mode ->
                ListItem(
                    headlineContent = {
                        Text(mode.label, style = MaterialTheme.typography.bodyMedium)
                    },
                    supportingContent = {
                        Text(mode.description, style = MaterialTheme.typography.bodySmall)
                    },
                    trailingContent = {
                        if (mode == current) {
                            Icon(Icons.Rounded.Check, contentDescription = "Selected")
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable {
                        onSelected(mode)
                        sheetOpen = false
                    },
                )
            }
        }
    }
}

/**
 * Overflow (3-dot) menu. Hosts the playback-speed presets and the audio-output picker ("Auto" +
 * every connected output device); a disabled placeholder marks where future features will be added.
 */
@Composable
private fun OverflowMenuButton(
    speed: Float,
    onSpeedSelected: (Float) -> Unit,
    audioOutputs: List<AudioOutputOption>,
    isCasting: Boolean,
    onSelectAudioOutput: (Int?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilledIconButton(onClick = { expanded = true }, modifier = Modifier.size(ControlButtonSize)) {
            Icon(
                Icons.Rounded.MoreVert,
                contentDescription = "More options",
                modifier = Modifier.size(ControlIconSize),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            MenuHeader("Playback speed")
            speedPresets.forEach { preset ->
                DropdownMenuItem(
                    text = { Text("${preset}×") },
                    trailingIcon = { if (preset == speed) Icon(Icons.Rounded.Check, contentDescription = "Selected") },
                    onClick = { onSpeedSelected(preset); expanded = false },
                )
            }

            HorizontalDivider()

            MenuHeader("Audio output")
            if (isCasting) {
                // While casting, audio plays on the receiver; local routing doesn't apply.
                DropdownMenuItem(text = { Text("Playing on Cast device") }, enabled = false, onClick = {})
            } else {
                audioOutputs.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        trailingIcon = { if (option.selected) Icon(Icons.Rounded.Check, contentDescription = "Selected") },
                        onClick = { onSelectAudioOutput(option.id); expanded = false },
                    )
                }
            }

            HorizontalDivider()
            DropdownMenuItem(text = { Text("More features coming soon") }, enabled = false, onClick = {})
        }
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
