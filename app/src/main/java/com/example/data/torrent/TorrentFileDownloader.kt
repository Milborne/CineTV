package com.example.data.torrent

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Descargador ligero de archivos `.torrent` desde URLs HTTP/HTTPS con límite estricto de 2 MB
 * para proteger dispositivos Android TV de 1 GB de RAM.
 */
object TorrentFileDownloader {

    const val MAX_TORRENT_FILE_BYTES: Int = 2 * 1024 * 1024 // 2 MB
    private const val TIMEOUT_MS: Int = 10_000
    private const val MAX_REDIRECTS: Int = 3
    private const val READ_BUFFER_BYTES: Int = 8_192

    suspend fun downloadTorrentBytes(
        url: String,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): Result<ByteArray> = withContext(ioDispatcher) {
        runCatching {
            downloadWithRedirects(url)
        }
    }

    private fun downloadWithRedirects(initialUrl: String): ByteArray {
        var currentUrl = initialUrl
        var redirects = 0

        while (true) {
            val connection = (URL(currentUrl).openConnection() as? HttpURLConnection)
                ?: throw IOException("Protocolo no soportado.")
            try {
                connection.requestMethod = "GET"
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", "CineTV/1.0 (AndroidTV)")
                connection.setRequestProperty("Accept", "application/x-bittorrent, application/octet-stream, */*")

                val code = connection.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val location = connection.getHeaderField("Location")
                    if (location.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
                        throw IOException("Demasiadas redirecciones al descargar .torrent (HTTP $code).")
                    }
                    val resolved = URL(URL(currentUrl), location)
                    val proto = resolved.protocol.lowercase()
                    if (proto != "http" && proto != "https") {
                        throw IOException("Redirección a protocolo no permitido.")
                    }
                    currentUrl = resolved.toString()
                    redirects++
                    continue
                }

                if (code !in 200..299) {
                    throw IOException("El servidor devolvió HTTP $code al descargar el archivo .torrent.")
                }

                val declaredLength = connection.contentLengthLong
                if (declaredLength > MAX_TORRENT_FILE_BYTES.toLong()) {
                    throw IOException("El archivo .torrent excede el límite de 2 MB.")
                }

                return connection.inputStream.use { stream ->
                    readBoundedBytes(stream, MAX_TORRENT_FILE_BYTES)
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    internal fun readBoundedBytes(inputStream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(READ_BUFFER_BYTES)
        var total = 0
        while (true) {
            val read = inputStream.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IOException("El archivo .torrent excede el tamaño máximo permitido.")
            }
            out.write(buf, 0, read)
        }
        if (total == 0) {
            throw IOException("El archivo .torrent descargado está vacío.")
        }
        return out.toByteArray()
    }
}
