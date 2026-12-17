package app.kino.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as lazyRowItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kino.data.local.KinoSettingsManager
import app.kino.data.local.WatchHistoryManager
import app.kino.data.local.WatchProgress
import app.kino.data.model.CatalogScope
import app.kino.data.model.GenreOption
import app.kino.data.model.MediaItem
import app.kino.data.model.TmdbGenres
import app.kino.data.tmdb.SortOption
import app.kino.data.tmdb.TmdbApiKeyMissingException
import app.kino.data.tmdb.TmdbClient
import app.kino.ui.components.ContinueWatchingRow
import app.kino.ui.components.MediaPosterCard
import app.kino.ui.components.TrendingCarousel
import app.kino.ui.state.HomeCache
import app.kino.ui.theme.KinoTopAppBar
import app.kino.ui.theme.LocalBottomChromePadding
import app.kino.ui.theme.kinoHazeSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    tmdbClient: TmdbClient,
    settingsManager: KinoSettingsManager,
    watchHistoryManager: WatchHistoryManager,
    onMediaClick: (MediaItem) -> Unit,
    onResumeProgress: (WatchProgress) -> Unit,
    isSearchTab: Boolean,
    onSearchModeChange: (Boolean) -> Unit,
) {
    val settings by settingsManager.settings.collectAsState()
    val watchHistory by watchHistoryManager.history.collectAsState()
    val recentSearches by settingsManager.recentSearches.collectAsState()

    var homeScope by remember { mutableStateOf(HomeCache.homeScope) }
    var trendingList by remember { mutableStateOf(HomeCache.trendingList) }
    var recentHdMovies by remember { mutableStateOf(HomeCache.recentHdMovies) }
    var trendingTvList by remember { mutableStateOf(HomeCache.trendingTvList) }
    var popularList by remember { mutableStateOf(HomeCache.popularList) }
    var popularPage by remember { mutableIntStateOf(HomeCache.popularPage) }
    var hasMorePopular by remember { mutableStateOf(HomeCache.hasMorePopular) }
    var isLoadingMorePopular by remember { mutableStateOf(false) }

    var isSearching by remember { mutableStateOf(isSearchTab || HomeCache.isSearching) }
    var searchQuery by remember { mutableStateOf(HomeCache.searchQuery) }
    var searchScope by remember { mutableStateOf(HomeCache.searchScope) }
    var searchGenre by remember { mutableStateOf(HomeCache.searchGenre) }
    var searchSort by remember { mutableStateOf(HomeCache.searchSort) }
    var searchResults by remember { mutableStateOf(HomeCache.searchResults) }
    var searchPage by remember { mutableIntStateOf(HomeCache.searchPage) }
    var hasMoreSearch by remember { mutableStateOf(HomeCache.hasMoreSearch) }
    var isSearchLoading by remember { mutableStateOf(false) }
    var isLoadingMoreSearch by remember { mutableStateOf(false) }

    var isLoading by remember { mutableStateOf(!HomeCache.isLoaded) }
    var isRefreshing by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var missingApiKey by remember { mutableStateOf(!tmdbClient.hasApiKey()) }

    val scope = rememberCoroutineScope()
    var searchJob by remember { mutableStateOf<Job?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val bottomChromePadding = LocalBottomChromePadding.current

    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = HomeCache.gridScrollIndex,
        initialFirstVisibleItemScrollOffset = HomeCache.gridScrollOffset,
    )
    DisposableEffect(Unit) {
        onDispose {
            HomeCache.gridScrollIndex = gridState.firstVisibleItemIndex
            HomeCache.gridScrollOffset = gridState.firstVisibleItemScrollOffset
        }
    }

    val searchGridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = HomeCache.searchGridScrollIndex,
        initialFirstVisibleItemScrollOffset = HomeCache.searchGridScrollOffset,
    )
    DisposableEffect(Unit) {
        onDispose {
            HomeCache.searchGridScrollIndex = searchGridState.firstVisibleItemIndex
            HomeCache.searchGridScrollOffset = searchGridState.firstVisibleItemScrollOffset
        }
    }

    suspend fun loadHome(targetScope: CatalogScope = homeScope): Boolean {
        if (!tmdbClient.hasApiKey()) {
            missingApiKey = true
            isLoading = false
            return false
        }
        missingApiKey = false

        val trendingDef = scope.async { tmdbClient.fetchTrending(1, targetScope) }
        val recentHdDef = scope.async { tmdbClient.fetchRecentHdMovies(1) }
        val trendingTvDef = scope.async { tmdbClient.fetchTrendingTv(1) }
        val popularDef = scope.async { tmdbClient.fetchPopular(1, targetScope) }
        val trendingRes = trendingDef.await()
        val recentHdRes = recentHdDef.await()
        val trendingTvRes = trendingTvDef.await()
        val popularRes = popularDef.await()

        trendingRes.onSuccess { list ->
            val top = list.take(10)
            trendingList = top
            HomeCache.trendingList = top
        }
        recentHdRes.onSuccess { list ->
            val top = list.take(14)
            recentHdMovies = top
            HomeCache.recentHdMovies = top
        }
        trendingTvRes.onSuccess { list ->
            val top = list.take(14)
            trendingTvList = top
            HomeCache.trendingTvList = top
        }
        popularRes.onSuccess { list ->
            popularList = list
            popularPage = 1
            hasMorePopular = list.size >= 15
            HomeCache.popularList = list
            HomeCache.popularPage = 1
            HomeCache.hasMorePopular = hasMorePopular
        }

        val err = trendingRes.exceptionOrNull() ?: popularRes.exceptionOrNull()
        if (err is TmdbApiKeyMissingException) {
            missingApiKey = true
            return false
        }

        val ok = trendingRes.isSuccess && popularRes.isSuccess
        HomeCache.isLoaded = ok
        HomeCache.homeScope = targetScope
        loadError = if (!ok && trendingList.isEmpty() && popularList.isEmpty()) {
            err?.message ?: "No se pudo conectar con TMDB"
        } else {
            null
        }
        return ok
    }

    fun refresh(targetScope: CatalogScope = homeScope) {
        if (isRefreshing) return
        isRefreshing = true
        scope.launch {
            val ok = try {
                loadHome(targetScope)
            } finally {
                isRefreshing = false
                isLoading = false
            }
            if (!ok && loadError == null && !missingApiKey) {
                snackbarHostState.showSnackbar("No se pudo actualizar. Revisa tu conexión.")
            }
        }
    }

    fun loadNextPopularPage() {
        if (isLoadingMorePopular || !hasMorePopular || isLoading || isRefreshing || missingApiKey) return
        isLoadingMorePopular = true
        scope.launch {
            val nextPage = popularPage + 1
            tmdbClient.fetchPopular(nextPage, homeScope).onSuccess { newItems ->
                if (newItems.isNotEmpty()) {
                    val existing = popularList.map { it.mediaKey }.toSet()
                    val unique = newItems.filter { it.mediaKey !in existing }
                    popularList = popularList + unique
                    popularPage = nextPage
                    hasMorePopular = newItems.size >= 15
                    HomeCache.popularList = popularList
                    HomeCache.popularPage = popularPage
                    HomeCache.hasMorePopular = hasMorePopular
                } else {
                    hasMorePopular = false
                    HomeCache.hasMorePopular = false
                }
            }
            isLoadingMorePopular = false
        }
    }

    val hasActiveFilters = searchGenre != null || searchScope != CatalogScope.ALL || searchSort != SortOption.POPULAR
    val hasActiveSearch = searchQuery.isNotBlank() || hasActiveFilters

    fun executeSearch(
        query: String = searchQuery,
        scopeFilter: CatalogScope = searchScope,
        genre: GenreOption? = searchGenre,
        sort: SortOption = searchSort,
        debounceMs: Long = 0L,
    ) {
        searchQuery = query
        searchScope = scopeFilter
        searchGenre = genre
        searchSort = sort

        HomeCache.searchQuery = query
        HomeCache.searchScope = scopeFilter
        HomeCache.searchGenre = genre
        HomeCache.searchSort = sort

        searchJob?.cancel()
        val trimmed = query.trim()
        val active = trimmed.isNotEmpty() || genre != null || scopeFilter != CatalogScope.ALL || sort != SortOption.POPULAR
        if (!active) {
            searchResults = emptyList()
            searchPage = 1
            hasMoreSearch = true
            HomeCache.searchResults = emptyList()
            HomeCache.searchPage = 1
            HomeCache.hasMoreSearch = true
            isSearchLoading = false
            return
        }

        isSearchLoading = true
        searchJob = scope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            tmdbClient.searchOrDiscover(
                query = trimmed.takeIf { it.isNotBlank() },
                scope = scopeFilter,
                genre = genre,
                sort = sort,
                page = 1,
            ).onSuccess { list ->
                searchResults = list
                searchPage = 1
                hasMoreSearch = list.size >= 15
                HomeCache.searchResults = list
                HomeCache.searchPage = 1
                HomeCache.hasMoreSearch = hasMoreSearch
                isSearchLoading = false
            }.onFailure {
                if (isActive) {
                    isSearchLoading = false
                    snackbarHostState.showSnackbar("No se pudo buscar. Revisa tu conexión.")
                }
            }
        }
    }

    fun loadNextSearchPage() {
        if (isLoadingMoreSearch || !hasMoreSearch || isSearchLoading || !hasActiveSearch) return
        isLoadingMoreSearch = true
        scope.launch {
            val nextPage = searchPage + 1
            tmdbClient.searchOrDiscover(
                query = searchQuery.trim().takeIf { it.isNotBlank() },
                scope = searchScope,
                genre = searchGenre,
                sort = searchSort,
                page = nextPage,
            ).onSuccess { newItems ->
                if (newItems.isNotEmpty()) {
                    val existing = searchResults.map { it.mediaKey }.toSet()
                    val unique = newItems.filter { it.mediaKey !in existing }
                    searchResults = searchResults + unique
                    searchPage = nextPage
                    hasMoreSearch = newItems.size >= 15
                    HomeCache.searchResults = searchResults
                    HomeCache.searchPage = searchPage
                    HomeCache.hasMoreSearch = hasMoreSearch
                } else {
                    hasMoreSearch = false
                    HomeCache.hasMoreSearch = false
                }
            }
            isLoadingMoreSearch = false
        }
    }

    val shouldLoadMorePopular = remember {
        derivedStateOf {
            val total = gridState.layoutInfo.totalItemsCount
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 6
        }
    }
    LaunchedEffect(shouldLoadMorePopular.value) {
        if (shouldLoadMorePopular.value) loadNextPopularPage()
    }

    val shouldLoadMoreSearch = remember {
        derivedStateOf {
            val total = searchGridState.layoutInfo.totalItemsCount
            val lastVisible = searchGridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 6
        }
    }
    LaunchedEffect(shouldLoadMoreSearch.value) {
        if (shouldLoadMoreSearch.value) loadNextSearchPage()
    }

    LaunchedEffect(isSearchTab) {
        if (isSearchTab != isSearching) {
            isSearching = isSearchTab
            HomeCache.isSearching = isSearchTab
        }
    }

    LaunchedEffect(settings.effectiveTmdbApiKey) {
        if (!HomeCache.isLoaded || missingApiKey) {
            isLoading = true
            refresh(homeScope)
        }
    }

    fun removeFromHistory(progress: WatchProgress) {
        watchHistoryManager.removeProgress(progress.mediaKey)
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val res = snackbarHostState.showSnackbar(
                message = "Quitado de Continuar viendo",
                actionLabel = "Deshacer",
                duration = SnackbarDuration.Long,
            )
            if (res == SnackbarResult.ActionPerformed) {
                watchHistoryManager.restoreProgress(progress)
            }
        }
    }

    Scaffold(
        topBar = {
            KinoTopAppBar(
                title = {
                    if (isSearching) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { q -> executeSearch(query = q, debounceMs = 350L) },
                            placeholder = { Text("Buscar películas o series...") },
                            singleLine = true,
                            shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = Color.Transparent,
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 8.dp),
                        )
                    } else {
                        Text(
                            text = "Kino",
                            fontWeight = FontWeight.Black,
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val next = !isSearching
                            isSearching = next
                            HomeCache.isSearching = next
                            onSearchModeChange(next)
                            if (!next) {
                                executeSearch(
                                    query = "",
                                    scopeFilter = CatalogScope.ALL,
                                    genre = null,
                                    sort = SortOption.POPULAR,
                                )
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (isSearching) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = if (isSearching) "Cerrar búsqueda" else "Buscar",
                        )
                    }
                },
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = bottomChromePadding + 12.dp),
            ) { data ->
                Snackbar(snackbarData = data, shape = RoundedCornerShape(12.dp))
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        if (missingApiKey) {
            TmdbKeySetupCard(
                onSaveKey = { enteredKey ->
                    settingsManager.setCustomTmdbApiKey(enteredKey)
                    HomeCache.invalidateCatalog()
                    missingApiKey = false
                    isLoading = true
                    refresh(homeScope)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
            return@Scaffold
        }

        if (isLoading) {
            HomeSkeleton(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
            return@Scaffold
        }

        if (isSearching) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .kinoHazeSource(MaterialTheme.colorScheme.background)
                    .padding(top = innerPadding.calculateTopPadding()),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = searchScope == CatalogScope.MOVIE,
                        onClick = {
                            executeSearch(
                                scopeFilter = if (searchScope == CatalogScope.MOVIE) CatalogScope.ALL else CatalogScope.MOVIE,
                            )
                        },
                        label = { Text("Películas", fontSize = 12.sp) },
                    )
                    FilterChip(
                        selected = searchScope == CatalogScope.TV,
                        onClick = {
                            executeSearch(
                                scopeFilter = if (searchScope == CatalogScope.TV) CatalogScope.ALL else CatalogScope.TV,
                            )
                        },
                        label = { Text("Series", fontSize = 12.sp) },
                    )
                    FilterChip(
                        selected = searchSort == SortOption.TOP_RATED,
                        onClick = {
                            executeSearch(
                                sort = if (searchSort == SortOption.TOP_RATED) SortOption.POPULAR else SortOption.TOP_RATED,
                            )
                        },
                        label = { Text("Mejor nota", fontSize = 12.sp) },
                    )
                    FilterChip(
                        selected = searchSort == SortOption.RECENT,
                        onClick = {
                            executeSearch(
                                sort = if (searchSort == SortOption.RECENT) SortOption.POPULAR else SortOption.RECENT,
                            )
                        },
                        label = { Text("Estrenos", fontSize = 12.sp) },
                    )
                    if (searchGenre != null) {
                        FilterChip(
                            selected = true,
                            onClick = { executeSearch(genre = null) },
                            label = { Text(searchGenre!!.name, fontSize = 12.sp) },
                            trailingIcon = {
                                Icon(Icons.Rounded.Close, contentDescription = "Quitar género", modifier = Modifier.size(16.dp))
                            },
                        )
                    }
                    if (hasActiveFilters) {
                        TextButton(
                            onClick = {
                                executeSearch(
                                    query = searchQuery,
                                    scopeFilter = CatalogScope.ALL,
                                    genre = null,
                                    sort = SortOption.POPULAR,
                                )
                            },
                        ) {
                            Text("Limpiar", fontSize = 12.sp)
                        }
                    }
                }

                when {
                    isSearchLoading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    !hasActiveSearch -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomChromePadding + 24.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            if (recentSearches.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "Búsquedas recientes",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        TextButton(onClick = { settingsManager.clearRecentSearches() }) {
                                            Text("Borrar todo", fontSize = 12.sp)
                                        }
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        recentSearches.forEach { term ->
                                            Surface(
                                                shape = RoundedCornerShape(20.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                modifier = Modifier.clickable { executeSearch(query = term) },
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.History,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(15.dp),
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                    Text(text = term, style = MaterialTheme.typography.labelMedium)
                                                    Icon(
                                                        imageVector = Icons.Rounded.Close,
                                                        contentDescription = "Quitar",
                                                        modifier = Modifier
                                                            .size(15.dp)
                                                            .clickable { settingsManager.removeRecentSearch(term) },
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "Explorar por género",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TmdbGenres.ALL_OPTIONS.forEach { genre ->
                                        Surface(
                                            onClick = { executeSearch(genre = genre) },
                                            shape = RoundedCornerShape(14.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                                            border = BorderStroke(
                                                1.dp,
                                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                            ),
                                        ) {
                                            Text(
                                                text = genre.name,
                                                style = MaterialTheme.typography.labelLarge,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    searchResults.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "Sin resultados para tu búsqueda",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    else -> {
                        LazyVerticalGrid(
                            state = searchGridState,
                            columns = GridCells.Adaptive(minSize = 104.dp),
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                end = 12.dp,
                                top = 8.dp,
                                bottom = bottomChromePadding + 20.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(searchResults, key = { it.mediaKey }) { item ->
                                MediaPosterCard(
                                    media = item,
                                    onClick = {
                                        if (searchQuery.isNotBlank()) settingsManager.addRecentSearch(searchQuery)
                                        onMediaClick(item)
                                    },
                                )
                            }
                            if (isLoadingMoreSearch) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 16.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            return@Scaffold
        }

        if (loadError != null && trendingList.isEmpty() && popularList.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(48.dp),
                    )
                    Text(
                        text = "No se pudo cargar el catálogo",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = loadError ?: "Revisa tu conexión a internet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = {
                        isLoading = true
                        refresh(homeScope)
                    }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Reintentar")
                    }
                }
            }
            return@Scaffold
        }

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { refresh(homeScope) },
            modifier = Modifier
                .fillMaxSize()
                .kinoHazeSource(MaterialTheme.colorScheme.background)
                .padding(top = innerPadding.calculateTopPadding()),
        ) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 104.dp),
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = 4.dp,
                    bottom = bottomChromePadding + 20.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (trendingList.isNotEmpty()) {
                    item(key = "hero_carousel", span = { GridItemSpan(maxLineSpan) }) {
                        TrendingCarousel(
                            trendingList = trendingList,
                            onMediaClick = onMediaClick,
                            title = "Tendencias en HD",
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }

                if (watchHistory.isNotEmpty()) {
                    item(key = "continue_watching", span = { GridItemSpan(maxLineSpan) }) {
                        ContinueWatchingRow(
                            items = watchHistory.take(12),
                            onResume = onResumeProgress,
                            onRemove = ::removeFromHistory,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }

                if (homeScope != CatalogScope.TV && recentHdMovies.isNotEmpty()) {
                    item(key = "recent_hd_movies", span = { GridItemSpan(maxLineSpan) }) {
                        HomePosterRow(
                            title = "Estrenos recientes en HD",
                            items = recentHdMovies,
                            onMediaClick = onMediaClick,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }

                if (homeScope != CatalogScope.MOVIE && trendingTvList.isNotEmpty()) {
                    item(key = "trending_tv_row", span = { GridItemSpan(maxLineSpan) }) {
                        HomePosterRow(
                            title = "Series en Tendencia",
                            items = trendingTvList,
                            onMediaClick = onMediaClick,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }

                item(key = "popular_header", span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Más Populares",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CatalogScope.entries.forEach { scopeOption ->
                                val selected = homeScope == scopeOption
                                Surface(
                                    onClick = {
                                        if (homeScope != scopeOption) {
                                            homeScope = scopeOption
                                            HomeCache.homeScope = scopeOption
                                            isLoading = true
                                            refresh(scopeOption)
                                        }
                                    },
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                ) {
                                    Text(
                                        text = scopeOption.label,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                items(popularList, key = { it.mediaKey }) { item ->
                    MediaPosterCard(
                        media = item,
                        onClick = { onMediaClick(item) },
                    )
                }

                if (isLoadingMorePopular) {
                    item(key = "loading_more", span = { GridItemSpan(maxLineSpan) }) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomePosterRow(
    title: String,
    items: List<MediaItem>,
    onMediaClick: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            lazyRowItems(items, key = { "${title}_${it.mediaKey}" }) { item ->
                MediaPosterCard(
                    media = item,
                    onClick = { onMediaClick(item) },
                    modifier = Modifier.width(116.dp),
                )
            }
        }
    }
}

@Composable
private fun TmdbKeySetupCard(
    onSaveKey: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var apiKeyInput by remember { mutableStateOf("") }

    Box(modifier = modifier.padding(24.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Key,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp),
                )
                Text(
                    text = "Configura tu API key de TMDB",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Ingresa tu clave gratuita de TMDB (v3 o Read Access Token) para cargar películas, series, sinopsis y sagas en español.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    placeholder = { Text("Ej. d28916e9...") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { if (apiKeyInput.isNotBlank()) onSaveKey(apiKeyInput) },
                    enabled = apiKeyInput.trim().length >= 16,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Guardar y cargar catálogo")
                }
            }
        }
    }
}

@Composable
private fun HomeSkeleton(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.55f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "skeletonAlpha",
    )
    val placeholderColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = alpha)

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier,
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(213.dp)
                    .padding(horizontal = 4.dp, vertical = 8.dp)
                    .clip(MaterialTheme.shapes.extraLarge)
                    .background(placeholderColor),
            )
        }
        items(9) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(9f / 14f)
                    .clip(MaterialTheme.shapes.extraLarge)
                    .background(placeholderColor),
            )
        }
    }
}
