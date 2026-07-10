package com.vibeon.player.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.vibeon.player.ui.theme.ElectricIndigo

/**
 * Loads a thumbnail via Coil. When [isPoster] is false the [uri] is treated as a video and a frame
 * ~1s in is decoded via Coil's [VideoFrameDecoder]; when true the [uri] is a remote movie-poster
 * image. The poster is [ContentScale.Crop]-filled, so callers should give it a 2:3 (portrait)
 * container to fill it edge-to-edge with no cropping. Shows a neon gradient + movie glyph
 * placeholder while loading or on failure.
 */
@Composable
fun VideoThumbnail(
    uri: Any,
    modifier: Modifier = Modifier,
    isPoster: Boolean = false,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val context = LocalContext.current
    val request = ImageRequest.Builder(context)
        .data(uri)
        .apply { if (!isPoster) videoFrameMillis(1_000L) } // grab a frame ~1s in (avoids black intro frames)
        .crossfade(true)
        .build()

    SubcomposeAsyncImage(
        model = request,
        contentDescription = null,
        contentScale = contentScale,
        modifier = modifier,
        loading = { ThumbnailPlaceholder() },
        error = { ThumbnailPlaceholder() },
    )
}

@Composable
private fun ThumbnailPlaceholder() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(
                        MaterialTheme.colorScheme.surfaceContainerHighest,
                        ElectricIndigo.copy(alpha = 0.35f),
                    ),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Movie,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
