package com.vibeon.player.ui.player

import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView

/**
 * Subtitles as plain white text — no black box behind each line (the system caption default).
 * A thin black outline keeps the text legible over bright scenes in place of the box.
 */
@UnstableApi
private val PlainSubtitleStyle = CaptionStyleCompat(
    /* foregroundColor = */ Color.WHITE,
    /* backgroundColor = */ Color.TRANSPARENT,
    /* windowColor = */ Color.TRANSPARENT,
    /* edgeType = */ CaptionStyleCompat.EDGE_TYPE_OUTLINE,
    /* edgeColor = */ Color.BLACK,
    /* typeface = */ null,
)

/** Applies [PlainSubtitleStyle] to this view's subtitles. */
@UnstableApi
fun PlayerView.usePlainSubtitles() {
    subtitleView?.setStyle(PlainSubtitleStyle)
}
