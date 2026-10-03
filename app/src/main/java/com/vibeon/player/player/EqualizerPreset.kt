package com.vibeon.player.player

/**
 * Graphic-equalizer presets tuned for movie soundtracks, applied live by [EqualizerAudioProcessor].
 *
 * Each preset is a per-band gain curve over the ten ISO octave centres in [EqualizerPreset.BAND_HZ]
 * (31 Hz … 16 kHz), in decibels. [OFF] is a flat curve and makes the processor a bit-exact bypass.
 * [CUSTOM] is the user's own curve: its [gainsDb] here are a placeholder — the real values live in
 * `AppSettings.equalizerCustomGains` and are edited with the per-band sliders.
 * Every preset carries a user-facing [label] and a one-line [description] for the pickers.
 */
enum class EqualizerPreset(
    val label: String,
    val description: String,
    /** Gain per band in dB, aligned with [BAND_HZ]. Placeholder (flat) for [CUSTOM]. */
    val gainsDb: DoubleArray,
) {
    OFF(
        "Off",
        "Flat response; the soundtrack plays exactly as mixed.",
        doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
    ),

    /** The classic home-theatre curve: a little more weight and air, mids untouched. */
    CINEMA(
        "Cinema",
        "Balanced movie curve: fuller bass and crisper highs with the dialogue range untouched.",
        doubleArrayOf(3.0, 3.0, 2.0, 0.0, 0.0, 0.0, 1.0, 2.0, 3.0, 2.0),
    ),

    /** A stronger V-shape for effects-heavy films. */
    ACTION(
        "Action",
        "Punchy explosions and effects: strong bass with sparkling highs.",
        doubleArrayOf(6.0, 5.0, 3.0, 1.0, 0.0, 0.0, 1.0, 2.0, 4.0, 4.0),
    ),

    /** Presence lift around the speech band, rumble trimmed away. */
    DIALOGUE(
        "Dialogue",
        "Brings voices forward: trims low rumble and lifts the speech band.",
        doubleArrayOf(-3.0, -3.0, -2.0, 0.0, 2.0, 4.0, 4.0, 3.0, 1.0, -1.0),
    ),

    BASS_BOOST(
        "Bass Boost",
        "Deeper, heavier low end for subwoofers, soundbars and bass-light headphones.",
        doubleArrayOf(6.0, 5.0, 4.0, 2.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
    ),

    TREBLE_BOOST(
        "Treble Boost",
        "Extra detail and clarity in the highs for dull-sounding TVs and speakers.",
        doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 2.0, 4.0, 5.0, 5.0),
    ),

    /** Cuts the sub-bass that travels through walls; keeps speech intelligible at low volume. */
    LATE_NIGHT(
        "Late Night",
        "Tames deep bass that carries through walls while keeping dialogue clear at low volume.",
        doubleArrayOf(-6.0, -5.0, -3.0, -1.0, 0.0, 1.0, 2.0, 1.0, -1.0, -3.0),
    ),

    /** Compensates for tiny drivers: drops sub-bass they cannot reproduce, adds body and presence. */
    SMALL_SPEAKERS(
        "Small Speakers",
        "For the phone's own speaker: drops sub-bass it can't reproduce and adds body and presence.",
        doubleArrayOf(-6.0, -3.0, 2.0, 3.0, 2.0, 1.0, 1.0, 2.0, 1.0, 0.0),
    ),

    /** The user's own curve, edited band by band with the sliders. */
    CUSTOM(
        "Custom",
        "Your own curve: drag the band sliders to shape it.",
        doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
    ),
    ;

    companion object {
        /** ISO octave band centres (Hz) of the ten-band graphic equalizer. */
        val BAND_HZ = doubleArrayOf(31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
        val BAND_COUNT: Int get() = BAND_HZ.size

        /** Largest boost or cut a custom band may have, in dB (sliders run −[MAX_GAIN_DB]…+[MAX_GAIN_DB]). */
        const val MAX_GAIN_DB = 12.0

        /** A flat custom curve (all bands at 0 dB). */
        val FLAT_GAINS: List<Double> = List(BAND_HZ.size) { 0.0 }

        /** Short band label for the sliders, e.g. "31", "250", "1k", "16k". */
        fun bandLabel(band: Int): String {
            val hz = BAND_HZ[band]
            return if (hz >= 1000.0) "${(hz / 1000.0).toInt()}k" else "${hz.toInt()}"
        }

        /** Serialises a custom curve for SharedPreferences ("3.0,2.0,…"). */
        fun encodeGains(gains: List<Double>): String = gains.joinToString(",")

        /**
         * Parses a curve written by [encodeGains]. Anything malformed (wrong band count, non-numeric)
         * yields [FLAT_GAINS]; individual values are clamped to ±[MAX_GAIN_DB].
         */
        fun decodeGains(encoded: String?): List<Double> {
            val parts = encoded?.split(',')?.map { it.trim().toDoubleOrNull() } ?: return FLAT_GAINS
            if (parts.size != BAND_HZ.size || parts.any { it == null }) return FLAT_GAINS
            return parts.map { it!!.coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB) }
        }
    }
}
