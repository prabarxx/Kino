package app.kino.ui.screens

import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.view.ViewGroup
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.kino.KinoApplication
import app.kino.data.local.AppDarkMode
import app.kino.data.local.KinoSettingsManager
import app.kino.data.local.WatchHistoryManager
import app.kino.data.model.EmbedCandidate
import app.kino.data.model.EpisodeItem
import app.kino.data.model.MediaItem
import app.kino.data.model.MediaQuery
import app.kino.data.model.MediaType
import app.kino.data.model.ResolvedStream
import app.kino.data.providers.StreamResolver
import app.kino.ui.LocalPipController
import app.kino.ui.components.SourceSelectorSheet
import app.kino.ui.theme.KinoTheme
import app.kino.ui.theme.findComponentActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.media3.common.MediaItem as ExoMediaItem

private enum class ResizeOption(val label: String, val mode: Int) {
    FIT("Ajustar", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    ZOOM("Rellenar", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    FILL("Estirar", AspectRatioFrameLayout.RESIZE_MODE_FILL),
}

private enum class GestureOverlayKind { BRIGHTNESS, VOLUME, SEEK }

@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(
    media: MediaItem,
    initialSeason: Int,
    initialEpisode: Int,
    seasonEpisodes: List<EpisodeItem>,
    streamResolver: StreamResolver,
    watchHistoryManager: WatchHistoryManager,
    settingsManager: KinoSettingsManager,
    onBack: () -> Unit,
) {
    KinoTheme(darkModeOverride = AppDarkMode.DARK) {
        VideoPlayerContent(
            media = media,
            initialSeason = initialSeason,
            initialEpisode = initialEpisode,
            seasonEpisodes = seasonEpisodes,
            streamResolver = streamResolver,
            watchHistoryManager = watchHistoryManager,
            settingsManager = settingsManager,
            onBack = onBack,
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoPlayerContent(
    media: MediaItem,
    initialSeason: Int,
    initialEpisode: Int,
    seasonEpisodes: List<EpisodeItem>,
    streamResolver: StreamResolver,
    watchHistoryManager: WatchHistoryManager,
    settingsManager: KinoSettingsManager,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findComponentActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val pipController = LocalPipController.current
    val settings by settingsManager.settings.collectAsState()
    val scope = rememberCoroutineScope()

    var currentSeason by remember { mutableIntStateOf(initialSeason) }
    var currentEpisode by remember { mutableIntStateOf(initialEpisode) }

    val nextEpisode: EpisodeItem? = remember(media.mediaType, currentSeason, currentEpisode, seasonEpisodes) {
        if (media.mediaType != MediaType.TV) null
        else seasonEpisodes.firstOrNull { it.seasonNumber == currentSeason && it.episodeNumber == currentEpisode + 1 }
    }

    var candidates by remember { mutableStateOf<List<EmbedCandidate>>(emptyList()) }
    var activeStream by remember { mutableStateOf<ResolvedStream?>(null) }
    var triedCandidateKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isResolving by remember { mutableStateOf(true) }
    var statusMessage by remember { mutableStateOf("Buscando servidores en Español Latino...") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pendingSeekMs by remember {
        mutableLongStateOf(
            watchHistoryManager.getPositionFor(media.id, media.mediaType, currentSeason, currentEpisode),
        )
    }

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var bufferedPct by remember { mutableIntStateOf(0) }
    var isSeeking by remember { mutableStateOf(false) }
    var sliderDragPosMs by remember { mutableLongStateOf(0L) }

    var controlsVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var resizeOption by remember { mutableStateOf(ResizeOption.FIT) }
    var availableHeights by remember { mutableStateOf<List<Int>>(emptyList()) }
    var selectedMaxHeight by remember { mutableIntStateOf(0) } // 0 = Auto
    var currentVideoResolution by remember { mutableStateOf("") }

    var showSourceSheet by remember { mutableStateOf(false) }
    var showSettingsPanel by remember { mutableStateOf(false) }
    var showEpisodesPanel by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    var autoNextCountdown by remember { mutableIntStateOf(-1) }

    // Indicador de gestos táctiles (brillo, volumen, desplazamiento)
    var gestureKind by remember { mutableStateOf<GestureOverlayKind?>(null) }
    var gestureText by remember { mutableStateOf("") }
    var doubleTapHint by remember { mutableStateOf<String?>(null) }

    // Orientación horizontal + modo inmersivo + pantalla encendida
    DisposableEffect(activity) {
        val window = activity?.window
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val insetsController = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        insetsController?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            pipController.onUpdatePlaybackActive(false)
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = prevOrientation
        }
    }

    // Instancia única de ExoPlayer con configuración de audio Español Latino estricto
    val exoPlayer = remember(context) {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 1_500, 3_000)
            .build()

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setPreferredAudioLanguages("es-419", "es-MX", "es", "spa", "lat")
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                playWhenReady = true
            }
    }

    // Funciones de carga de fuente y failover
    fun prepareStreamInPlayer(stream: ResolvedStream, seekToMs: Long) {
        val dataSourceFactory = OkHttpDataSource.Factory(KinoApplication.instance.playerHttpClient)
            .setDefaultRequestProperties(stream.headers)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

        val itemBuilder = ExoMediaItem.Builder().setUri(stream.streamUrl)
        if (stream.isHls) {
            itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }

        val mediaSource = mediaSourceFactory.createMediaSource(itemBuilder.build())
        exoPlayer.stop()
        exoPlayer.setMediaSource(mediaSource)
        if (seekToMs > 3_000L) {
            exoPlayer.seekTo(seekToMs)
        }
        exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    fun buildQuery(): MediaQuery = MediaQuery(
        tmdbId = media.id,
        mediaType = media.mediaType,
        titleEs = media.title,
        originalTitle = media.originalTitle,
        year = media.year,
        season = currentSeason,
        episode = currentEpisode,
    )

    fun triggerResolve(excluded: Set<String> = emptySet(), forceRefresh: Boolean = false) {
        scope.launch {
            isResolving = true
            errorMessage = null
            autoNextCountdown = -1
            statusMessage = if (excluded.isEmpty()) {
                "Buscando servidores en Español Latino..."
            } else {
                "Probando siguiente espejo Latino..."
            }

            val query = buildQuery()
            if (forceRefresh) {
                streamResolver.clearAllCaches()
            }
            val result = streamResolver.resolveBest(query, excludedKeys = excluded)
            candidates = result.candidates

            val resolved = result.bestStream
            if (resolved != null) {
                activeStream = resolved
                triedCandidateKeys = excluded + resolved.candidate.uniqueKey
                isResolving = false
                isBuffering = true
                prepareStreamInPlayer(resolved, pendingSeekMs)
            } else {
                isResolving = false
                isBuffering = false
                errorMessage = if (result.candidates.isEmpty()) {
                    val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
                    if (media.year != null && media.year >= currentYear) {
                        "Aún no disponible en streaming Latino (estreno reciente / en cines). Prueba otro título o reintenta más adelante."
                    } else {
                        "No se encontraron servidores en Español Latino para este título en LaMovie, CineCalidad ni Hackstore."
                    }
                } else {
                    "Ningún servidor respondió correctamente. Prueba cambiar de fuente o reintentar."
                }
            }
        }
    }

    fun selectManualCandidate(candidate: EmbedCandidate) {
        showSourceSheet = false
        val keepPos = exoPlayer.currentPosition.coerceAtLeast(pendingSeekMs)
        pendingSeekMs = keepPos
        scope.launch {
            isResolving = true
            errorMessage = null
            statusMessage = "Conectando con ${candidate.displayLabel}..."
            val resolved = streamResolver.resolveCandidate(candidate)
            if (resolved != null) {
                activeStream = resolved
                triedCandidateKeys = triedCandidateKeys + candidate.uniqueKey
                isResolving = false
                isBuffering = true
                prepareStreamInPlayer(resolved, keepPos)
            } else {
                isResolving = false
                errorMessage = "El servidor ${candidate.displayLabel} no respondió. Elige otro espejo."
            }
        }
    }

    fun failoverToNextMirror(reason: String) {
        val current = activeStream
        val savedPos = exoPlayer.currentPosition.coerceAtLeast(pendingSeekMs)
        pendingSeekMs = savedPos
        if (current != null) {
            streamResolver.invalidateStream(current)
            val nextExcluded = triedCandidateKeys + current.candidate.uniqueKey
            val hasMore = candidates.any { it.uniqueKey !in nextExcluded }
            if (hasMore) {
                triedCandidateKeys = nextExcluded
                triggerResolve(excluded = nextExcluded)
            } else {
                isBuffering = false
                errorMessage = "Error de reproducción ($reason). Todos los espejos disponibles fallaron."
            }
        } else {
            isBuffering = false
            errorMessage = "Error de reproducción ($reason)."
        }
    }

    fun switchToEpisode(season: Int, episode: Int) {
        if (exoPlayer.duration > 0L && exoPlayer.currentPosition > 5_000L) {
            watchHistoryManager.saveProgress(
                media = media,
                season = currentSeason,
                episode = currentEpisode,
                positionMs = exoPlayer.currentPosition,
                durationMs = exoPlayer.duration,
            )
        }
        exoPlayer.stop()
        currentSeason = season
        currentEpisode = episode
        pendingSeekMs = watchHistoryManager.getPositionFor(media.id, media.mediaType, season, episode)
        activeStream = null
        candidates = emptyList()
        triedCandidateKeys = emptySet()
        showEpisodesPanel = false
        autoNextCountdown = -1
        triggerResolve()
    }

    // Listener de ExoPlayer (pistas, audio español estricto, calidad, errores y fin de episodio)
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    durationMs = exoPlayer.duration.coerceAtLeast(0L)
                }
                if (playbackState == Player.STATE_ENDED) {
                    if (media.mediaType == MediaType.TV && currentSeason > 0 && currentEpisode > 0) {
                        watchHistoryManager.markEpisodeWatched(media.id, currentSeason, currentEpisode, true)
                    }
                    if (settings.autoPlayNextEpisode && nextEpisode != null) {
                        autoNextCountdown = 5
                    }
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                pipController.onUpdatePlaybackActive(playing && settings.enablePip)
            }

            override fun onTracksChanged(tracks: Tracks) {
                // Extraer calidades disponibles y resolución activa
                val heights = mutableSetOf<Int>()
                var activeRes = ""
                var spanishAudioGroup: Tracks.Group? = null
                var spanishAudioIndex = -1
                var hasMultipleAudio = false
                var audioTrackCount = 0
                var currentAudioIsSpanish = false

                for (group in tracks.groups) {
                    if (group.type == C.TRACK_TYPE_VIDEO) {
                        for (i in 0 until group.length) {
                            val fmt = group.getTrackFormat(i)
                            if (fmt.height > 0) heights.add(fmt.height)
                            if (group.isTrackSelected(i) && fmt.height > 0) {
                                activeRes = "${fmt.height}p"
                            }
                        }
                    } else if (group.type == C.TRACK_TYPE_AUDIO) {
                        for (i in 0 until group.length) {
                            audioTrackCount++
                            val fmt = group.getTrackFormat(i)
                            val lang = fmt.language.orEmpty().lowercase()
                            val label = fmt.label.orEmpty().lowercase()
                            val isSpanish = lang.startsWith("es") || lang.startsWith("spa") ||
                                label.contains("español") || label.contains("espanol") ||
                                label.contains("latino") || label.contains("spanish")
                            if (isSpanish && spanishAudioGroup == null) {
                                spanishAudioGroup = group
                                spanishAudioIndex = i
                            }
                            if (group.isTrackSelected(i) && isSpanish) {
                                currentAudioIsSpanish = true
                            }
                        }
                    }
                }
                hasMultipleAudio = audioTrackCount > 1
                availableHeights = heights.sortedDescending()
                if (activeRes.isNotBlank()) currentVideoResolution = activeRes

                // Forzar pista de audio en Español Latino si el stream es Dual y quedó en otro idioma
                if (hasMultipleAudio && !currentAudioIsSpanish && spanishAudioGroup != null && spanishAudioIndex >= 0) {
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(spanishAudioGroup.mediaTrackGroup, spanishAudioIndex))
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .build()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                failoverToNextMirror(error.errorCodeName)
            }
        }

        exoPlayer.addListener(listener)
        onDispose {
            if (exoPlayer.duration > 0L && exoPlayer.currentPosition > 5_000L) {
                watchHistoryManager.saveProgress(
                    media = media,
                    season = currentSeason,
                    episode = currentEpisode,
                    positionMs = exoPlayer.currentPosition,
                    durationMs = exoPlayer.duration,
                )
            }
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Pausar al pasar a segundo plano (excepto en modo PiP)
    DisposableEffect(lifecycleOwner, pipController.isInPipMode) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !pipController.isInPipMode) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Resolver fuentes al iniciar
    LaunchedEffect(Unit) {
        triggerResolve()
    }

    // Actualización periódica de tiempo + guardado automático de progreso cada 5s
    LaunchedEffect(exoPlayer, currentSeason, currentEpisode) {
        var tick = 0
        while (true) {
            if (!isSeeking) {
                currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                durationMs = exoPlayer.duration.coerceAtLeast(0L)
                bufferedPct = exoPlayer.bufferedPercentage.coerceIn(0, 100)
            }
            tick++
            if (tick % 10 == 0 && exoPlayer.isPlaying && durationMs > 0L) {
                watchHistoryManager.saveProgress(
                    media = media,
                    season = currentSeason,
                    episode = currentEpisode,
                    positionMs = currentPosMs,
                    durationMs = durationMs,
                )
            }
            delay(500L)
        }
    }

    // Watchdog de buffering inicial (14s): si un espejo se queda colgado, cambia al siguiente
    LaunchedEffect(activeStream, isBuffering, isResolving) {
        if (activeStream != null && isBuffering && !isResolving && !isPlaying && errorMessage == null) {
            delay(14_000L)
            if (isBuffering && !exoPlayer.isPlaying && errorMessage == null) {
                failoverToNextMirror("Timeout de carga")
            }
        }
    }

    // Auto-ocultar controles después de 4s
    LaunchedEffect(controlsVisible, isPlaying, showSettingsPanel, showSourceSheet, showEpisodesPanel) {
        if (controlsVisible && isPlaying && !showSettingsPanel && !showSourceSheet && !showEpisodesPanel) {
            delay(4_000L)
            controlsVisible = false
        }
    }

    // Cuenta regresiva para siguiente episodio
    LaunchedEffect(autoNextCountdown) {
        if (autoNextCountdown > 0) {
            delay(1_000L)
            autoNextCountdown -= 1
        } else if (autoNextCountdown == 0) {
            val next = nextEpisode
            if (next != null) {
                switchToEpisode(next.seasonNumber, next.episodeNumber)
            } else {
                autoNextCountdown = -1
            }
        }
    }

    // Auto-limpiar aviso de doble toque
    LaunchedEffect(doubleTapHint) {
        if (doubleTapHint != null) {
            delay(750L)
            doubleTapHint = null
        }
    }

    fun applyQualityCap(maxHeight: Int) {
        selectedMaxHeight = maxHeight
        val builder = exoPlayer.trackSelectionParameters.buildUpon()
        if (maxHeight <= 0) {
            builder.clearVideoSizeConstraints()
        } else {
            builder.setMaxVideoSize(Int.MAX_VALUE, maxHeight)
        }
        exoPlayer.trackSelectionParameters = builder.build()
    }

    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val titleDisplay = remember(media.title, media.mediaType, currentSeason, currentEpisode) {
        if (media.mediaType == MediaType.TV && currentSeason > 0 && currentEpisode > 0) {
            "${media.title} · T${currentSeason}E${currentEpisode}"
        } else {
            media.title
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // Superficie de video Media3
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    resizeMode = resizeOption.mode
                    keepScreenOn = true
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { view ->
                view.resizeMode = resizeOption.mode
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Capa de gestos táctiles (tap, doble tap, arrastre brillo/volumen/seek)
        if (!pipController.isInPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isLocked, durationMs) {
                        detectTapGestures(
                            onTap = {
                                controlsVisible = !controlsVisible
                            },
                            onDoubleTap = { offset ->
                                if (isLocked) return@detectTapGestures
                                val third = size.width / 3f
                                when {
                                    offset.x < third -> {
                                        val target = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                        exoPlayer.seekTo(target)
                                        doubleTapHint = "-10s"
                                    }
                                    offset.x > third * 2f -> {
                                        val maxDur = exoPlayer.duration.coerceAtLeast(0L)
                                        val target = (exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur)
                                        exoPlayer.seekTo(target)
                                        doubleTapHint = "+10s"
                                    }
                                    else -> {
                                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                    }
                                }
                            },
                        )
                    }
                    .pointerInput(isLocked) {
                        if (isLocked) return@pointerInput
                        var dragMode: GestureOverlayKind? = null
                        var startX = 0f
                        var accumX = 0f
                        var accumY = 0f
                        var initialPos = 0L
                        var initialBrightness = 0.5f
                        var initialVolume = 0.5f

                        detectDragGestures(
                            onDragStart = { start ->
                                dragMode = null
                                startX = start.x
                                accumX = 0f
                                accumY = 0f
                                initialPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                                val winAttr = activity?.window?.attributes
                                initialBrightness = (winAttr?.screenBrightness ?: 0.5f).let { if (it < 0f) 0.5f else it }
                                val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                initialVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                accumX += dragAmount.x
                                accumY += dragAmount.y

                                if (dragMode == null && (abs(accumX) > 22f || abs(accumY) > 22f)) {
                                    dragMode = if (abs(accumX) > abs(accumY)) {
                                        GestureOverlayKind.SEEK
                                    } else if (startX < size.width / 2f) {
                                        GestureOverlayKind.BRIGHTNESS
                                    } else {
                                        GestureOverlayKind.VOLUME
                                    }
                                }

                                when (dragMode) {
                                    GestureOverlayKind.BRIGHTNESS -> {
                                        val delta = -accumY / (size.height * 0.7f)
                                        val next = (initialBrightness + delta).coerceIn(0.05f, 1.0f)
                                        activity?.window?.let { win ->
                                            val attrs = win.attributes
                                            attrs.screenBrightness = next
                                            win.attributes = attrs
                                        }
                                        gestureKind = GestureOverlayKind.BRIGHTNESS
                                        gestureText = "${(next * 100).roundToInt()}%"
                                    }
                                    GestureOverlayKind.VOLUME -> {
                                        val delta = -accumY / (size.height * 0.7f)
                                        val next = (initialVolume + delta).coerceIn(0f, 1f)
                                        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                        audioManager.setStreamVolume(
                                            AudioManager.STREAM_MUSIC,
                                            (next * maxVol).roundToInt(),
                                            0,
                                        )
                                        gestureKind = GestureOverlayKind.VOLUME
                                        gestureText = "${(next * 100).roundToInt()}%"
                                    }
                                    GestureOverlayKind.SEEK -> {
                                        val total = exoPlayer.duration.coerceAtLeast(0L)
                                        if (total > 0L) {
                                            val deltaMs = (accumX / size.width.coerceAtLeast(1) * 120_000L).toLong()
                                            val target = (initialPos + deltaMs).coerceIn(0L, total)
                                            sliderDragPosMs = target
                                            isSeeking = true
                                            gestureKind = GestureOverlayKind.SEEK
                                            val sign = if (deltaMs >= 0) "+" else "-"
                                            gestureText = "${formatDuration(target)} (${sign}${abs(deltaMs / 1000)}s)"
                                        }
                                    }
                                    null -> Unit
                                }
                            },
                            onDragEnd = {
                                if (dragMode == GestureOverlayKind.SEEK && isSeeking) {
                                    exoPlayer.seekTo(sliderDragPosMs)
                                    isSeeking = false
                                }
                                gestureKind = null
                                dragMode = null
                            },
                            onDragCancel = {
                                isSeeking = false
                                gestureKind = null
                                dragMode = null
                            },
                        )
                    },
            )
        }

        // Indicador de carga / resolución
        if ((isResolving || isBuffering) && errorMessage == null && !pipController.isInPipMode) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                if (isResolving) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color.Black.copy(alpha = 0.65f),
                    ) {
                        Text(
                            text = statusMessage,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        // Feedback visual de gestos (Brillo / Volumen / Seek)
        if (gestureKind != null && !pipController.isInPipMode) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.Black.copy(alpha = 0.72f),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (gestureKind == GestureOverlayKind.BRIGHTNESS) {
                        Icon(Icons.Rounded.Brightness6, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    } else if (gestureKind == GestureOverlayKind.VOLUME) {
                        Icon(Icons.Rounded.VolumeUp, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                    Text(
                        text = gestureText,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                }
            }
        }

        // Feedback de doble toque (-10s / +10s)
        if (doubleTapHint != null && gestureKind == null && !pipController.isInPipMode) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.Black.copy(alpha = 0.68f),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Text(
                    text = doubleTapHint!!,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
        }

        // Superposición de estadísticas técnicas
        if (showStats && !pipController.isInPipMode) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color.Black.copy(alpha = 0.72f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 16.dp, top = 70.dp),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text("Fuente: ${activeStream?.displayName ?: "-"}", color = Color.White, fontSize = 11.sp)
                    Text("Resolución: ${currentVideoResolution.ifBlank { "Auto" }}", color = Color.White, fontSize = 11.sp)
                    Text("Audio: Español Latino (forzado)", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
                    Text("Caché buffer: $bufferedPct%", color = Color.White, fontSize = 11.sp)
                }
            }
        }

        // Controles estilo Yokan (3_player.jpg)
        AnimatedVisibility(
            visible = controlsVisible && !pipController.isInPipMode && errorMessage == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Botón flotante de candado a la derecha (idéntico a Yokan)
                Surface(
                    onClick = { isLocked = !isLocked },
                    shape = RoundedCornerShape(14.dp),
                    color = Color.Black.copy(alpha = 0.50f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 18.dp)
                        .size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                            contentDescription = if (isLocked) "Desbloquear" else "Bloquear pantalla",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                if (!isLocked) {
                    // Barra superior estilo Yokan
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent),
                                ),
                            )
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Volver",
                                tint = Color.White,
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = titleDisplay,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = activeStream?.let { "${it.displayName} · Latino" } ?: "Español Latino",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        if (nextEpisode != null) {
                            PlayerTopPill(
                                label = "Siguiente",
                                icon = Icons.Rounded.SkipNext,
                                onClick = { switchToEpisode(nextEpisode.seasonNumber, nextEpisode.episodeNumber) },
                            )
                        }

                        PlayerTopPill(
                            label = "Cambiar fuente",
                            icon = Icons.Rounded.SwapHoriz,
                            onClick = { showSourceSheet = true },
                        )

                        if (pipController.isSupported && settings.enablePip) {
                            IconButton(onClick = { pipController.onEnterPip() }) {
                                Icon(
                                    imageVector = Icons.Rounded.PictureInPictureAlt,
                                    contentDescription = "Ventana flotante",
                                    tint = Color.White,
                                )
                            }
                        }

                        IconButton(onClick = { showSettingsPanel = true }) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "Ajustes del reproductor",
                                tint = Color.White,
                            )
                        }
                    }

