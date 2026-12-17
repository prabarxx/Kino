package app.kino.data.model

import androidx.compose.runtime.Immutable

enum class MediaType {
    MOVIE,
    TV,
}

enum class CatalogScope(val label: String) {
    ALL("Todo"),
    MOVIE("Películas"),
    TV("Series"),
}

@Immutable
data class MediaItem(
    val id: Int,
    val mediaType: MediaType,
    val title: String,
    val originalTitle: String = title,
    val overview: String = "",
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val year: Int? = null,
    val rating: Double? = null,
    val genreNames: List<String> = emptyList(),
    val popularity: Double = 0.0,
) {
    val scorePercent: Int?
        get() = rating?.takeIf { it > 0.0 }?.let { (it * 10.0).toInt().coerceIn(0, 100) }

    val formattedRating: String?
        get() = rating?.takeIf { it > 0.0 }?.let { String.format(java.util.Locale.US, "%.1f", it) }

    val mediaKey: String
        get() = "${mediaType.name}:$id"
}

@Immutable
data class CastMember(
    val id: Int,
    val name: String,
    val character: String,
    val profileUrl: String? = null,
)

@Immutable
data class SeasonSummary(
    val seasonNumber: Int,
    val name: String,
    val episodeCount: Int,
    val airYear: Int? = null,
    val posterUrl: String? = null,
)

@Immutable
data class EpisodeItem(
    val seasonNumber: Int,
    val episodeNumber: Int,
    val name: String,
    val overview: String = "",
    val stillUrl: String? = null,
    val runtimeMinutes: Int? = null,
    val airDate: String? = null,
    val rating: Double? = null,
) {
    val displayTitle: String
        get() = name.takeIf { it.isNotBlank() } ?: "Episodio $episodeNumber"
}

@Immutable
data class MediaDetails(
    val item: MediaItem,
    val tagline: String = "",
    val status: String = "",
    val runtimeMinutes: Int? = null,
    val releaseDate: String? = null,
    val imdbId: String? = null,
    val genres: List<String> = item.genreNames,
    val countries: List<String> = emptyList(),
    val studios: List<String> = emptyList(),
    val voteCount: Int = 0,
    val numberOfSeasons: Int = 0,
    val numberOfEpisodes: Int = 0,
    val seasons: List<SeasonSummary> = emptyList(),
    val collectionName: String? = null,
    val collectionParts: List<MediaItem> = emptyList(),
    val cast: List<CastMember> = emptyList(),
    val recommendations: List<MediaItem> = emptyList(),
) {
    val formattedRuntime: String?
        get() = runtimeMinutes?.takeIf { it > 0 }?.let { mins ->
            val h = mins / 60
            val m = mins % 60
            if (h > 0) "${h}h ${m}m" else "${m} min"
        }

    val localizedStatus: String
        get() = when (status.lowercase()) {
            "released" -> "Estrenada"
            "returning series" -> "En emisión"
            "ended" -> "Finalizada"
            "canceled" -> "Cancelada"
            "in production" -> "En producción"
            "planned" -> "Próximamente"
            else -> status
        }
}

data class GenreOption(
    val name: String,
    val movieGenreId: Int?,
    val tvGenreId: Int?,
)

object TmdbGenres {
    val ALL_OPTIONS: List<GenreOption> = listOf(
        GenreOption("Acción", 28, 10759),
        GenreOption("Aventura", 12, 10759),
        GenreOption("Animación", 16, 16),
        GenreOption("Comedia", 35, 35),
        GenreOption("Crimen", 80, 80),
        GenreOption("Documental", 99, 99),
        GenreOption("Drama", 18, 18),
        GenreOption("Familia", 10751, 10751),
        GenreOption("Fantasía", 14, 10765),
        GenreOption("Historia", 36, null),
        GenreOption("Terror", 27, null),
        GenreOption("Misterio", 9648, 9648),
        GenreOption("Romance", 10749, null),
        GenreOption("Ciencia Ficción", 878, 10765),
        GenreOption("Suspenso", 53, null),
        GenreOption("Bélica", 10752, 10768),
    )

    private val ID_TO_SPANISH: Map<Int, String> = mapOf(
        28 to "Acción",
        12 to "Aventura",
        16 to "Animación",
        35 to "Comedia",
        80 to "Crimen",
        99 to "Documental",
        18 to "Drama",
        10751 to "Familia",
        14 to "Fantasía",
        36 to "Historia",
        27 to "Terror",
        10402 to "Música",
        9648 to "Misterio",
        10749 to "Romance",
        878 to "Ciencia Ficción",
        10770 to "TV Movie",
        53 to "Suspenso",
        10752 to "Bélica",
        37 to "Western",
        10759 to "Acción y Aventura",
        10762 to "Infantil",
        10763 to "Noticias",
        10764 to "Reality",
        10765 to "Sci-Fi y Fantasía",
        10766 to "Novela",
        10767 to "Talk Show",
        10768 to "Guerra y Política",
    )

    fun namesForIds(ids: List<Int>): List<String> = ids.mapNotNull { ID_TO_SPANISH[it] }.distinct()
}
