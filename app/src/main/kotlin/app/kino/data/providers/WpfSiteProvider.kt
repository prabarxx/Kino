package app.kino.data.providers

import android.util.Log
import app.kino.data.local.TtlCache
import app.kino.data.model.EmbedCandidate
import app.kino.data.model.MediaQuery
import app.kino.data.model.MediaType
import app.kino.data.model.ProviderId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Proveedor unificado para sitios con el backend rápido `/wp-api/v1/`
 * (LaMovie: lamovie.org / lamovie.la, y CineCalidad: cinecalidad.org).
 * Filtra estrictamente servidores con audio en Español Latino.
 */
class WpfSiteProvider(
    override val id: ProviderId,
    private val baseUrls: List<String>,
    private val httpClient: OkHttpClient,
) : StreamProvider {

    private data class MatchedPost(
        val baseUrl: String,
        val postId: Int,
        val title: String,
    )

    private val matchCache = TtlCache<String, MatchedPost>(ttlMillis = 3 * 60 * 60_000L, maxSize = 256)
    private val episodeIdCache = TtlCache<String, Pair<String, Int>>(ttlMillis = 2 * 60 * 60_000L, maxSize = 512)

    override suspend fun findEmbeds(query: MediaQuery): List<EmbedCandidate> = withContext(Dispatchers.IO) {
        val matched = resolvePost(query) ?: return@withContext emptyList()
        val targetPostId = if (query.mediaType == MediaType.TV) {
            resolveEpisodePostId(matched.baseUrl, matched.postId, query.season, query.episode)
                ?: return@withContext emptyList()
        } else {
            matched.postId
        }

        fetchPlayerEmbeds(matched.baseUrl, targetPostId)
    }

    private fun resolvePost(query: MediaQuery): MatchedPost? {
        val cacheKey = "${id.name}:${query.mediaType.name}:${query.tmdbId}"
        matchCache[cacheKey]?.let { return it }

        val searchTerms = listOf(query.titleEs, query.originalTitle)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { ProviderMatching.normalizeTitle(it) }

        val expectedType = if (query.mediaType == MediaType.MOVIE) "movies" else "tvshows"

        for (base in baseUrls) {
            var bestPost: MatchedPost? = null
            var bestScore = 0

            for (term in searchTerms) {
                val json = getApiJson(
                    base = base,
                    path = "/wp-api/v1/search",
                    params = mapOf("q" to term, "page" to "1"),
                ) ?: continue

                val posts = json.optJSONObject("data")?.optJSONArray("posts") ?: continue
                for (i in 0 until posts.length()) {
                    val p = posts.optJSONObject(i) ?: continue
                    val postType = p.optString("type").ifBlank { p.optString("post_type") }.lowercase()
                    if (postType.isNotBlank() && postType != expectedType) continue

                    val pid = p.optInt("_id", 0)
                    if (pid <= 0) continue

                    val title = p.optString("title")
                    val origTitle = p.optString("original_title").takeIf { it.isNotBlank() }
                    val year = ProviderMatching.extractYear(p.optString("release_date"))
                        ?: ProviderMatching.extractYear(title)

                    val score = ProviderMatching.scoreCandidate(
                        candidateTitle = title,
                        candidateOriginalTitle = origTitle,
                        candidateYear = year,
                        query = query,
                    )
                    if (score > bestScore) {
                        bestScore = score
                        bestPost = MatchedPost(baseUrl = base, postId = pid, title = title)
                    }
                }
                if (bestScore >= 120) break
            }

            if (bestPost != null && bestScore >= 50) {
                matchCache[cacheKey] = bestPost
                Log.i(TAG, "[${id.displayName}] Match '${query.titleEs}' -> ${bestPost.title} (id=${bestPost.postId}, score=$bestScore)")
                return bestPost
            }
        }
        return null
    }

    private fun resolveEpisodePostId(
        baseUrl: String,
        seriesId: Int,
        season: Int,
        episode: Int,
    ): Int? {
        if (season <= 0 || episode <= 0) return null
        val epCacheKey = "${id.name}:$seriesId:S${season}E${episode}"
        episodeIdCache[epCacheKey]?.let { return it.second }

        for (page in 1..3) {
            val json = getApiJson(
                base = baseUrl,
                path = "/wp-api/v1/single/episodes/list",
                params = mapOf(
                    "_id" to seriesId.toString(),
                    "season" to season.toString(),
                    "page" to page.toString(),
                    "postsPerPage" to "50",
                ),
            ) ?: break

            val posts = json.optJSONObject("data")?.optJSONArray("posts") ?: break
            if (posts.length() == 0) break

            for (i in 0 until posts.length()) {
                val ep = posts.optJSONObject(i) ?: continue
                val epId = ep.optInt("_id", 0)
                val epNum = ep.optInt("episode_number", -1)
                if (epId > 0 && epNum > 0) {
                    episodeIdCache["${id.name}:$seriesId:S${season}E${epNum}"] = baseUrl to epId
                }
            }
            episodeIdCache[epCacheKey]?.let { return it.second }
            if (posts.length() < 50) break
        }
        return null
    }

    private fun fetchPlayerEmbeds(baseUrl: String, postId: Int): List<EmbedCandidate> {
        val json = getApiJson(
            base = baseUrl,
            path = "/wp-api/v1/player",
            params = mapOf("postId" to postId.toString(), "demo" to "0"),
        ) ?: return emptyList()

        val embeds = json.optJSONObject("data")?.optJSONArray("embeds") ?: JSONArray()
        val out = mutableListOf<EmbedCandidate>()

        for (i in 0 until embeds.length()) {
            val obj = embeds.optJSONObject(i) ?: continue
            val url = obj.optString("url").replace("\\/", "/").trim()
            if (!url.startsWith("http", ignoreCase = true)) continue

            val lang = obj.optString("language")
                .ifBlank { obj.optString("lang") }
                .ifBlank { obj.optString("legacyLanguageLabel") }

            // Filtro estricto: solo Español Latino (incluyendo Dual Latino+Inglés)
            if (!ProviderMatching.isLatinoAudio(lang, allowBlank = false)) continue

            val server = obj.optString("server").ifBlank { obj.optString("provider") }.ifBlank { "Servidor" }
            val quality = obj.optString("quality")
                .ifBlank { obj.optString("qualityLabel") }
                .ifBlank { "HD" }

            out.add(
                EmbedCandidate(
                    provider = id,
                    serverName = server,
                    embedUrl = url,
                    referer = "$baseUrl/",
                    quality = quality,
                    languageLabel = "Latino",
                ),
            )
        }
        return out
    }

    private fun getApiJson(
        base: String,
        path: String,
        params: Map<String, String>,
    ): JSONObject? {
        return runCatching {
            val urlBuilder = "$base$path".toHttpUrl().newBuilder()
            params.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
            val request = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json, text/plain, */*")
                .header("Referer", "$base/")
                .build()

            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@runCatching null
                val json = JSONObject(body)
                if (json.optBoolean("error", false)) null else json
            }
        }.onFailure { err ->
            Log.w(TAG, "[${id.displayName}] Error en $base$path: ${err.message}")
        }.getOrNull()
    }

    companion object {
        private const val TAG = "KinoProvider"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    }
}
