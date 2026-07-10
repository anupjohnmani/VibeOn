package com.vibeon.player.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vibeon.player.data.AppSettings
import com.vibeon.player.data.BackgroundMode
import com.vibeon.player.data.FileSystemRepository
import com.vibeon.player.data.DisconnectAction
import com.vibeon.player.data.SettingsRepository
import com.vibeon.player.data.StorageVolume
import com.vibeon.player.player.AspectRatioMode
import com.vibeon.player.player.HardwareAcceleration
import com.vibeon.player.ui.theme.AccentColor
import com.vibeon.player.ui.theme.ThemeMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.io.File

/** Backs the Settings screen: exposes the reactive [AppSettings] and one setter per option. */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = SettingsRepository(application)
    private val fileRepo = FileSystemRepository(application)

    val state: StateFlow<AppSettings> =
        repo.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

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
    fun setControlsTimeoutSec(value: Int) = repo.setControlsTimeoutSec(value)
    fun setHardwareAcceleration(value: HardwareAcceleration) = repo.setHardwareAcceleration(value)
    fun setDefaultAspectRatio(value: AspectRatioMode) = repo.setDefaultAspectRatio(value)
    fun setEnableDualScreen(value: Boolean) = repo.setEnableDualScreen(value)
    fun setRemoteControlPersistence(value: Boolean) = repo.setRemoteControlPersistence(value)
    fun setDisconnectAction(value: DisconnectAction) = repo.setDisconnectAction(value)
}
