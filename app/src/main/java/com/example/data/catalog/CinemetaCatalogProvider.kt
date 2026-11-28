package com.example.data.catalog

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException

/**
 * Proveedor integrado de catálogo y metadatos conectado a Cinemeta (`https://v3-cinemeta.strem.io`).
 * Utiliza únicamente `HttpURLConnection` + `org.json` en `Dispatchers.IO`, con timeouts de 10 s
 * y tope de lectura de ~2 MB para mantener un uso mínimo de memoria en dispositivos de 1 GB de RAM.
 */
class CinemetaCatalogProvider(
    private val cache: CatalogCache,
    private val baseUrl: String = CinemetaParser.DEFAULT_BASE_URL,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val httpFetcher: (String) -> HttpFetchResult = ::fetchHttpJson,
) : CatalogProvider {

    override val providerId: String = PROVIDER_ID

    override suspend fun getCatalog(
        type: CatalogMediaType,
        genre: String?,
        searchQuery: String?,
        skip: Int,
    ): CatalogResult<CatalogPage> = withContext(ioDispatcher) {
        val url = CinemetaParser.buildCatalogUrl(
            type = type,
            genre = genre,
            searchQuery = searchQuery,
            skip = skip,
            baseUrl = baseUrl,
        )
        val isSearch = !searchQuery.isNullOrBlank()
        val cached = cache.get(CatalogCacheKind.CATALOG, url)
        if (cached != null) {
            val parsed = runCatching {
                CinemetaParser.parseCatalogPage(
                    jsonText = cached,
                    fallbackType = type,
                    isSearch = isSearch,
                )
            }.getOrNull()
            if (parsed != null) {
                return@withContext CatalogResult.Success(parsed)
            }
        }

        when (val response = safeFetch(url)) {
            is HttpFetchResult.Error -> CatalogResult.Error(response.type, response.message)
            is HttpFetchResult.Success -> {
                try {
                    val page = CinemetaParser.parseCatalogPage(
                        jsonText = response.body,
                        fallbackType = type,
                        isSearch = isSearch,
                    )
                    cache.put(CatalogCacheKind.CATALOG, url, response.body)
                    CatalogResult.Success(page)
                } catch (_: JSONException) {
                    CatalogResult.Error(
                        type = CatalogErrorType.BAD_RESPONSE,
                        message = MSG_BAD_RESPONSE,
                    )
                } catch (_: Throwable) {
                    CatalogResult.Error(
                        type = CatalogErrorType.BAD_RESPONSE,
                        message = MSG_BAD_RESPONSE,
                    )
                }
            }
        }
    }

    override suspend fun getMeta(
        type: CatalogMediaType,
        imdbId: String,
    ): CatalogResult<MediaDetail> = withContext(ioDispatcher) {
        val url = CinemetaParser.buildMetaUrl(
            type = type,
            imdbId = imdbId,
            baseUrl = baseUrl,
        )
        val cached = cache.get(CatalogCacheKind.META, url)
        if (cached != null) {
            val parsed = runCatching {
                CinemetaParser.parseMediaDetail(
                    jsonText = cached,
                    fallbackType = type,
                    fallbackId = imdbId,
                )
            }.getOrNull()
            if (parsed != null) {
                return@withContext CatalogResult.Success(parsed)
            }
        }

        when (val response = safeFetch(url)) {
            is HttpFetchResult.Error -> CatalogResult.Error(response.type, response.message)
            is HttpFetchResult.Success -> {
                try {
                    val detail = CinemetaParser.parseMediaDetail(
                        jsonText = response.body,
                        fallbackType = type,
                        fallbackId = imdbId,
                    )
                    cache.put(CatalogCacheKind.META, url, response.body)
                    CatalogResult.Success(detail)
                } catch (_: JSONException) {
                    CatalogResult.Error(
                        type = CatalogErrorType.BAD_RESPONSE,
                        message = MSG_BAD_RESPONSE,
                    )
                } catch (_: Throwable) {
                    CatalogResult.Error(
                        type = CatalogErrorType.BAD_RESPONSE,
                        message = MSG_BAD_RESPONSE,
                    )
                }
            }
        }
    }

    override suspend fun getGenres(type: CatalogMediaType): List<CatalogGenre> = withContext(ioDispatcher) {
        val manifestUrl = CinemetaParser.buildManifestUrl(baseUrl)
        val cached = cache.get(CatalogCacheKind.MANIFEST, manifestUrl)
        if (cached != null) {
            val parsed = runCatching {
                CinemetaParser.parseManifestGenres(cached, type)
            }.getOrNull()
            if (!parsed.isNullOrEmpty()) {
                return@withContext parsed
            }
        }

        when (val response = safeFetch(manifestUrl)) {
            is HttpFetchResult.Success -> {
                val parsed = runCatching {
                    CinemetaParser.parseManifestGenres(response.body, type)
                }.getOrNull()
                if (!parsed.isNullOrEmpty()) {
                    cache.put(CatalogCacheKind.MANIFEST, manifestUrl, response.body)
                    parsed
                } else {
                    CinemetaParser.fallbackGenres(type)
                }
            }

            is HttpFetchResult.Error -> CinemetaParser.fallbackGenres(type)
        }
    }

    private fun safeFetch(url: String): HttpFetchResult {
        return try {
            httpFetcher(url)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            HttpFetchResult.Error(CatalogErrorType.TIMEOUT, MSG_TIMEOUT)
        } catch (_: UnknownHostException) {
            HttpFetchResult.Error(CatalogErrorType.NO_NETWORK, MSG_NO_NETWORK)
        } catch (_: ConnectException) {
            HttpFetchResult.Error(CatalogErrorType.NO_NETWORK, MSG_NO_NETWORK)
        } catch (_: NoRouteToHostException) {
            HttpFetchResult.Error(CatalogErrorType.NO_NETWORK, MSG_NO_NETWORK)
        } catch (_: IOException) {
            HttpFetchResult.Error(CatalogErrorType.NO_NETWORK, MSG_NO_NETWORK)
        } catch (_: Throwable) {
            HttpFetchResult.Error(CatalogErrorType.UNKNOWN, MSG_UNKNOWN)
        }
    }

    sealed interface HttpFetchResult {
        data class Success(val body: String) : HttpFetchResult
        data class Error(
            val type: CatalogErrorType,
            val message: String,
        ) : HttpFetchResult
    }

    companion object {
        const val PROVIDER_ID = "cinemeta"
        const val TIMEOUT_MS = 10_000
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024 // ~2 MB
        private const val MAX_REDIRECTS = 3
        private const val USER_AGENT = "CineTV/1.0 (AndroidTV)"

        const val MSG_NO_NETWORK = "Sin conexión a internet. Verifica tu red e intenta de nuevo."
        const val MSG_TIMEOUT = "Tiempo de espera agotado al conectar con el catálogo."
        const val MSG_BAD_RESPONSE = "No se pudo leer la respuesta del catálogo."
        const val MSG_UNKNOWN = "Ocurrió un error al cargar el catálogo."

        fun fetchHttpJson(initialUrl: String): HttpFetchResult {
            var currentUrl = initialUrl
            var redirects = 0

            while (true) {
                val connection = (URL(currentUrl).openConnection() as? HttpURLConnection)
                    ?: return HttpFetchResult.Error(CatalogErrorType.BAD_RESPONSE, MSG_BAD_RESPONSE)
                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = TIMEOUT_MS
                    connection.readTimeout = TIMEOUT_MS
                    connection.instanceFollowRedirects = false
                    connection.setRequestProperty("Accept", "application/json")
                    connection.setRequestProperty("User-Agent", USER_AGENT)

                    val code = connection.responseCode
                    if (code in setOf(301, 302, 303, 307, 308)) {
                        val location = connection.getHeaderField("Location")
                        if (location.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
                            return HttpFetchResult.Error(CatalogErrorType.BAD_RESPONSE, MSG_BAD_RESPONSE)
                        }
                        val resolved = URL(URL(currentUrl), location).toString()
                        if (!resolved.startsWith("http://", ignoreCase = true) &&
                            !resolved.startsWith("https://", ignoreCase = true)
                        ) {
                            return HttpFetchResult.Error(CatalogErrorType.BAD_RESPONSE, MSG_BAD_RESPONSE)
                        }
                        currentUrl = resolved
                        redirects += 1
                        continue
                    }

                    if (code !in 200..299) {
                        return HttpFetchResult.Error(
                            type = CatalogErrorType.HTTP_ERROR,
                            message = "El catálogo respondió con error HTTP $code.",
                        )
                    }

                    val declaredLength = connection.contentLengthLong
                    if (declaredLength > MAX_RESPONSE_BYTES.toLong()) {
                        return HttpFetchResult.Error(CatalogErrorType.BAD_RESPONSE, MSG_BAD_RESPONSE)
                    }

                    connection.inputStream.use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8_192)
                        var total = 0
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            total += read
                            if (total > MAX_RESPONSE_BYTES) {
                                return HttpFetchResult.Error(CatalogErrorType.BAD_RESPONSE, MSG_BAD_RESPONSE)
                            }
                            output.write(buffer, 0, read)
                        }
                        val body = output.toString(StandardCharsets.UTF_8.name())
                        if (body.isBlank()) {
                            return HttpFetchResult.Error(CatalogErrorType.BAD_RESPONSE, MSG_BAD_RESPONSE)
                        }
                        return HttpFetchResult.Success(body)
                    }
                } finally {
                    runCatching { connection.disconnect() }
                }
            }
        }
    }
}
