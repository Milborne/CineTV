package com.example.data.addons

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.net.UnknownServiceException
import java.nio.charset.StandardCharsets
import javax.net.ssl.SSLException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

data class NormalizedAddonUrl(
    val manifestUrl: String,
    val baseUrl: String,
)

data class ParsedAddonManifest(
    val id: String,
    val name: String,
    val version: String,
    val resourceCount: Int,
)

sealed interface AddonUrlResult {
    data class Valid(val normalized: NormalizedAddonUrl) : AddonUrlResult
    data class Invalid(val errorMessage: String) : AddonUrlResult
}

sealed interface ManifestParseResult {
    data class Valid(val manifest: ParsedAddonManifest) : ManifestParseResult
    data class Invalid(val errorMessage: String) : ManifestParseResult
}

sealed interface ManifestFetchResult {
    data class Success(val manifest: ParsedAddonManifest) : ManifestFetchResult
    data class Error(val errorMessage: String) : ManifestFetchResult
}

/**
 * Validación de URLs y manifiestos del protocolo de addons de Stremio.
 *
 * NOTA: En este paso solo se valida y guarda el manifiesto del addon; NO se consultan
 * catálogos ni streams. En pasos futuros, las solicitudes de streams usarán IDs de IMDb
 * con el formato: `baseUrl/stream/movie/tt1234567.json` (o `baseUrl/stream/series/tt1234567:1:1.json`).
 */
object StremioAddonValidator {

    const val TIMEOUT_MS: Int = 8_000
    const val MAX_MANIFEST_BYTES: Int = 1_048_576 // 1 MB máximo para proteger 1 GB de RAM
    private const val MAX_REDIRECTS: Int = 3
    private const val READ_BUFFER_BYTES: Int = 8_192
    private const val MANIFEST_SUFFIX: String = "/manifest.json"

