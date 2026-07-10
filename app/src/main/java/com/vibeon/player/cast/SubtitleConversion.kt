package com.vibeon.player.cast

/** Converts a raw Matroska subtitle block payload into plain cue text (per codec). */
internal object SubtitleText {

    private val ASS_OVERRIDE = Regex("""\{[^}]*}""")

    fun toPlainCue(codecId: String, payload: ByteArray): String {
        val raw = String(payload, Charsets.UTF_8)
        return when (codecId) {
            "S_TEXT/ASS", "S_TEXT/SSA" -> cleanAss(raw)
            else -> raw // SubRip (S_TEXT/UTF8) and WebVTT payloads are already plain cue text
        }.replace("\r\n", "\n").replace('\r', '\n').trim()
    }

    /**
     * An ASS/SSA block stores the Dialogue fields after the timing, i.e.
     * `ReadOrder,Layer,Style,Name,MarginL,MarginR,MarginV,Effect,Text`. We keep the Text field, turn
     * `\N`/`\n` line breaks into newlines, and strip `{\...}` override tags.
     */
    private fun cleanAss(raw: String): String {
        val text = raw.split(",", limit = 9).getOrNull(8) ?: raw
        return text
            .replace("\\N", "\n")
            .replace("\\n", "\n")
            .replace(ASS_OVERRIDE, "")
            .trim()
    }
}

/** Serializes timed cues into a WebVTT document for the Cast receiver. */
internal object VttWriter {

    data class TimedCue(val startMs: Long, val endMs: Long, val text: String)

    fun build(cues: List<TimedCue>): String = buildString {
        append("WEBVTT\n\n")
        cues.forEach { cue ->
            append(formatTime(cue.startMs)).append(" --> ").append(formatTime(cue.endMs)).append('\n')
            append(cue.text).append("\n\n")
        }
    }

    private fun formatTime(ms: Long): String {
        val h = ms / 3_600_000
        val m = (ms % 3_600_000) / 60_000
        val s = (ms % 60_000) / 1000
        val millis = ms % 1000
        return "%02d:%02d:%02d.%03d".format(h, m, s, millis)
    }
}
