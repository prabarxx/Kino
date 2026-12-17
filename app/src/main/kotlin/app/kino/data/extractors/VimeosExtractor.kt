package app.kino.data.extractors

import android.util.Log
import app.kino.data.model.EmbedCandidate
import app.kino.data.model.ResolvedStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Extractor nativo para Vimeos (`vimeos.net` / `vimeos.*`).
 * Realiza el envío estándar del formulario `<form id="playback">` y extrae el grant de
 * `XVSPlaybackGuard.create(...)` junto con la cabecera obligatoria `X-XVS-Playback`.
 */
class VimeosExtractor(
    private val httpClient: OkHttpClient,
) : HostExtractor {

    override fun canHandle(embedUrl: String): Boolean {
        return embedUrl.contains("vimeos.", ignoreCase = true)
    }

    override suspend fun extract(candidate: EmbedCandidate): ResolvedStream? = withContext(Dispatchers.IO) {
        runCatching {
            // Eliminar query ?cf=... si viene de videoapp.zip para asegurar respuesta estándar con XVSPlaybackGuard
            val embedUrl = if (candidate.embedUrl.contains("?cf=", ignoreCase = true)) {
                candidate.embedUrl.substringBefore('?')
            } else {
                candidate.embedUrl
            }
            val origin = ExtractorUtils.originOf(embedUrl)

            val firstReq = Request.Builder()
                .url(embedUrl)
                .header("User-Agent", ExtractorUtils.USER_AGENT)
                .header("Referer", candidate.referer.ifBlank { "$origin/" })
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()

            val firstHtml = httpClient.newCall(firstReq).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                resp.body?.string().orEmpty()
            }

            // Paso 1: Si viene el formulario de reproducción estándar, enviarlo vía POST
            val playerHtml = if (firstHtml.contains("id=\"playback\"", ignoreCase = true) ||
                firstHtml.contains("name=\"op\" value=\"embed\"", ignoreCase = true)
            ) {
                val formAction = Regex("""<form[^>]+action=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(firstHtml)?.groupValues?.get(1)
                val postUrl = when {
                    formAction.isNullOrBlank() -> embedUrl
                    formAction.startsWith("http", ignoreCase = true) -> formAction
                    formAction.startsWith("/") -> "$origin$formAction"
                    else -> "$origin/$formAction"
                }

                val formBuilder = FormBody.Builder()
                val inputTagRegex = Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE)
                val nameRegex = Regex("""name=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                val valueRegex = Regex("""value=["']([^"']*)["']""", RegexOption.IGNORE_CASE)

                var count = 0
                for (tagMatch in inputTagRegex.findAll(firstHtml)) {
                    val tag = tagMatch.value
                    val name = nameRegex.find(tag)?.groupValues?.get(1) ?: continue
                    val value = valueRegex.find(tag)?.groupValues?.get(1) ?: ""
                    formBuilder.add(name, value)
                    count++
                }

                if (count == 0) {
                    firstHtml
                } else {
                    val postReq = Request.Builder()
                        .url(postUrl)
                        .post(formBuilder.build())
                        .header("User-Agent", ExtractorUtils.USER_AGENT)
                        .header("Referer", embedUrl)
                        .header("Origin", origin)
                        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                        .build()

                    httpClient.newCall(postReq).execute().use { resp ->
                        if (!resp.isSuccessful) return@runCatching null
                        resp.body?.string().orEmpty()
                    }
                }
            } else {
                firstHtml
            }

            // Paso 2: Extraer XVSPlaybackGuard.create({"credential":"...","url":"..."})
            val guardMatch = Regex("""XVSPlaybackGuard\.create\(\s*(\{.*?\})\s*\)""", RegexOption.DOT_MATCHES_ALL)
                .find(playerHtml)?.groupValues?.get(1)

            if (!guardMatch.isNullOrBlank()) {
                val grant = JSONObject(guardMatch)
                val masterUrl = grant.optString("url").replace("\\/", "/").trim()
                val credential = grant.optString("credential").trim()
                if (masterUrl.startsWith("http", ignoreCase = true)) {
                    val headers = buildMap {
                        put("User-Agent", ExtractorUtils.USER_AGENT)
                        put("Referer", "$origin/")
                        put("Origin", origin)
                        put("Accept", "*/*")
                        if (credential.isNotBlank()) {
                            put("X-XVS-Playback", credential)
                        }
                    }
                    return@runCatching ResolvedStream(
                        candidate = candidate,
                        streamUrl = masterUrl,
                        headers = headers,
                        isHls = masterUrl.contains(".m3u8", ignoreCase = true),
                        quality = candidate.quality.ifBlank { "1080p" },
                    )
                }
            }

            // Paso 3: Fallback (Packer JS o enlace HLS/MP4 directo sin guard)
            val unpacked = ExtractorUtils.unpackDeanEdwards(playerHtml)
            val combined = "$unpacked\n$playerHtml"
            val directUrl = Regex("""(https?://[^\s"'<>\\]+?\.m3u8[^\s"'<>\\]*)""")
                .find(combined)?.groupValues?.get(1)
                ?: Regex("""file\s*:\s*["'](https?://[^"']+\.(?:m3u8|mp4)[^"']*)["']""")
                    .find(combined)?.groupValues?.get(1)
                ?: return@runCatching null

            ResolvedStream(
                candidate = candidate,
                streamUrl = directUrl.replace("\\/", "/"),
                headers = mapOf(
                    "User-Agent" to ExtractorUtils.USER_AGENT,
                    "Referer" to "$origin/",
                    "Origin" to origin,
                    "Accept" to "*/*",
                ),
                isHls = directUrl.contains(".m3u8", ignoreCase = true),
                quality = candidate.quality.ifBlank { "1080p" },
            )
        }.onFailure { err ->
            Log.w(TAG, "VimeosExtractor falló (${candidate.embedUrl}): ${err.message}")
        }.getOrNull()
    }

    companion object {
        private const val TAG = "KinoExtractor"
    }
}