                    // Barra inferior estilo Yokan
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f)),
                                ),
                            )
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val shownPos = if (isSeeking) sliderDragPosMs else currentPosMs
                            Text(
                                text = "${formatDuration(shownPos)} / ${formatDuration(durationMs)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color.White.copy(alpha = 0.14f),
                            ) {
                                Text(
                                    text = "Caché: $bufferedPct%",
                                    fontSize = 11.sp,
                                    color = Color.White.copy(alpha = 0.9f),
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                            if (currentVideoResolution.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                                ) {
                                    Text(
                                        text = currentVideoResolution,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }

                        val displayPos = if (isSeeking) sliderDragPosMs else currentPosMs
                        val maxVal = durationMs.coerceAtLeast(1L).toFloat()
                        Slider(
                            value = displayPos.toFloat().coerceIn(0f, maxVal),
                            onValueChange = { value ->
                                isSeeking = true
                                sliderDragPosMs = value.toLong()
                            },
                            onValueChangeFinished = {
                                exoPlayer.seekTo(sliderDragPosMs)
                                isSeeking = false
                            },
                            valueRange = 0f..maxVal,
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                IconButton(
                                    onClick = {
                                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                    },
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (isPlaying) "Pausar" else "Reproducir",
                                        tint = Color.White,
                                        modifier = Modifier.size(30.dp),
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                                    },
                                ) {
                                    Icon(Icons.Rounded.Replay10, contentDescription = "-10s", tint = Color.White)
                                }
                                IconButton(
                                    onClick = {
                                        val maxDur = exoPlayer.duration.coerceAtLeast(0L)
                                        exoPlayer.seekTo((exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur))
                                    },
                                ) {
                                    Icon(Icons.Rounded.Forward10, contentDescription = "+10s", tint = Color.White)
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (media.mediaType == MediaType.TV && seasonEpisodes.isNotEmpty()) {
                                    PlayerBottomAction(
                                        text = "Episodios",
                                        icon = Icons.AutoMirrored.Rounded.List,
                                        onClick = { showEpisodesPanel = true },
                                    )
                                }

                                PlayerBottomAction(
                                    text = "+${settings.skipSeconds}s",
                                    icon = Icons.Rounded.FastForward,
                                    onClick = {
                                        val maxDur = exoPlayer.duration.coerceAtLeast(0L)
                                        val next = (exoPlayer.currentPosition + settings.skipSeconds * 1000L).coerceAtMost(maxDur)
                                        exoPlayer.seekTo(next)
                                    },
                                )

                                Text(
                                    text = resizeOption.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            val values = ResizeOption.entries
                                            resizeOption = values[(resizeOption.ordinal + 1) % values.size]
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )

                                Text(
                                    text = if (playbackSpeed == 1.0f) "Velocidad" else "${playbackSpeed}x",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (playbackSpeed == 1.0f) Color.White else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showSettingsPanel = true }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Tarjeta de cuenta regresiva para siguiente episodio
        if (autoNextCountdown > 0 && nextEpisode != null && !pipController.isInPipMode) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xE616161C),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(24.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column {
                        Text(
                            text = "Siguiente episodio en ${autoNextCountdown}s",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Ep ${nextEpisode.episodeNumber}: ${nextEpisode.displayTitle}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(onClick = { autoNextCountdown = -1 }) { Text("Cancelar") }
                    Button(onClick = { switchToEpisode(nextEpisode.seasonNumber, nextEpisode.episodeNumber) }) {
                        Text("Ver ya")
                    }
                }
            }
        }

        // Pantalla de error dentro del reproductor con reintento y selector de fuentes
        if (errorMessage != null && !pipController.isInPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(44.dp),
                    )
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onBack) { Text("Volver") }
                        if (candidates.isNotEmpty()) {
                            OutlinedButton(onClick = { showSourceSheet = true }) {
                                Text("Cambiar fuente")
                            }
                        }
                        Button(onClick = { triggerResolve(excluded = emptySet(), forceRefresh = true) }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Reintentar")
                        }
                    }
                }
            }
        }

        // Panel lateral de ajustes del reproductor (estilo Yokan #16161C)
        if (showSettingsPanel && !pipController.isInPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { showSettingsPanel = false },
            ) {
                Surface(
                    color = Color(0xF516161C),
                    shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(310.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {},
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Reproductor", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
                            IconButton(onClick = { showSettingsPanel = false }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Cerrar", tint = Color.White)
                            }
                        }

                        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

                        // Velocidad
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Velocidad", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.8f))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                                    SidePanelPill(
                                        text = "${spd}x",
                                        selected = playbackSpeed == spd,
                                        onClick = {
                                            playbackSpeed = spd
                                            exoPlayer.playbackParameters = PlaybackParameters(spd)
                                        },
                                    )
                                }
                            }
                        }

                        // Relación de aspecto
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Relación de aspecto", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.8f))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ResizeOption.entries.forEach { opt ->
                                    SidePanelPill(
                                        text = opt.label,
                                        selected = resizeOption == opt,
                                        onClick = { resizeOption = opt },
                                    )
                                }
                            }
                        }

                        // Calidad HLS
                        if (availableHeights.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Calidad de video", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.8f))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SidePanelPill(
                                        text = "Auto",
                                        selected = selectedMaxHeight == 0,
                                        onClick = { applyQualityCap(0) },
                                    )
                                    availableHeights.take(4).forEach { h ->
                                        SidePanelPill(
                                            text = "${h}p",
                                            selected = selectedMaxHeight == h,
                                            onClick = { applyQualityCap(h) },
                                        )
                                    }
                                }
                            }
                        }

                        // Estadísticas
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showStats = !showStats }
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Estadísticas técnicas", color = Color.White, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = if (showStats) "Activado" else "Desactivado",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }

        // Panel lateral de episodios para Series
        if (showEpisodesPanel && media.mediaType == MediaType.TV && !pipController.isInPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { showEpisodesPanel = false },
            ) {
                Surface(
                    color = Color(0xF516161C),
                    shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(320.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {},
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Temporada $currentSeason",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                            IconButton(onClick = { showEpisodesPanel = false }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Cerrar", tint = Color.White)
                            }
                        }
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 8.dp),
                        ) {
                            items(seasonEpisodes, key = { "side_${it.seasonNumber}_${it.episodeNumber}" }) { ep ->
                                val active = ep.seasonNumber == currentSeason && ep.episodeNumber == currentEpisode
                                Surface(
                                    onClick = { switchToEpisode(ep.seasonNumber, ep.episodeNumber) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color(0xFF21202A),
                                    border = if (active) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text = "${ep.episodeNumber}",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (active) MaterialTheme.colorScheme.primary else Color.White,
                                        )
                                        Text(
                                            text = ep.displayTitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Selector modal de fuentes
        if (showSourceSheet) {
            SourceSelectorSheet(
                candidates = candidates,
                activeCandidateKey = activeStream?.candidate?.uniqueKey,
                onSelect = ::selectManualCandidate,
                onRefresh = {
                    showSourceSheet = false
                    triggerResolve(excluded = emptySet(), forceRefresh = true)
                },
                onDismiss = { showSourceSheet = false },
            )
        }
    }
}

@Composable
private fun PlayerTopPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = Color.Black.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
            Text(text = label, style = MaterialTheme.typography.labelMedium, color = Color.White)
        }
    }
}

@Composable
private fun PlayerBottomAction(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = Color.White.copy(alpha = 0.14f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
            Text(text = text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        }
    }
}

@Composable
private fun SidePanelPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else Color(0xFF262531),
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) {
        String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(java.util.Locale.US, "%02d:%02d", m, s)
    }
}
