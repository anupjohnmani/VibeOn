package com.vibeon.player.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * A lightweight, real-time audio enhancer that runs inside the ExoPlayer audio sink and applies, in
 * order, per audio buffer:
 *
 *  1. **Dialogue boost** — a single RBJ peaking-EQ biquad centred in the speech band (~150–4000 Hz)
 *     with a +3 dB lift, sharpening intelligibility of voices.
 *  2. **Loudness normalization ("night mode")** — a feed-forward compressor: a peak envelope
 *     follower with attack/release smoothing attenuates content above a threshold (taming explosion
 *     spikes), while a constant makeup gain lifts quieter content. A final hard-limit guards against
 *     clipping.
 *
 * Design constraints honoured:
 *  - **Zero added latency / no A/V desync:** processing is sample-for-sample in place (the output
 *    holds exactly the frames the input held). No lookahead — a fast attack handles transients.
 *  - **Instant, allocation-free toggling:** [AudioEnhancerController.enabled] is read once per
 *    buffer; when off, the input is copied through bit-exact (native audio). All per-channel state is
 *    sized once in [onConfigure], so the hot path in [queueInput] allocates nothing.
 *  - **Safe fallback:** only interleaved 16-bit PCM is handled; any other encoding makes the
 *    processor report inactive so that audio bypasses it entirely.
 *
 * A single compressor gain is shared across channels (driven by the loudest channel) so the stereo
 * image is never shifted.
 */
@UnstableApi
class DialogueEnhancerAudioProcessor : BaseAudioProcessor() {

    private var channelCount = 0
    private var sampleRate = 0

    // RBJ peaking-EQ biquad coefficients (a0-normalised), shared across all channels.
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0

    // Per-channel biquad state (Transposed Direct Form II).
    private var z1 = DoubleArray(0)
    private var z2 = DoubleArray(0)

    // Per-frame EQ output, reused so [queueInput] does not allocate.
    private var scratch = DoubleArray(0)

    // Compressor state.
    private var envelope = 0.0
    private var gain = 1.0
    private var attackCoeff = 0.0
    private var releaseCoeff = 0.0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Only 16-bit PCM is processed; report inactive for anything else so audio is untouched.
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        z1 = DoubleArray(channelCount)
        z2 = DoubleArray(channelCount)
        scratch = DoubleArray(channelCount)
        computePeakingEq(centerHz = SPEECH_CENTER_HZ, gainDb = SPEECH_GAIN_DB, q = SPEECH_Q)
        // One-pole smoothing coefficients from time constants: coeff = exp(-1 / (seconds * fs)).
        attackCoeff = exp(-1.0 / (ATTACK_SEC * sampleRate))
        releaseCoeff = exp(-1.0 / (RELEASE_SEC * sampleRate))
        // Same format out as in — in-place 16-bit processing.
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        // Nothing to do; see EqualizerAudioProcessor.queueInput. Empty polls use the shared
        // EMPTY_BUFFER, which replaceOutputBuffer(0) can return as the output too.
        if (size == 0) return
        val output = replaceOutputBuffer(size).order(ByteOrder.LITTLE_ENDIAN)

        // Bypass: bit-exact passthrough restores default native audio at trivial cost.
        if (!AudioEnhancerController.enabled) {
            output.put(inputBuffer)
            output.flip()
            return
        }

        val input = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val frames = size / (BYTES_PER_SAMPLE * channelCount)
        for (frame in 0 until frames) {
            // 1) Per-channel peaking EQ; track the frame's peak magnitude for the compressor.
            var peak = 0.0
            for (ch in 0 until channelCount) {
                val x = input.short.toDouble() / SHORT_SCALE
                val y = b0 * x + z1[ch]
                z1[ch] = b1 * x - a1 * y + z2[ch]
                z2[ch] = b2 * x - a2 * y
                scratch[ch] = y
                val mag = abs(y)
                if (mag > peak) peak = mag
            }

            // 2) Peak envelope follower (fast attack, slow release).
            val envCoeff = if (peak > envelope) attackCoeff else releaseCoeff
            envelope = envCoeff * envelope + (1 - envCoeff) * peak

            // 3) Target gain: compress above the threshold, unity below (makeup applied to all).
            val target = if (envelope > THRESHOLD) {
                (THRESHOLD + (envelope - THRESHOLD) / RATIO) / envelope
            } else {
                1.0
            }
            // Smooth the gain (attack when reducing, release when recovering) to avoid pumping.
            val gainCoeff = if (target < gain) attackCoeff else releaseCoeff
            gain = gainCoeff * gain + (1 - gainCoeff) * target

            // 4) Apply gain + makeup, hard-limit to [-1, 1], write back as 16-bit.
            for (ch in 0 until channelCount) {
                var v = scratch[ch] * gain * MAKEUP_GAIN
                if (v > 1.0) v = 1.0 else if (v < -1.0) v = -1.0
                output.putShort((v * SHORT_MAX).toInt().toShort())
            }
        }
        inputBuffer.position(inputBuffer.limit())
        output.flip()
    }

    /** Resets filter + compressor state so a seek or format change starts clean (no carried-over tail). */
    override fun onFlush() {
        envelope = 0.0
        gain = 1.0
        z1.fill(0.0)
        z2.fill(0.0)
    }

    /** Computes a0-normalised RBJ peaking-EQ biquad coefficients for the configured sample rate. */
    private fun computePeakingEq(centerHz: Double, gainDb: Double, q: Double) {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * centerHz / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)

        val a0 = 1.0 + alpha / a
        b0 = (1.0 + alpha * a) / a0
        b1 = (-2.0 * cosW0) / a0
        b2 = (1.0 - alpha * a) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha / a) / a0
    }

    private companion object {
        const val BYTES_PER_SAMPLE = 2
        const val SHORT_SCALE = 32768.0
        const val SHORT_MAX = 32767.0

        // Dialogue boost: a broad peak across the speech band.
        const val SPEECH_CENTER_HZ = 1800.0
        const val SPEECH_GAIN_DB = 3.0
        const val SPEECH_Q = 0.9

        // Compressor / night mode.
        const val THRESHOLD = 0.3      // ~ -10 dBFS knee
        const val RATIO = 4.0          // 4:1 above threshold
        const val MAKEUP_GAIN = 1.4    // ~ +3 dB lift for quiet content
        const val ATTACK_SEC = 0.005
        const val RELEASE_SEC = 0.20
    }
}
