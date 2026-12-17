package app.kino.ui

import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.kino.KinoApplication
import app.kino.data.local.KinoSettingsManager
import app.kino.data.local.WatchHistoryManager
import app.kino.data.model.EpisodeItem
import app.kino.data.model.MediaItem
import app.kino.data.model.MediaType
import app.kino.data.providers.StreamResolver
import app.kino.data.tmdb.TmdbClient
import app.kino.ui.screens.HomeScreen
import app.kino.ui.screens.MediaDetailsScreen
import app.kino.ui.screens.SettingsScreen
import app.kino.ui.screens.VideoPlayerScreen
import app.kino.ui.screens.WatchlistScreen
import app.kino.ui.state.HomeCache
import app.kino.ui.theme.KinoTheme
import app.kino.ui.theme.LocalBottomChromePadding
import app.kino.ui.theme.isFrostedChromeActive
import app.kino.ui.theme.kinoFrostedGlass
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val isInPipModeState = mutableStateOf(false)

    @Volatile
    private var isVideoPlaybackActive: Boolean = false

    private val isPipSupported: Boolean by lazy {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildPipParams(autoEnter: Boolean): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun updatePipAutoEnter(active: Boolean) {
        isVideoPlaybackActive = active
        if (isPipSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { setPictureInPictureParams(buildPipParams(autoEnter = active)) }
        }
    }

    private fun enterPipModeIfSupported(): Boolean {
        if (!isPipSupported || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return runCatching {
            enterPictureInPictureMode(buildPipParams(autoEnter = isVideoPlaybackActive))
        }.getOrDefault(false)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isVideoPlaybackActive && KinoApplication.instance.settingsManager.settings.value.enablePip) {
            enterPipModeIfSupported()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipModeState.value = isInPictureInPictureMode
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = KinoApplication.instance

        setContent {
            val isInPipMode = isInPipModeState.value
            val pipController = remember(isPipSupported, isInPipMode) {
                PipController(
                    isSupported = isPipSupported,
                    isInPipMode = isInPipMode,
                    onUpdatePlaybackActive = { updatePipAutoEnter(it) },
                    onEnterPip = { enterPipModeIfSupported() },
                )
            }

            CompositionLocalProvider(LocalPipController provides pipController) {
                KinoTheme {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        KinoApp(
                            tmdbClient = app.tmdbClient,
                            streamResolver = app.streamResolver,
                            settingsManager = app.settingsManager,
                            watchHistoryManager = app.watchHistoryManager,
                        )
                    }
                }
            }
        }
    }
}

private sealed interface Screen {
    data object Home : Screen
    data object Watchlist : Screen
    data object Settings : Screen
    data class Details(val media: MediaItem, val previous: Screen) : Screen
    data class Player(
        val media: MediaItem,
        val season: Int,
        val episode: Int,
        val seasonEpisodes: List<EpisodeItem>,
        val previous: Screen,
    ) : Screen
}

