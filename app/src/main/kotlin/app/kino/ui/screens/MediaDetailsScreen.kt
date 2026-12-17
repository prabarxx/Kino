package app.kino.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.kino.data.local.WatchHistoryManager
import app.kino.data.model.EpisodeItem
import app.kino.data.model.MediaDetails
import app.kino.data.model.MediaItem
import app.kino.data.model.MediaQuery
import app.kino.data.model.MediaType
import app.kino.data.providers.StreamResolver
import app.kino.data.tmdb.TmdbClient
import app.kino.ui.components.MediaPosterCard
import coil3.compose.AsyncImage

private const val YOKAN_POSTER_RATIO = 849f / 1200f

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun MediaDetailsScreen(
    initialMedia: MediaItem,
    tmdbClient: TmdbClient,
    streamResolver: StreamResolver,
    watchHistoryManager: WatchHistoryManager,
    onPlayMovie: (MediaItem) -> Unit,
    onPlayEpisode: (MediaItem, Int, Int, List<EpisodeItem>) -> Unit,
    onOpenRelated: (MediaItem) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val history by watchHistoryManager.history.collectAsState()
    val watchedMap by watchHistoryManager.watchedEpisodes.collectAsState()
    val watchlist by watchHistoryManager.watchlist.collectAsState()

    var details by remember(initialMedia.mediaKey) { mutableStateOf<MediaDetails?>(null) }
    var isLoadingDetails by remember(initialMedia.mediaKey) { mutableStateOf(true) }

    val progress = remember(history, initialMedia.mediaKey) {
        history.firstOrNull { it.mediaKey == initialMedia.mediaKey }
    }
    val watchedSet = remember(watchedMap, initialMedia.id) {
        watchedMap[initialMedia.id].orEmpty()
    }
    val isBookmarked = remember(watchlist, initialMedia.mediaKey) {
        watchlist.any { it.mediaKey == initialMedia.mediaKey }
    }

    var selectedSeason by remember(initialMedia.mediaKey) {
        mutableIntStateOf(progress?.season?.takeIf { it > 0 } ?: 1)
    }
    var seasonEpisodes by remember(initialMedia.mediaKey) { mutableStateOf<List<EpisodeItem>>(emptyList()) }
    var isLoadingSeason by remember(initialMedia.mediaKey) { mutableStateOf(false) }

    var showOriginalTitle by remember(initialMedia.mediaKey) { mutableStateOf(false) }
    var synopsisExpanded by remember(initialMedia.mediaKey) { mutableStateOf(false) }
    var selectedTab by remember(initialMedia.mediaKey) { mutableIntStateOf(0) }
    var fullscreenImageUrl by remember { mutableStateOf<String?>(null) }

    // Cargar ficha completa de TMDB
    LaunchedEffect(initialMedia.mediaKey) {
        isLoadingDetails = true
        tmdbClient.getMediaDetails(initialMedia.id, initialMedia.mediaType)
            .onSuccess { loaded ->
                details = loaded
                if (loaded.item.mediaType == MediaType.TV && loaded.seasons.isNotEmpty()) {
                    if (loaded.seasons.none { it.seasonNumber == selectedSeason }) {
                        selectedSeason = loaded.seasons.first().seasonNumber
                    }
                }
            }
        isLoadingDetails = false
    }

    // Cargar episodios de la temporada seleccionada para series
    LaunchedEffect(initialMedia.id, initialMedia.mediaType, selectedSeason) {
        if (initialMedia.mediaType == MediaType.TV && selectedSeason > 0) {
            isLoadingSeason = true
            tmdbClient.getSeasonEpisodes(initialMedia.id, selectedSeason)
                .onSuccess { seasonEpisodes = it }
            isLoadingSeason = false
        }
    }

    // Precarga silenciosa en segundo plano (estilo Yokan) para arranque instantáneo
    LaunchedEffect(details?.item?.mediaKey, selectedSeason) {
        val media = details?.item ?: initialMedia
        val query = if (media.mediaType == MediaType.MOVIE) {
            MediaQuery(
                tmdbId = media.id,
                mediaType = MediaType.MOVIE,
                titleEs = media.title,
                originalTitle = media.originalTitle,
                year = media.year,
            )
        } else {
            val ep = progress?.takeIf { it.season == selectedSeason && it.episode > 0 }?.episode ?: 1
            MediaQuery(
                tmdbId = media.id,
                mediaType = MediaType.TV,
                titleEs = media.title,
                originalTitle = media.originalTitle,
                year = media.year,
                season = selectedSeason,
                episode = ep,
            )
        }
        streamResolver.prefetch(query)
    }

    val media = details?.item ?: initialMedia
    val bgColor = MaterialTheme.colorScheme.background
    val tabs = remember(media.mediaType) {
        if (media.mediaType == MediaType.TV) {
            listOf("Detalles", "Episodios", "Relacionados")
        } else {
            listOf("Detalles", "Reparto", "Relacionados")
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor),
    ) {
        // Fondo difuminado estilo Yokan (SubjectBlurredBackground)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(380.dp),
        ) {
            AsyncImage(
                model = media.backdropUrl ?: media.posterUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(20.dp)
                    .alpha(0.55f),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                bgColor.copy(alpha = 0.25f),
                                bgColor.copy(alpha = 0.70f),
                                bgColor,
                            ),
                        ),
                    ),
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 36.dp),
        ) {
            // Barra superior transparente
            item(key = "top_bar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Volver",
                            tint = Color.White,
                        )
                    }

                    Row {
                        IconButton(onClick = { watchHistoryManager.toggleWatchlist(media) }) {
                            Icon(
                                imageVector = if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                contentDescription = if (isBookmarked) "Quitar de Mi Lista" else "Guardar en Mi Lista",
                                tint = if (isBookmarked) MaterialTheme.colorScheme.primary else Color.White,
                            )
                        }
                        IconButton(
                            onClick = {
                                val tmdbPath = if (media.mediaType == MediaType.MOVIE) "movie" else "tv"
                                val url = "https://www.themoviedb.org/$tmdbPath/${media.id}"
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = "Abrir en TMDB",
                                tint = Color.White,
                            )
                        }
                    }
                }
            }

            // Cabecera estilo Yokan: póster izquierdo + metadatos derechos
            item(key = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Surface(
                        onClick = {
                            val full = media.posterUrl?.replace("/w500", "/original") ?: media.backdropUrl
                            if (!full.isNullOrBlank()) fullscreenImageUrl = full
                        },
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .width(132.dp)
                            .aspectRatio(YOKAN_POSTER_RATIO),
                    ) {
                        AsyncImage(
                            model = media.posterUrl ?: media.backdropUrl,
                            contentDescription = media.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (showOriginalTitle) media.originalTitle else media.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { showOriginalTitle = !showOriginalTitle },
                        )

                        if (media.originalTitle.isNotBlank() && !media.originalTitle.equals(media.title, ignoreCase = true)) {
                            Text(
                                text = if (showOriginalTitle) media.title else media.originalTitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val metaParts = buildList {
                            details?.localizedStatus?.takeIf { it.isNotBlank() }?.let(::add)
                            media.year?.let { add(it.toString()) }
                            if (media.mediaType == MediaType.MOVIE) {
                                details?.formattedRuntime?.let(::add)
                            } else {
                                details?.numberOfSeasons?.takeIf { it > 0 }?.let { s ->
                                    add(if (s == 1) "1 temp" else "$s temps")
                                }
                                details?.numberOfEpisodes?.takeIf { it > 0 }?.let { add("$it eps") }
                            }
                        }
                        if (metaParts.isNotEmpty()) {
                            Text(
                                text = metaParts.joinToString(" · "),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            media.formattedRating?.let { score ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Star,
                                        contentDescription = null,
                                        tint = Color(0xFFFFC107),
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = score,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    media.scorePercent?.let { pct ->
                                        Text(
                                            text = "($pct%)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = "LATINO",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Botón principal pill lavanda (idéntico al CTA de Yokan)
            item(key = "primary_cta") {
                val ctaLabel = when (media.mediaType) {
                    MediaType.MOVIE -> {
                        val pct = (progress?.progressFraction ?: 0f)
                        if (pct in 0.03f..0.93f) {
                            "Continuar película (${(pct * 100).toInt()}%)"
                        } else {
                            "Comenzar a ver"
                        }
                    }
                    MediaType.TV -> {
                        val resumeS = progress?.season?.takeIf { it > 0 } ?: selectedSeason
                        val resumeE = progress?.episode?.takeIf { it > 0 } ?: 1
                        if (progress != null && progress.episode > 0) {
                            "Continuar (T$resumeS · Ep $resumeE)"
                        } else {
                            "Comenzar a ver (T$selectedSeason · Ep 1)"
                        }
                    }
                }

                Button(
                    onClick = {
                        if (media.mediaType == MediaType.MOVIE) {
                            onPlayMovie(media)
                        } else {
                            val targetSeason = progress?.season?.takeIf { it > 0 } ?: selectedSeason
                            val targetEp = progress?.episode?.takeIf { it > 0 } ?: 1
                            onPlayEpisode(media, targetSeason, targetEp, seasonEpisodes)
                        }
                    },
                    shape = RoundedCornerShape(26.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .height(52.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = ctaLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // Selector rápido de temporadas + tira horizontal de episodios (estilo Yokan) para Series
            if (media.mediaType == MediaType.TV) {
                item(key = "quick_episodes_strip") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Episodios",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "T$selectedSeason · ${seasonEpisodes.size} eps",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        val seasons = details?.seasons.orEmpty()
                        if (seasons.size > 1) {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(seasons, key = { it.seasonNumber }) { season ->
                                    val active = season.seasonNumber == selectedSeason
                                    Surface(
                                        onClick = { selectedSeason = season.seasonNumber },
                                        shape = RoundedCornerShape(20.dp),
                                        color = if (active) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                    ) {
                                        Text(
                                            text = "Temporada ${season.seasonNumber}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                            color = if (active) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                        )
                                    }
                                }
                            }
                        }

                        if (isLoadingSeason) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(74.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            }
                        } else if (seasonEpisodes.isNotEmpty()) {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(seasonEpisodes, key = { "S${it.seasonNumber}E${it.episodeNumber}" }) { ep ->
                                    val isWatched = watchedSet.contains(
                                        WatchHistoryManager.episodeKey(ep.seasonNumber, ep.episodeNumber),
                                    )
                                    val isCurrent = progress?.season == ep.seasonNumber && progress.episode == ep.episodeNumber

                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (isCurrent) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                        border = if (isCurrent) {
                                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                        } else null,
                                        modifier = Modifier
                                            .width(120.dp)
                                            .height(68.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .alpha(if (isWatched && !isCurrent) 0.55f else 1f)
                                            .combinedClickable(
                                                onClick = {
                                                    onPlayEpisode(media, ep.seasonNumber, ep.episodeNumber, seasonEpisodes)
                                                },
                                                onLongClick = {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    watchHistoryManager.toggleEpisodeWatched(
                                                        media.id,
                                                        ep.seasonNumber,
                                                        ep.episodeNumber,
                                                    )
                                                },
                                            ),
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = "${ep.episodeNumber}",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                )
                                                if (isWatched) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.CheckCircle,
                                                        contentDescription = "Visto",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                }
                                            }
                                            Text(
                                                text = ep.displayTitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Pestañas estilo Yokan
            item(key = "tabs") {
                PrimaryTabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = Color.Transparent,
                    divider = { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)) },
                    modifier = Modifier.padding(bottom = 12.dp),
                ) {
                    tabs.forEachIndexed { idx, label ->
                        Tab(
                            selected = selectedTab == idx,
                            onClick = { selectedTab = idx },
                            text = {
                                Text(
                                    text = label,
                                    fontWeight = if (selectedTab == idx) FontWeight.Bold else FontWeight.Medium,
                                )
                            },
                        )
                    }
                }
            }

            // Contenido de la pestaña activa
            when (selectedTab) {
                0 -> {
                    // Sinopsis
                    item(key = "synopsis") {
                        val overview = media.overview.ifBlank {
                            if (isLoadingDetails) "Cargando sinopsis..." else "Sin sinopsis disponible en español."
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .animateContentSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Sinopsis",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = overview,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                                maxLines = if (synopsisExpanded) Int.MAX_VALUE else 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (overview.length > 160) {
                                Text(
                                    text = if (synopsisExpanded) "Mostrar menos" else "Leer más...",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable { synopsisExpanded = !synopsisExpanded },
                                )
                            }
                        }
                    }

                    // Géneros
                    val genres = details?.genres.orEmpty().ifEmpty { media.genreNames }
                    if (genres.isNotEmpty()) {
                        item(key = "genres") {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                genres.forEach { genre ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color.Transparent,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    ) {
                                        Text(
                                            text = genre,
                                            style = MaterialTheme.typography.labelMedium,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Tabla de Información técnica
                    if (details != null) {
                        item(key = "info_card") {
                            val d = details!!
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "Información",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    InfoRow("Título original", d.item.originalTitle)
                                    InfoRow("Tipo", if (d.item.mediaType == MediaType.MOVIE) "Película" else "Serie de TV")
                                    d.releaseDate?.let { InfoRow("Estreno", it) }
                                    d.formattedRuntime?.let { InfoRow("Duración", it) }
                                    if (d.localizedStatus.isNotBlank()) InfoRow("Estado", d.localizedStatus)
                                    if (d.studios.isNotEmpty()) InfoRow("Estudio", d.studios.take(2).joinToString(", "))
                                    if (d.countries.isNotEmpty()) InfoRow("País", d.countries.take(2).joinToString(", "))
                                    InfoRow("Audio", "Español Latino")
                                }
                            }
                        }
                    }

                    // Saga / Colección (ej. Avengers, John Wick, etc.)
                    val sagaParts = details?.collectionParts.orEmpty()
                    if (sagaParts.size > 1) {
                        item(key = "collection_strip") {
                            RelatedStrip(
                                title = details?.collectionName ?: "Saga y Colección",
                                items = sagaParts,
                                badgeLabel = "Saga",
                                onItemClick = onOpenRelated,
                            )
                        }
                    }

                    // Recomendaciones
                    val recs = details?.recommendations.orEmpty()
                    if (recs.isNotEmpty()) {
                        item(key = "recs_strip") {
                            RelatedStrip(
                                title = "Relacionados y Recomendados",
                                items = recs,
                                badgeLabel = null,
                                onItemClick = onOpenRelated,
                            )
                        }
                    }
                }

                1 -> {
                    if (media.mediaType == MediaType.TV) {
                        // Lista detallada de episodios con miniatura 16:9
                        if (seasonEpisodes.isEmpty() && !isLoadingSeason) {
                            item {
                                Text(
                                    text = "No hay episodios cargados para esta temporada.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(24.dp),
                                )
                            }
                        } else {
                            items(seasonEpisodes, key = { "full_S${it.seasonNumber}E${it.episodeNumber}" }) { ep ->
                                val isWatched = watchedSet.contains(
                                    WatchHistoryManager.episodeKey(ep.seasonNumber, ep.episodeNumber),
                                )
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 5.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .combinedClickable(
                                            onClick = {
                                                onPlayEpisode(media, ep.seasonNumber, ep.episodeNumber, seasonEpisodes)
                                            },
                                            onLongClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                watchHistoryManager.toggleEpisodeWatched(
                                                    media.id,
                                                    ep.seasonNumber,
                                                    ep.episodeNumber,
                                                )
                                            },
                                        ),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(124.dp)
                                                .aspectRatio(16f / 9f)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                        ) {
                                            AsyncImage(
                                                model = ep.stillUrl ?: media.backdropUrl ?: media.posterUrl,
                                                contentDescription = ep.displayTitle,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.Center)
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.55f)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.PlayArrow,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }

                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    text = "${ep.episodeNumber}. ${ep.displayTitle}",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                )
                                                if (isWatched) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.CheckCircle,
                                                        contentDescription = "Visto",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                }
                                            }
                                            ep.runtimeMinutes?.let { mins ->
                                                Text(
                                                    text = "${mins} min",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                            if (ep.overview.isNotBlank()) {
                                                Text(
                                                    text = ep.overview,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // Reparto para películas
                        val cast = details?.cast.orEmpty()
                        if (cast.isEmpty()) {
                            item {
                                Text(
                                    text = "Sin información de reparto disponible.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(24.dp),
                                )
                            }
                        } else {
                            items(cast, key = { it.id }) { member ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        AsyncImage(
                                            model = member.profileUrl,
                                            contentDescription = member.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(52.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                        )
                                        Column {
                                            Text(
                                                text = member.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            if (member.character.isNotBlank()) {
                                                Text(
                                                    text = member.character,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    val combined = remember(details) {
                        val saga = details?.collectionParts.orEmpty().filter { it.id != media.id }
                        val recs = details?.recommendations.orEmpty()
                        (saga + recs).distinctBy { it.mediaKey }
                    }
                    if (combined.isEmpty()) {
                        item {
                            Text(
                                text = "No hay títulos relacionados disponibles.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(24.dp),
                            )
                        }
                    } else {
                        items(combined, key = { "rel_${it.mediaKey}" }) { rel ->
                            Surface(
                                onClick = { onOpenRelated(rel) },
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    AsyncImage(
                                        model = rel.posterUrl ?: rel.backdropUrl,
                                        contentDescription = rel.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .width(56.dp)
                                            .height(80.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = rel.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val sub = listOfNotNull(
                                            if (rel.mediaType == MediaType.MOVIE) "Película" else "Serie",
                                            rel.year?.toString(),
                                            rel.formattedRating?.let { "★ $it" },
                                        ).joinToString(" · ")
                                        Text(
                                            text = sub,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Visor de póster en pantalla completa
        if (fullscreenImageUrl != null) {
            Dialog(
                onDismissRequest = { fullscreenImageUrl = null },
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.94f))
                        .clickable { fullscreenImageUrl = null },
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = fullscreenImageUrl,
                        contentDescription = media.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                    )
                    IconButton(
                        onClick = { fullscreenImageUrl = null },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .statusBarsPadding()
                            .padding(12.dp),
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Cerrar", tint = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.38f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(0.62f),
        )
    }
}

@Composable
private fun RelatedStrip(
    title: String,
    items: List<MediaItem>,
    badgeLabel: String?,
    onItemClick: (MediaItem) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(items, key = { "${title}_${it.mediaKey}" }) { item ->
                MediaPosterCard(
                    media = item,
                    onClick = { onItemClick(item) },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.width(114.dp),
                    topStartBadge = if (badgeLabel != null) {
                        {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(8.dp),
                            ) {
                                Text(
                                    text = badgeLabel,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    } else null,
                )
            }
        }
    }
}
