package com.vibeon.player.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibeon.player.player.AspectRatioMode
import com.vibeon.player.player.AudioOutputOption
import com.vibeon.player.player.EqualizerPreset
import com.vibeon.player.player.PlayerUiState
import com.vibeon.player.player.TrackOption
import com.vibeon.player.ui.components.EqualizerPanel

private val speedPresets = listOf(0.5f, 1f, 1.25f, 1.5f, 2f)

/**
 * The control cluster shown inside the immersive bottom overlay. Below the title + scrubber, the
 * bottom row holds Netflix-style controls — a white icon over a short label — in equal-width
 * slots, left → right:
 *
 * 1. Audio / Subtitle languages (one menu split into two sections).
 * 2. Playback speed.
 * 3. Audio output.
 * 4. Aspect ratio.
 * 5. Equalizer.
 *
 * Play / pause and skip back / forward live in the centre of the screen, and the rotation lock in
 * the top bar (see ImmersivePlayerScreen).
 */
@Composable
fun PlayerControls(
    state: PlayerUiState,
    onSeek: (Long) -> Unit,
    onSpeedSelected: (Float) -> Unit,
    onAspectRatioSelected: (AspectRatioMode) -> Unit,
    onSelectAudio: (String) -> Unit,
    onSelectSubtitle: (String) -> Unit,
    onDisableSubtitle: () -> Unit,
    onSelectAudioOutput: (Int?) -> Unit,
    onSelectEqualizerPreset: (EqualizerPreset) -> Unit,
    onSetEqualizerGains: (List<Double>) -> Unit,
    /** Lip-sync offset (ms) for phone audio while casting to a DLNA TV. */
    onSetCastAudioDelay: (Int) -> Unit = {},
    /** Reports when a bottom sheet opened from these controls is shown/hidden (pauses auto-hide). */
    onSheetOpenChanged: (Boolean) -> Unit = {},
    /** Lets a remote's Down press move focus onto the first bottom-row control. */
    firstControlFocusRequester: FocusRequester? = null,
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
            enabled = !state.seekUnavailable,
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.seekUnavailable) {
            Text(
                text = "Seeking isn't available for this file (it has no seek index)",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.7f),
            )
        }

        // Equal-width slots, so the controls are evenly spread and all fit even in portrait. Top
        // alignment keeps the icons level if a label wraps to two lines.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            val slot = Modifier.weight(1f)
            AudioSubtitleControl(
                audioTracks = state.audioTracks,
                subtitleTracks = state.subtitleTracks,
                subtitlesOff = state.subtitlesOff,
                subtitlesAvailable = !state.isDlnaCasting,
                onSelectAudio = onSelectAudio,
                onSelectSubtitle = onSelectSubtitle,
                onDisableSubtitle = onDisableSubtitle,
                focusRequester = firstControlFocusRequester,
                modifier = slot,
            )
            SpeedControl(
                speed = state.playbackSpeed,
                onSpeedSelected = onSpeedSelected,
                modifier = slot,
            )
            AudioOutputControl(
                audioOutputs = state.audioOutputs,
                isCasting = state.isCasting,
                isDlnaCasting = state.isDlnaCasting,
                castDeviceName = state.castDeviceName,
                castAudioDeviceId = state.castAudioDeviceId,
                castAudioDelayMs = state.castAudioDelayMs,
                onSelectAudioOutput = onSelectAudioOutput,
                onSetCastAudioDelay = onSetCastAudioDelay,
                modifier = slot,
            )
            AspectRatioControl(
                current = state.aspectRatioMode,
                onSelected = onAspectRatioSelected,
                onSheetOpenChanged = onSheetOpenChanged,
                modifier = slot,
            )
            EqualizerControl(
                preset = state.equalizerPreset,
                gains = state.equalizerGains,
                onSelectPreset = onSelectEqualizerPreset,
                onSetGains = onSetEqualizerGains,
                onSheetOpenChanged = onSheetOpenChanged,
                modifier = slot,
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
 * One bottom-row control: a white icon over a short white label, centered in its slot. The whole
 * slot is the touch target, and it lights up while a remote or keyboard has focus on it.
 */
@Composable
private fun ControlSlot(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(12.dp))
            .background(if (focused) Color.White.copy(alpha = 0.2f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.9f),
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.85f),
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/** "1×", "1.25×", "0.5×" — drops a trailing ".0". */
private fun formatSpeed(speed: Float): String =
    (if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()) + "×"

/**
 * "Audio & Subs" control, opening one menu with two sections —
 * **Audio** (track languages) and **Subtitles** (Off + track languages). Track labels in the menu
 * are shown in full; the active entry carries a trailing check.
 */
@Composable
private fun AudioSubtitleControl(
    audioTracks: List<TrackOption>,
    subtitleTracks: List<TrackOption>,
    subtitlesOff: Boolean,
    subtitlesAvailable: Boolean,
    onSelectAudio: (String) -> Unit,
    onSelectSubtitle: (String) -> Unit,
    onDisableSubtitle: () -> Unit,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        ControlSlot(
            icon = Icons.Rounded.Subtitles,
            label = "Audio & Subs",
            onClick = { expanded = true },
            modifier = Modifier
                .fillMaxWidth()
                .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier),
        )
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
            if (!subtitlesAvailable) {
                // DLNA TVs get no subtitle choice from the app (yet).
                DropdownMenuItem(text = { Text("Not available while casting") }, enabled = false, onClick = {})
                return@DropdownMenu
            }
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

/** "Speed" control, opening the playback-speed presets. */
@Composable
private fun SpeedControl(
    speed: Float,
    onSpeedSelected: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        ControlSlot(
            icon = Icons.Rounded.Speed,
            label = "Speed",
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            MenuHeader("Playback speed")
            speedPresets.forEach { preset ->
                DropdownMenuItem(
                    text = { Text(formatSpeed(preset)) },
                    trailingIcon = { if (preset == speed) Icon(Icons.Rounded.Check, contentDescription = "Selected") },
                    onClick = { onSpeedSelected(preset); expanded = false },
                )
            }
        }
    }
}

