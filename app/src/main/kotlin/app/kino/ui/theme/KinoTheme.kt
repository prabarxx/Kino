package app.kino.ui.theme

import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.kino.data.local.AppDarkMode
import app.kino.data.local.KinoSettings
import app.kino.data.local.KinoSettingsManager
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import dev.chrisbanes.haze.rememberHazeState

val LocalKinoSettings = compositionLocalOf { KinoSettings() }
val LocalDarkOnSurface = compositionLocalOf { Color.White }

fun isPlatformSupportDynamicTheme(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

fun modifyColorSchemeForBlackBackground(
    colorScheme: ColorScheme,
    isDark: Boolean,
    useBlackBackground: Boolean,
): ColorScheme {
    return if (isDark && useBlackBackground) {
        colorScheme.copy(
            background = Color.Black,
            onBackground = Color.White,
            surface = Color.Black,
            onSurface = Color.White,
            surfaceContainerLowest = Color.Black,
            surfaceVariant = Color.Black,
            onSurfaceVariant = Color.White,
        )
    } else {
        colorScheme
    }
}

@Composable
fun kinoColorScheme(
    settings: KinoSettings = LocalKinoSettings.current,
    isDark: Boolean = when (settings.darkMode) {
        AppDarkMode.LIGHT -> false
        AppDarkMode.DARK -> true
        AppDarkMode.AUTO -> isSystemInDarkTheme()
    },
): ColorScheme {
    val context = LocalContext.current
    return if (settings.useDynamicTheme && isPlatformSupportDynamicTheme()) {
        if (isDark) {
            remember(context, settings.useBlackBackground) {
                modifyColorSchemeForBlackBackground(
                    colorScheme = dynamicDarkColorScheme(context),
                    isDark = true,
                    useBlackBackground = settings.useBlackBackground,
                )
            }
        } else {
            remember(context) { dynamicLightColorScheme(context) }
        }
    } else {
        remember(settings.seedColorLong, isDark, settings.useBlackBackground) {
            dynamicColorScheme(
                primary = settings.seedColor,
                isDark = isDark,
                isAmoled = settings.useBlackBackground,
                style = PaletteStyle.TonalSpot,
                modifyColorScheme = { scheme ->
                    modifyColorSchemeForBlackBackground(scheme, isDark, settings.useBlackBackground)
                },
            )
        }
    }
}

@Composable
fun KinoTheme(
    darkModeOverride: AppDarkMode? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val settingsManager = remember(context) { KinoSettingsManager.getInstance(context) }
    val settings by settingsManager.settings.collectAsState()

    val effectiveDarkMode = darkModeOverride ?: settings.darkMode
    val isDark = when (effectiveDarkMode) {
        AppDarkMode.LIGHT -> false
        AppDarkMode.DARK -> true
        AppDarkMode.AUTO -> isSystemInDarkTheme()
    }

    val colorScheme = kinoColorScheme(settings = settings, isDark = isDark)
    val darkOnSurface = if (isDark) colorScheme.onSurface else kinoColorScheme(settings = settings, isDark = true).onSurface
    val hazeState = rememberHazeState()

    if (darkModeOverride == null) {
        SystemBarColorEffect(isDark = isDark)
    }

    CompositionLocalProvider(
        LocalKinoSettings provides settings,
        LocalDarkOnSurface provides darkOnSurface,
        LocalChromeHazeState provides hazeState,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}

@Composable
private fun SystemBarColorEffect(isDark: Boolean) {
    val activity = LocalContext.current.findComponentActivity()
    if (activity != null) {
        DisposableEffect(activity, isDark) {
            if (isDark) {
                activity.enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                    navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                )
            } else {
                activity.enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                    ),
                    navigationBarStyle = SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                    ),
                )
            }
            onDispose {}
        }
    }
}

tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivity()
    else -> null
}
