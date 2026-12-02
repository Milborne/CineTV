package com.example.data.settings

import android.content.Context
import com.example.data.catalog.CatalogCache
import com.example.data.catalog.CatalogImageCache
import com.example.data.diagnostics.TorrentDiagnosticsStore
import com.example.data.iptv.ChannelLogoCache
import com.example.data.streams.AddonManifestCache
import com.example.data.streams.StreamRepository
import com.example.data.subtitles.SubtitlesRepository
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class CacheClearResult(
    val deletedFiles: Int,
    val freedBytes: Long,
)

/**
 * Limpiador seguro de caché de imágenes y archivos temporales.
 *
 * - Opera ÚNICAMENTE sobre `cacheDir` y `externalCacheDir`.
 * - Nunca toca Room (`databases/`) ni DataStore (`files/datastore/`).
 * - Omite carpetas activas de Media3/ExoPlayer `SimpleCache` para evitar corrupción
 *   si en algún momento existe una instancia abierta de caché de video.
 */
object CacheCleaner {

    private val PROTECTED_SIMPLE_CACHE_DIRS = setOf(
        "exoplayer",
        "exo_cache",
        "media3_cache",
        "simple_cache",
        "video_cache",
    )

    private const val SIMPLE_CACHE_INDEX_FILE = "cached_content_index.exi"

    suspend fun clearAppCache(
        context: Context,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): CacheClearResult {
        ChannelLogoCache.clear()
        CatalogImageCache.clear()
        CatalogCache.clearAllActiveMemoryCaches()
        AddonManifestCache.clearAllActiveMemoryCaches()
        StreamRepository.clearAllActiveMemoryCaches()
        SubtitlesRepository.clearAllActiveMemoryCaches()
        val appContext = context.applicationContext
        val cineTvApp = appContext as? com.example.CineTvApplication
        if (cineTvApp != null && cineTvApp.isTorrentEngineInitialized()) {
            runCatching { cineTvApp.torrentEngine.stop(deleteData = false) }
        }
        val targets = listOfNotNull(
            appContext.cacheDir,
            appContext.externalCacheDir,
        ).distinctBy { it.absolutePath }
        return clearDirectories(targets, ioDispatcher)
    }

    internal suspend fun clearDirectories(
        directories: List<File>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): CacheClearResult = withContext(ioDispatcher) {
        var deletedFiles = 0
        var freedBytes = 0L

        for (rootDir in directories) {
            if (!rootDir.exists() || !rootDir.isDirectory) continue
            val children = rootDir.listFiles() ?: continue
            for (child in children) {
                val stats = deleteCacheEntrySafely(child)
                deletedFiles += stats.deletedFiles
                freedBytes += stats.freedBytes
            }
        }

        CacheClearResult(
            deletedFiles = deletedFiles,
            freedBytes = freedBytes,
        )
    }

    private fun deleteCacheEntrySafely(entry: File): CacheClearResult {
        if (!entry.exists()) return CacheClearResult(0, 0L)

        if (entry.isDirectory) {
            if (isProtectedSimpleCacheDir(entry)) {
                return CacheClearResult(0, 0L)
            }
            var deleted = 0
            var bytes = 0L
            val children = entry.listFiles().orEmpty()
            for (child in children) {
                val result = deleteCacheEntrySafely(child)
                deleted += result.deletedFiles
                bytes += result.freedBytes
            }
            // Eliminar subcarpeta solo si quedó vacía (no eliminar raíces protegidas)
            if (entry.listFiles().isNullOrEmpty()) {
                entry.delete()
            }
            return CacheClearResult(deleted, bytes)
        }

        if (entry.name == TorrentDiagnosticsStore.LOG_FILE_NAME) {
            return CacheClearResult(0, 0L)
        }

        val length = entry.length().coerceAtLeast(0L)
        return if (entry.delete()) {
            CacheClearResult(deletedFiles = 1, freedBytes = length)
        } else {
            CacheClearResult(0, 0L)
        }
    }

    private fun isProtectedSimpleCacheDir(dir: File): Boolean {
        val normalizedName = dir.name.lowercase(Locale.ROOT)
        if (normalizedName in PROTECTED_SIMPLE_CACHE_DIRS) {
            return true
        }
        val children = dir.listFiles() ?: return false
        return children.any { child ->
            child.name == SIMPLE_CACHE_INDEX_FILE ||
                child.name.endsWith(".exo", ignoreCase = true)
        }
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L -> String.format(Locale.US, "%.0f KB", safe / 1024.0)
            else -> "$safe B"
        }
    }
}
