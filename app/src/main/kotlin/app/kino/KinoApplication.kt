package app.kino

import android.app.Application
import app.kino.data.local.KinoSettingsManager
import app.kino.data.local.WatchHistoryManager
import app.kino.data.providers.StreamResolver
import app.kino.data.tmdb.TmdbClient
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class KinoApplication : Application(), SingletonImageLoader.Factory {

    lateinit var settingsManager: KinoSettingsManager
        private set

    lateinit var watchHistoryManager: WatchHistoryManager
        private set

    lateinit var apiHttpClient: OkHttpClient
        private set

    lateinit var playerHttpClient: OkHttpClient
        private set

    lateinit var tmdbClient: TmdbClient
        private set

    lateinit var streamResolver: StreamResolver
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this

        settingsManager = KinoSettingsManager.getInstance(this)
        watchHistoryManager = WatchHistoryManager.getInstance(this)

        val sharedPool = ConnectionPool(12, 5, TimeUnit.MINUTES)

        apiHttpClient = OkHttpClient.Builder()
            .connectionPool(sharedPool)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()

        playerHttpClient = OkHttpClient.Builder()
            .connectionPool(sharedPool)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()

        tmdbClient = TmdbClient(
            httpClient = apiHttpClient,
            apiKeyProvider = { settingsManager.settings.value.effectiveTmdbApiKey },
        )

        streamResolver = StreamResolver(
            httpClient = apiHttpClient,
            settingsProvider = { settingsManager.settings.value },
        )
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { apiHttpClient }))
            }
            .crossfade(true)
            .build()
    }

    companion object {
        lateinit var instance: KinoApplication
            private set
    }
}
