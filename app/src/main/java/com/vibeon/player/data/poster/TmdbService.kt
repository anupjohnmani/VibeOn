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
    /** Title in the original language (e.g. Malayalam script), when it differs from [title]. */
    val originalTitle: String? = null,
    /** ISO 639-1 code of the original language, e.g. "ml". */
    val originalLanguage: String? = null,
    val popularity: Double = 0.0,
) {
    /** Stable identity for list keys and "already added?" checks. */
    val key: String get() = "$mediaType:$tmdbId"

    companion object {
        const val MEDIA_TYPE_MOVIE = "movie"
        const val MEDIA_TYPE_TV = "tv"
    }
}

/**
 * Refreshed details for one Watch List title. Dates are ISO "yyyy-MM-dd". [releaseDate] is a
 * movie's theatrical date or a show's first-air date; [digitalReleaseDate] (movies only) is the
 * streaming/digital release; [nextEpisodeDate] + [nextEpisode] ("S2 E3") are shows only.
 * [status] is TMDB's own, e.g. "Released", "Returning Series", "Ended".
 */
data class TmdbDetails(
    val posterUrl: String?,
    val overview: String,
    val releaseDate: String?,
    val digitalReleaseDate: String?,
    val nextEpisodeDate: String?,
    val nextEpisode: String?,
    val status: String?,
)

