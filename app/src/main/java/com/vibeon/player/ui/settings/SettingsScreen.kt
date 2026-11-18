package com.vibeon.player.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vibeon.player.BuildConfig
import com.vibeon.player.data.BackgroundMode
import com.vibeon.player.data.CONTROLS_TIMEOUT_OPTIONS
import com.vibeon.player.data.DisconnectAction
import com.vibeon.player.data.SKIP_OPTIONS
import com.vibeon.player.player.AspectRatioMode
import com.vibeon.player.player.EqualizerPreset
import com.vibeon.player.player.HardwareAcceleration
import com.vibeon.player.ui.components.EqualizerPanel
import com.vibeon.player.ui.theme.AccentColor
import com.vibeon.player.ui.theme.ThemeMode
import com.vibeon.player.ui.theme.scaled
import java.io.File
import java.text.DateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

/**
 * Sectioned settings screen ending in an About section and a credit line. Each section is a
 * collapsible group of rows. Reached from the gear
 * icon in the library headers rather than a tab, so it owns a back arrow via [onBack].
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(),
) {
    val settings by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    Column(modifier.fillMaxSize()) {
        // Header at full size to match the other tabs; the body below is rendered 15% smaller.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineLarge,
            )
        }
        // Render the rest of the tab 15% smaller by scaling the type scale for this subtree only.
        MaterialTheme(
            colorScheme = MaterialTheme.colorScheme,
            shapes = MaterialTheme.shapes,
            typography = MaterialTheme.typography.scaled(0.85f),
        ) {
        LazyColumn(state = listState) {
            // --- Playback ---------------------------------------------------------------------
            item {
                SettingsSection("Playback", Icons.Rounded.PlayCircle) {
                    ChoiceRow(
                        title = "Skip forward",
                        currentLabel = "${settings.skipForwardSec}s",
                        options = SKIP_OPTIONS,
                        selected = settings.skipForwardSec,
                        optionLabel = { "${it}s" },
                        onSelect = viewModel::setSkipForwardSec,
                    )
                    ChoiceRow(
                        title = "Skip backward",
                        currentLabel = "${settings.skipBackwardSec}s",
                        options = SKIP_OPTIONS,
                        selected = settings.skipBackwardSec,
                        optionLabel = { "${it}s" },
                        onSelect = viewModel::setSkipBackwardSec,
                    )
                    Text(
                        text = "Double-tap the right side of the player to skip forward, or the " +
                            "left side to skip backward, by these amounts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    SwitchRow(
                        title = "Tap to pause",
                        description = "Pause or resume by tapping the centre of the player.",
                        checked = settings.tapToPause,
                        onCheckedChange = viewModel::setTapToPause,
                    )
                    BackgroundModeRows(
                        selected = settings.backgroundMode,
                        onSelect = viewModel::setBackgroundMode,
                    )
                    HardwareAccelerationRows(
                        selected = settings.hardwareAcceleration,
                        onSelect = viewModel::setHardwareAcceleration,
                    )
                    ChoiceRow(
                        title = "Default aspect ratio",
                        currentLabel = settings.defaultAspectRatio.label,
                        options = AspectRatioMode.entries,
                        selected = settings.defaultAspectRatio,
                        optionLabel = { it.label },
                        onSelect = viewModel::setDefaultAspectRatio,
                    )
                    SwitchRow(
                        title = "Dual-screen on external display",
                        description = "Show video on a connected HDMI/secondary display while the " +
                            "phone keeps the controls. Otherwise the screen is mirrored.",
                        checked = settings.enableDualScreen,
                        onCheckedChange = viewModel::setEnableDualScreen,
                    )
                    SwitchRow(
                        title = "Keep controls on-screen",
                        description = "Pin the playback controls as a permanent remote; disables the " +
                            "auto-hide timer.",
                        checked = settings.remoteControlPersistence,
                        onCheckedChange = viewModel::setRemoteControlPersistence,
                    )
                    DisconnectActionRows(
                        selected = settings.disconnectAction,
                        onSelect = viewModel::setDisconnectAction,
                    )
                }
            }

            // --- Audio Settings ---------------------------------------------------------------
            item {
                SettingsSection("Audio Settings", Icons.Rounded.GraphicEq) {
                    SwitchRow(
                        title = "Enhanced Dialogue & Night Mode",
                        description = "Normalizes volume peaks and boosts speech frequencies " +
                            "for clearer dialogue.",
                        checked = settings.audioEnhancer,
                        onCheckedChange = viewModel::setAudioEnhancer,
                    )
                    EqualizerRows(
                        selected = settings.equalizerPreset,
                        gains = settings.equalizerGains,
                        onSelect = viewModel::setEqualizerPreset,
                        onCustomGains = viewModel::setEqualizerCustomGains,
                    )
                }
            }

            // --- Appearance -------------------------------------------------------------------
            item {
                SettingsSection("Appearance", Icons.Rounded.Palette) {
                    ThemeChipsRow(selected = settings.themeMode, onSelect = viewModel::setThemeMode)
                    AccentSwatchRow(selected = settings.accent, onSelect = viewModel::setAccent)
                }
            }

            // --- Media library ----------------------------------------------------------------
            item {
                SettingsSection("Media library", Icons.Rounded.VideoLibrary) {
                    FolderPickerRow(
                        selected = settings.libraryFolders,
                        viewModel = viewModel,
                        onApply = viewModel::setLibraryFolders,
                    )
                    SwitchRow(
                        title = "Auto scan",
                        description = "Automatically scan the chosen folders for new videos.",
                        checked = settings.autoScan,
                        onCheckedChange = viewModel::setAutoScan,
                    )
                    SwitchRow(
                        title = "Fetch movie posters",
                        description = "Look up each video's name online and show the movie poster as " +
                            "its thumbnail. Requires internet.",
                        checked = settings.fetchPostersOnScan,
                        onCheckedChange = viewModel::setFetchPostersOnScan,
                    )
                }
            }

            // --- General ----------------------------------------------------------------------
            item {
                SettingsSection("General", Icons.Rounded.Tune) {
                    ChoiceRow(
                        title = "Controls timeout",
                        currentLabel = "${settings.controlsTimeoutSec}s",
                        options = CONTROLS_TIMEOUT_OPTIONS,
                        selected = settings.controlsTimeoutSec,
                        optionLabel = { "${it}s" },
                        onSelect = viewModel::setControlsTimeoutSec,
                    )
                    BackupRestoreRows(viewModel)
                }
            }

            // --- About ------------------------------------------------------------------------
            item {
                SettingsSection("About", Icons.Rounded.Info) {
                    InfoRow(
                        title = "Version",
                        value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    )
                    InfoRow(title = "Release date", value = formatReleaseDate(BuildConfig.RELEASE_DATE))
                }
            }

            // Credit line, always visible at the very bottom of the screen.
            item {
                Text(
                    text = "Developed by Anup using Claude Code",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                )
            }
        }
        }
    }
}

// ---- Reusable building blocks -------------------------------------------------------------------

/** A collapsible titled section with a rotating chevron. */
@Composable
private fun SettingsSection(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "chevron")
    Column {
        ListItem(
            leadingContent = { Icon(icon, contentDescription = null) },
            headlineContent = {
                Text(title, style = MaterialTheme.typography.titleMedium)
            },
            trailingContent = {
                Icon(
                    Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    modifier = Modifier.rotate(rotation),
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clickable { expanded = !expanded },
        )
        AnimatedVisibility(visible = expanded) {
            Column { content() }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onCheckedChange) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { onCheckedChange(!checked) },
    )
}

/** A read-only label / value row (About section). */
@Composable
private fun InfoRow(title: String, value: String) {
    ListItem(
        headlineContent = { Text(title) },
        trailingContent = {
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** Formats the build's ISO release date in the device's locale (e.g. "18 Nov 2026"). */
private fun formatReleaseDate(iso: String): String = runCatching {
    LocalDate.parse(iso).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
}.getOrDefault(iso)

/** A tappable row that kicks off a one-shot action rather than editing a value. */
@Composable
private fun ActionRow(
    title: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        trailingContent = { Icon(Icons.Rounded.ChevronRight, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
    )
}

/**
 * Backup & restore for the Watch History and Watch List, as one JSON document, through the system
 * save/open dialogs. Those list every storage provider on the device, so a backup can be saved
 * straight into Google Drive (or Dropbox, OneDrive, an SD card…) when that app is installed, and
 * otherwise saved locally and uploaded by hand later.
 *
 * Restores merge (newest entry wins), never replace, so importing an old or duplicate file can't
 * lose anything and needs no scary confirmation.
 */
@Composable
private fun BackupRestoreRows(viewModel: SettingsViewModel) {
    val backup by viewModel.backup.collectAsStateWithLifecycle()

    val saveFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let(viewModel::backupToFile) }

    // Deliberately unfiltered: providers report backup files as anything from application/json to
    // octet-stream, and a mime filter that guesses wrong hides the very file being looked for.
    // Picking a non-backup is caught on parse and reported.
    val openFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(viewModel::restoreFromFile) }

    ActionRow(
        title = "Back up watch history & watch list",
        description = "Save them to a file. Pick a folder on this device, or your Google Drive if " +
            "the Drive app is installed — you can also upload the saved file to Drive later.",
        enabled = !backup.busy,
        onClick = { saveFile.launch(viewModel.defaultBackupFileName()) },
    )
    ActionRow(
        title = "Restore from a backup file",
        description = "Pick a VibeOn backup, from this device or a cloud folder. Its entries are " +
            "merged into what's here now — nothing is overwritten unless it's older.",
        enabled = !backup.busy,
        onClick = { openFile.launch(arrayOf("*/*")) },
    )
    BackupStatus(backup)
}

/** Progress, the outcome of the last transfer, and when the most recent backup ran. */
@Composable
private fun BackupStatus(state: BackupUiState) {
    Column(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (state.busy) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    text = "Working…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        state.message?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.isError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }
        if (state.lastBackupAt > 0L) {
            val stamp = remember(state.lastBackupAt) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(Date(state.lastBackupAt))
            }
            Text(
                text = "Last backup: $stamp",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A row showing the current value that opens a single-choice dialog when tapped. */
@Composable
private fun <T> ChoiceRow(
    title: String,
    currentLabel: String,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(currentLabel) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { open = true },
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Done") } },
            title = { Text(title) },
            text = {
                Column {
                    options.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = option == selected,
                                    onClick = { onSelect(option); open = false },
                                )
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = option == selected, onClick = null)
                            Text(optionLabel(option), modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
        )
    }
}

/**
 * A row showing the current value that opens a single-choice popup when tapped, where each option
 * carries its own description. Like [ChoiceRow] but for enums whose options need explaining.
 */
@Composable
private fun <T> DescribedChoiceRow(
    title: String,
    description: String,
    options: List<DescribedOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val currentLabel = options.firstOrNull { it.value == selected }?.label.orEmpty()
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(currentLabel) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { open = true },
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Done") } },
            title = { Text(title) },
            text = {
                Column {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    options.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = option.value == selected,
                                    onClick = { onSelect(option.value); open = false },
                                )
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            RadioButton(selected = option.value == selected, onClick = null)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(option.label)
                                Text(
                                    text = option.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
        )
    }
}

/** A single option for [DescribedChoiceRow]: the backing [value], its [label], and a [description]. */
private data class DescribedOption<T>(val value: T, val label: String, val description: String)

/** Background mode as a single-choice popup with per-option descriptions. */
@Composable
private fun BackgroundModeRows(
    selected: BackgroundMode,
    onSelect: (BackgroundMode) -> Unit,
) {
    DescribedChoiceRow(
        title = "Background mode",
        description = "What playback does when you switch to another app.",
        options = listOf(
            DescribedOption(BackgroundMode.STOP, "Stop", "Pause playback when you leave the app."),
            DescribedOption(BackgroundMode.BACKGROUND, "Play in background", "Keep audio playing with a media notification."),
            DescribedOption(BackgroundMode.PIP, "Play in PIP mode", "Continue in a Picture-in-Picture window."),
        ),
        selected = selected,
        onSelect = onSelect,
    )
}

/** Hardware-acceleration profile as a single-choice popup with per-option descriptions. */
@Composable
private fun HardwareAccelerationRows(
    selected: HardwareAcceleration,
    onSelect: (HardwareAcceleration) -> Unit,
) {
    DescribedChoiceRow(
        title = "Hardware acceleration",
        description = "How videos are decoded. Changes apply to the next video you open.",
        options = listOf(
            DescribedOption(
                HardwareAcceleration.AUTOMATIC, "Automatic",
                "Recommended. Uses hardware decoding and automatically falls back when it fails.",
            ),
            DescribedOption(
                HardwareAcceleration.FULL, "Full acceleration",
                "Hardware decoding with direct-to-screen rendering. Fastest, lowest power.",
            ),
            DescribedOption(
                HardwareAcceleration.DECODING, "Decoding only",
                "Hardware decoding without direct rendering. Fixes glitches on some devices.",
            ),
            DescribedOption(
                HardwareAcceleration.DISABLED, "Software (disabled)",
                "Ignores hardware chips and decodes on the CPU. For legacy or problem files; slower.",
            ),
        ),
        selected = selected,
        onSelect = onSelect,
    )
}

/**
 * Equalizer preset as a single-choice popup with per-option descriptions, followed by the ten
 * band sliders. The sliders show the active curve; dragging one turns it into the Custom preset.
 */
@Composable
private fun EqualizerRows(
    selected: EqualizerPreset,
    gains: List<Double>,
    onSelect: (EqualizerPreset) -> Unit,
    onCustomGains: (List<Double>) -> Unit,
) {
    DescribedChoiceRow(
        title = "Equalizer",
        description = "Tone presets tuned for movie soundtracks. Applies instantly to whatever is " +
            "playing and stacks with Enhanced Dialogue & Night Mode.",
        options = EqualizerPreset.entries.map {
            DescribedOption(it, it.label, it.description)
        },
        selected = selected,
        onSelect = onSelect,
    )
    EqualizerPanel(
        preset = selected,
        gains = gains,
        onPresetSelected = onSelect,
        onCustomGains = onCustomGains,
        showPresets = false,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

/** Disconnect action as a single-choice popup with per-option descriptions. */
@Composable
private fun DisconnectActionRows(
    selected: DisconnectAction,
    onSelect: (DisconnectAction) -> Unit,
) {
    DescribedChoiceRow(
        title = "On external display / Cast disconnect",
        description = "What to do when an HDMI cable is unplugged or a Cast session drops.",
        options = DisconnectAction.entries.map {
            DescribedOption(it, it.label, it.description)
        },
        selected = selected,
        onSelect = onSelect,
    )
}

@Composable
private fun ThemeChipsRow(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("Theme", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            ThemeMode.entries.forEach { mode ->
                FilterChip(
                    selected = mode == selected,
                    onClick = { onSelect(mode) },
                    label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) },
                )
            }
        }
    }
}

@Composable
private fun AccentSwatchRow(selected: AccentColor, onSelect: (AccentColor) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("Accent color", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
            AccentColor.entries.forEach { accent ->
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(accent.seed)
                        .border(
                            width = if (accent == selected) 3.dp else 0.dp,
                            color = MaterialTheme.colorScheme.onSurface,
                            shape = CircleShape,
                        )
                        .clickable { onSelect(accent) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (accent == selected) {
                        Icon(Icons.Rounded.Check, contentDescription = accent.label, tint = Color.White)
                    }
                }
            }
        }
    }
}

/** A row that opens a browsable device folder-tree; check folders to feed the library / autoscan. */
@Composable
private fun FolderPickerRow(
    selected: Set<String>,
    viewModel: SettingsViewModel,
    onApply: (Set<String>) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val summary = if (selected.isEmpty()) "All folders" else "${selected.size} folder(s) selected"
    ListItem(
        leadingContent = { Icon(Icons.Rounded.Folder, contentDescription = null) },
        headlineContent = { Text("Media library folders") },
        supportingContent = { Text("Choose which folders to include. $summary") },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { open = true },
    )
    if (open) {
        FolderTreeDialog(
            initialSelection = selected,
            viewModel = viewModel,
            onApply = { onApply(it); open = false },
            onDismiss = { open = false },
        )
    }
}

/**
 * A folder-tree picker: starts at the device's storage volumes, drills into any folder, and lets the
 * user check folders to include. Checked folders are scanned for new videos and shown under
 * Browse → Favorites. The selection is applied atomically on "Apply".
 */
@Composable
private fun FolderTreeDialog(
    initialSelection: Set<String>,
    viewModel: SettingsViewModel,
    onApply: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val volumes = remember { viewModel.storageVolumes() }
    // Navigation stack of directories; empty = the volume chooser.
    var path by remember { mutableStateOf<List<File>>(emptyList()) }
    var working by remember { mutableStateOf(initialSelection) }

    val current = path.lastOrNull()
    var folders by remember { mutableStateOf<List<File>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(current) {
        if (current != null) {
            loading = true
            folders = viewModel.listFolders(current)
            loading = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onApply(working) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Library folders") },
        text = {
            Column {
                Text(
                    "Checked folders are scanned for new videos and shown under Browse → Favorites. " +
                        "Check none to include every folder.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Breadcrumb + up control.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (current != null) {
                        Icon(
                            Icons.Rounded.ArrowUpward,
                            contentDescription = "Up",
                            modifier = Modifier.clickable { path = path.dropLast(1) }.size(22.dp),
                        )
                        Text(
                            current.absolutePath,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    } else {
                        Text("Storage", style = MaterialTheme.typography.titleSmall)
                    }
                }
                Box(Modifier.fillMaxWidth().heightIn(max = 360.dp).padding(top = 8.dp)) {
                    when {
                        loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        current == null -> LazyColumn {
                            items(volumes) { vol ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { path = listOf(vol.dir) }
                                        .padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        if (vol.removable) Icons.Rounded.SdCard else Icons.Rounded.Storage,
                                        contentDescription = null,
                                    )
                                    Text(vol.label, modifier = Modifier.padding(start = 12.dp))
                                }
                            }
                        }
                        folders.isEmpty() -> Text(
                            "No sub-folders here.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center),
                        )
                        else -> LazyColumn {
                            items(folders, key = { it.absolutePath }) { folder ->
                                val checked = folder.absolutePath in working
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = {
                                            working = if (checked) working - folder.absolutePath
                                            else working + folder.absolutePath
                                        },
                                    )
                                    Text(
                                        folder.name,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { path = path + folder }
                                            .padding(start = 8.dp, top = 12.dp, bottom = 12.dp),
                                    )
                                    Icon(
                                        Icons.Rounded.ChevronRight,
                                        contentDescription = "Open",
                                        modifier = Modifier.clickable { path = path + folder },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}
