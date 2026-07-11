package com.vibeon.player.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Per-video playback state: where the user left off (for resume), whether it's been watched, and the
 * audio/subtitle track the user last chose so they're restored on resume. Keyed by the MediaStore
 * video id so it survives renames/moves of the underlying file.
 */
@Entity(tableName = "playback_state")
data class PlaybackEntity(
    @PrimaryKey val videoId: Long,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlayed: Boolean = false,
    /** Preferred audio language (BCP-47/ISO code), or null for "no saved preference". */
    val audioLanguage: String? = null,
    /** Preferred subtitle language, or null when none was chosen / subtitles are off. */
    val subtitleLanguage: String? = null,
    /**
     * Position of the chosen audio track within the file's audio tracks. Restores the choice when
     * the track carries no language tag (common in MKVs) or several tracks share a language.
     */
    val audioTrackIndex: Int? = null,
    /** Position of the chosen subtitle track within the file's subtitle tracks (see above). */
    val subtitleTrackIndex: Int? = null,
    /** True when the user explicitly turned subtitles off (distinct from "no preference"). */
    val subtitlesDisabled: Boolean = false,
    val updatedAt: Long = 0L,
) {
    /** 0f..1f watched fraction for the resume progress bar. */
    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}
