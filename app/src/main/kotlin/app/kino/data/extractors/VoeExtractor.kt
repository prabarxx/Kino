package app.kino.data.extractors

import android.util.Log
import app.kino.data.model.EmbedCandidate
import app.kino.data.model.ResolvedStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Extractor nativo para Voe (`voe.sx` y dominios espejo rotativos).
 * Sigue la redirección JS y decodifica el payload `<script type="application/json">`
 * (ROT13 -> limpieza de marcadores -> Base64 -> reversa(-3) -> Base64 -> JSON).
 */
class VoeExtractor(
    private val httpClient: OkHttpClient,
) : HostExtractor {

    override fun canHandle(embedUrl: String): Boolean {
        val lower = embedUrl.lowercase()
        return lower.contains("voe.") || lower.contains("voesx") || lower.contains("jilliandescribecompany")
    }

    override suspend fun extract(candidate: EmbedCandidate): ResolvedStream? = withContext(Dispatchers.IO) {
        runCatching {
            var currentUrl = candidate.embedUrl
            var html = fetchPage(currentUrl, candidate.referer) ?: return@runCatching null

            val jsRedirect = Regex("""window\.location(?:\.href)?\s*=\s*['"](https?://[^'"]+)['"]""")
                .find(html)?.groupValues?.get(1)
            if (!jsRedirect.isNullOrBlank()) {
                val previous = currentUrl
                currentUrl = jsRedirect
                html = fetchPage(currentUrl, previous) ?: return@runCatching null
            }

            val streamUrl = decodeObfuscatedJsonScript(html)
                ?: decodeLegacyHls(html)
                ?: Regex("""(https?://[^\s"'<>\\]+?\.m3u8[^\s"'<>\\]*)""").find(html)?.groupValues?.get(1)
                ?: return@runCatching null

            val origin = ExtractorUtils.originOf(currentUrl)
            val cleanUrl = streamUrl.replace("\\/", "/")
            ResolvedStream(
                candidate = candidate,
                streamUrl = cleanUrl,
                headers = mapOf(
                    "User-Agent" to ExtractorUtils.USER_AGENT,
                    "Referer" to "$origin/",
                    "Origin" to origin,
                    "Accept" to "*/*",
                ),
                isHls = cleanUrl.contains(".m3u8", ignoreCase = true),
                quality = candidate.quality.ifBlank { "1080p" },
            )
        }.onFailure { err ->
            Log.w(TAG, "VoeExtractor falló (${candidate.embedUrl}): ${err.message}")
        }.getOrNull()
    }

    private fun fetchPage(url: String, referer: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", ExtractorUtils.USER_AGENT)
            .header("Referer", referer.ifBlank { ExtractorUtils.originOf(url) + "/" })
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }

    private fun decodeObfuscatedJsonScript(html: String): String? {
        val scriptRegex = Regex(
            """<script[^>]*type=["']application/json["'][^>]*>\s*\[\s*"([^"]+)"\s*\]\s*</script>""",
            RegexOption.IGNORE_CASE,
        )
        for (match in scriptRegex.findAll(html)) {
            val decoded = decodePayload(match.groupValues[1]) ?: continue
            val url = runCatching {
                val obj = JSONObject(decoded)
                obj.optString("source").takeIf { it.startsWith("http", ignoreCase = true) }
                    ?: obj.optString("fallback").takeIf { it.startsWith("http", ignoreCase = true) }
                    ?: obj.optString("direct_access_url").takeIf { it.startsWith("http", ignoreCase = true) }
            }.getOrNull()
            if (!url.isNullOrBlank()) return url
        }
        return null
    }

    private fun decodePayload(encoded: String): String? = runCatching {
        val rot13 = buildString(encoded.length) {
            for (ch in encoded) {
                append(
                    when (ch) {
                        in 'a'..'z' -> ('a'.code + (ch.code - 'a'.code + 13) % 26).toChar()
                        in 'A'..'Z' -> ('A'.code + (ch.code - 'A'.code + 13) % 26).toChar()
                        else -> ch
                    },
                )
            }
        }
        val cleaned = rot13.replace(Regex("""(@\$|\^\^|~@|%\?|\*~|!!|#&)"""), "")
        val step1 = Base64.getDecoder().decode(ExtractorUtils.padBase64(cleaned))
        val shiftedReversed = buildString(step1.size) {
            for (i in step1.indices.reversed()) {
                append((((step1[i].toInt() and 0xFF) - 3) and 0xFF).toChar())
            }
        }
        val finalBytes = Base64.getDecoder().decode(ExtractorUtils.padBase64(shiftedReversed))
        String(finalBytes, StandardCharsets.UTF_8)
    }.getOrNull()

    private fun decodeLegacyHls(html: String): String? {
        val raw = Regex("""['"]hls['"]\s*:\s*['"]([^'"]+)['"]""").find(html)?.groupValues?.get(1)
            ?: return null
        if (raw.startsWith("http", ignoreCase = true)) return raw
        return runCatching {
            String(Base64.getDecoder().decode(ExtractorUtils.padBase64(raw)), StandardCharsets.UTF_8)
        }.getOrNull()?.takeIf { it.startsWith("http", ignoreCase = true) }
    }

    companion object {
        private const val TAG = "KinoExtractor"
    }
}
