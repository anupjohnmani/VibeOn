package com.vibeon.player.player

/**
 * User-selectable hardware-acceleration profile, modelled on VLC's four decoding states. Persisted
 * as the integer [value] (0..3) so the on-disk format matches VLC's convention and survives enum
 * reordering.
 *
 * The tiers map onto Media3/ExoPlayer as follows (there is no 1:1 libVLC equivalent — these are the
 * closest faithful analogs, wired up in [UniversalRenderersFactory] and [HardwareAccelerationController]):
 *
 * - [AUTOMATIC]: HW-preferred decoders with `enableDecoderFallback` — ExoPlayer auto-retries on a
 *   secondary/software codec if a hardware decoder fails to initialise or decode.
 * - [FULL]: HW decoders rendering straight to the output `Surface` (ExoPlayer's native zero-copy
 *   path); decoder fallback off (strict hardware).
 * - [DECODING]: HW MediaCodec decode, but frames are routed through the OpenGL frame-processor
 *   (a texture intermediate) instead of zero-copy to the surface — the accurate analog of VLC's
 *   `:no-mediacodec-dr` "decoding only" mode. Applied at the player level via `setVideoEffects`.
 * - [DISABLED]: software-only MediaCodec decoders (see [SoftwareOnlyVideoRenderer]); hardware
 *   decoders are filtered out entirely.
 */
enum class HardwareAcceleration(val value: Int) {
    AUTOMATIC(0),
    FULL(1),
    DECODING(2),
    DISABLED(3);

    companion object {
        /** Maps a persisted integer back to a profile, defaulting to [AUTOMATIC] for unknown values. */
        fun fromValue(value: Int): HardwareAcceleration =
            entries.firstOrNull { it.value == value } ?: AUTOMATIC
    }
}
