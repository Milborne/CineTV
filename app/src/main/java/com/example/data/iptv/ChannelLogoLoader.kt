package com.example.data.iptv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Cargador minimalista de logos de canales sin librerías externas, optimizado para 1 GB de RAM:
 * - Caché en memoria acotado a 4 MB exactos mediante [LruCache].
 * - Submuestreo (`inSampleSize`) al tamaño visual necesario (96 px).
 * - Máximo 4 descargas concurrentes y tope de 512 KB por logo para evitar picos de RAM.
 * - Solo se invoca para ítems visibles en Compose (cancelación automática al hacer scroll).
 */
object ChannelLogoCache {

    private const val MAX_MEMORY_CACHE_BYTES = 4 * 1024 * 1024 // 4 MB
    private const val MAX_LOGO_DOWNLOAD_BYTES = 512 * 1024 // 512 KB
    private const val MAX_FAILED_CACHE_ENTRIES = 256
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 5_000
    private const val MAX_REDIRECTS = 3
    private const val TARGET_LOGO_PX = 96
    private const val USER_AGENT = "CineTV/1.0 (AndroidTV)"

    private val downloadSemaphore = Semaphore(permits = 4)

    private val memoryCache = object : LruCache<String, Bitmap>(MAX_MEMORY_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return value.allocationByteCount.coerceAtLeast(1)
        }
    }

    private val failedUrlCache = LruCache<String, Boolean>(MAX_FAILED_CACHE_ENTRIES)

    fun getCached(url: String?): Bitmap? {
        if (url.isNullOrBlank()) return null
        return memoryCache.get(url)
    }

    fun clear() {
        memoryCache.evictAll()
        failedUrlCache.evictAll()
    }

    suspend fun loadLogo(
        url: String,
        targetSizePx: Int = TARGET_LOGO_PX,
    ): Bitmap? {
        val normalized = M3uParser.normalizeValidHttpUrl(url) ?: return null
        memoryCache.get(normalized)?.let { return it }
        if (failedUrlCache.get(normalized) == true) return null

        return withContext(Dispatchers.IO) {
            downloadSemaphore.withPermit {
                memoryCache.get(normalized)?.let { return@withPermit it }
                if (failedUrlCache.get(normalized) == true) return@withPermit null

                try {
                    val bytes = downloadBoundedBytes(normalized) ?: run {
                        failedUrlCache.put(normalized, true)
                        return@withPermit null
                    }
                    val bitmap = decodeDownsampledBitmap(bytes, targetSizePx)
                    if (bitmap != null) {
                        memoryCache.put(normalized, bitmap)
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
                if (declaredLength > MAX_LOGO_DOWNLOAD_BYTES.toLong()) return null

                connection.inputStream.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8_192)
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > MAX_LOGO_DOWNLOAD_BYTES) return null
                        output.write(buffer, 0, read)
                    }
                    return output.toByteArray()
                }
            } finally {
                runCatching { connection.disconnect() }
            }
        }
    }

    private fun decodeDownsampledBitmap(bytes: ByteArray, targetSizePx: Int): Bitmap? {
        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOptions)
        val srcWidth = boundsOptions.outWidth
        val srcHeight = boundsOptions.outHeight
        if (srcWidth <= 0 || srcHeight <= 0) return null

        var sampleSize = 1
        val safeTarget = targetSizePx.coerceAtLeast(32)
        while ((srcWidth / sampleSize) > safeTarget * 2 || (srcHeight / sampleSize) > safeTarget * 2) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
    }

    fun extractChannelInitials(channelName: String): String {
        val cleaned = channelName.trim()
        if (cleaned.isEmpty()) return "TV"
        val words = cleaned.split(Regex("[\\s\\-_/|]+"))
            .map { word -> word.filter { it.isLetterOrDigit() } }
            .filter { it.isNotEmpty() }
        return when {
            words.isEmpty() -> "TV"
            words.size == 1 -> words[0].take(2).uppercase()
            else -> "${words[0].first()}${words[1].first()}".uppercase()
        }
    }
}