@Composable
private fun KinoApp(
    tmdbClient: TmdbClient,
    streamResolver: StreamResolver,
    settingsManager: KinoSettingsManager,
    watchHistoryManager: WatchHistoryManager,
) {
    var currentScreen by remember { mutableStateOf<Screen>(Screen.Home) }
    var selectedTab by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    BackHandler(
        enabled = currentScreen !is Screen.Home || selectedTab == 1 || HomeCache.isSearching,
    ) {
        when (val screen = currentScreen) {
            is Screen.Home -> {
                selectedTab = 0
                HomeCache.isSearching = false
            }
            is Screen.Watchlist, is Screen.Settings -> {
                selectedTab = 0
                currentScreen = Screen.Home
            }
            is Screen.Details -> currentScreen = screen.previous
            is Screen.Player -> currentScreen = screen.previous
        }
    }

    when (val screen = currentScreen) {
        is Screen.Player -> {
            key("${screen.media.mediaKey}:${screen.season}:${screen.episode}") {
                VideoPlayerScreen(
                    media = screen.media,
                    initialSeason = screen.season,
                    initialEpisode = screen.episode,
                    seasonEpisodes = screen.seasonEpisodes,
                    streamResolver = streamResolver,
                    watchHistoryManager = watchHistoryManager,
                    settingsManager = settingsManager,
                    onBack = { currentScreen = screen.previous },
                )
            }
        }

        is Screen.Details -> {
            key(screen.media.mediaKey) {
                MediaDetailsScreen(
                    initialMedia = screen.media,
                    tmdbClient = tmdbClient,
                    streamResolver = streamResolver,
                    watchHistoryManager = watchHistoryManager,
                    onPlayMovie = { media ->
                        currentScreen = Screen.Player(
                            media = media,
                            season = 0,
                            episode = 0,
                            seasonEpisodes = emptyList(),
                            previous = screen,
                        )
                    },
                    onPlayEpisode = { media, season, episode, episodes ->
                        currentScreen = Screen.Player(
                            media = media,
                            season = season,
                            episode = episode,
                            seasonEpisodes = episodes,
                            previous = screen,
                        )
                    },
                    onOpenRelated = { related ->
                        currentScreen = Screen.Details(media = related, previous = screen)
                    },
                    onBack = { currentScreen = screen.previous },
                )
            }
        }

        is Screen.Home, is Screen.Watchlist, is Screen.Settings -> {
            val navBarSystemBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val bottomOverlayHeight = 80.dp + navBarSystemBottom
            val useFrost = isFrostedChromeActive()
            val navContainerColor = MaterialTheme.colorScheme.surfaceContainer

            Box(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalBottomChromePadding provides bottomOverlayHeight) {
                    when (screen) {
                        is Screen.Home -> {
                            HomeScreen(
                                tmdbClient = tmdbClient,
                                settingsManager = settingsManager,
                                watchHistoryManager = watchHistoryManager,
                                onMediaClick = { media ->
                                    currentScreen = Screen.Details(media = media, previous = Screen.Home)
                                },
                                onResumeProgress = { progress ->
                                    val media = progress.toMediaItem()
                                    if (media.mediaType == MediaType.TV && progress.season > 0) {
                                        scope.launch {
                                            val eps = tmdbClient.getSeasonEpisodes(media.id, progress.season)
                                                .getOrDefault(emptyList())
                                            currentScreen = Screen.Player(
                                                media = media,
                                                season = progress.season,
                                                episode = progress.episode.coerceAtLeast(1),
                                                seasonEpisodes = eps,
                                                previous = Screen.Home,
                                            )
                                        }
                                    } else {
                                        currentScreen = Screen.Player(
                                            media = media,
                                            season = 0,
                                            episode = 0,
                                            seasonEpisodes = emptyList(),
                                            previous = Screen.Home,
                                        )
                                    }
                                },
                                isSearchTab = selectedTab == 1 || HomeCache.isSearching,
                                onSearchModeChange = { active ->
                                    selectedTab = if (active) 1 else 0
                                },
                            )
                        }

                        is Screen.Watchlist -> {
                            WatchlistScreen(
                                watchHistoryManager = watchHistoryManager,
                                onMediaClick = { media ->
                                    currentScreen = Screen.Details(media = media, previous = Screen.Watchlist)
                                },
                                onResumeProgress = { progress ->
                                    val media = progress.toMediaItem()
                                    if (media.mediaType == MediaType.TV && progress.season > 0) {
                                        scope.launch {
                                            val eps = tmdbClient.getSeasonEpisodes(media.id, progress.season)
                                                .getOrDefault(emptyList())
                                            currentScreen = Screen.Player(
                                                media = media,
                                                season = progress.season,
                                                episode = progress.episode.coerceAtLeast(1),
                                                seasonEpisodes = eps,
                                                previous = Screen.Watchlist,
                                            )
                                        }
                                    } else {
                                        currentScreen = Screen.Player(
                                            media = media,
                                            season = 0,
                                            episode = 0,
                                            seasonEpisodes = emptyList(),
                                            previous = Screen.Watchlist,
                                        )
                                    }
                                },
                            )
                        }

                        is Screen.Settings -> {
                            SettingsScreen(
                                settingsManager = settingsManager,
                                streamResolver = streamResolver,
                                tmdbClient = tmdbClient,
                            )
                        }

                        else -> Unit
                    }
                }

                // Barra de navegación inferior flotante con cristal esmerilado estilo Yokan
                NavigationBar(
                    containerColor = if (useFrost) Color.Transparent else navContainerColor,
                    tonalElevation = 0.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .then(
                            if (useFrost) Modifier.kinoFrostedGlass(containerColor = navContainerColor) else Modifier,
                        ),
                ) {
                    NavigationBarItem(
                        selected = selectedTab == 0 && currentScreen is Screen.Home && !HomeCache.isSearching,
                        onClick = {
                            selectedTab = 0
                            HomeCache.isSearching = false
                            currentScreen = Screen.Home
                        },
                        icon = { Icon(Icons.Rounded.Explore, contentDescription = "Explorar") },
                        label = { Text("Explorar") },
                    )
                    NavigationBarItem(
                        selected = (selectedTab == 1 && currentScreen is Screen.Home) || (currentScreen is Screen.Home && HomeCache.isSearching),
                        onClick = {
                            selectedTab = 1
                            HomeCache.isSearching = true
                            currentScreen = Screen.Home
                        },
                        icon = { Icon(Icons.Rounded.Search, contentDescription = "Buscar") },
                        label = { Text("Buscar") },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2 && currentScreen is Screen.Watchlist,
                        onClick = {
                            selectedTab = 2
                            currentScreen = Screen.Watchlist
                        },
                        icon = { Icon(Icons.Rounded.Bookmarks, contentDescription = "Mi Lista") },
                        label = { Text("Mi Lista") },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3 && currentScreen is Screen.Settings,
                        onClick = {
                            selectedTab = 3
                            currentScreen = Screen.Settings
                        },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = "Ajustes") },
                        label = { Text("Ajustes") },
                    )
                }
            }
        }
    }
}
