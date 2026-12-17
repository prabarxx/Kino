package app.kino.data.providers

import android.util.Log
import app.kino.data.extractors.ExtractorUtils
import app.kino.data.extractors.HostExtractor
import app.kino.data.extractors.PackedHlsExtractor
import app.kino.data.extractors.StreamTapeExtractor
import app.kino.data.extractors.VideoAppExtractor
import app.kino.data.extractors.VimeosExtractor
import app.kino.data.extractors.VoeExtractor
import app.kino.data.local.KinoSettings
import app.kino.data.local.TtlCache
import app.kino.data.model.EmbedCandidate
import app.kino.data.model.MediaQuery
import app.kino.data.model.ProviderId
import app.kino.data.model.ResolvedStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

data class StreamDiscoveryResult(
    val candidates: List<EmbedCandidate>,
    val bestStream: ResolvedStream?,
)

/**
 * Orquestador multi-proveedor estilo Yokan:
 * 1. Consulta en paralelo LaMovie, CineCalidad, Hackstore y VideoApp (solo Español Latino).
 * 2. Ordena y deduplica espejos por prioridad y estabilidad de host.
 * 3. Extrae y sondea HTTP en paralelo con ventana de gracia de prioridad y caché TTL en memoria.
 * 4. Soporta failover automático y conmutación manual desde el reproductor.
 */
