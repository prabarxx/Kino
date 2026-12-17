package app.kino.data.local

import android.content.Context
import android.content.SharedPreferences
import app.kino.data.model.MediaItem
import app.kino.data.model.MediaType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class WatchProgress(
    val mediaKey: String,
    val tmdbId: Int,
    val mediaType: MediaType,
    val title: String,
    val originalTitle: String,
    val posterUrl: String?,
    val backdropUrl: String?,
    val year: Int?,
    val season: Int = 0,
    val episode: Int = 0,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val badgeLabel: String
        get() = if (mediaType == MediaType.TV && season > 0 && episode > 0) {
            "T$season · E$episode"
        } else {
            val minsLeft = ((durationMs - positionMs).coerceAtLeast(0L) / 60_000L).toInt()
            if (durationMs > 0L && minsLeft > 0) "${minsLeft}m restantes" else "Película"
        }

    fun toMediaItem(): MediaItem = MediaItem(
        id = tmdbId,
        mediaType = mediaType,
        title = title,
        originalTitle = originalTitle,
        posterUrl = posterUrl,
        backdropUrl = backdropUrl,
        year = year,
    )
}

data class WatchlistEntry(
    val mediaKey: String,
    val tmdbId: Int,
    val mediaType: MediaType,
    val title: String,
    val originalTitle: String,
    val posterUrl: String?,
    val backdropUrl: String?,
    val year: Int?,
    val rating: Double?,
    val addedAt: Long = System.currentTimeMillis(),
) {
    fun toMediaItem(): MediaItem = MediaItem(
        id = tmdbId,
        mediaType = mediaType,
        title = title,
        originalTitle = originalTitle,
        posterUrl = posterUrl,
        backdropUrl = backdropUrl,
        year = year,
        rating = rating,
    )
}

