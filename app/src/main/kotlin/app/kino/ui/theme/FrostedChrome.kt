package app.kino.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource

val LocalChromeHazeState = staticCompositionLocalOf<HazeState?> { null }
val LocalBottomChromePadding = compositionLocalOf<Dp> { 0.dp }

@Composable
fun isFrostedChromeActive(): Boolean {
    return LocalKinoSettings.current.enableFrostedGlass && LocalChromeHazeState.current != null
}

@Composable
fun Modifier.kinoHazeSource(backgroundColor: Color = Color.Unspecified): Modifier {
    val hazeState = LocalChromeHazeState.current ?: return this
    if (!isFrostedChromeActive()) return this
    val withSource = hazeSource(hazeState)
    return if (backgroundColor.isSpecified) withSource.background(backgroundColor) else withSource
}

@Composable
fun Modifier.kinoFrostedGlass(
    containerColor: Color,
    enabled: Boolean = isFrostedChromeActive(),
): Modifier {
    val hazeState = LocalChromeHazeState.current ?: return this
    if (!enabled) return this
    return hazeEffect(state = hazeState) {
        blurRadius = 24.dp
        tints = listOf(HazeTint(containerColor.copy(alpha = 0.80f)))
        noiseFactor = 0.08f
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KinoTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    frosted: Boolean = true,
) {
    val useFrost = frosted && isFrostedChromeActive()
    val containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
    TopAppBar(
        title = title,
        navigationIcon = navigationIcon,
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = if (useFrost) Color.Transparent else containerColor,
            scrolledContainerColor = if (useFrost) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer,
        ),
        modifier = modifier.then(
            if (useFrost) Modifier.kinoFrostedGlass(containerColor = containerColor) else Modifier,
        ),
    )
}
