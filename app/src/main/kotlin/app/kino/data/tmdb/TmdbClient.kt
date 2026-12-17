package app.kino.data.tmdb

import app.kino.data.local.TtlCache
import app.kino.data.model.CastMember
import app.kino.data.model.CatalogScope
import app.kino.data.model.EpisodeItem
import app.kino.data.model.GenreOption
import app.kino.data.model.MediaDetails
import app.kino.data.model.MediaItem
import app.kino.data.model.MediaType
import app.kino.data.model.SeasonSummary
import app.kino.data.model.TmdbGenres
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

class TmdbApiKeyMissingException : IllegalStateException("Falta configurar la API key gratuita de TMDB")

enum class SortOption(val label: String, val movieParam: String, val tvParam: String) {
    POPULAR("Populares", "popularity.desc", "popularity.desc"),
    TOP_RATED("Mejor nota", "vote_average.desc", "vote_average.desc"),
    RECENT("Estrenos", "primary_release_date.desc", "first_air_date.desc"),
}

class TmdbClient(
    private val httpClient: OkHttpClient,
    private val apiKeyProvider: () -> String,
) {
    private val detailsCache = TtlCache<String, MediaDetails>(ttlMillis = 30 * 60_000L, maxSize = 120)
    private val seasonCache = TtlCache<String, List<EpisodeItem>>(ttlMillis = 30 * 60_000L, maxSize = 180)

    fun hasApiKey(): Boolean = apiKeyProvider().isNotBlank()

    suspend fun fetchTrending(page: Int = 1, scope: CatalogScope = CatalogScope.ALL): Result<List<MediaItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val path = when (scope) {
                    CatalogScope.ALL -> "trending/all/week"
                    CatalogScope.MOVIE -> "trending/movie/week"
                    CatalogScope.TV -> "trending/tv/week"
                }
                val json = getJson(path, mapOf("page" to page.toString()))
                parseMediaList(json.optJSONArray("results"), defaultType = when (scope) {
                    CatalogScope.MOVIE -> MediaType.MOVIE
                    CatalogScope.TV -> MediaType.TV
                    CatalogScope.ALL -> null
                })
            }
        }

    suspend fun fetchPopular(page: Int = 1, scope: CatalogScope = CatalogScope.ALL): Result<List<MediaItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                when (scope) {
                    CatalogScope.MOVIE -> {
                        val json = getJson("movie/popular", mapOf("page" to page.toString()))
                        parseMediaList(json.optJSONArray("results"), MediaType.MOVIE)
                    }
                    CatalogScope.TV -> {
                        val json = getJson("tv/popular", mapOf("page" to page.toString()))
                        parseMediaList(json.optJSONArray("results"), MediaType.TV)
                    }
                    CatalogScope.ALL -> coroutineScope {
                        val moviesDef = async {
                            getJson("movie/popular", mapOf("page" to page.toString()))
                                .let { parseMediaList(it.optJSONArray("results"), MediaType.MOVIE) }
                        }
                        val tvDef = async {
                            getJson("tv/popular", mapOf("page" to page.toString()))
                                .let { parseMediaList(it.optJSONArray("results"), MediaType.TV) }
                        }
                        val movies = moviesDef.await()
                        val shows = tvDef.await()
                        interleave(movies, shows)
                    }
                }
            }
        }

    suspend fun searchOrDiscover(
        query: String? = null,
        scope: CatalogScope = CatalogScope.ALL,
        genre: GenreOption? = null,
        sort: SortOption = SortOption.POPULAR,
        page: Int = 1,
    ): Result<List<MediaItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = query?.trim().orEmpty()
            if (trimmed.isNotEmpty()) {
                val endpoint = when (scope) {
                    CatalogScope.ALL -> "search/multi"
                    CatalogScope.MOVIE -> "search/movie"
                    CatalogScope.TV -> "search/tv"
                }
                val json = getJson(
                    endpoint,
                    mapOf(
                        "query" to trimmed,
                        "page" to page.toString(),
                        "include_adult" to "false",
                    ),
                )
                val items = parseMediaList(
                    json.optJSONArray("results"),
                    defaultType = when (scope) {
                        CatalogScope.MOVIE -> MediaType.MOVIE
                        CatalogScope.TV -> MediaType.TV
                        CatalogScope.ALL -> null
                    },
                )
                val filteredByGenre = if (genre != null) {
                    items.filter { it.genreNames.any { g -> g.contains(genre.name, ignoreCase = true) } }
                } else {
                    items
                }
                when (sort) {
                    SortOption.POPULAR -> filteredByGenre.sortedByDescending { it.popularity }
                    SortOption.TOP_RATED -> filteredByGenre.sortedByDescending { it.rating ?: 0.0 }
                    SortOption.RECENT -> filteredByGenre.sortedByDescending { it.year ?: 0 }
                }
            } else {
                val baseParams = mutableMapOf(
                    "page" to page.toString(),
                    "include_adult" to "false",
                )
                if (sort == SortOption.TOP_RATED) {
                    baseParams["vote_count.gte"] = "250"
                }

                when (scope) {
                    CatalogScope.MOVIE -> {
                        val params = baseParams.toMutableMap()
                        params["sort_by"] = sort.movieParam
                        genre?.movieGenreId?.let { params["with_genres"] = it.toString() }
                        parseMediaList(getJson("discover/movie", params).optJSONArray("results"), MediaType.MOVIE)
                    }
                    CatalogScope.TV -> {
                        val params = baseParams.toMutableMap()
                        params["sort_by"] = sort.tvParam
                        genre?.tvGenreId?.let { params["with_genres"] = it.toString() }
                        parseMediaList(getJson("discover/tv", params).optJSONArray("results"), MediaType.TV)
                    }
                    CatalogScope.ALL -> coroutineScope {
                        val fetchMovie = genre == null || genre.movieGenreId != null
                        val fetchTv = genre == null || genre.tvGenreId != null

                        val movieDeferred = if (fetchMovie) {
                            async {
                                val params = baseParams.toMutableMap()
                                params["sort_by"] = sort.movieParam
                                genre?.movieGenreId?.let { params["with_genres"] = it.toString() }
                                parseMediaList(getJson("discover/movie", params).optJSONArray("results"), MediaType.MOVIE)
                            }
                        } else null

                        val tvDeferred = if (fetchTv) {
                            async {
                                val params = baseParams.toMutableMap()
                                params["sort_by"] = sort.tvParam
                                genre?.tvGenreId?.let { params["with_genres"] = it.toString() }
                                parseMediaList(getJson("discover/tv", params).optJSONArray("results"), MediaType.TV)
                            }
                        } else null

                        val movies = movieDeferred?.await().orEmpty()
                        val shows = tvDeferred?.await().orEmpty()
                        interleave(movies, shows)
                    }
                }
            }
        }
    }

    suspend fun getMediaDetails(tmdbId: Int, mediaType: MediaType): Result<MediaDetails> =
        withContext(Dispatchers.IO) {
            val cacheKey = "${mediaType.name}:$tmdbId"
            detailsCache[cacheKey]?.let { return@withContext Result.success(it) }

            runCatching {
                val path = if (mediaType == MediaType.MOVIE) "movie/$tmdbId" else "tv/$tmdbId"
                val json = getJson(
                    path,
                    mapOf("append_to_response" to "credits,recommendations,external_ids"),
                )

                val title = if (mediaType == MediaType.MOVIE) {
                    json.optString("title").ifBlank { json.optString("original_title") }
                } else {
                    json.optString("name").ifBlank { json.optString("original_name") }
                }
                val originalTitle = if (mediaType == MediaType.MOVIE) {
                    json.optString("original_title").ifBlank { title }
                } else {
                    json.optString("original_name").ifBlank { title }
                }
                val releaseDate = if (mediaType == MediaType.MOVIE) {
                    json.optString("release_date").takeIf { it.isNotBlank() }
                } else {
                    json.optString("first_air_date").takeIf { it.isNotBlank() }
                }
                val year = releaseDate?.take(4)?.toIntOrNull()

                val genres = parseNameArray(json.optJSONArray("genres"))
                val studios = parseNameArray(json.optJSONArray("production_companies"))
                    .ifEmpty { parseNameArray(json.optJSONArray("networks")) }
                val countries = parseNameArray(json.optJSONArray("production_countries"))

                val runtime = if (mediaType == MediaType.MOVIE) {
                    json.optInt("runtime", 0).takeIf { it > 0 }
                } else {
                    val arr = json.optJSONArray("episode_run_time")
                    if (arr != null && arr.length() > 0) arr.optInt(0, 0).takeIf { it > 0 } else null
                }

                val item = MediaItem(
                    id = tmdbId,
                    mediaType = mediaType,
                    title = title,
                    originalTitle = originalTitle,
                    overview = json.optString("overview"),
                    posterUrl = imageUrl(json.optString("poster_path"), "w500"),
                    backdropUrl = imageUrl(json.optString("backdrop_path"), "w1280"),
                    year = year,
                    rating = json.optDouble("vote_average", 0.0).takeIf { it > 0.0 },
                    genreNames = genres,
                    popularity = json.optDouble("popularity", 0.0),
                )

                val seasons = if (mediaType == MediaType.TV) {
                    parseSeasons(json.optJSONArray("seasons"))
                } else {
                    emptyList()
                }

                val cast = parseCast(json.optJSONObject("credits")?.optJSONArray("cast"))
                val recommendations = parseMediaList(
                    json.optJSONObject("recommendations")?.optJSONArray("results"),
                    defaultType = mediaType,
                ).take(15)

                val collectionObj = json.optJSONObject("belongs_to_collection")
                val collectionId = collectionObj?.optInt("id", 0)?.takeIf { it > 0 }
                val collectionName = collectionObj?.optString("name")?.takeIf { it.isNotBlank() }
                val collectionParts = if (collectionId != null) {
                    runCatching {
                        val colJson = getJson("collection/$collectionId")
                        parseMediaList(colJson.optJSONArray("parts"), MediaType.MOVIE)
                            .sortedBy { it.year ?: Int.MAX_VALUE }
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }

                val imdbId = json.optJSONObject("external_ids")
                    ?.optString("imdb_id")
                    ?.takeIf { it.isNotBlank() }
                    ?: json.optString("imdb_id").takeIf { it.isNotBlank() }

                MediaDetails(
                    item = item,
                    tagline = json.optString("tagline"),
                    status = json.optString("status"),
                    runtimeMinutes = runtime,
                    releaseDate = releaseDate,
                    imdbId = imdbId,
                    genres = genres,
                    countries = countries,
                    studios = studios,
                    voteCount = json.optInt("vote_count", 0),
                    numberOfSeasons = json.optInt("number_of_seasons", seasons.size),
                    numberOfEpisodes = json.optInt("number_of_episodes", 0),
                    seasons = seasons,
                    collectionName = collectionName,
                    collectionParts = collectionParts,
                    cast = cast,
                    recommendations = recommendations,
                ).also { detailsCache[cacheKey] = it }
            }
        }

    suspend fun getSeasonEpisodes(tvId: Int, seasonNumber: Int): Result<List<EpisodeItem>> =
        withContext(Dispatchers.IO) {
            val cacheKey = "$tvId:$seasonNumber"
            seasonCache[cacheKey]?.let { return@withContext Result.success(it) }

            runCatching {
                val json = getJson("tv/$tvId/season/$seasonNumber")
                val arr = json.optJSONArray("episodes") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val epNum = o.optInt("episode_number", 0)
                        if (epNum <= 0) continue
                        add(
                            EpisodeItem(
                                seasonNumber = o.optInt("season_number", seasonNumber),
                                episodeNumber = epNum,
                                name = o.optString("name"),
                                overview = o.optString("overview"),
                                stillUrl = imageUrl(o.optString("still_path"), "w500"),
                                runtimeMinutes = o.optInt("runtime", 0).takeIf { it > 0 },
                                airDate = o.optString("air_date").takeIf { it.isNotBlank() },
                                rating = o.optDouble("vote_average", 0.0).takeIf { it > 0.0 },
                            ),
                        )
                    }
                }.also { seasonCache[cacheKey] = it }
            }
        }

    fun clearCache() {
        detailsCache.clear()
        seasonCache.clear()
    }

    private fun getJson(path: String, params: Map<String, String> = emptyMap()): JSONObject {
        val key = apiKeyProvider().trim()
        if (key.isBlank()) throw TmdbApiKeyMissingException()

        val isBearer = key.startsWith("eyJ")
        val urlBuilder = "$BASE_URL/$path".toHttpUrl().newBuilder()
            .addQueryParameter("language", LANGUAGE)
        if (!isBearer) {
            urlBuilder.addQueryParameter("api_key", key)
        }
        params.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        val reqBuilder = Request.Builder()
            .url(urlBuilder.build())
            .header("Accept", "application/json")
        if (isBearer) {
            reqBuilder.header("Authorization", "Bearer $key")
        }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("TMDB HTTP ${response.code}: ${body.take(120)}")
            }
            return JSONObject(body)
        }
    }

    private fun parseMediaList(array: JSONArray?, defaultType: MediaType?): List<MediaItem> {
        if (array == null) return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val mediaType = when (obj.optString("media_type").lowercase()) {
                    "movie" -> MediaType.MOVIE
                    "tv" -> MediaType.TV
                    "person" -> continue
                    else -> defaultType ?: if (obj.has("title")) MediaType.MOVIE else MediaType.TV
                }
                val id = obj.optInt("id", 0)
                if (id <= 0) continue

                val poster = imageUrl(obj.optString("poster_path"), "w500")
                val backdrop = imageUrl(obj.optString("backdrop_path"), "w1280")
                if (poster == null && backdrop == null) continue

                val title = if (mediaType == MediaType.MOVIE) {
                    obj.optString("title").ifBlank { obj.optString("original_title") }
                } else {
                    obj.optString("name").ifBlank { obj.optString("original_name") }
                }
                if (title.isBlank()) continue

                val originalTitle = if (mediaType == MediaType.MOVIE) {
                    obj.optString("original_title").ifBlank { title }
                } else {
                    obj.optString("original_name").ifBlank { title }
                }
                val dateStr = if (mediaType == MediaType.MOVIE) {
                    obj.optString("release_date")
                } else {
                    obj.optString("first_air_date")
                }
                val genreIds = buildList {
                    val gArr = obj.optJSONArray("genre_ids")
                    if (gArr != null) {
                        for (g in 0 until gArr.length()) add(gArr.optInt(g))
                    }
                }
                add(
                    MediaItem(
                        id = id,
                        mediaType = mediaType,
                        title = title,
                        originalTitle = originalTitle,
                        overview = obj.optString("overview"),
                        posterUrl = poster,
                        backdropUrl = backdrop,
                        year = dateStr.take(4).toIntOrNull(),
                        rating = obj.optDouble("vote_average", 0.0).takeIf { it > 0.0 },
                        genreNames = TmdbGenres.namesForIds(genreIds),
                        popularity = obj.optDouble("popularity", 0.0),
                    ),
                )
            }
        }
    }

    private fun parseSeasons(array: JSONArray?): List<SeasonSummary> {
        if (array == null) return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val num = o.optInt("season_number", -1)
                val count = o.optInt("episode_count", 0)
                if (num <= 0 || count <= 0) continue
                add(
                    SeasonSummary(
                        seasonNumber = num,
                        name = o.optString("name").ifBlank { "Temporada $num" },
                        episodeCount = count,
                        airYear = o.optString("air_date").take(4).toIntOrNull(),
                        posterUrl = imageUrl(o.optString("poster_path"), "w342"),
                    ),
                )
            }
        }.sortedBy { it.seasonNumber }
    }

    private fun parseCast(array: JSONArray?): List<CastMember> {
        if (array == null) return emptyList()
        return buildList {
            for (i in 0 until minOf(array.length(), 15)) {
                val o = array.optJSONObject(i) ?: continue
                val name = o.optString("name")
                if (name.isBlank()) continue
                add(
                    CastMember(
                        id = o.optInt("id", i),
                        name = name,
                        character = o.optString("character"),
                        profileUrl = imageUrl(o.optString("profile_path"), "w185"),
                    ),
                )
            }
        }
    }

    private fun parseNameArray(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val name = array.optJSONObject(i)?.optString("name").orEmpty().trim()
                if (name.isNotEmpty()) add(name)
            }
        }
    }

    private fun interleave(first: List<MediaItem>, second: List<MediaItem>): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        val seen = mutableSetOf<String>()
        val max = maxOf(first.size, second.size)
        for (i in 0 until max) {
            if (i < first.size && seen.add(first[i].mediaKey)) out.add(first[i])
            if (i < second.size && seen.add(second[i].mediaKey)) out.add(second[i])
        }
        return out
    }

    companion object {
        private const val BASE_URL = "https://api.themoviedb.org/3"
        private const val IMAGE_BASE = "https://image.tmdb.org/t/p"
        private const val LANGUAGE = "es-MX"

        fun imageUrl(path: String?, size: String = "w500"): String? {
            val clean = path?.trim().orEmpty()
            if (clean.isBlank() || clean == "null") return null
            return if (clean.startsWith("http")) clean else "$IMAGE_BASE/$size$clean"
        }
    }
}
