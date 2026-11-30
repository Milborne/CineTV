package com.example.data.streams

import com.example.data.addons.StremioAddonValidator
import com.example.data.catalog.CatalogMediaType
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Cliente ligero del protocolo Stremio para consultar `GET {baseUrl}/stream/{movie|series}/{id}.json`.
 *
 * - Usa únicamente `HttpURLConnection` + `org.json` (sin dependencias nuevas).
 * - Timeout de 10 s y límite estricto de ~2 MB por respuesta para cuidar 1 GB de RAM.
 * - Privacidad: NUNCA escribe URLs de streams ni cabeceras en el log.
 */
class StremioStreamClient(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val rawDownloader: (String) -> String = { requestUrl ->
        downloadStreamJson(requestUrl)
    },
) {

    suspend fun fetchStreams(
        addonBaseUrl: String,
        addonName: String,
        addonKey: String,
        mediaType: CatalogMediaType,
        stremioId: String,
        addonId: Long = addonKey.toLongOrNull() ?: 0L,
    ): List<StreamSource> = withContext(ioDispatcher) {
        val requestUrl = buildStreamRequestUrl(
            baseUrl = addonBaseUrl,
            mediaType = mediaType,
            stremioId = stremioId,
        )
        val rawJson = rawDownloader(requestUrl)
        StreamSourceParser.parseStreamsJson(
            rawJson = rawJson,
            addonName = addonName,
            addonKey = addonKey,
            addonId = addonId,
            mediaType = mediaType,
            maxStreams = StreamSourceParser.MAX_TOTAL_STREAMS,
        )
    }

    companion object {
        const val TIMEOUT_MS: Int = 10_000
        const val MAX_RESPONSE_BYTES: Int = 2 * 1024 * 1024 // 2 MB
        private const val MAX_REDIRECTS: Int = 3
        private const val READ_BUFFER_BYTES: Int = 8_192

        fun buildStreamRequestUrl(
            baseUrl: String,
            mediaType: CatalogMediaType,
            stremioId: String,
        ): String {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val encodedId = encodePathIdPreservingColons(stremioId.trim())
            return "$cleanBase/stream/${mediaType.apiValue}/$encodedId.json"
        }

        private fun encodePathIdPreservingColons(rawId: String): String {
            return rawId.split(':')
                .joinToString(separator = ":") { segment ->
                    URLEncoder.encode(segment, StandardCharsets.UTF_8.name())
                        .replace("+", "%20")
                }
        }

        internal fun downloadStreamJson(initialUrl: String): String {
            var currentUrl = initialUrl
            var redirectCount = 0

            while (true) {
                val connection = (URL(currentUrl).openConnection() as? HttpURLConnection)
                    ?: throw IOException("Unsupported protocol")
                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = TIMEOUT_MS
                    connection.readTimeout = TIMEOUT_MS
                    connection.instanceFollowRedirects = false
                    connection.setRequestProperty("Accept", "application/json")
                    connection.setRequestProperty("User-Agent", "CineTV/1.0")

                    val statusCode = connection.responseCode
                    if (statusCode in setOf(301, 302, 303, 307, 308)) {
                        val location = connection.getHeaderField("Location")
                        if (location.isNullOrBlank() || redirectCount >= MAX_REDIRECTS) {
                            throw IOException("HTTP $statusCode")
                        }
                        val resolved = URL(URL(currentUrl), location).toString()
                        if (!StremioAddonValidator.isValidHttpUrl(resolved)) {
                            throw IOException("Invalid redirect protocol")
                        }
                        currentUrl = resolved
                        redirectCount += 1
                        continue
                    }

                    if (statusCode !in 200..299) {
                        throw IOException("HTTP $statusCode")
                    }

                    val declaredLength = connection.contentLengthLong
                    if (declaredLength > MAX_RESPONSE_BYTES.toLong()) {
                        throw IOException("Response exceeds 2 MB limit")
                    }

                    return connection.inputStream.use { input ->
                        readUtf8Bounded(input, MAX_RESPONSE_BYTES)
                    }
                } finally {
                    connection.disconnect()
                }
            }
        }

        private fun readUtf8Bounded(inputStream: InputStream, maxBytes: Int): String {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(READ_BUFFER_BYTES)
            var totalBytes = 0
            while (true) {
                val read = inputStream.read(buffer)
                if (read == -1) break
                totalBytes += read
                if (totalBytes > maxBytes) {
                    throw IOException("Response exceeds 2 MB limit")
                }
                output.write(buffer, 0, read)
            }
            return output.toString(StandardCharsets.UTF_8.name())
        }
    }
}