    fun normalizeAddonUrl(rawInput: String): AddonUrlResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return AddonUrlResult.Invalid("Ingresa la URL del addon.")
        }

        val withHttpScheme = when {
            trimmed.regionMatches(0, "stremio://", 0, "stremio://".length, ignoreCase = true) ->
                "https://" + trimmed.substring("stremio://".length)
            trimmed.regionMatches(0, "https://", 0, "https://".length, ignoreCase = true) ->
                "https://" + trimmed.substring("https://".length)
            trimmed.regionMatches(0, "http://", 0, "http://".length, ignoreCase = true) ->
                "http://" + trimmed.substring("http://".length)
            else -> {
                return AddonUrlResult.Invalid(
                    "La URL debe comenzar con http://, https:// o stremio://.",
                )
            }
        }

        if (withHttpScheme.any { it.isWhitespace() }) {
            return AddonUrlResult.Invalid("La URL del addon no puede contener espacios.")
        }

        val parsedUrl = try {
            URL(withHttpScheme)
        } catch (_: Exception) {
            return AddonUrlResult.Invalid("La URL del addon no tiene un formato válido.")
        }

        val scheme = parsedUrl.protocol?.lowercase()
        val host = parsedUrl.host
        if ((scheme != "http" && scheme != "https") || host.isNullOrBlank()) {
            return AddonUrlResult.Invalid("La URL del addon debe incluir un servidor válido.")
        }

        // Mantener segmentos de configuración en el medio y separar solo el sufijo "/manifest.json".
        val noFragment = withHttpScheme.substringBefore('#')
        val queryIndex = noFragment.indexOf('?')
        val pathPartRaw = if (queryIndex >= 0) noFragment.substring(0, queryIndex) else noFragment
        val queryPart = if (queryIndex >= 0) noFragment.substring(queryIndex) else ""

        val cleanedPathPart = pathPartRaw.trimEnd('/')
        val baseUrl = if (cleanedPathPart.endsWith(MANIFEST_SUFFIX, ignoreCase = true)) {
            cleanedPathPart.substring(0, cleanedPathPart.length - MANIFEST_SUFFIX.length)
                .trimEnd('/')
        } else {
            cleanedPathPart
        }

        val manifestUrl = "$baseUrl$MANIFEST_SUFFIX$queryPart"
        return AddonUrlResult.Valid(
            NormalizedAddonUrl(
                manifestUrl = manifestUrl,
                baseUrl = baseUrl,
            ),
        )
    }

    fun isValidHttpUrl(rawInput: String): Boolean {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        val normalizedScheme = when {
            trimmed.regionMatches(0, "https://", 0, "https://".length, ignoreCase = true) ->
                "https://" + trimmed.substring("https://".length)
            trimmed.regionMatches(0, "http://", 0, "http://".length, ignoreCase = true) ->
                "http://" + trimmed.substring("http://".length)
            else -> return false
        }
        return try {
            val url = URL(normalizedScheme)
            val scheme = url.protocol?.lowercase()
            (scheme == "http" || scheme == "https") && !url.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun normalizeHttpUrl(rawInput: String): String {
        val trimmed = rawInput.trim()
        return when {
            trimmed.regionMatches(0, "https://", 0, "https://".length, ignoreCase = true) ->
                "https://" + trimmed.substring("https://".length)
            trimmed.regionMatches(0, "http://", 0, "http://".length, ignoreCase = true) ->
                "http://" + trimmed.substring("http://".length)
            else -> trimmed
        }
    }

    fun shortenUrlForDisplay(url: String, maxLength: Int = 52): String {
        val stripped = url.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .let { withoutScheme ->
                if (withoutScheme.endsWith(MANIFEST_SUFFIX, ignoreCase = true)) {
                    withoutScheme.substring(0, withoutScheme.length - MANIFEST_SUFFIX.length)
                } else {
                    withoutScheme
                }
            }
            .trimEnd('/')

        if (stripped.length <= maxLength) return stripped
        val headLength = (maxLength * 0.6f).toInt().coerceAtLeast(16)
        val tailLength = (maxLength - headLength - 1).coerceAtLeast(8)
        return stripped.take(headLength) + "…" + stripped.takeLast(tailLength)
    }

    fun parseAndValidateManifest(rawJson: String): ManifestParseResult {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            return ManifestParseResult.Invalid("El servidor devolvió un manifiesto vacío.")
        }

        val jsonObject = try {
            JSONObject(trimmed)
        } catch (_: JSONException) {
            return ManifestParseResult.Invalid("El manifiesto recibido no es un JSON válido.")
        }

        val missingFields = mutableListOf<String>()

        val id = extractNonBlankString(jsonObject, "id")
        if (id == null) missingFields.add("id")

        val name = extractNonBlankString(jsonObject, "name")
        if (name == null) missingFields.add("name")

        val version = extractNonBlankString(jsonObject, "version")
        if (version == null) missingFields.add("version")

        val resourcesArray = jsonObject.optJSONArray("resources")
        val hasResources = resourcesArray != null && resourcesArray.length() > 0
        if (!hasResources) missingFields.add("resources")

        if (missingFields.isNotEmpty()) {
            return ManifestParseResult.Invalid(
                "Manifiesto inválido: faltan campos obligatorios (${missingFields.joinToString(", ")}).",
            )
        }

        return ManifestParseResult.Valid(
            ParsedAddonManifest(
                id = requireNotNull(id),
                name = requireNotNull(name),
                version = requireNotNull(version),
                resourceCount = resourcesArray!!.length(),
            ),
        )
    }

    private fun extractNonBlankString(jsonObject: JSONObject, key: String): String? {
        if (!jsonObject.has(key) || jsonObject.isNull(key)) return null
        val rawValue = jsonObject.opt(key) as? String ?: return null
        return rawValue.trim().takeIf { it.isNotEmpty() }
    }

    internal fun readUtf8Bounded(
        inputStream: InputStream,
        maxBytes: Int = MAX_MANIFEST_BYTES,
    ): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER_BYTES)
        var totalBytes = 0
        while (true) {
            val bytesRead = inputStream.read(buffer)
            if (bytesRead == -1) break
            totalBytes += bytesRead
            if (totalBytes > maxBytes) {
                throw ManifestTooLargeException()
            }
            output.write(buffer, 0, bytesRead)
        }
        return output.toString(StandardCharsets.UTF_8.name())
    }

    internal fun mapNetworkException(error: Throwable): String {
        return when {
            error is ManifestTooLargeException ->
                "El manifiesto supera el tamaño máximo permitido (1 MB)."
            error is SocketTimeoutException ->
                "Tiempo de espera agotado (8 s) al conectar con el addon."
            error is UnknownHostException ->
                "No se encontró el servidor. Verifica tu conexión a internet o la URL."
            error is ConnectException || error is NoRouteToHostException || error is UnknownServiceException ->
                "No se pudo conectar con el servidor del addon."
            error is SSLException ->
                "Error de certificado SSL al conectar con el addon."
            else ->
                "Error de red al descargar el manifiesto del addon."
        }
    }

    suspend fun fetchAndValidateManifest(
        manifestUrl: String,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): ManifestFetchResult = withContext(ioDispatcher) {
        try {
            val rawJson = downloadManifestJson(manifestUrl)
            when (val parsed = parseAndValidateManifest(rawJson)) {
                is ManifestParseResult.Valid -> ManifestFetchResult.Success(parsed.manifest)
                is ManifestParseResult.Invalid -> ManifestFetchResult.Error(parsed.errorMessage)
            }
        } catch (httpError: HttpStatusException) {
            ManifestFetchResult.Error(
                "El servidor respondió con error HTTP ${httpError.statusCode}.",
            )
        } catch (error: Throwable) {
            ManifestFetchResult.Error(mapNetworkException(error))
        }
    }

    private fun downloadManifestJson(initialUrl: String): String {
        var currentUrl = initialUrl
        var redirectCount = 0

        while (true) {
            val connection = (URL(currentUrl).openConnection() as? HttpURLConnection)
                ?: throw IOException("Protocolo no soportado para el manifiesto.")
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
                        throw HttpStatusException(statusCode)
                    }
                    val resolved = URL(URL(currentUrl), location).toString()
                    if (!isValidHttpUrl(resolved)) {
                        throw IOException("Redirección a protocolo no válido.")
                    }
                    currentUrl = resolved
                    redirectCount += 1
                    continue
                }

                if (statusCode !in 200..299) {
                    throw HttpStatusException(statusCode)
                }

                val declaredLength = connection.contentLengthLong
                if (declaredLength > MAX_MANIFEST_BYTES.toLong()) {
                    throw ManifestTooLargeException()
                }

                return connection.inputStream.use { stream ->
                    readUtf8Bounded(stream, MAX_MANIFEST_BYTES)
                }
            } finally {
                connection.disconnect()
            }
        }
    }
}

private class ManifestTooLargeException : IOException("Manifest exceeds 1 MB limit")
private class HttpStatusException(val statusCode: Int) : IOException("HTTP $statusCode")
