package app.kino.data.providers

import app.kino.data.model.EmbedCandidate
import app.kino.data.model.MediaQuery
import app.kino.data.model.MediaType
import app.kino.data.model.ProviderId

/**
 * Ruta ultrarrápida por TMDB ID directo usando `videoapp.zip` (el mismo backend compartido por
 * LaMovie, CineCalidad y Hackstore) para garantizar coincidencia exacta incluso si el título cambia.
 */
class VideoAppProvider : StreamProvider {

    override val id: ProviderId = ProviderId.VIDEOAPP

    override suspend fun findEmbeds(query: MediaQuery): List<EmbedCandidate> {
        if (query.tmdbId <= 0) return emptyList()
        val url = when (query.mediaType) {
            MediaType.MOVIE -> "https://videoapp.zip/e/movie/${query.tmdbId}"
            MediaType.TV -> {
                if (query.season <= 0 || query.episode <= 0) return emptyList()
                "https://videoapp.zip/e/tv/${query.tmdbId}/${query.season}/${query.episode}"
            }
        }
        return listOf(
            EmbedCandidate(
                provider = ProviderId.VIDEOAPP,
                serverName = "VideoApp",
                embedUrl = url,
                referer = "https://lamovie.org/",
                quality = "1080p",
                languageLabel = "Latino",
            ),
        )
    }
}
