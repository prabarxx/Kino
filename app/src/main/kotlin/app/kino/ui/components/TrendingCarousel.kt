package app.kino.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.carousel.CarouselDefaults
import androidx.compose.material3.carousel.HorizontalCenteredHeroCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.kino.data.model.MediaItem
import app.kino.data.model.MediaType
import app.kino.ui.theme.LocalDarkOnSurface
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

private val HeroGradientBrush = Brush.verticalGradient(
    listOf(
        Color.Transparent,
        Color.Transparent,
        Color.Black.copy(alpha = 0.68f),
    ),
)

/**
 * Carrusel Hero centrado idéntico a `TrendingCarousel` de Yokan:
 * `HorizontalCenteredHeroCarousel` con tarjetas laterales asomando, altura 213dp, esquinas extraLarge
 * y auto-avance suave.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrendingCarousel(
    trendingList: List<MediaItem>,
    onMediaClick: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Tendencias de la Semana",
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    itemSpacing: Dp = 8.dp,
) {
    if (trendingList.isEmpty()) return

    val carouselState = rememberCarouselState(initialItem = 0) { trendingList.size }
    val titleColor = LocalDarkOnSurface.current

    LaunchedEffect(carouselState, trendingList.size) {
        if (trendingList.size <= 1) return@LaunchedEffect
        while (true) {
            delay(5_500L)
            val next = (carouselState.currentItem + 1) % trendingList.size
            runCatching { carouselState.animateScrollToItem(next) }
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        HorizontalCenteredHeroCarousel(
            state = carouselState,
            modifier = Modifier.fillMaxWidth(),
            maxItemWidth = 320.dp,
            itemSpacing = itemSpacing,
            contentPadding = contentPadding,
            flingBehavior = CarouselDefaults.multiBrowseFlingBehavior(
                state = carouselState,
                snapAnimationSpec = spring(stiffness = Spring.StiffnessMedium),
            ),
        ) { index ->
            val media = trendingList[index]
            val imageUrl = media.backdropUrl ?: media.posterUrl
            val maskShape = rememberMaskShape(MaterialTheme.shapes.extraLarge)

            val scorePart = media.scorePercent?.let { "★ $it%" }
            val typePart = if (media.mediaType == MediaType.TV) "Serie" else "Película"
            val genresPart = media.genreNames.take(2).joinToString(" • ").ifBlank { typePart }
            val supporting = listOfNotNull(scorePart, genresPart).joinToString("   ")

            Surface(
                onClick = { onMediaClick(media) },
                shape = maskShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(213.dp),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = imageUrl,
                        contentDescription = media.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(maskShape),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(HeroGradientBrush, maskShape),
                    ) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = media.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = titleColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (supporting.isNotBlank()) {
                                Text(
                                    text = supporting,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = titleColor.copy(alpha = 0.9f),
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
