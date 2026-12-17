package app.kino.ui.state

import app.kino.data.model.CatalogScope
import app.kino.data.model.GenreOption
import app.kino.data.model.MediaItem
import app.kino.data.tmdb.SortOption

object HomeCache {
    var isLoaded: Boolean = false
    var homeScope: CatalogScope = CatalogScope.ALL

    var trendingList: List<MediaItem> = emptyList()
    var recentHdMovies: List<MediaItem> = emptyList()
    var trendingTvList: List<MediaItem> = emptyList()
    var popularList: List<MediaItem> = emptyList()
    var popularPage: Int = 1
    var hasMorePopular: Boolean = true

    var isSearching: Boolean = false
    var searchQuery: String = ""
    var searchScope: CatalogScope = CatalogScope.ALL
    var searchGenre: GenreOption? = null
    var searchSort: SortOption = SortOption.POPULAR
    var searchResults: List<MediaItem> = emptyList()
    var searchPage: Int = 1
    var hasMoreSearch: Boolean = true

    var gridScrollIndex: Int = 0
    var gridScrollOffset: Int = 0
    var searchGridScrollIndex: Int = 0
    var searchGridScrollOffset: Int = 0

    fun invalidateCatalog() {
        isLoaded = false
        trendingList = emptyList()
        recentHdMovies = emptyList()
        trendingTvList = emptyList()
        popularList = emptyList()
        popularPage = 1
        hasMorePopular = true
    }
}