class WatchHistoryManager private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _history = MutableStateFlow(loadHistory())
    val history: StateFlow<List<WatchProgress>> = _history.asStateFlow()

    private val _watchedEpisodes = MutableStateFlow(loadWatchedEpisodes())
    val watchedEpisodes: StateFlow<Map<Int, Set<String>>> = _watchedEpisodes.asStateFlow()

    private val _watchlist = MutableStateFlow(loadWatchlist())
    val watchlist: StateFlow<List<WatchlistEntry>> = _watchlist.asStateFlow()

    fun getProgress(tmdbId: Int, mediaType: MediaType): WatchProgress? {
        val key = mediaKey(tmdbId, mediaType)
        return _history.value.firstOrNull { it.mediaKey == key }
    }

    fun getPositionFor(tmdbId: Int, mediaType: MediaType, season: Int = 0, episode: Int = 0): Long {
        val current = getProgress(tmdbId, mediaType) ?: return 0L
        return if (mediaType == MediaType.MOVIE || (current.season == season && current.episode == episode)) {
            if (current.progressFraction >= 0.94f) 0L else current.positionMs
        } else {
            0L
        }
    }

    fun saveProgress(
        media: MediaItem,
        season: Int = 0,
        episode: Int = 0,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (positionMs < 5_000L && durationMs > 0L) return
        val key = mediaKey(media.id, media.mediaType)
        val entry = WatchProgress(
            mediaKey = key,
            tmdbId = media.id,
            mediaType = media.mediaType,
            title = media.title,
            originalTitle = media.originalTitle,
            posterUrl = media.posterUrl,
            backdropUrl = media.backdropUrl,
            year = media.year,
            season = season,
            episode = episode,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            updatedAt = System.currentTimeMillis(),
        )
        val updated = (listOf(entry) + _history.value.filterNot { it.mediaKey == key }).take(MAX_HISTORY)
        _history.value = updated
        persistHistory(updated)

        if (media.mediaType == MediaType.TV && season > 0 && episode > 0 && durationMs > 0L && entry.progressFraction >= 0.90f) {
            markEpisodeWatched(media.id, season, episode, watched = true)
        }
    }

    fun removeProgress(mediaKey: String) {
        val updated = _history.value.filterNot { it.mediaKey == mediaKey }
        _history.value = updated
        persistHistory(updated)
    }

    fun restoreProgress(progress: WatchProgress) {
        val updated = (listOf(progress) + _history.value.filterNot { it.mediaKey == progress.mediaKey })
            .sortedByDescending { it.updatedAt }
            .take(MAX_HISTORY)
        _history.value = updated
        persistHistory(updated)
    }

    fun clearHistory() {
        _history.value = emptyList()
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    fun isEpisodeWatched(tmdbId: Int, season: Int, episode: Int): Boolean {
        return _watchedEpisodes.value[tmdbId]?.contains(episodeKey(season, episode)) == true
    }

    fun markEpisodeWatched(tmdbId: Int, season: Int, episode: Int, watched: Boolean) {
        val currentMap = _watchedEpisodes.value.toMutableMap()
        val set = currentMap[tmdbId]?.toMutableSet() ?: mutableSetOf()
        val epKey = episodeKey(season, episode)
        if (watched) set.add(epKey) else set.remove(epKey)
        if (set.isEmpty()) currentMap.remove(tmdbId) else currentMap[tmdbId] = set
        _watchedEpisodes.value = currentMap
        persistWatchedEpisodes(currentMap)
    }

    fun toggleEpisodeWatched(tmdbId: Int, season: Int, episode: Int) {
        markEpisodeWatched(tmdbId, season, episode, !isEpisodeWatched(tmdbId, season, episode))
    }

    fun isInWatchlist(tmdbId: Int, mediaType: MediaType): Boolean {
        val key = mediaKey(tmdbId, mediaType)
        return _watchlist.value.any { it.mediaKey == key }
    }

    fun toggleWatchlist(media: MediaItem): Boolean {
        val key = mediaKey(media.id, media.mediaType)
        val exists = _watchlist.value.any { it.mediaKey == key }
        val updated = if (exists) {
            _watchlist.value.filterNot { it.mediaKey == key }
        } else {
            val entry = WatchlistEntry(
                mediaKey = key,
                tmdbId = media.id,
                mediaType = media.mediaType,
                title = media.title,
                originalTitle = media.originalTitle,
                posterUrl = media.posterUrl,
                backdropUrl = media.backdropUrl,
                year = media.year,
                rating = media.rating,
                addedAt = System.currentTimeMillis(),
            )
            listOf(entry) + _watchlist.value
        }
        _watchlist.value = updated
        persistWatchlist(updated)
        return !exists
    }

    private fun loadHistory(): List<WatchProgress> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val type = runCatching { MediaType.valueOf(o.optString("mediaType", "MOVIE")) }
                        .getOrDefault(MediaType.MOVIE)
                    val id = o.optInt("tmdbId", 0)
                    if (id <= 0) continue
                    add(
                        WatchProgress(
                            mediaKey = o.optString("mediaKey").ifBlank { mediaKey(id, type) },
                            tmdbId = id,
                            mediaType = type,
                            title = o.optString("title"),
                            originalTitle = o.optString("originalTitle"),
                            posterUrl = o.optString("posterUrl").takeIf { it.isNotBlank() },
                            backdropUrl = o.optString("backdropUrl").takeIf { it.isNotBlank() },
                            year = o.optInt("year", 0).takeIf { it > 0 },
                            season = o.optInt("season", 0),
                            episode = o.optInt("episode", 0),
                            positionMs = o.optLong("positionMs", 0L),
                            durationMs = o.optLong("durationMs", 0L),
                            updatedAt = o.optLong("updatedAt", 0L),
                        ),
                    )
                }
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    private fun persistHistory(items: List<WatchProgress>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("mediaKey", item.mediaKey)
                    put("tmdbId", item.tmdbId)
                    put("mediaType", item.mediaType.name)
                    put("title", item.title)
                    put("originalTitle", item.originalTitle)
                    put("posterUrl", item.posterUrl ?: "")
                    put("backdropUrl", item.backdropUrl ?: "")
                    put("year", item.year ?: 0)
                    put("season", item.season)
                    put("episode", item.episode)
                    put("positionMs", item.positionMs)
                    put("durationMs", item.durationMs)
                    put("updatedAt", item.updatedAt)
                },
            )
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    private fun loadWatchedEpisodes(): Map<Int, Set<String>> {
        val raw = prefs.getString(KEY_WATCHED_EPS, null) ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val id = key.toIntOrNull() ?: continue
                    val arr = root.optJSONArray(key) ?: continue
                    val set = mutableSetOf<String>()
                    for (i in 0 until arr.length()) {
                        val value = arr.optString(i)
                        if (value.isNotBlank()) set.add(value)
                    }
                    if (set.isNotEmpty()) put(id, set)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun persistWatchedEpisodes(map: Map<Int, Set<String>>) {
        val root = JSONObject()
        map.forEach { (id, set) ->
            val arr = JSONArray()
            set.forEach { arr.put(it) }
            root.put(id.toString(), arr)
        }
        prefs.edit().putString(KEY_WATCHED_EPS, root.toString()).apply()
    }

    private fun loadWatchlist(): List<WatchlistEntry> {
        val raw = prefs.getString(KEY_WATCHLIST, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val type = runCatching { MediaType.valueOf(o.optString("mediaType", "MOVIE")) }
                        .getOrDefault(MediaType.MOVIE)
                    val id = o.optInt("tmdbId", 0)
                    if (id <= 0) continue
                    val ratingVal = o.optDouble("rating", -1.0)
                    add(
                        WatchlistEntry(
                            mediaKey = o.optString("mediaKey").ifBlank { mediaKey(id, type) },
                            tmdbId = id,
                            mediaType = type,
                            title = o.optString("title"),
                            originalTitle = o.optString("originalTitle"),
                            posterUrl = o.optString("posterUrl").takeIf { it.isNotBlank() },
                            backdropUrl = o.optString("backdropUrl").takeIf { it.isNotBlank() },
                            year = o.optInt("year", 0).takeIf { it > 0 },
                            rating = ratingVal.takeIf { it > 0.0 },
                            addedAt = o.optLong("addedAt", 0L),
                        ),
                    )
                }
            }.sortedByDescending { it.addedAt }
        }.getOrDefault(emptyList())
    }

    private fun persistWatchlist(items: List<WatchlistEntry>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("mediaKey", item.mediaKey)
                    put("tmdbId", item.tmdbId)
                    put("mediaType", item.mediaType.name)
                    put("title", item.title)
                    put("originalTitle", item.originalTitle)
                    put("posterUrl", item.posterUrl ?: "")
                    put("backdropUrl", item.backdropUrl ?: "")
                    put("year", item.year ?: 0)
                    put("rating", item.rating ?: -1.0)
                    put("addedAt", item.addedAt)
                },
            )
        }
        prefs.edit().putString(KEY_WATCHLIST, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "kino_history_prefs"
        private const val MAX_HISTORY = 40
        private const val KEY_HISTORY = "watch_history"
        private const val KEY_WATCHED_EPS = "watched_episodes"
        private const val KEY_WATCHLIST = "watchlist"

        fun mediaKey(tmdbId: Int, mediaType: MediaType): String = "${mediaType.name}:$tmdbId"
        fun episodeKey(season: Int, episode: Int): String = "S${season}E${episode}"

        @Volatile
        private var instance: WatchHistoryManager? = null

        fun getInstance(context: Context): WatchHistoryManager {
            return instance ?: synchronized(this) {
                instance ?: WatchHistoryManager(context).also { instance = it }
            }
        }
    }
}
