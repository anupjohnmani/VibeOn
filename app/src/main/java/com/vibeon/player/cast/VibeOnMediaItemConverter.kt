package com.vibeon.player.cast

import androidx.media3.cast.MediaItemConverter
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaTrack

/**
 * Converts a Media3 [MediaItem] into a Cast [MediaQueueItem], translating the item's
 * `subtitleConfigurations` into Cast [MediaTrack]s so externally-hosted `.vtt` subtitles
 * (see [MkvSubtitleExtractor]) appear as selectable text tracks on the receiver — something the
 * default `DefaultMediaItemConverter` does not do.
 *
 * Text track IDs are assigned sequentially from 1, matching what [VideoPlayerViewModel] activates via
 * `RemoteMediaClient.setActiveMediaTracks`.
 */
@UnstableApi
class VibeOnMediaItemConverter : MediaItemConverter {

    override fun toMediaQueueItem(mediaItem: MediaItem): MediaQueueItem {
        val local = checkNotNull(mediaItem.localConfiguration) { "MediaItem has no localConfiguration" }

        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            mediaItem.mediaMetadata.title?.let { putString(MediaMetadata.KEY_TITLE, it.toString()) }
        }

        val tracks = local.subtitleConfigurations.mapIndexed { index, sub ->
            MediaTrack.Builder((index + 1).toLong(), MediaTrack.TYPE_TEXT)
                .setSubtype(MediaTrack.SUBTYPE_SUBTITLES)
                .setContentId(sub.uri.toString())
                .setContentType(sub.mimeType ?: MIME_VTT)
                .setName(sub.label)
                .setLanguage(sub.language)
                .build()
        }

        val info = MediaInfo.Builder(local.uri.toString())
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(local.mimeType ?: MIME_MP4)
            .setMetadata(metadata)
            .apply { if (tracks.isNotEmpty()) setMediaTracks(tracks) }
            .build()

        return MediaQueueItem.Builder(info).build()
    }

    override fun toMediaItem(mediaQueueItem: MediaQueueItem): MediaItem {
        val info = mediaQueueItem.media
        val builder = MediaItem.Builder()
        info?.let {
            builder.setUri(it.contentId)
            it.contentType?.let { type -> builder.setMimeType(type) }
        }
        return builder.build()
    }

    private companion object {
        const val MIME_VTT = "text/vtt"
        const val MIME_MP4 = "video/mp4"
    }
}
