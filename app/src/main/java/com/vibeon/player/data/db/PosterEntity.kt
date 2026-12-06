package com.vibeon.player.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Cached result of a TMDB movie-poster lookup for a single video. Keyed by the MediaStore video id
 * so it survives renames/moves. A [STATUS_NO_MATCH] row is stored even when nothing was found, so
 * the lookup is attempted at most once per video.
 *
 * [fileName] records the name the lookup was made from: because the id survives a rename, it is the
 * only signal that a mis-named file has since been corrected and must be looked up again. Null on
 * rows cached before this was tracked.
 *
 * [isManual] marks artwork the user picked with "Fix artwork": automatic lookups (scan, rename,
 * pull-to-refresh) never overwrite it. [resolverVersion] is the
 * [com.vibeon.player.data.poster.PosterMatcher.VERSION] that produced an automatic row; an older one
 * is looked up again so better matching reaches posters that were already cached.
 */
@Entity(tableName = "poster")
data class PosterEntity(
    @PrimaryKey val videoId: Long,
    val posterUrl: String?,
    val title: String?,
    val status: Int,
    val updatedAt: Long = 0L,
    val fileName: String? = null,
    @ColumnInfo(defaultValue = "0") val isManual: Boolean = false,
    @ColumnInfo(defaultValue = "0") val resolverVersion: Int = 0,
) {
    companion object {
        const val STATUS_MATCHED = 0
        const val STATUS_NO_MATCH = 1
    }
}
