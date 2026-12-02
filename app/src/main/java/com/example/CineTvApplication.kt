package com.example

import android.app.Application
import com.example.data.catalog.CatalogCache
import com.example.data.catalog.CatalogRepository
import com.example.data.catalog.CinemetaCatalogProvider
import com.example.data.diagnostics.BreadcrumbLogger
import com.example.data.diagnostics.CrashDiagnosticsReporter
import com.example.data.diagnostics.TorrentDiagnosticsLog
import com.example.data.local.AppDatabase
import com.example.data.player.DeviceVideoCapabilitiesProvider
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.MediaRepository
import com.example.data.repository.SourcesRepository
import com.example.data.settings.SettingsRepository
import com.example.data.streams.AddonManifestCache
import com.example.data.streams.StreamRepository
import com.example.data.subtitles.SubtitleFileDownloader
import com.example.data.subtitles.SubtitlesRepository
import com.example.data.torrent.Libtorrent4jEngine
import com.example.data.torrent.TorrentEngine
import com.example.data.torrent.TorrentTempStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class CineTvApplication : Application() {

    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: AppDatabase by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AppDatabase.getInstance(this)
    }

    val mediaRepository: MediaRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        MediaRepository(
            favoriteDao = database.favoriteDao(),
            playbackProgressDao = database.playbackProgressDao(),
        )
    }

    val settingsRepository: SettingsRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SettingsRepository.create(this)
    }

    val sourcesRepository: SourcesRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SourcesRepository(
            addonDao = database.addonDao(),
            iptvListDao = database.iptvListDao(),
            settingsRepository = settingsRepository,
        )
    }

    val liveTvRepository: LiveTvRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        LiveTvRepository(
            database = database,
            iptvListDao = database.iptvListDao(),
            channelDao = database.channelDao(),
            settingsRepository = settingsRepository,
        )
    }

    val catalogCache: CatalogCache by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        CatalogCache(cacheRootDir = cacheDir)
    }

    val catalogRepository: CatalogRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        CatalogRepository(
            provider = CinemetaCatalogProvider(cache = catalogCache),
        )
    }

    val addonManifestCache: AddonManifestCache by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AddonManifestCache(cacheRootDir = cacheDir)
    }

    val streamRepository: StreamRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        StreamRepository(
            addonDao = database.addonDao(),
            manifestCache = addonManifestCache,
        )
    }

    val subtitlesRepository: SubtitlesRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SubtitlesRepository(
            addonDao = database.addonDao(),
            manifestCache = addonManifestCache,
        )
    }

    val subtitleFileDownloader: SubtitleFileDownloader by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SubtitleFileDownloader.create(this)
    }

    // Motor torrent perezoso: nunca se instancia al iniciar la app, solo al reproducir un torrent.
    private val torrentEngineDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        Libtorrent4jEngine(this)
    }

    val torrentEngine: TorrentEngine by torrentEngineDelegate

    fun isTorrentEngineInitialized(): Boolean = torrentEngineDelegate.isInitialized()

    override fun onCreate() {
        super.onCreate()
        // Instrumentación de diagnóstico de cierres: logger síncrono + uncaught handler + exit reasons (API 30+).
        BreadcrumbLogger.init(this)
        CrashDiagnosticsReporter.installUncaughtExceptionHandler(this)
        CrashDiagnosticsReporter.captureHistoricalExitReasons(this)
        TorrentDiagnosticsLog.initAndCheckPreviousSession(this)

        // Limpieza ligera en frío respetando la preferencia de caché de torrents y carga de fallos de códec.
        applicationScope.launch {
            runCatching {
                val persistedFailures = settingsRepository.getRuntimeVideoFailureKeys()
                DeviceVideoCapabilitiesProvider.initializePersistence(
                    initialKeys = persistedFailures,
                    writer = { updatedKeys ->
                        applicationScope.launch {
                            runCatching { settingsRepository.setRuntimeVideoFailureKeys(updatedKeys) }
                        }
                    },
                )
            }
            runCatching {
                val settings = settingsRepository.getCurrentSettings()
                if (settings.torrentDeleteOnExit) {
                    TorrentTempStorage.sweepOrphanedSessions(cacheDir)
                } else {
                    TorrentTempStorage.deleteSessionDir(TorrentTempStorage.legacyRootDir(cacheDir))
                    TorrentTempStorage.enforceMaxCacheSize(
                        cacheDir = cacheDir,
                        maxBytes = settings.torrentMaxCacheSize.maxBytes,
                    )
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        TorrentDiagnosticsLog.recordTrimMemory(this, level)
        if (isTorrentEngineInitialized()) {
            runCatching { torrentEngine.onTrimMemory(level) }
        }
    }
}
