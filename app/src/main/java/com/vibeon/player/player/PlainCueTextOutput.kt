package com.vibeon.player.player

import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.text.TextOutput

/**
 * Wraps the player's [TextOutput] so every subtitle cue arrives without a background box: the cue's
 * window color is cleared and any [BackgroundColorSpan] in its text is removed. Those are how
 * subtitle files carry their own boxes (ASS/SSA "opaque box" styles, WebVTT / TTML background
 * colors); everything else — italics, colors, positioning — is kept.
 *
 * Image-based subtitles (PGS / VobSub) are pictures with the box drawn in, so they pass through
 * unchanged.
 */
@UnstableApi
class PlainCueTextOutput(private val delegate: TextOutput) : TextOutput {

    override fun onCues(cueGroup: CueGroup) {
        delegate.onCues(CueGroup(cueGroup.cues.map(::stripBackground), cueGroup.presentationTimeUs))
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onCues(cues: List<Cue>) {
        delegate.onCues(cues.map(::stripBackground))
    }

    private fun stripBackground(cue: Cue): Cue {
        val builder = cue.buildUpon().clearWindowColor()
        val text = cue.text
        if (text is Spanned) {
            val spans = text.getSpans(0, text.length, BackgroundColorSpan::class.java)
            if (spans.isNotEmpty()) {
                val plain = SpannableString(text)
                spans.forEach(plain::removeSpan)
                builder.setText(plain)
            }
        }
        return builder.build()
    }
}
