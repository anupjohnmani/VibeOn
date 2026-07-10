package com.vibeon.player.data

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A folder plus a lightweight count of the videos directly inside it (for the Move-to picker). */
data class VideoFolder(val dir: File, val videoCount: Int) {
    val name: String get() = dir.name
    val path: String get() = dir.absolutePath
}

/** A mounted storage volume the user can browse (internal memory or a removable SD card). */
data class StorageVolume(val dir: File, val label: String, val removable: Boolean)

/** The contents of a directory, split for the Browse explorer. */
data class DirListing(
    val dir: File,
    val folders: List<File>,
    val videos: List<File>,
)

/**
 * File-system operations enabled by All-Files-Access (`MANAGE_EXTERNAL_STORAGE`). Uses plain
 * [File] APIs and re-indexes MediaStore after every mutation so the Videos library stays in sync.
 */
class FileSystemRepository(private val context: Context) {

    val storageRoot: File get() = Environment.getExternalStorageDirectory()

    /**
     * Mounted storage volumes: internal shared storage plus any removable volumes (SD cards / USB).
     * Removable roots are derived from [Context.getExternalFilesDirs] by stripping the app-private
     * `/Android/data/<pkg>/files` tail, which yields each volume's browsable root under All-Files-Access.
     */
    fun storageVolumes(): List<StorageVolume> {
        val volumes = mutableListOf<StorageVolume>()
        val internal = Environment.getExternalStorageDirectory()
        volumes += StorageVolume(internal, "Internal storage", removable = false)

        context.getExternalFilesDirs(null)
            .filterNotNull()
            .forEach { appDir ->
                // ".../<VOLUME>/Android/data/<pkg>/files" → "<VOLUME>"
                val root = appDir.absolutePath.substringBefore("/Android/data/")
                if (root.isNotBlank() && root != internal.absolutePath) {
                    val dir = File(root)
                    if (dir.exists() && volumes.none { it.dir.absolutePath == dir.absolutePath }) {
                        volumes += StorageVolume(dir, "SD card", removable = true)
                    }
                }
            }
        return volumes
    }

    /** Lists sub-folders and video files within [dir] (folders A→Z, then videos A→Z). */
    suspend fun listChildren(dir: File): DirListing = withContext(Dispatchers.IO) {
        val children = dir.listFiles().orEmpty()
        val folders = children.filter { it.isDirectory && !it.isHidden }
            .sortedBy { it.name.lowercase() }
        val videos = children.filter { it.isFile && it.isVideo() }
            .sortedBy { it.name.lowercase() }
        DirListing(dir, folders, videos)
    }

    /** Distinct parent folders that currently contain videos — used as Move-to destinations. */
    suspend fun videoFolders(videoPaths: Collection<String>): List<VideoFolder> =
        withContext(Dispatchers.IO) {
            videoPaths.asSequence()
                .map { File(it).parentFile }
                .filterNotNull()
                .groupingBy { it.absolutePath }
                .eachCount()
                .map { (path, count) -> VideoFolder(File(path), count) }
                .sortedBy { it.name.lowercase() }
        }

    suspend fun createFolder(parent: File, name: String): Result<File> =
        withContext(Dispatchers.IO) {
            val target = File(parent, name.trim())
            when {
                name.isBlank() -> Result.failure(IllegalArgumentException("Folder name is empty"))
                target.exists() -> Result.failure(IllegalStateException("Folder already exists"))
                target.mkdirs() -> Result.success(target)
                else -> Result.failure(IllegalStateException("Could not create folder"))
            }
        }

    suspend fun rename(file: File, newName: String): Result<File> = withContext(Dispatchers.IO) {
        val cleaned = newName.trim()
        if (cleaned.isBlank()) return@withContext Result.failure(IllegalArgumentException("Empty name"))
        // Preserve the original extension if the user didn't type one.
        val finalName = if (cleaned.contains('.')) cleaned else "$cleaned.${file.extension}"
        val target = File(file.parentFile, finalName)
        if (file.renameTo(target)) {
            reindex(file, target)
            Result.success(target)
        } else {
            Result.failure(IllegalStateException("Rename failed"))
        }
    }

    suspend fun move(files: List<File>, destDir: File): Result<Int> = withContext(Dispatchers.IO) {
        if (!destDir.exists() && !destDir.mkdirs()) {
            return@withContext Result.failure(IllegalStateException("Destination unavailable"))
        }
        var moved = 0
        files.forEach { src ->
            val dst = File(destDir, src.name)
            if (src.renameTo(dst)) {
                reindex(src, dst)
                moved++
            }
        }
        Result.success(moved)
    }

    suspend fun delete(files: List<File>): Result<Int> = withContext(Dispatchers.IO) {
        var deleted = 0
        files.forEach { f ->
            if (f.delete()) {
                reindex(f, null)
                deleted++
            }
        }
        Result.success(deleted)
    }

    /** Ask MediaStore to drop the old path and pick up the new one. */
    private fun reindex(old: File, new: File?) {
        val paths = listOfNotNull(old.absolutePath, new?.absolutePath).toTypedArray()
        MediaScannerConnection.scanFile(context, paths, null, null)
    }

    private fun File.isVideo(): Boolean = extension.lowercase() in VIDEO_EXTENSIONS

    companion object {
        val VIDEO_EXTENSIONS = setOf(
            "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "divx", "ts",
            "m4v", "3gp", "mpg", "mpeg", "m2ts", "mts", "vob", "ogv", "rmvb", "asf",
        )
    }
}
