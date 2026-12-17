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

/**
 * Proveedor para Hackstore (hackstore.is).
 * Busca películas y series, extrae exclusivamente la pestaña `data-source-group="latino"`,
 * y resuelve `/play.php?...` a la URL final del embed.
 */
class HackstoreProvider(
    private val httpClient: OkHttpClient,
    private val baseUrl: String = "https://hackstore.is",
) : StreamProvider {

    override val id: ProviderId = ProviderId.HACKSTORE

    private val pageUrlCache = TtlCache<String, String>(ttlMillis = 3 * 60 * 60_000L, maxSize = 256)

    override suspend fun findEmbeds(query: MediaQuery): List<EmbedCandidate> = withContext(Dispatchers.IO) {
        val pageUrl = resolveTargetPageUrl(query) ?: return@withContext emptyList()
        val html = fetchHtml(pageUrl, "$baseUrl/") ?: return@withContext emptyList()
        extractLatinoEmbeds(html, pageUrl)
    }

    private fun resolveTargetPageUrl(query: MediaQuery): String? {
        val mediaCacheKey = "${query.mediaType.name}:${query.tmdbId}"
        val mediaPageUrl = pageUrlCache[mediaCacheKey] ?: searchMediaPage(query)?.also {
            pageUrlCache[mediaCacheKey] = it
        } ?: return null

        if (query.mediaType == MediaType.MOVIE) {
            return mediaPageUrl
        }

        if (query.season <= 0 || query.episode <= 0) return null
        val epCacheKey = "EP:${query.tmdbId}:S${query.season}E${query.episode}"
        pageUrlCache[epCacheKey]?.let { return it }

        val seriesHtml = fetchHtml(mediaPageUrl, "$baseUrl/") ?: return null
        val targetSuffix = "-${query.season}x${query.episode}/"

        val epRegex = Regex("""href=["'](https?://[^"']*/episodio/[^"']+)["']""", RegexOption.IGNORE_CASE)
        val matchedEp = epRegex.findAll(seriesHtml)
            .map { it.groupValues[1] }
            .firstOrNull { url ->
                val normalized = if (url.endsWith("/")) url else "$url/"
                normalized.endsWith(targetSuffix, ignoreCase = true)
            }

        if (matchedEp != null) {
            pageUrlCache[epCacheKey] = matchedEp
            return matchedEp
        }

        // Fallback determinista: /series/{slug}-{year}/ -> /episodio/{slug}-{s}x{e}/
        val seriesSlug = mediaPageUrl.trimEnd('/').substringAfterLast('/')
            .replace(Regex("""-\d{4}$"""), "")
        if (seriesSlug.isNotBlank()) {
            val guess = "$baseUrl/episodio/$seriesSlug-${query.season}x${query.episode}/"
            pageUrlCache[epCacheKey] = guess
            return guess
        }
        return null
    }

    private fun searchMediaPage(query: MediaQuery): String? {
        val expectedSegment = if (query.mediaType == MediaType.MOVIE) "/peliculas/" else "/series/"
        val searchTerms = listOf(query.titleEs, query.originalTitle)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { ProviderMatching.normalizeTitle(it) }

        var bestUrl: String? = null
        var bestScore = 0

        val linkRegex = Regex(
            """href=["'](https?://[^"']*${Regex.escape(expectedSegment)}[^"'/#?]+/?)["']""",
            RegexOption.IGNORE_CASE,
        )

        for (term in searchTerms) {
            val searchUrl = "$baseUrl/".toHttpUrl().newBuilder()
                .addQueryParameter("s", term)
                .build()
                .toString()

            val html = fetchHtml(searchUrl, "$baseUrl/") ?: continue
            val urls = linkRegex.findAll(html).map { it.groupValues[1] }.distinct().toList()

            for (url in urls) {
                val slug = url.trimEnd('/').substringAfterLast('/')
                if (slug.isBlank() || slug == "peliculas" || slug == "series" || slug.startsWith("peliculas-por")) {
                    continue
                }
                val candidateYear = ProviderMatching.extractYear(slug)
                val slugAsTitle = slug.replace(Regex("""-\d{4}$"""), "").replace('-', ' ')
                val score = ProviderMatching.scoreCandidate(
                    candidateTitle = slugAsTitle,
                    candidateOriginalTitle = null,
                    candidateYear = candidateYear,
                    query = query,
                )
                if (score > bestScore) {
                    bestScore = score
                    bestUrl = url
                }
            }
            if (bestScore >= 120) break
        }

        return if (bestScore >= 50) bestUrl else null
    }

    private fun extractLatinoEmbeds(html: String, pageUrl: String): List<EmbedCandidate> {
        val groupRegex = Regex(
            """<ul[^>]*data-source-group=["']latino["'][^>]*>(.*?)</ul>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val latinoBlock = groupRegex.find(html)?.groupValues?.get(1) ?: return emptyList()

        val itemRegex = Regex(
            """data-player-src=["']([^"']+)["'][^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )

        val candidates = mutableListOf<EmbedCandidate>()
        for (match in itemRegex.findAll(latinoBlock)) {
            val rawPlaySrc = decodeHtmlEntities(match.groupValues[1]).trim()
            val rawLabel = match.groupValues[2].replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()

            val playUrl = when {
                rawPlaySrc.startsWith("http", ignoreCase = true) -> rawPlaySrc
                rawPlaySrc.startsWith("/") -> "$baseUrl$rawPlaySrc"
                else -> "$baseUrl/$rawPlaySrc"
            }

            val resolvedEmbedUrl = resolvePlayPhp(playUrl, pageUrl) ?: continue
            val quality = Regex("""\b(4k|1080p|720p|full\s*hd|hd)\b""", RegexOption.IGNORE_CASE)
                .find(rawLabel)?.value?.uppercase() ?: "HD"
            val server = rawLabel.substringBefore(' ').ifBlank { "Hackstore" }

            candidates.add(
                EmbedCandidate(
                    provider = ProviderId.HACKSTORE,
                    serverName = server,
                    embedUrl = resolvedEmbedUrl,
                    referer = pageUrl,
                    quality = quality,
                    languageLabel = "Latino",
                ),
            )
        }
        return candidates
    }

    private fun resolvePlayPhp(playUrl: String, referer: String): String? {
        val body = fetchHtml(playUrl, referer) ?: return null
        val redirect = Regex("""window\.location(?:\.href)?\s*=\s*['"](https?://[^'"]+)['"]""")
            .find(body)?.groupValues?.get(1)
        if (!redirect.isNullOrBlank()) return redirect

        return Regex("""<iframe[^>]+src=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(body)?.groupValues?.get(1)
    }

    private fun fetchHtml(url: String, referer: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Referer", referer)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                resp.body?.string()
            }
        }.onFailure { err ->
            Log.w(TAG, "[Hackstore] Error cargando $url: ${err.message}")
        }.getOrNull()
    }

    private fun decodeHtmlEntities(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&#038;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
    }

    companion object {
        private const val TAG = "KinoProvider"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    }
}