/**
 * Minimal TMDB client with three uses: [searchPoster] resolves one scanned video's artwork by title,
 * [searchTitles] backs the Watch List's free-text title search, and [fetchDetails] refreshes a
 * Watch List title's artwork, description and dates. All fail soft — any error (blank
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
     * Looks up the poster for a parsed filename. Series use the TV endpoint, everything else the
     * movie one. With a year, two searches are merged: one filtered to that *original* release year
     * (`primary_release_year` — plain `year` also matches any re-release in any country, which is how
     * a 2026 "Titans" once matched 2010's *Clash of the Titans*), and an unfiltered one in case the
     * filename's year is off by one. [PosterMatcher] then picks the best hit rather than TMDB's first.
     *
     * Success(null) means TMDB answered and has nothing; a failure means the request itself failed,
     * so the caller can retry later instead of recording a no-match.
     */
    suspend fun searchPoster(parsed: ParsedTitle): Result<String?> = withContext(Dispatchers.IO) {
        if (!isEnabled) return@withContext Result.success(null)
        runCatching {
            val path = if (parsed.isSeries) "search/tv" else "search/movie"
            val yearParam = if (parsed.isSeries) "first_air_date_year" else "primary_release_year"
            val dated = parsed.year?.let { search(path, parsed.title, yearParam to it.toString()) }
            val undated = search(path, parsed.title)
            val candidates = (dated.orEmpty() + undated).distinctBy { it.id }
            PosterMatcher.best(parsed, candidates.map { it.toCandidate() })
                ?.posterPath
                ?.let { "$POSTER_BASE$it" }
        }
    }

    /** One page of `/search/{movie,tv}` hits; throws on an HTTP error so the caller fails soft. */
    private fun search(path: String, query: String, filter: Pair<String, String>? = null): List<SearchResult> {
        val url = "https://api.themoviedb.org/3/$path".toHttpUrl().newBuilder()
            .addQueryParameter("api_key", apiKey)
            .addQueryParameter("query", query)
            .addQueryParameter("include_adult", "false")
            .apply { if (filter != null) addQueryParameter(filter.first, filter.second) }
            .build()
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.isSuccessful) { "TMDB ${response.code}" }
            val body = response.body?.string().orEmpty()
            return json.decodeFromString<SearchResponse>(body).results
        }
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

    /**
     * Full details for one Watch List title, used by its pull-to-refresh. Movies also fetch their
     * per-country release dates (`append_to_response=release_dates`) so the theatrical and digital
     * (streaming) dates can be picked for [region], falling back to the US. Shows report their
     * first-air date and the next scheduled episode. Fails soft to null.
     */
    suspend fun fetchDetails(tmdbId: Long, mediaType: String, region: String): TmdbDetails? =
        withContext(Dispatchers.IO) {
        if (!isEnabled) return@withContext null
        runCatching {
            val isTv = mediaType == TmdbTitle.MEDIA_TYPE_TV
            val url = "https://api.themoviedb.org/3/${if (isTv) "tv" else "movie"}/$tmdbId"
                .toHttpUrl().newBuilder()
                .addQueryParameter("api_key", apiKey)
                .apply { if (!isTv) addQueryParameter("append_to_response", "release_dates") }
                .build()

            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string() ?: return@withContext null
                val raw = json.decodeFromString<DetailsResponse>(body)
                val poster = raw.posterPath?.takeIf { it.isNotBlank() }?.let { "$POSTER_BASE$it" }
                if (isTv) {
                    TmdbDetails(
                        posterUrl = poster,
                        overview = raw.overview,
                        releaseDate = raw.firstAirDate.toIsoDate(),
                        digitalReleaseDate = null,
                        nextEpisodeDate = raw.nextEpisode?.airDate.toIsoDate(),
                        nextEpisode = raw.nextEpisode
                            ?.let { "S${it.seasonNumber} E${it.episodeNumber}" },
                        status = raw.status,
                    )
                } else {
                    val byCountry = raw.releaseDates?.results.orEmpty()
                    TmdbDetails(
                        posterUrl = poster,
                        overview = raw.overview,
                        releaseDate = byCountry.earliest(region, THEATRICAL_TYPES)
                            ?: raw.releaseDate.toIsoDate(),
                        digitalReleaseDate = byCountry.earliest(region, setOf(RELEASE_TYPE_DIGITAL)),
                        nextEpisodeDate = null,
                        nextEpisode = null,
                        status = raw.status,
                    )
                }
            }
        }.getOrNull()
    }

    /** Earliest date of one of [types] in [region], else in the US; "yyyy-MM-dd" or null. */
    private fun List<CountryReleases>.earliest(region: String, types: Set<Int>): String? {
        fun inCountry(code: String) = firstOrNull { it.country.equals(code, ignoreCase = true) }
            ?.releaseDates
            ?.filter { it.type in types }
            ?.mapNotNull { it.date.toIsoDate() }
            ?.minOrNull()
        return inCountry(region) ?: inCountry(FALLBACK_REGION)
    }

    /** TMDB dates are "yyyy-MM-dd" or a full ISO timestamp; keep the date part, drop blanks. */
    private fun String?.toIsoDate(): String? = this?.take(10)?.takeIf { it.length == 10 }

    @Serializable
    private data class DetailsResponse(
        @SerialName("poster_path") val posterPath: String? = null,
        val overview: String = "",
        val status: String? = null,
        @SerialName("release_date") val releaseDate: String? = null,
        @SerialName("first_air_date") val firstAirDate: String? = null,
        @SerialName("next_episode_to_air") val nextEpisode: NextEpisode? = null,
        @SerialName("release_dates") val releaseDates: ReleaseDatesResponse? = null,
    )

    @Serializable
    private data class NextEpisode(
        @SerialName("air_date") val airDate: String? = null,
        @SerialName("season_number") val seasonNumber: Int = 0,
        @SerialName("episode_number") val episodeNumber: Int = 0,
    )

    @Serializable
    private data class ReleaseDatesResponse(val results: List<CountryReleases> = emptyList())

    @Serializable
    private data class CountryReleases(
        @SerialName("iso_3166_1") val country: String = "",
        @SerialName("release_dates") val releaseDates: List<ReleaseDate> = emptyList(),
    )

    /** [type]: 1 premiere, 2 limited theatrical, 3 theatrical, 4 digital, 5 physical, 6 TV. */
    @Serializable
    private data class ReleaseDate(
        val type: Int = 0,
        @SerialName("release_date") val date: String? = null,
    )

    private companion object {
        val THEATRICAL_TYPES = setOf(2, 3)
        const val RELEASE_TYPE_DIGITAL = 4
        const val FALLBACK_REGION = "US"
        const val POSTER_BASE = "https://image.tmdb.org/t/p/w780"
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
        @SerialName("original_title") val originalTitle: String? = null,
        @SerialName("original_name") val originalName: String? = null,
        @SerialName("original_language") val originalLanguage: String? = null,
        val popularity: Double = 0.0,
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
            posterUrl = "$POSTER_BASE$poster",
            overview = overview,
            originalTitle = (originalTitle ?: originalName)?.takeIf { it != label },
            originalLanguage = originalLanguage,
            popularity = popularity,
        )
    }

    /** One `/search/movie` or `/search/tv` hit. Movies carry `title`…, TV carries `name`…. */
    @Serializable
    private data class SearchResult(
        val id: Long = 0,
        val title: String? = null,
        val name: String? = null,
        @SerialName("original_title") val originalTitle: String? = null,
        @SerialName("original_name") val originalName: String? = null,
        @SerialName("original_language") val originalLanguage: String? = null,
        @SerialName("release_date") val releaseDate: String? = null,
        @SerialName("first_air_date") val firstAirDate: String? = null,
        val popularity: Double = 0.0,
        @SerialName("poster_path") val posterPath: String? = null,
    ) {
        fun toCandidate() = PosterMatcher.Candidate(
            title = title ?: name.orEmpty(),
            originalTitle = originalTitle ?: originalName,
            year = (releaseDate ?: firstAirDate)?.take(4)?.toIntOrNull(),
            originalLanguage = originalLanguage,
            popularity = popularity,
            posterPath = posterPath,
        )
    }
}

/** Adapts a multi-search hit for [PosterMatcher.rank]. */
fun TmdbTitle.toCandidate() = PosterMatcher.Candidate(
    title = title,
    originalTitle = originalTitle,
    year = year,
    originalLanguage = originalLanguage,
    popularity = popularity,
    posterPath = posterUrl,
)
