package app.kino.data.extractors

import android.util.Log
import app.kino.data.model.EmbedCandidate
import app.kino.data.model.ResolvedStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Extractores de respaldo para servidores habituales en sitios latinos:
 * StreamTape, VidHide / Filemoon / StreamWish y búsqueda genérica de HLS/MP4 empaquetados.
 */
class StreamTapeExtractor(
    private val httpClient: OkHttpClient,
) : HostExtractor {

    override fun canHandle(embedUrl: String): Boolean {
        return embedUrl.contains("streamtape", ignoreCase = true) ||
            embedUrl.contains("strtape", ignoreCase = true)
    }

    override suspend fun extract(candidate: EmbedCandidate): ResolvedStream? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(candidate.embedUrl)
                .header("User-Agent", ExtractorUtils.USER_AGENT)
                .header("Referer", candidate.referer)
                .build()
            val html = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                resp.body?.string().orEmpty()
            }

            val robotRegex = Regex(
                """getElementById\(['"](?:norobotlink|ideoolink|robotlink)['"]\)\.innerHTML\s*=\s*['"]([^'"]+)['"]\s*\+\s*\(['"]([^'"]+)['"]\)\.substring\((\d+)\)(?:\.substring\((\d+)\))?""",
            )
            val match = robotRegex.find(html)
            val finalUrl = if (match != null) {
                val prefix = match.groupValues[1]
                var tokenPart = match.groupValues[2].substring(match.groupValues[3].toInt())
                match.groupValues[4].toIntOrNull()?.let { tokenPart = tokenPart.substring(it) }
                val raw = if (prefix.startsWith("//")) "https:$prefix$tokenPart" else "https://streamtape.com$prefix$tokenPart"
                if (raw.contains("&stream=")) raw else "$raw&stream=1"
            } else {
                val fallback = Regex("""['"](https?://[^'"]*?/get_video\?id=[^'"]+)['"]""")
                    .find(html)?.groupValues?.get(1) ?: return@runCatching null
                if (fallback.contains("&stream=")) fallback else "$fallback&stream=1"
            }

            ResolvedStream(
                candidate = candidate,
                streamUrl = finalUrl,
                headers = mapOf(
                    "User-Agent" to ExtractorUtils.USER_AGENT,
                    "Referer" to candidate.embedUrl,
                ),
                isHls = false,
                quality = "720p",
            )
        }.onFailure { Log.w("KinoExtractor", "StreamTape error: ${it.message}") }.getOrNull()
    }
}

class PackedHlsExtractor(
    private val httpClient: OkHttpClient,
) : HostExtractor {

    override fun canHandle(embedUrl: String): Boolean {
        val lower = embedUrl.lowercase()
        return lower.contains("vidhide") ||
            lower.contains("filemoon") ||
            lower.contains("streamwish") ||
            lower.contains("wishembed") ||
            lower.contains("dhtpre") ||
            lower.contains("hglink") ||
            lower.contains("goodstream") ||
            lower.contains("luluvdo")
    }

    override suspend fun extract(candidate: EmbedCandidate): ResolvedStream? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(candidate.embedUrl)
                .header("User-Agent", ExtractorUtils.USER_AGENT)
                .header("Referer", candidate.referer)
                .build()
            val html = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                resp.body?.string().orEmpty()
            }

            val unpacked = ExtractorUtils.unpackDeanEdwards(html)
            val combined = "$unpacked\n$html"

            val url = Regex("""file\s*:\s*["'](https?://[^"']+\.(?:m3u8|mp4)[^"']*)["']""")
                .find(combined)?.groupValues?.get(1)
                ?: Regex("""(https?://[^\s"'<>\\]+?\.m3u8[^\s"'<>\\]*)""")
                    .find(combined)?.groupValues?.get(1)
                ?: return@runCatching null

            val origin = ExtractorUtils.originOf(candidate.embedUrl)
            val clean = url.replace("\\/", "/")
            ResolvedStream(
                candidate = candidate,
                streamUrl = clean,
                headers = mapOf(
                    "User-Agent" to ExtractorUtils.USER_AGENT,
                    "Referer" to "$origin/",
                    "Origin" to origin,
                    "Accept" to "*/*",
                ),
                isHls = clean.contains(".m3u8", ignoreCase = true),
                quality = candidate.quality.ifBlank { "1080p" },
            )
        }.onFailure { Log.w("KinoExtractor", "PackedHls error: ${it.message}") }.getOrNull()
    }
}
