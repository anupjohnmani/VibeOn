package com.vibeon.player.data

import android.net.Uri

/**
 * A single, indexable local video entry mapped from a [android.provider.MediaStore] cursor row.
 *
 * Immutable + keyed by [id] so it can be used directly as a stable key in Compose lists.
 */
data class LocalVideoItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val path: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val width: Int,
    val height: Int,
) {
    /** Absolute parent directory name (the "folder" this video lives in). */
    val folderName: String
        get() = path.substringBeforeLast('/', "").substringAfterLast('/', "")

    /** Human-readable "1920×1080" style resolution, or "—" when MediaStore had no dimensions. */
    val resolution: String
        get() = if (width > 0 && height > 0) "${width}×${height}" else "—"

    /** "1:23:45" / "4:05" style elapsed string for the supporting metadata row. */
    val formattedDuration: String
        get() {
            val totalSec = durationMs / 1000
            val h = totalSec / 3600
            val m = (totalSec % 3600) / 60
            val s = totalSec % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        }

    /** Compact "734 MB" / "1.2 GB" size string. */
    val formattedSize: String
        get() {
            val kb = 1024.0
            return when {
                sizeBytes >= kb * kb * kb -> "%.1f GB".format(sizeBytes / (kb * kb * kb))
                sizeBytes >= kb * kb -> "%.0f MB".format(sizeBytes / (kb * kb))
                sizeBytes >= kb -> "%.0f KB".format(sizeBytes / kb)
                else -> "$sizeBytes B"
            }
        }
}
