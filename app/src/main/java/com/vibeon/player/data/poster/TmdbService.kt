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
 * Minimal TMDB client: searches `/search/movie` or `/search/tv` by title (+ optional year) and
 * returns the full poster image URL of the best match, or `null`. Fails soft — any error (blank key,
 * no network, no result) returns `null` so the caller falls back to the decoded video frame.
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

    @Serializable
    private data class SearchResponse(val results: List<SearchResult> = emptyList())

    /** One movie/TV hit; only [posterPath] is used (it exists on both result types). */
    @Serializable
    private data class SearchResult(
        @SerialName("poster_path") val posterPath: String? = null,
    )
}