/**
 * "Output" control, opening the output picker ("Auto" + every connected device).
 */
@Composable
private fun AudioOutputControl(
    audioOutputs: List<AudioOutputOption>,
    isCasting: Boolean,
    isDlnaCasting: Boolean,
    castDeviceName: String?,
    castAudioDeviceId: Int?,
    castAudioDelayMs: Int,
    onSelectAudioOutput: (Int?) -> Unit,
    onSetCastAudioDelay: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        ControlSlot(
            icon = Icons.Rounded.Speaker,
            label = "Output",
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            MenuHeader("Audio output")
            if (isDlnaCasting) {
                // The TV's own speakers, or "listen on phone": the TV is muted and the phone plays
                // the audio in sync (e.g. into a Bluetooth headset).
                DropdownMenuItem(
                    text = { Text(castDeviceName ?: "TV") },
                    trailingIcon = { if (castAudioDeviceId == null) Icon(Icons.Rounded.Check, contentDescription = "Selected") },
                    onClick = { onSelectAudioOutput(null); expanded = false },
                )
                audioOutputs.filter { it.id != null }.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        trailingIcon = { if (option.id == castAudioDeviceId) Icon(Icons.Rounded.Check, contentDescription = "Selected") },
                        onClick = { onSelectAudioOutput(option.id); expanded = false },
                    )
                }
                if (castAudioDeviceId != null) {
                    HorizontalDivider()
                    CastAudioDelaySlider(castAudioDelayMs, onSetCastAudioDelay)
                }
            } else if (isCasting) {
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
        }
    }
}

/**
 * Lip-sync adjustment for phone audio while casting: moves the phone's audio later (+) or earlier
 * (-) relative to the TV picture, in 50 ms steps.
 */
@Composable
private fun CastAudioDelaySlider(delayMs: Int, onChange: (Int) -> Unit) {
    var value by remember(delayMs) { mutableStateOf(delayMs.toFloat()) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).size(width = 260.dp, height = 88.dp)) {
        val shown = value.toInt()
        Text(
            text = "Audio delay: " + when {
                shown > 0 -> "+$shown ms (later)"
                shown < 0 -> "$shown ms (earlier)"
                else -> "0 ms"
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        Slider(
            value = value,
            onValueChange = { value = (it / 50f).toInt() * 50f },
            onValueChangeFinished = { onChange(value.toInt()) },
            valueRange = -1000f..1000f,
            steps = 39,
        )
    }
}

/**
 * "Aspect" control, opening a bottom sheet listing every
 * [AspectRatioMode]. The active mode is marked with a trailing check.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AspectRatioControl(
    current: AspectRatioMode,
    onSelected: (AspectRatioMode) -> Unit,
    onSheetOpenChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var sheetOpen by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState()
    ReportSheetOpen(sheetOpen, onSheetOpenChanged)

    ControlSlot(
        icon = Icons.Rounded.AspectRatio,
        label = "Aspect",
        onClick = { sheetOpen = true },
        modifier = modifier,
    )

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
 * "Equalizer" control, opening a bottom sheet with the preset chips and
 * per-band sliders ([EqualizerPanel]). Changes apply to the audio live.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EqualizerControl(
    preset: EqualizerPreset,
    gains: List<Double>,
    onSelectPreset: (EqualizerPreset) -> Unit,
    onSetGains: (List<Double>) -> Unit,
    onSheetOpenChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var sheetOpen by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState()
    ReportSheetOpen(sheetOpen, onSheetOpenChanged)

    ControlSlot(
        icon = Icons.Rounded.GraphicEq,
        label = "Equalizer",
        onClick = { sheetOpen = true },
        modifier = modifier,
    )

    if (sheetOpen) {
        ModalBottomSheet(onDismissRequest = { sheetOpen = false }, sheetState = sheetState) {
            // Scrollable so all ten bands stay reachable on a landscape phone.
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                Text(
                    text = "Equalizer",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                )
                EqualizerPanel(
                    preset = preset,
                    gains = gains,
                    onPresetSelected = onSelectPreset,
                    onCustomGains = onSetGains,
                )
            }
        }
    }
}

/**
 * Mirrors a sheet's open state to [onChanged], and reports it closed if the owner leaves the
 * composition while open (e.g. entering PiP), so the auto-hide timer can never get stuck paused.
 */
@Composable
private fun ReportSheetOpen(open: Boolean, onChanged: (Boolean) -> Unit) {
    DisposableEffect(open) {
        onChanged(open)
        onDispose { if (open) onChanged(false) }
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
