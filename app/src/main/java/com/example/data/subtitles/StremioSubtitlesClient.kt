package com.example.data.subtitles

import com.example.data.addons.StremioAddonValidator
import com.example.data.catalog.CatalogMediaType
import com.example.ui.player.LanguageNormalizer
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
import org.json.JSONException
import org.json.JSONObject

/**
 * Cliente ligero del protocolo Stremio para consultar `GET {baseUrl}/subtitles/{movie|series}/{id}.json`.
 *
 * - Mismas reglas HTTP que `StremioStreamClient`: máx. 4 en paralelo (en repositorio), timeout 10 s,
 *   límite ~2 MB, máx. 3 redirecciones, solo `HttpURLConnection` + `org.json`.
 * - Privacidad: NUNCA registra en log URLs ni cabeceras de subtítulos.
 */
class StremioSubtitlesClient(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val rawDownloader: (String) -> String = { requestUrl ->
        downloadSubtitlesJson(requestUrl)
    },
) {

    suspend fun fetchSubtitles(
        addonBaseUrl: String,
        addonName: String,
        addonId: Long,
        mediaType: CatalogMediaType,
        stremioId: String,
    ): List<StremioSubtitleItem> = withContext(ioDispatcher) {
        val requestUrl = buildSubtitlesRequestUrl(
            baseUrl = addonBaseUrl,
            mediaType = mediaType,
            stremioId = stremioId,
        )
        val rawJson = rawDownloader(requestUrl)
        parseSubtitlesJson(
            rawJson = rawJson,
            addonName = addonName,
            addonId = addonId,
        )
    }

    companion object {
        const val TIMEOUT_MS: Int = 10_000
        const val MAX_RESPONSE_BYTES: Int = 2 * 1024 * 1024 // 2 MB
        const val MAX_PARSED_SUBTITLES_PER_ADDON: Int = 250
        private const val MAX_REDIRECTS: Int = 3
        private const val READ_BUFFER_BYTES: Int = 8_192

        fun buildSubtitlesRequestUrl(
            baseUrl: String,
            mediaType: CatalogMediaType,
            stremioId: String,
        ): String {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val encodedId = encodePathIdPreservingColons(stremioId.trim())
            return "$cleanBase/subtitles/${mediaType.apiValue}/$encodedId.json"
        }

        fun parseSubtitlesJson(
            rawJson: String,
            addonName: String,
            addonId: Long,
            maxItems: Int = MAX_PARSED_SUBTITLES_PER_ADDON,
        ): List<StremioSubtitleItem> {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) return emptyList()

            val root = try {
                JSONObject(trimmed)
            } catch (_: JSONException) {
                return emptyList()
            }

            val array = root.optJSONArray("subtitles") ?: return emptyList()
            val items = ArrayList<StremioSubtitleItem>(minOf(array.length(), maxItems))
            val cleanAddonName = addonName.trim().ifEmpty { "Addon" }

            for (i in 0 until array.length()) {
                if (items.size >= maxItems) break
                val obj = array.optJSONObject(i) ?: continue
                val subUrl = obj.optString("url").trim()
                if (!StremioAddonValidator.isValidHttpUrl(subUrl)) continue

                val rawId = obj.optString("id").trim().ifEmpty { "sub_${addonId}_$i" }
                val rawLang = obj.optString("lang").trim()
                val normalizedLang = LanguageNormalizer.normalizeCode(rawLang)
                val langLabel = LanguageNormalizer.spanishNameFor(rawLang)
                    ?: rawLang.takeIf { it.isNotEmpty() }
                    ?: "Desconocido"

                items.add(
                    StremioSubtitleItem(
                        id = rawId,
                        url = subUrl,
                        rawLang = rawLang,
                        normalizedLanguage = normalizedLang,
                        languageLabel = langLabel,
                        addonId = addonId,
                        addonName = cleanAddonName,
                    ),
                )
            }
            return items
        }

        private fun encodePathIdPreservingColons(rawId: String): String {
            return rawId.split(':')
                .joinToString(separator = ":") { segment ->
                    URLEncoder.encode(segment, StandardCharsets.UTF_8.name())
                        .replace("+", "%20")
                }
        }

        internal fun downloadSubtitlesJson(initialUrl: String): String {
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
