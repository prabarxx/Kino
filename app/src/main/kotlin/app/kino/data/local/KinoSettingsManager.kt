package app.kino.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import app.kino.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

enum class AppDarkMode {
    AUTO,
    DARK,
    LIGHT,
}

data class SeedColorPreset(
    val name: String,
    val colorLong: Long,
) {
    val color: Color get() = Color(colorLong)
}

data class KinoSettings(
    val darkMode: AppDarkMode = AppDarkMode.DARK,
    val useBlackBackground: Boolean = true,
    val useDynamicTheme: Boolean = false,
    val seedColorLong: Long = DEFAULT_SEED_COLOR,
    val enableFrostedGlass: Boolean = true,
    val skipSeconds: Int = 85,
    val autoPlayNextEpisode: Boolean = true,
    val enablePip: Boolean = true,
    val enableLaMovie: Boolean = true,
    val enableCineCalidad: Boolean = true,
    val enableHackstore: Boolean = true,
    val enableVideoAppFastPath: Boolean = true,
    val customTmdbApiKey: String = "",
) {
    val effectiveTmdbApiKey: String
        get() = customTmdbApiKey.trim().ifBlank { BuildConfig.TMDB_API_KEY.trim() }

    val seedColor: Color get() = Color(seedColorLong)

    companion object {
        const val DEFAULT_SEED_COLOR: Long = 0xFF6750A4L // Morado Yokan

        val SEED_COLOR_PRESETS: List<SeedColorPreset> = listOf(
            SeedColorPreset("Morado", 0xFF6750A4L),
            SeedColorPreset("Celeste", 0xFF7EBBEDL),
            SeedColorPreset("Índigo", 0xFF3F51B5L),
            SeedColorPreset("Esmeralda", 0xFF2E7D32L),
            SeedColorPreset("Sakura", 0xFFE91E63L),
            SeedColorPreset("Ámbar", 0xFFF57C00L),
            SeedColorPreset("Carmesí", 0xFFC62828L),
        )
    }
}

