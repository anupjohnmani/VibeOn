package com.vibeon.player.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * A ten-band graphic equalizer that runs inside the ExoPlayer audio sink and shapes the decoded PCM
 * according to the current gain curve (read live from [EqualizerController.gains]: the chosen
 * [EqualizerPreset]'s curve, or the user's custom bands).
 *
 * Each non-flat band is an RBJ peaking-EQ biquad (one-octave bandwidth) centred on an ISO octave
 * frequency; the active bands run as a per-channel cascade. Boosts are paired with a pre-gain of
 * half the largest boost so typical content stays below full scale, and a final hard clamp guards
 * against the rare peak that still overshoots. Bands whose centre sits above ~45% of the sample
 * rate (e.g. 16 kHz at 22.05 kHz) are skipped, as are bands with 0 dB gain.
 *
 * Design constraints honoured (shared with [DialogueEnhancerAudioProcessor]):
 *  - **Zero added latency / no A/V desync:** sample-for-sample, in place.
 *  - **Instant, allocation-free switching:** the curve is checked once per buffer; a change
 *    recomputes ten sets of coefficients into preallocated arrays. When the preset is flat the input
 *    is copied through bit-exact.
 *  - **Safe fallback:** only interleaved 16-bit PCM is handled; any other encoding makes the
 *    processor report inactive so audio bypasses it entirely.
 *
 * Sits first in the chain so the dialogue enhancer's compressor/limiter (when on) also tames any
 * peaks the EQ adds.
 */
@UnstableApi
class EqualizerAudioProcessor : BaseAudioProcessor() {

    private var channelCount = 0
    private var sampleRate = 0

    /** The curve whose coefficients are currently loaded; null forces a reload on the next buffer. */
    private var loadedGains: DoubleArray? = null

    /** Number of bands in use for the loaded curve (non-zero gain, below Nyquist headroom). */
    private var activeBands = 0

    // a0-normalised biquad coefficients, one slot per active band (compacted, in band order).
    private val b0 = DoubleArray(EqualizerPreset.BAND_COUNT)
    private val b1 = DoubleArray(EqualizerPreset.BAND_COUNT)
    private val b2 = DoubleArray(EqualizerPreset.BAND_COUNT)
    private val a1 = DoubleArray(EqualizerPreset.BAND_COUNT)
    private val a2 = DoubleArray(EqualizerPreset.BAND_COUNT)

    // Per-band, per-channel filter state (Transposed Direct Form II), indexed [band * channelCount + ch].
    private var z1 = DoubleArray(0)
    private var z2 = DoubleArray(0)

    /** Linear pre-gain applied before the cascade to leave headroom for the boosted bands. */
    private var preamp = 1.0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Only 16-bit PCM is processed; report inactive for anything else so audio is untouched.
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        z1 = DoubleArray(EqualizerPreset.BAND_COUNT * channelCount)
        z2 = DoubleArray(EqualizerPreset.BAND_COUNT * channelCount)
        // Coefficients depend on the sample rate, so force a reload for the new format.
        loadedGains = null
        // Same format out as in — in-place 16-bit processing.
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        // Nothing to do. The pipeline polls with the shared AudioProcessor.EMPTY_BUFFER, and
        // replaceOutputBuffer(0) can hand back that same object, making the bypass put() below
        // throw "The source buffer is this buffer" (ERROR_CODE_FAILED_RUNTIME_CHECK).
        if (size == 0) return
        val output = replaceOutputBuffer(size).order(ByteOrder.LITTLE_ENDIAN)

        val gains = EqualizerController.gains
        if (gains !== loadedGains) loadCurve(gains)

        // Bypass: a flat curve (or nothing usable at this sample rate) is a bit-exact passthrough.
        if (activeBands == 0) {
            output.put(inputBuffer)
            output.flip()
            return
        }

        val input = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val frames = size / (BYTES_PER_SAMPLE * channelCount)
        val bands = activeBands
        val channels = channelCount
        for (frame in 0 until frames) {
            for (ch in 0 until channels) {
                var x = input.short.toDouble() / SHORT_SCALE * preamp
                // Cascade the active peaking filters for this channel.
                for (band in 0 until bands) {
                    val idx = band * channels + ch
                    val y = b0[band] * x + z1[idx]
                    z1[idx] = b1[band] * x - a1[band] * y + z2[idx]
                    z2[idx] = b2[band] * x - a2[band] * y
                    x = y
                }
                if (x > 1.0) x = 1.0 else if (x < -1.0) x = -1.0
                output.putShort((x * SHORT_MAX).toInt().toShort())
            }
        }
        inputBuffer.position(inputBuffer.limit())
        output.flip()
    }

    /** Resets filter state so a seek or format change starts clean (no carried-over tail). */
    override fun onFlush() {
        z1.fill(0.0)
        z2.fill(0.0)
    }

    /**
     * Recomputes the coefficient set for [gains] at the current sample rate into the preallocated
     * arrays, compacting out flat and out-of-range bands, and resets the filter state.
     */
    private fun loadCurve(gains: DoubleArray) {
        var count = 0
        var maxBoostDb = 0.0
        val nyquistHeadroom = sampleRate * MAX_CENTER_FRACTION
        for (band in 0 until EqualizerPreset.BAND_COUNT) {
            val gainDb = gains[band]
            val centerHz = EqualizerPreset.BAND_HZ[band]
            if (gainDb == 0.0 || centerHz >= nyquistHeadroom) continue
            computePeakingEq(slot = count, centerHz = centerHz, gainDb = gainDb, q = BAND_Q)
            if (gainDb > maxBoostDb) maxBoostDb = gainDb
            count++
        }
        activeBands = count
        // Half the largest boost as headroom: keeps normal content clean without an audible volume drop.
        preamp = 10.0.pow(-(maxBoostDb * HEADROOM_FRACTION) / 20.0)
        z1.fill(0.0)
        z2.fill(0.0)
        loadedGains = gains
    }

    /** Fills coefficient [slot] with a0-normalised RBJ peaking-EQ biquad coefficients. */
    private fun computePeakingEq(slot: Int, centerHz: Double, gainDb: Double, q: Double) {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * centerHz / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)

        val a0 = 1.0 + alpha / a
        b0[slot] = (1.0 + alpha * a) / a0
        b1[slot] = (-2.0 * cosW0) / a0
        b2[slot] = (1.0 - alpha * a) / a0
        a1[slot] = (-2.0 * cosW0) / a0
        a2[slot] = (1.0 - alpha / a) / a0
    }

    private companion object {
        const val BYTES_PER_SAMPLE = 2
        const val SHORT_SCALE = 32768.0
        const val SHORT_MAX = 32767.0

        /** One-octave bandwidth: Q = 1 / (2 * sinh(ln2 / 2)), about 1.41. */
        const val BAND_Q = 1.41

        /** Skip bands centred at or above this fraction of the sample rate (too close to Nyquist). */
        const val MAX_CENTER_FRACTION = 0.45

        /** Fraction of the largest boost that is reserved as pre-gain headroom. */
        const val HEADROOM_FRACTION = 0.5
    }
}
