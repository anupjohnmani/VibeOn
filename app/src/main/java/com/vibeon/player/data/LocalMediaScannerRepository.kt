package com.vibeon.player.data

import android.content.ContentResolver
import android.content.ContentUris
import android.os.Bundle
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Background repository that scans device storage for video files via [ContentResolver] and
 * [MediaStore]. The whole query runs on [Dispatchers.IO] and the result is emitted as a
 * thread-safe cold [Flow]; collectors get a fully-built, indexable list of [LocalVideoItem].
 *
 * On Android 13+ (this app's minSdk) the caller must hold `READ_MEDIA_VIDEO` before collecting.
 */
class LocalMediaScannerRepository(
    private val resolver: ContentResolver,
) {

    /**
     * Queries the shared external video collection and maps every cursor row into a
     * [LocalVideoItem]. Sorted newest-first using the API-26+ bundled query arguments.
     */
    fun scanVideos(): Flow<List<LocalVideoItem>> = flow {
        emit(queryVideos())
    }.flowOn(Dispatchers.IO)

    private fun queryVideos(): List<LocalVideoItem> {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATA, // absolute path — bridges MediaStore items to File ops
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
        )

        // Newest first, pushed down to the provider for an optimized query.
        val queryArgs = Bundle().apply {
            putStringArray(
                ContentResolver.QUERY_ARG_SORT_COLUMNS,
                arrayOf(MediaStore.Video.Media.DATE_ADDED),
            )
            putInt(
                ContentResolver.QUERY_ARG_SORT_DIRECTION,
                ContentResolver.QUERY_SORT_DIRECTION_DESCENDING,
            )
        }

        val results = ArrayList<LocalVideoItem>()

        resolver.query(collection, projection, queryArgs, null)?.use { cursor ->
            // Cache column indices once, outside the row loop.
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
            val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)

            results.ensureCapacity(cursor.count)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                results += LocalVideoItem(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id),
                    displayName = cursor.getString(nameCol) ?: "Untitled",
                    path = cursor.getString(dataCol) ?: "",
                    durationMs = cursor.getLong(durationCol),
                    sizeBytes = cursor.getLong(sizeCol),
                    dateAddedSec = cursor.getLong(dateCol),
                    width = cursor.getInt(widthCol),
                    height = cursor.getInt(heightCol),
                )
            }
        }

        return results
    }
}
