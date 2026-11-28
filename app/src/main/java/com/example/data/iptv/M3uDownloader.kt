package com.example.data.iptv

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.net.UnknownServiceException
import java.nio.charset.StandardCharsets
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

class M3uHttpStatusException(val statusCode: Int) : IOException("HTTP $statusCode")

class InvalidM3uFileException(
    message: String = "El archivo no contiene canales M3U válidos.",
) : IOException(message)

/**
 * Descargador streaming de listas M3U basado en [HttpURLConnection] (sin librerías externas).
 * - Timeout de conexión: 15 s
 * - Timeout de lectura: 30 s
 * - Sigue redirecciones HTTP/HTTPS de forma segura (hasta 5 saltos)
 * - Cancela y desconecta inmediatamente si la corrutina se cancela.
 */
object M3uDownloader {

    const val CONNECT_TIMEOUT_MS: Int = 15_000
    const val READ_TIMEOUT_MS: Int = 30_000
    private const val MAX_REDIRECTS: Int = 5
    private const val READER_BUFFER_BYTES: Int = 16 * 1024 // 16 KB
    private const val USER_AGENT: String = "CineTV/1.0 (AndroidTV)"

    suspend fun <T> openStreamReader(
        initialUrl: String,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        block: suspend (BufferedReader) -> T,
    ): T = withContext(ioDispatcher) {
        val connection = openFollowingRedirects(initialUrl)
        val completionHandle = coroutineContext.job.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { connection.disconnect() }
            }
        }
        try {
            BufferedReader(
                InputStreamReader(connection.inputStream, StandardCharsets.UTF_8),
                READER_BUFFER_BYTES,
            ).use { reader ->
                block(reader)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            completionHandle.dispose()
            runCatching { connection.disconnect() }
        }
    }

    private fun openFollowingRedirects(initialUrl: String): HttpURLConnection {
        var currentUrl = M3uParser.normalizeValidHttpUrl(initialUrl)
            ?: throw InvalidM3uFileException("La URL de la lista IPTV no es válida.")
        var redirectCount = 0

        while (true) {
            val connection = (URL(currentUrl).openConnection() as? HttpURLConnection)
                ?: throw IOException("Protocolo no soportado.")
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty(
                "Accept",
                "audio/x-mpegurl, application/vnd.apple.mpegurl, text/plain, */*",
            )

            val statusCode = try {
                connection.responseCode
            } catch (error: Throwable) {
                runCatching { connection.disconnect() }
                throw error
            }

            if (statusCode in setOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location")
                runCatching { connection.disconnect() }
                if (location.isNullOrBlank() || redirectCount >= MAX_REDIRECTS) {
                    throw M3uHttpStatusException(statusCode)
                }
                val resolved = URL(URL(currentUrl), location).toString()
                val normalizedRedirect = M3uParser.normalizeValidHttpUrl(resolved)
                    ?: throw IOException("Redirección a un protocolo no válido.")
                currentUrl = normalizedRedirect
                redirectCount += 1
                continue
            }

            if (statusCode !in 200..299) {
                runCatching { connection.disconnect() }
                throw M3uHttpStatusException(statusCode)
            }

            return connection
        }
    }

    fun mapErrorToSpanish(error: Throwable): String {
        return when {
            error is InvalidM3uFileException ->
                error.message ?: "El archivo no contiene canales M3U válidos."
            error is M3uHttpStatusException -> when (error.statusCode) {
                401, 403 -> "Acceso denegado (HTTP ${error.statusCode}). Verifica la URL o credenciales."
                404 -> "Lista no encontrada en el servidor (HTTP 404)."
                else -> "El servidor respondió con error HTTP ${error.statusCode}."
            }
            error is SocketTimeoutException ->
                "Tiempo de espera agotado al descargar la lista. Intenta nuevamente."
            error is UnknownHostException ->
                "Sin conexión a internet o servidor no encontrado. Verifica tu red y la URL."
            error is ConnectException || error is NoRouteToHostException || error is UnknownServiceException ->
                "No se pudo conectar con el servidor de la lista IPTV."
            error is SSLException ->
                "Error de certificado SSL al conectar con el servidor."
            else ->
                "No se pudo descargar la lista IPTV. Verifica la conexión o el enlace."
        }
    }
}
