package app.kino.data.extractors

import android.util.Log
import app.kino.data.model.EmbedCandidate
import app.kino.data.model.ResolvedStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Desenvuelve `videoapp.zip/e/movie/{tmdbId}` o `videoapp.zip/e/tv/{tmdbId}/{s}/{e}`
 * obteniendo el enlace interno de Vimeos (u otro host soportado) y delegando su extracción.
 */
class VideoAppExtractor(
    private val httpClient: OkHttpClient,
    private val vimeosExtractor: VimeosExtractor,
) : HostExtractor {

    override fun canHandle(embedUrl: String): Boolean {
        return embedUrl.contains("videoapp.", ignoreCase = true)
    }

    override suspend fun extract(candidate: EmbedCandidate): ResolvedStream? = withContext(Dispatchers.IO) {
        val html = runCatching {
            val req = Request.Builder()
                .url(candidate.embedUrl)
                .header("User-Agent", ExtractorUtils.USER_AGENT)
                .header("Referer", candidate.referer.ifBlank { "https://lamovie.org/" })
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                resp.body?.string().orEmpty()
            }
        }.onFailure { err ->
            Log.w(TAG, "VideoAppExtractor HTTP error (${candidate.embedUrl}): ${err.message}")
        }.getOrNull() ?: return@withContext null

        val rawVimeos = Regex("""https://vimeos\.[a-z]+/embed-[a-zA-Z0-9]+\.html[^"'\\\s<>]*""")
            .find(html)?.value?.replace("\\/", "/")
            ?: return@withContext null

        // Quitar ?cf=... para obtener siempre el reproductor estándar con XVSPlaybackGuard y X-XVS-Playback
        val cleanVimeos = rawVimeos.substringBefore('?')

        val delegated = candidate.copy(
            embedUrl = cleanVimeos,
            referer = "https://videoapp.zip/",
        )
        vimeosExtractor.extract(delegated)?.copy(candidate = candidate)
    }

    companion object {
        private const val TAG = "KinoExtractor"
    }
}
