package com.example

import android.app.Application
import com.example.data.catalog.CatalogCache
import com.example.data.catalog.CatalogRepository
import com.example.data.catalog.CinemetaCatalogProvider
import com.example.data.local.AppDatabase
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.MediaRepository
import com.example.data.repository.SourcesRepository
import com.example.data.settings.SettingsRepository
import com.example.data.streams.AddonManifestCache
import com.example.data.streams.StreamRepository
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

    override fun onCreate() {
        super.onCreate()
        // Limpieza ligera en frío de posibles archivos temporales de torrents tras un cierre inesperado.
        applicationScope.launch {
            runCatching {
                com.example.data.torrent.TorrentTempStorage.sweepOrphanedSessions(cacheDir)
            }
        }
    }
}
