package com.vibeon.player.player

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import com.vibeon.player.data.SettingsRepository
import com.vibeon.player.player.mkv.SeekableMkvExtractorsFactory

/**
 * Central builder for the universal [ExoPlayer] instance.
 *
 * Combines [UniversalRenderersFactory] (software-extension-preferred renderers) with a permissive
 * [DefaultExtractorsFactory] so the broadest set of containers — MP4, MKV, AVI, MOV, WMV/ASF,
 * FLV, WebM, TS, and more — is parsed out of the box.
 *
 * The renderer stack is configured from the user's saved playback preferences, loaded via
 * [PlayerSettingsManager] before the player is constructed.
 */
@UnstableApi
object PlayerFactory {

    fun build(context: Context): ExoPlayer {
        val extractorsFactory = DefaultExtractorsFactory()
            // Enables seeking in constant-bitrate streams (e.g. some MP3/AAC/TS) without an index.
            .setConstantBitrateSeekingEnabled(true)
            // Be lenient with broadcast-style TS streams that lack IDR keyframes.
            .setTsExtractorFlags(
                DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                    DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS,
            )

        val playerSettings = PlayerSettingsManager(context)
        // Media keys (a remote's fast-forward / rewind) and the notification's skip buttons use the
        // player's own increments — match them to the user's skip settings. Read at creation, so a
        // change applies from the next playback session; the in-player controls always use the
        // live values.
        val settings = SettingsRepository(context).current()

        return ExoPlayer.Builder(context, playerSettings.renderersFactory())
            // MKVs whose Cues sit behind a chain of SeekHeads would otherwise be unseekable.
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(context, SeekableMkvExtractorsFactory(context, extractorsFactory)),
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekForwardIncrementMs(settings.skipForwardSec * 1000L)
            .setSeekBackIncrementMs(settings.skipBackwardSec * 1000L)
            .build()
            // DECODING profile only: route frames through the GL frame-processor (no zero-copy).
            .also(playerSettings::applyDirectRenderingPolicy)
    }
}
