package com.example.data.catalog

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.example.data.iptv.M3uParser
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Cargador ligero de pósteres y fondos (backdrops) sin librerías externas, optimizado para 1 GB de RAM:
 * - Pósteres: caché LRU acotado a **6 MB** reutilizado entre la grilla y la pantalla de detalle.
 * - Submuestreo (`inSampleSize`) al tamaño visual necesario para evitar decodificar bitmaps enormes.
 * - Cancelación automática desde Compose cuando un ítem sale de pantalla.
 * - Backdrop: mantiene **como máximo un único bitmap** en memoria a la vez (en `RGB_565` para
 *   usar la mitad de RAM) y se libera al salir de la pantalla de detalle mediante [releaseBackdrop].
 */
object CatalogImageCache {

    const val MAX_POSTER_MEMORY_CACHE_BYTES = 6 * 1024 * 1024 // 6 MB
    private const val MAX_IMAGE_DOWNLOAD_BYTES = 2 * 1024 * 1024 // 2 MB máx por imagen
    private const val MAX_FAILED_CACHE_ENTRIES = 256
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 8_000
    private const val MAX_REDIRECTS = 3
    private const val USER_AGENT = "CineTV/1.0 (AndroidTV)"

    const val DEFAULT_POSTER_TARGET_WIDTH_PX = 220
    const val DEFAULT_POSTER_TARGET_HEIGHT_PX = 330
    const val DEFAULT_BACKDROP_TARGET_WIDTH_PX = 640
    const val DEFAULT_BACKDROP_TARGET_HEIGHT_PX = 360

    private val downloadSemaphore = Semaphore(permits = 4)

    private val posterMemoryCache = object : LruCache<String, Bitmap>(MAX_POSTER_MEMORY_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return value.allocationByteCount.coerceAtLeast(1)
        }
    }

    private val failedUrlCache = LruCache<String, Boolean>(MAX_FAILED_CACHE_ENTRIES)

    private val backdropLock = Any()
    private var activeBackdropUrl: String? = null
    private var activeBackdropBitmap: Bitmap? = null

    fun getCachedPoster(url: String?): Bitmap? {
        val normalized = normalizeUrl(url) ?: return null
        return posterMemoryCache.get(normalized)
    }

    fun getActiveBackdrop(url: String?): Bitmap? {
        val normalized = normalizeUrl(url) ?: return null
        synchronized(backdropLock) {
            return if (activeBackdropUrl == normalized) activeBackdropBitmap else null
        }
    }

    /**
     * Libera la referencia del único backdrop activo en memoria (al salir de la pantalla de detalle).
     */
    fun releaseBackdrop() {
        synchronized(backdropLock) {
            activeBackdropUrl = null
            activeBackdropBitmap = null
        }
    }

    fun clear() {
        posterMemoryCache.evictAll()
        failedUrlCache.evictAll()
        releaseBackdrop()
    }

    suspend fun loadPoster(
        url: String,
        targetWidthPx: Int = DEFAULT_POSTER_TARGET_WIDTH_PX,
        targetHeightPx: Int = DEFAULT_POSTER_TARGET_HEIGHT_PX,
    ): Bitmap? {
        val normalized = normalizeUrl(url) ?: return null
        posterMemoryCache.get(normalized)?.let { return it }
        if (failedUrlCache.get(normalized) == true) return null

        return withContext(Dispatchers.IO) {
            downloadSemaphore.withPermit {
                posterMemoryCache.get(normalized)?.let { return@withPermit it }
                if (failedUrlCache.get(normalized) == true) return@withPermit null

                try {
                    val bytes = downloadBoundedBytes(normalized) ?: run {
                        failedUrlCache.put(normalized, true)
                        return@withPermit null
                    }
                    val bitmap = decodeDownsampledBitmap(
                        bytes = bytes,
                        targetWidthPx = targetWidthPx,
                        targetHeightPx = targetHeightPx,
                        preferredConfig = Bitmap.Config.RGB_565,
                    )
                    if (bitmap != null) {
                        posterMemoryCache.put(normalized, bitmap)
                    } else {
                        failedUrlCache.put(normalized, true)
                    }
                    bitmap
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    failedUrlCache.put(normalized, true)
                    null
                }
            }
        }
    }

    suspend fun loadBackdrop(
        url: String,
        targetWidthPx: Int = DEFAULT_BACKDROP_TARGET_WIDTH_PX,
        targetHeightPx: Int = DEFAULT_BACKDROP_TARGET_HEIGHT_PX,
    ): Bitmap? {
        val normalized = normalizeUrl(url) ?: return null
        getActiveBackdrop(normalized)?.let { return it }
        if (failedUrlCache.get(normalized) == true) return null

        return withContext(Dispatchers.IO) {
            downloadSemaphore.withPermit {
                getActiveBackdrop(normalized)?.let { return@withPermit it }
                if (failedUrlCache.get(normalized) == true) return@withPermit null

                try {
                    val bytes = downloadBoundedBytes(normalized) ?: run {
                        failedUrlCache.put(normalized, true)
                        return@withPermit null
                    }
                    val bitmap = decodeDownsampledBitmap(
                        bytes = bytes,
                        targetWidthPx = targetWidthPx,
                        targetHeightPx = targetHeightPx,
                        preferredConfig = Bitmap.Config.RGB_565,
                    )
                    if (bitmap != null) {
                        synchronized(backdropLock) {
                            activeBackdropUrl = normalized
                            activeBackdropBitmap = bitmap
                        }
                    } else {
                        failedUrlCache.put(normalized, true)
                    }
                    bitmap
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    failedUrlCache.put(normalized, true)
                    null
                }
            }
        }
    }

    private fun normalizeUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return M3uParser.normalizeValidHttpUrl(url)
    }

    private fun downloadBoundedBytes(initialUrl: String): ByteArray? {
        var currentUrl = initialUrl
        var redirects = 0

        while (true) {
            val connection = (URL(currentUrl).openConnection() as? HttpURLConnection) ?: return null
            try {
                connection.requestMethod = "GET"
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", USER_AGENT)

                val code = connection.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val location = connection.getHeaderField("Location")
                    if (location.isNullOrBlank() || redirects >= MAX_REDIRECTS) return null
                    val resolved = URL(URL(currentUrl), location).toString()
                    currentUrl = M3uParser.normalizeValidHttpUrl(resolved) ?: return null
                    redirects += 1
                    continue
                }
                if (code !in 200..299) return null

                val declaredLength = connection.contentLengthLong
                if (declaredLength > MAX_IMAGE_DOWNLOAD_BYTES.toLong()) return null

                connection.inputStream.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8_192)
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > MAX_IMAGE_DOWNLOAD_BYTES) return null
                        output.write(buffer, 0, read)
                    }
                    return output.toByteArray()
                }
            } finally {
                runCatching { connection.disconnect() }
            }
        }
    }

    private fun decodeDownsampledBitmap(
        bytes: ByteArray,
        targetWidthPx: Int,
        targetHeightPx: Int,
        preferredConfig: Bitmap.Config,
    ): Bitmap? {
        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOptions)
        val srcWidth = boundsOptions.outWidth
        val srcHeight = boundsOptions.outHeight
        if (srcWidth <= 0 || srcHeight <= 0) return null

        val safeTargetW = targetWidthPx.coerceAtLeast(64)
        val safeTargetH = targetHeightPx.coerceAtLeast(64)
        var sampleSize = 1
        while ((srcWidth / sampleSize) > safeTargetW * 2 || (srcHeight / sampleSize) > safeTargetH * 2) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = preferredConfig
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
    }
}