class KinoSettingsManager private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<KinoSettings> = _settings.asStateFlow()

    private val _recentSearches = MutableStateFlow(loadRecentSearches())
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    private fun loadSettings(): KinoSettings {
        val modeName = prefs.getString(KEY_DARK_MODE, AppDarkMode.DARK.name)
        val darkMode = runCatching { AppDarkMode.valueOf(modeName ?: AppDarkMode.DARK.name) }
            .getOrDefault(AppDarkMode.DARK)

        return KinoSettings(
            darkMode = darkMode,
            useBlackBackground = prefs.getBoolean(KEY_USE_BLACK_BG, true),
            useDynamicTheme = prefs.getBoolean(KEY_USE_DYNAMIC, false),
            seedColorLong = prefs.getLong(KEY_SEED_COLOR, KinoSettings.DEFAULT_SEED_COLOR),
            enableFrostedGlass = prefs.getBoolean(KEY_FROSTED_GLASS, true),
            skipSeconds = prefs.getInt(KEY_SKIP_SECONDS, 85),
            autoPlayNextEpisode = prefs.getBoolean(KEY_AUTO_NEXT, true),
            enablePip = prefs.getBoolean(KEY_ENABLE_PIP, true),
            enableLaMovie = prefs.getBoolean(KEY_PROV_LAMOVIE, true),
            enableCineCalidad = prefs.getBoolean(KEY_PROV_CINECALIDAD, true),
            enableHackstore = prefs.getBoolean(KEY_PROV_HACKSTORE, true),
            enableVideoAppFastPath = prefs.getBoolean(KEY_PROV_VIDEOAPP, true),
            customTmdbApiKey = prefs.getString(KEY_CUSTOM_TMDB_KEY, "") ?: "",
        )
    }

    private fun update(transform: (KinoSettings) -> KinoSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putString(KEY_DARK_MODE, next.darkMode.name)
            .putBoolean(KEY_USE_BLACK_BG, next.useBlackBackground)
            .putBoolean(KEY_USE_DYNAMIC, next.useDynamicTheme)
            .putLong(KEY_SEED_COLOR, next.seedColorLong)
            .putBoolean(KEY_FROSTED_GLASS, next.enableFrostedGlass)
            .putInt(KEY_SKIP_SECONDS, next.skipSeconds)
            .putBoolean(KEY_AUTO_NEXT, next.autoPlayNextEpisode)
            .putBoolean(KEY_ENABLE_PIP, next.enablePip)
            .putBoolean(KEY_PROV_LAMOVIE, next.enableLaMovie)
            .putBoolean(KEY_PROV_CINECALIDAD, next.enableCineCalidad)
            .putBoolean(KEY_PROV_HACKSTORE, next.enableHackstore)
            .putBoolean(KEY_PROV_VIDEOAPP, next.enableVideoAppFastPath)
            .putString(KEY_CUSTOM_TMDB_KEY, next.customTmdbApiKey)
            .apply()
    }

    fun setDarkMode(mode: AppDarkMode) = update { it.copy(darkMode = mode) }
    fun setUseBlackBackground(enabled: Boolean) = update { it.copy(useBlackBackground = enabled) }
    fun setUseDynamicTheme(enabled: Boolean) = update { it.copy(useDynamicTheme = enabled) }
    fun setSeedColor(colorLong: Long) = update { it.copy(seedColorLong = colorLong) }
    fun setEnableFrostedGlass(enabled: Boolean) = update { it.copy(enableFrostedGlass = enabled) }
    fun setSkipSeconds(seconds: Int) = update { it.copy(skipSeconds = seconds) }
    fun setAutoPlayNextEpisode(enabled: Boolean) = update { it.copy(autoPlayNextEpisode = enabled) }
    fun setEnablePip(enabled: Boolean) = update { it.copy(enablePip = enabled) }
    fun setEnableLaMovie(enabled: Boolean) = update { it.copy(enableLaMovie = enabled) }
    fun setEnableCineCalidad(enabled: Boolean) = update { it.copy(enableCineCalidad = enabled) }
    fun setEnableHackstore(enabled: Boolean) = update { it.copy(enableHackstore = enabled) }
    fun setEnableVideoAppFastPath(enabled: Boolean) = update { it.copy(enableVideoAppFastPath = enabled) }
    fun setCustomTmdbApiKey(apiKey: String) = update { it.copy(customTmdbApiKey = apiKey.trim()) }

    fun resetToDefaults() {
        val keepKey = _settings.value.customTmdbApiKey
        update { KinoSettings(customTmdbApiKey = keepKey) }
    }

    private fun loadRecentSearches(): List<String> {
        val raw = prefs.getString(KEY_RECENT_SEARCHES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveRecentSearches(items: List<String>) {
        _recentSearches.value = items
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        prefs.edit().putString(KEY_RECENT_SEARCHES, arr.toString()).apply()
    }

    fun addRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return
        val next = (listOf(trimmed) + _recentSearches.value.filterNot { it.equals(trimmed, ignoreCase = true) })
            .take(MAX_RECENT_SEARCHES)
        saveRecentSearches(next)
    }

    fun removeRecentSearch(query: String) {
        saveRecentSearches(_recentSearches.value.filterNot { it.equals(query, ignoreCase = true) })
    }

    fun clearRecentSearches() {
        saveRecentSearches(emptyList())
    }

    companion object {
        private const val PREFS_NAME = "kino_settings_prefs"
        private const val MAX_RECENT_SEARCHES = 12

        private const val KEY_DARK_MODE = "dark_mode"
        private const val KEY_USE_BLACK_BG = "use_black_background"
        private const val KEY_USE_DYNAMIC = "use_dynamic_theme"
        private const val KEY_SEED_COLOR = "seed_color"
        private const val KEY_FROSTED_GLASS = "frosted_glass"
        private const val KEY_SKIP_SECONDS = "skip_seconds"
        private const val KEY_AUTO_NEXT = "auto_play_next"
        private const val KEY_ENABLE_PIP = "enable_pip"
        private const val KEY_PROV_LAMOVIE = "provider_lamovie"
        private const val KEY_PROV_CINECALIDAD = "provider_cinecalidad"
        private const val KEY_PROV_HACKSTORE = "provider_hackstore"
        private const val KEY_PROV_VIDEOAPP = "provider_videoapp"
        private const val KEY_CUSTOM_TMDB_KEY = "custom_tmdb_api_key"
        private const val KEY_RECENT_SEARCHES = "recent_searches"

        @Volatile
        private var instance: KinoSettingsManager? = null

        fun getInstance(context: Context): KinoSettingsManager {
            return instance ?: synchronized(this) {
                instance ?: KinoSettingsManager(context).also { instance = it }
            }
        }
    }
}
