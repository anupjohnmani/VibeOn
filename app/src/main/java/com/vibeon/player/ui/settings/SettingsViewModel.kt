package com.vibeon.player.ui.settings

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vibeon.player.data.AppSettings
import com.vibeon.player.data.BackgroundMode
import com.vibeon.player.data.FileSystemRepository
import com.vibeon.player.data.DisconnectAction
import com.vibeon.player.data.SettingsRepository
import com.vibeon.player.data.StorageVolume
import com.vibeon.player.data.UserPrefs
import com.vibeon.player.data.backup.BackupFormatException
import com.vibeon.player.data.backup.BackupIoException
import com.vibeon.player.data.backup.BackupRepository
import com.vibeon.player.data.backup.BackupSummary
import com.vibeon.player.player.AspectRatioMode
import com.vibeon.player.player.EqualizerPreset
import com.vibeon.player.player.HardwareAcceleration
import com.vibeon.player.ui.theme.AccentColor
import com.vibeon.player.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * State of the Backup & restore rows: whether a transfer is in flight, the outcome of the last one,
 * and when the most recent successful backup ran.
 */
data class BackupUiState(
    val busy: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false,
    val lastBackupAt: Long = 0L,
)

/** Backs the Settings screen: exposes the reactive [AppSettings] and one setter per option. */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = SettingsRepository(application)
    private val fileRepo = FileSystemRepository(application)
    private val backupRepo = BackupRepository(application)
    private val prefs = UserPrefs(application)

    val state: StateFlow<AppSettings> =
        repo.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    // --- Backup & restore -------------------------------------------------------------------------

    val backup: StateFlow<BackupUiState> get() = _backup.asStateFlow()
    private val _backup = MutableStateFlow(BackupUiState(lastBackupAt = prefs.lastBackupAt))

    /** Suggested filename for the save dialog, dated so backups don't overwrite silently. */
    fun defaultBackupFileName(): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return "vibeon-backup-$stamp.json"
    }

    /**
     * Writes a backup to the document the user picked in the system save dialog. That dialog lists
     * every storage provider on the device, so the destination can be local storage, an SD card, or
     * a cloud provider like Drive when its app is installed.
     */
    fun backupToFile(uri: Uri) = viewModelScope.launch {
        transfer(BACKUP_FAILED) { backupRepo.writeTo(uri) }?.let { recordBackup(it) }
    }

    fun restoreFromFile(uri: Uri) = viewModelScope.launch {
        transfer(RESTORE_FAILED) { backupRepo.readFrom(uri) }
            ?.let { report("Restored ${it.label}.") }
    }

    /** Runs one transfer, reporting failures; returns null when it failed. */
    private suspend fun transfer(
        fallbackMessage: String,
        block: suspend () -> BackupSummary,
    ): BackupSummary? {
        _backup.update { it.copy(busy = true, message = null, isError = false) }
        return runCatching { block() }.getOrElse { error ->
            fail(error, fallbackMessage)
            null
        }
    }

    private fun recordBackup(summary: BackupSummary) {
        val now = System.currentTimeMillis()
        prefs.lastBackupAt = now
        _backup.update {
            it.copy(
                busy = false,
                isError = false,
                message = "Backed up ${summary.label}.",
                lastBackupAt = now,
            )
        }
    }

    private fun report(message: String) =
        _backup.update { it.copy(busy = false, isError = false, message = message) }

    /**
     * Surfaces a failure. Our own exception types carry text written for the user; anything else
     * (an IOException mid-transfer, say) gets the generic line rather than a stack-trace message.
     */
    private fun fail(error: Throwable, fallback: String) {
        val message = when (error) {
            is BackupFormatException, is BackupIoException -> error.message ?: fallback
            else -> fallback
        }
        _backup.update { it.copy(busy = false, isError = true, message = message) }
    }

    /** Browsable storage volumes (internal + SD) that root the folder-tree picker. */
    fun storageVolumes(): List<StorageVolume> = fileRepo.storageVolumes()

    /** Sub-folders of [dir], A→Z — drives drilling down in the folder-tree picker. */
    suspend fun listFolders(dir: File): List<File> = fileRepo.listChildren(dir).folders

    fun setSkipForwardSec(value: Int) = repo.setSkipForwardSec(value)
    fun setSkipBackwardSec(value: Int) = repo.setSkipBackwardSec(value)
    fun setTapToPause(value: Boolean) = repo.setTapToPause(value)
    fun setBackgroundMode(value: BackgroundMode) = repo.setBackgroundMode(value)
    fun setThemeMode(value: ThemeMode) = repo.setThemeMode(value)
    fun setAccent(value: AccentColor) = repo.setAccent(value)
    fun setLibraryFolders(value: Set<String>) = repo.setLibraryFolders(value)
    fun setAutoScan(value: Boolean) = repo.setAutoScan(value)
    fun setFetchPostersOnScan(value: Boolean) = repo.setFetchPostersOnScan(value)
    fun setAudioEnhancer(value: Boolean) = repo.setAudioEnhancer(value)
    fun setEqualizerPreset(value: EqualizerPreset) = repo.setEqualizerPreset(value)
    fun setEqualizerCustomGains(value: List<Double>) = repo.setEqualizerCustomGains(value)
    fun setControlsTimeoutSec(value: Int) = repo.setControlsTimeoutSec(value)
    fun setHardwareAcceleration(value: HardwareAcceleration) = repo.setHardwareAcceleration(value)
    fun setDefaultAspectRatio(value: AspectRatioMode) = repo.setDefaultAspectRatio(value)
    fun setEnableDualScreen(value: Boolean) = repo.setEnableDualScreen(value)
    fun setRemoteControlPersistence(value: Boolean) = repo.setRemoteControlPersistence(value)
    fun setDisconnectAction(value: DisconnectAction) = repo.setDisconnectAction(value)

    private companion object {
        const val BACKUP_FAILED = "Backup failed. Try a different location."
        const val RESTORE_FAILED = "Restore failed. Check the file and try again."
    }
}