class StreamResolver(
    private val httpClient: OkHttpClient,
    private val settingsProvider: () -> KinoSettings,
) {
    private val laMovieProvider = WpfSiteProvider(
        id = ProviderId.LAMOVIE,
        baseUrls = listOf("https://lamovie.org", "https://lamovie.la"),
        httpClient = httpClient,
    )
    private val cineCalidadProvider = WpfSiteProvider(
        id = ProviderId.CINECALIDAD,
        baseUrls = listOf("https://cinecalidad.org"),
        httpClient = httpClient,
    )
    private val hackstoreProvider = HackstoreProvider(
        httpClient = httpClient,
        baseUrl = "https://hackstore.is",
    )
    private val videoAppProvider = VideoAppProvider()

    private val vimeosExtractor = VimeosExtractor(httpClient)
    private val videoAppExtractor = VideoAppExtractor(httpClient, vimeosExtractor)
    private val extractors: List<HostExtractor> = listOf(
        vimeosExtractor,
        videoAppExtractor,
        VoeExtractor(httpClient),
        PackedHlsExtractor(httpClient),
        StreamTapeExtractor(httpClient),
    )

    private val candidatesCache = TtlCache<String, List<EmbedCandidate>>(ttlMillis = 45 * 60_000L, maxSize = 200)
    private val streamCache = TtlCache<String, ResolvedStream>(ttlMillis = 25 * 60_000L, maxSize = 96)

    private enum class ProbeStatus { ALIVE, DEAD, TIMEOUT }

    private data class ProbedCandidate(
        val index: Int,
        val stream: ResolvedStream,
        val status: ProbeStatus,
    )

    suspend fun discoverCandidates(query: MediaQuery, forceRefresh: Boolean = false): List<EmbedCandidate> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) {
                candidatesCache[query.cacheKey]?.let { return@withContext it }
            }

            val settings = settingsProvider()
            val activeProviders = buildList {
                if (settings.enableLaMovie) add(laMovieProvider)
                if (settings.enableCineCalidad) add(cineCalidadProvider)
                if (settings.enableHackstore) add(hackstoreProvider)
                if (settings.enableVideoAppFastPath) add(videoAppProvider)
            }.ifEmpty { listOf(laMovieProvider, cineCalidadProvider, hackstoreProvider, videoAppProvider) }

            val collected = coroutineScope {
                activeProviders.map { provider ->
                    async {
                        withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                            runCatching { provider.findEmbeds(query) }
                                .onFailure { Log.w(TAG, "Proveedor ${provider.id} falló: ${it.message}") }
                                .getOrDefault(emptyList())
                        }.orEmpty()
                    }
                }.awaitAll().flatten()
            }

            // Mantener solo hosts soportados, ordenar por prioridad y deduplicar URLs idénticas
            val supported = collected
                .filter { cand -> extractors.any { it.canHandle(cand.embedUrl) } }
                .sortedWith(
                    compareBy<EmbedCandidate>(
                        { hostPriority(it.embedUrl) },
                        { it.provider.priority },
                    ),
                )

            val deduped = mutableListOf<EmbedCandidate>()
            val seenTargets = mutableSetOf<String>()
            for (cand in supported) {
                val dedupKey = normalizeDedupKey(cand.embedUrl)
                if (seenTargets.add(dedupKey)) {
                    deduped.add(cand)
                }
            }

            if (deduped.isNotEmpty()) {
                candidatesCache[query.cacheKey] = deduped
            }
            Log.i(TAG, "Candidatos Latino para '${query.titleEs}' (${query.cacheKey}): ${deduped.size}")
            deduped
        }

    suspend fun resolveBest(
        query: MediaQuery,
        excludedKeys: Set<String> = emptySet(),
    ): StreamDiscoveryResult = withContext(Dispatchers.IO) {
        val allCandidates = discoverCandidates(query)
        val filtered = allCandidates.filterNot { it.uniqueKey in excludedKeys }
        val stream = resolveFirstAlive(filtered.take(6))
        StreamDiscoveryResult(candidates = allCandidates, bestStream = stream)
    }

    suspend fun resolveCandidate(candidate: EmbedCandidate): ResolvedStream? = withContext(Dispatchers.IO) {
        streamCache[candidate.uniqueKey]?.let { cached ->
            if (probeStream(cached) == ProbeStatus.ALIVE) return@withContext cached
            streamCache.remove(candidate.uniqueKey)
        }
        val extracted = extractRaw(candidate) ?: return@withContext null
        val probe = probeStream(extracted)
        if (probe != ProbeStatus.DEAD) {
            if (probe == ProbeStatus.ALIVE) streamCache[candidate.uniqueKey] = extracted
            extracted
        } else {
            null
        }
    }

    suspend fun prefetch(query: MediaQuery) = withContext(Dispatchers.IO) {
        runCatching {
            val candidates = discoverCandidates(query)
            if (candidates.isNotEmpty()) {
                resolveFirstAlive(candidates.take(3))
            }
        }
    }

    fun invalidateStream(stream: ResolvedStream) {
        streamCache.removeIf {
            it.streamUrl == stream.streamUrl || it.candidate.uniqueKey == stream.candidate.uniqueKey
        }
    }

    fun clearAllCaches() {
        candidatesCache.clear()
        streamCache.clear()
    }

    private suspend fun resolveFirstAlive(candidates: List<EmbedCandidate>): ResolvedStream? {
        if (candidates.isEmpty()) return null

        // Si alguno ya está verificado en caché, responder instantáneamente
        candidates.firstNotNullOfOrNull { streamCache[it.uniqueKey] }?.let { cached ->
            return cached
        }

        return coroutineScope {
            val jobs = candidates.mapIndexed { index, candidate ->
                async {
                    withTimeoutOrNull(RESOLVE_CANDIDATE_TIMEOUT_MS) {
                        val stream = extractRaw(candidate) ?: return@withTimeoutOrNull null
                        val status = probeStream(stream)
                        Log.i(TAG, "Sonda [${candidate.displayLabel}] -> $status")
                        if (status == ProbeStatus.ALIVE) {
                            streamCache[candidate.uniqueKey] = stream
                        }
                        ProbedCandidate(index = index, stream = stream, status = status)
                    }
                }
            }

            try {
                var pending = jobs.mapIndexed { idx, job -> idx to job }
                var chosen: ResolvedStream? = null
                var chosenIdx = Int.MAX_VALUE
                var timeoutFallback: ResolvedStream? = null

                while (pending.isNotEmpty()) {
                    val (idx, result) = select {
                        pending.forEach { (i, d) -> d.onAwait { i to it } }
                    }
                    pending = pending.filterNot { it.first == idx }
                    if (result == null) continue

                    if (result.status != ProbeStatus.ALIVE) {
                        if (result.status == ProbeStatus.TIMEOUT && timeoutFallback == null) {
                            timeoutFallback = result.stream
                        }
                        continue
                    }

                    chosen = result.stream
                    chosenIdx = result.index

                    // Pequeña ventana de gracia para dejar ganar a un host con mayor prioridad
                    val deadline = System.currentTimeMillis() + PRIORITY_GRACE_MS
                    while (true) {
                        val remaining = deadline - System.currentTimeMillis()
                        if (remaining <= 0L) break
                        val higher = pending.filter { it.first < chosenIdx }
                        if (higher.isEmpty()) break

                        val grace = withTimeoutOrNull(remaining) {
                            select<Pair<Int, ProbedCandidate?>> {
                                higher.forEach { (i, d) -> d.onAwait { i to it } }
                            }
                        } ?: break

                        pending = pending.filterNot { it.first == grace.first }
                        val gRes = grace.second
                        if (gRes != null && gRes.status == ProbeStatus.ALIVE && gRes.index < chosenIdx) {
                            chosen = gRes.stream
                            chosenIdx = gRes.index
                            if (chosenIdx == 0) break
                        }
                    }
                    break
                }

                chosen ?: timeoutFallback
            } finally {
                jobs.forEach { it.cancel() }
            }
        }
    }

    private suspend fun extractRaw(candidate: EmbedCandidate): ResolvedStream? {
        val extractor = extractors.firstOrNull { it.canHandle(candidate.embedUrl) } ?: return null
        return runCatching { extractor.extract(candidate) }.getOrNull()
    }

    private suspend fun probeStream(stream: ResolvedStream): ProbeStatus = withContext(Dispatchers.IO) {
        withTimeoutOrNull(PROBE_TIMEOUT_MS) {
            try {
                val reqBuilder = Request.Builder()
                    .url(stream.streamUrl)
                    .header("Range", "bytes=0-128")
                stream.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
                if (stream.headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    reqBuilder.header("User-Agent", ExtractorUtils.USER_AGENT)
                }

                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code in 200..399) ProbeStatus.ALIVE else ProbeStatus.DEAD
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val msg = e.message.orEmpty()
                if (msg.contains("timeout", ignoreCase = true) || msg.contains("timed out", ignoreCase = true)) {
                    ProbeStatus.TIMEOUT
                } else {
                    ProbeStatus.DEAD
                }
            }
        } ?: ProbeStatus.TIMEOUT
    }

    private fun hostPriority(url: String): Int = when {
        url.contains("vimeos.", ignoreCase = true) -> 0
        url.contains("videoapp.", ignoreCase = true) -> 1
        url.contains("voe.", ignoreCase = true) -> 2
        url.contains("vidhide", ignoreCase = true) || url.contains("filemoon", ignoreCase = true) -> 3
        url.contains("streamwish", ignoreCase = true) -> 4
        url.contains("streamtape", ignoreCase = true) -> 5
        else -> 6
    }

    private fun normalizeDedupKey(url: String): String {
        val clean = url.substringBefore('?').trimEnd('/').lowercase()
        val vimeosCode = Regex("""vimeos\.[^/]+/embed-([a-z0-9]+)\.html""").find(clean)?.groupValues?.get(1)
        return if (vimeosCode != null) "vimeos:$vimeosCode" else clean
    }

    companion object {
        private const val TAG = "KinoResolver"
        private const val PROVIDER_TIMEOUT_MS = 8_500L
        private const val RESOLVE_CANDIDATE_TIMEOUT_MS = 9_000L
        private const val PROBE_TIMEOUT_MS = 3_500L
        private const val PRIORITY_GRACE_MS = 550L
    }
}
