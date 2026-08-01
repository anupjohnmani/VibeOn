package com.vibeon.player.data.poster

import com.vibeon.player.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * One TMDB title the user can put on their Watch List. [mediaType] is TMDB's own discriminator —
 * `"movie"` or `"tv"` — and doubles as half of the Watch List's primary key.
 */
data class TmdbTitle(
    val tmdbId: Long,
    val mediaType: String,
    val title: String,
    val year: Int?,
    val posterUrl: String?,
    val overview: String,
) {
    /** Stable identity for list keys and "already added?" checks. */
    val key: String get() = "$mediaType:$tmdbId"

    companion object {
        const val MEDIA_TYPE_MOVIE = "movie"
        const val MEDIA_TYPE_TV = "tv"
    }
}

/**
 * Minimal TMDB client with two uses: [searchPoster] resolves one scanned video's artwork by title,
 * and [searchTitles] backs the Watch List's free-text title search. Both fail soft — any error (blank
 * key, no network, no result) yields null / an empty list rather than throwing, so the caller can fall
 * back to the decoded video frame.
 */
class TmdbService(
    private val apiKey: String = BuildConfig.TMDB_API_KEY,
    private val client: OkHttpClient = OkHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    val isEnabled: Boolean get() = apiKey.isNotBlank()

    /**
     * Looks up a poster. When [isSeries] is true the TV endpoint is used (year is matched against the
     * first-air date); otherwise the movie endpoint is used.
     */
    suspend fun searchPoster(title: String, year: Int?, isSeries: Boolean = false): String? =
        withContext(Dispatchers.IO) {
        if (!isEnabled) return@withContext null
        runCatching {
            val path = if (isSeries) "search/tv" else "search/movie"
            val yearParam = if (isSeries) "first_air_date_year" else "year"
            val url = "https://api.themoviedb.org/3/$path".toHttpUrl().newBuilder()
                .addQueryParameter("api_key", apiKey)
                .addQueryParameter("query", title)
                .addQueryParameter("include_adult", "false")
                .apply { if (year != null) addQueryParameter(yearParam, year.toString()) }
                .build()

            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string() ?: return@withContext null
                val results = json.decodeFromString<SearchResponse>(body).results
                results.firstOrNull { !it.posterPath.isNullOrBlank() }
                    ?.posterPath
                    ?.let { "https://image.tmdb.org/t/p/w780$it" }
            }
        }.getOrNull()
    }

    /**
     * Free-text search across movies AND TV in one call (`/search/multi`), for building the Watch
     * List. Person hits and results without a poster are dropped — a wishlist tile is its artwork,
     * so a posterless row would render as an empty placeholder. Fails soft to an empty list.
     */
    suspend fun searchTitles(query: String, limit: Int = 20): List<TmdbTitle> =
        withContext(Dispatchers.IO) {
        if (!isEnabled || query.isBlank()) return@withContext emptyList()
        runCatching {
            val url = "https://api.themoviedb.org/3/search/multi".toHttpUrl().newBuilder()
                .addQueryParameter("api_key", apiKey)
                .addQueryParameter("query", query)
                .addQueryParameter("include_adult", "false")
                .build()

            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body?.string() ?: return@withContext emptyList()
                json.decodeFromString<MultiSearchResponse>(body).results
                    .mapNotNull { it.toTitle() }
                    .take(limit)
            }
        }.getOrDefault(emptyList())
    }

    @Serializable
    private data class SearchResponse(val results: List<SearchResult> = emptyList())

    @Serializable
    private data class MultiSearchResponse(val results: List<MultiSearchResult> = emptyList())

    /** One `/search/multi` hit. Movies carry `title`/`release_date`, TV carries `name`/`first_air_date`. */
    @Serializable
    private data class MultiSearchResult(
        val id: Long = 0,
        @SerialName("media_type") val mediaType: String = "",
        val title: String? = null,
        val name: String? = null,
        @SerialName("release_date") val releaseDate: String? = null,
        @SerialName("first_air_date") val firstAirDate: String? = null,
        @SerialName("poster_path") val posterPath: String? = null,
        val overview: String = "",
    )

    /** Maps a raw hit to a [TmdbTitle], or null when it isn't a usable movie/TV result. */
    private fun MultiSearchResult.toTitle(): TmdbTitle? {
        if (mediaType != TmdbTitle.MEDIA_TYPE_MOVIE && mediaType != TmdbTitle.MEDIA_TYPE_TV) return null
        val label = (title ?: name)?.takeIf { it.isNotBlank() } ?: return null
        val poster = posterPath?.takeIf { it.isNotBlank() } ?: return null
        return TmdbTitle(
            tmdbId = id,
            mediaType = mediaType,
            title = label,
            year = (releaseDate ?: firstAirDate)?.take(4)?.toIntOrNull(),
            posterUrl = "https://image.tmdb.org/t/p/w780$poster",
            overview = overview,
        )
    }

    /** One movie/TV hit; only [posterPath] is used (it exists on both result types). */
    @Serializable
    private data class SearchResult(
        @SerialName("poster_path") val posterPath: String? = null,
    )
}
