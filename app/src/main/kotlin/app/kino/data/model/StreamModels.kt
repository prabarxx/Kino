package app.kino.data.model

import androidx.compose.runtime.Immutable

enum class ProviderId(val displayName: String, val priority: Int) {
    LAMOVIE("LaMovie", 0),
    CINECALIDAD("CineCalidad", 1),
    HACKSTORE("Hackstore", 2),
    VIDEOAPP("Directo TMDB", 3),
}

@Immutable
data class MediaQuery(
    val tmdbId: Int,
    val mediaType: MediaType,
    val titleEs: String,
    val originalTitle: String,
    val year: Int? = null,
    val season: Int = 0,
    val episode: Int = 0,
) {
    val cacheKey: String
        get() = "${mediaType.name}:$tmdbId:S${season}E${episode}"
}

@Immutable
data class EmbedCandidate(
    val provider: ProviderId,
    val serverName: String,
    val embedUrl: String,
    val referer: String,
    val quality: String = "HD",
    val languageLabel: String = "Latino",
) {
    val uniqueKey: String
        get() = "${provider.name}|${embedUrl.substringBefore('?')}"

    val displayLabel: String
        get() {
            val cleanServer = serverName.trim().ifBlank { hostLabel }
            return "${provider.displayName} · $cleanServer"
        }

    val hostLabel: String
        get() = when {
            embedUrl.contains("vimeos", ignoreCase = true) -> "Vimeos"
            embedUrl.contains("videoapp", ignoreCase = true) -> "VideoApp"
            embedUrl.contains("voe", ignoreCase = true) -> "Voe"
            embedUrl.contains("vidhide", ignoreCase = true) || embedUrl.contains("dhtpre", ignoreCase = true) -> "VidHide"
            embedUrl.contains("filemoon", ignoreCase = true) -> "Filemoon"
            embedUrl.contains("streamwish", ignoreCase = true) || embedUrl.contains("wishembed", ignoreCase = true) -> "StreamWish"
            embedUrl.contains("streamtape", ignoreCase = true) -> "StreamTape"
            else -> "Servidor"
        }
}

@Immutable
data class ResolvedStream(
    val candidate: EmbedCandidate,
    val streamUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val isHls: Boolean = true,
    val quality: String = candidate.quality,
) {
    val displayName: String
        get() = candidate.displayLabel

    val providerName: String
        get() = candidate.provider.displayName
}
