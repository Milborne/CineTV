package com.example.data.subtitles

import android.content.Context
import android.net.Uri
import androidx.media3.common.MimeTypes
import com.example.data.addons.StremioAddonValidator
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object SubtitleEncodingFixer {

    private val WINDOWS_1252: Charset = Charset.forName("windows-1252")

    /**
     * Valida si los bytes recibidos son UTF-8 válido.
     * - Si tienen BOM UTF-8 (`EF BB BF`) y el resto es UTF-8 válido, quita el BOM.
     * - Si tienen BOM UTF-16LE/BE, decodifica UTF-16 y convierte a UTF-8.
     * - Si NO son UTF-8 válido (caso muy habitual en archivos `.srt` en español codificados en
     *   Windows-1252 / ISO-8859-1), los decodifica como Windows-1252 y re-codifica a UTF-8.
     */
    fun normalizeToUtf8Bytes(rawBytes: ByteArray): ByteArray {
        if (rawBytes.isEmpty()) return rawBytes

        // UTF-8 BOM
        if (rawBytes.size >= 3 &&
            rawBytes[0] == 0xEF.toByte() &&
            rawBytes[1] == 0xBB.toByte() &&
            rawBytes[2] == 0xBF.toByte()
        ) {
            val withoutBom = rawBytes.copyOfRange(3, rawBytes.size)
            val decoded = tryDecodeStrictUtf8(withoutBom)
            if (decoded != null) {
                return decoded.toByteArray(StandardCharsets.UTF_8)
            }
        }

        // UTF-16 LE BOM
        if (rawBytes.size >= 2 &&
            rawBytes[0] == 0xFF.toByte() &&
            rawBytes[1] == 0xFE.toByte()
        ) {
            val text = String(rawBytes, 2, rawBytes.size - 2, StandardCharsets.UTF_16LE)
            return text.toByteArray(StandardCharsets.UTF_8)
        }

        // UTF-16 BE BOM
        if (rawBytes.size >= 2 &&
            rawBytes[0] == 0xFE.toByte() &&
            rawBytes[1] == 0xFF.toByte()
        ) {
            val text = String(rawBytes, 2, rawBytes.size - 2, StandardCharsets.UTF_16BE)
            return text.toByteArray(StandardCharsets.UTF_8)
        }

        val strictUtf8 = tryDecodeStrictUtf8(rawBytes)
        if (strictUtf8 != null) {
            return strictUtf8.toByteArray(StandardCharsets.UTF_8)
        }

        val cp1252Decoder = WINDOWS_1252.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        val decodedText = cp1252Decoder.decode(ByteBuffer.wrap(rawBytes)).toString()
        return decodedText.toByteArray(StandardCharsets.UTF_8)
    }

    private fun tryDecodeStrictUtf8(bytes: ByteArray): String? {
        return try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }
}

/**
 * Descarga subtítulos externos con límite de tamaño (~2 MB), corrige codificación a UTF-8
 * y guarda el archivo temporal en `cacheDir/subtitles`.
 *
 * Privacidad: NUNCA escribe la URL ni cabeceras en logs.
 */
class SubtitleFileDownloader(
    private val cacheRootDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val rawBytesDownloader: (String) -> DownloadedSubtitlePayload = { url ->
        downloadSubtitleBytes(url)
    },
) {
    data class DownloadedSubtitlePayload(
        val bytes: ByteArray,
        val contentType: String? = null,
    )

    private val subtitlesDir = File(cacheRootDir, SUBTITLES_CACHE_SUBDIR)
    private val diskLock = Any()

    suspend fun downloadAndPrepare(item: StremioSubtitleItem): SideloadedSubtitle =
        withContext(ioDispatcher) {
            if (!StremioAddonValidator.isValidHttpUrl(item.url)) {
                throw IOException("Invalid subtitle URL")
            }
            val payload = rawBytesDownloader(item.url)
            val utf8Bytes = SubtitleEncodingFixer.normalizeToUtf8Bytes(payload.bytes)
            val format = detectSubtitleFormat(
                subtitleUrl = item.url,
                contentType = payload.contentType,
                utf8Bytes = utf8Bytes,
            )

            val savedFile = writeToCacheDir(
                cacheKey = "${item.addonId}|${item.id}|${item.url}",
                extension = format.extension,
                utf8Bytes = utf8Bytes,
            )

            SideloadedSubtitle(
                id = "${item.addonId}_${sha256Hex(item.url).take(12)}",
                fileUri = Uri.fromFile(savedFile),
                mimeType = format.mimeType,
                languageCode = item.normalizedLanguage,
                label = "${item.languageLabel} (${item.addonName})",
            )
        }

    private fun writeToCacheDir(
        cacheKey: String,
        extension: String,
        utf8Bytes: ByteArray,
    ): File {
        synchronized(diskLock) {
            if (!subtitlesDir.exists()) {
                subtitlesDir.mkdirs()
            }
            val target = File(subtitlesDir, "sub_${sha256Hex(cacheKey).take(24)}.$extension")
            val temp = File(subtitlesDir, "${target.name}.tmp")
            temp.writeBytes(utf8Bytes)
            val now = clock()
            temp.setLastModified(now)
            if (target.exists()) {
                target.delete()
            }
            if (!temp.renameTo(target)) {
                target.writeBytes(utf8Bytes)
                temp.delete()
            }
            target.setLastModified(now)
            enforceCacheLimitsLocked(excludeFile = target)
            return target
        }
    }

    private fun enforceCacheLimitsLocked(excludeFile: File) {
        val files = subtitlesDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") }
            ?: return
        var totalBytes = files.sumOf { it.length().coerceAtLeast(0L) }
        var remainingCount = files.size
        if (remainingCount <= MAX_CACHED_FILES && totalBytes <= MAX_CACHE_BYTES) {
            return
        }
        val oldestFirst = files
            .filter { it.absolutePath != excludeFile.absolutePath }
            .sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
        for (file in oldestFirst) {
            if (remainingCount <= MAX_CACHED_FILES && totalBytes <= MAX_CACHE_BYTES) {
                break
            }
            val size = file.length().coerceAtLeast(0L)
            if (file.delete()) {
                remainingCount -= 1
                totalBytes = (totalBytes - size).coerceAtLeast(0L)
            }
        }
    }

    data class SubtitleFormatSpec(
        val mimeType: String,
        val extension: String,
    )

    companion object {
        const val SUBTITLES_CACHE_SUBDIR: String = "subtitles"
        const val TIMEOUT_MS: Int = 10_000
        const val MAX_SUBTITLE_BYTES: Int = 2 * 1024 * 1024 // 2 MB
        private const val MAX_REDIRECTS: Int = 3
        private const val READ_BUFFER_BYTES: Int = 8_192
        private const val MAX_CACHED_FILES: Int = 30
        private const val MAX_CACHE_BYTES: Long = 16L * 1024L * 1024L // 16 MB

        fun create(context: Context): SubtitleFileDownloader =
            SubtitleFileDownloader(cacheRootDir = context.applicationContext.cacheDir)

        fun detectSubtitleFormat(
            subtitleUrl: String,
            contentType: String?,
            utf8Bytes: ByteArray,
        ): SubtitleFormatSpec {
            val cleanPath = subtitleUrl.trim()
                .lowercase(Locale.ROOT)
                .substringBefore('?')
                .substringBefore('#')
            val lowerType = contentType?.trim()?.lowercase(Locale.ROOT).orEmpty()

            when {
                cleanPath.endsWith(".vtt") || lowerType.contains("text/vtt") -> {
                    return SubtitleFormatSpec(MimeTypes.TEXT_VTT, "vtt")
                }
                cleanPath.endsWith(".ass") || cleanPath.endsWith(".ssa") || lowerType.contains("x-ssa") -> {
                    val ext = if (cleanPath.endsWith(".ssa")) "ssa" else "ass"
                    return SubtitleFormatSpec(MimeTypes.TEXT_SSA, ext)
                }
                cleanPath.endsWith(".srt") || lowerType.contains("subrip") -> {
                    return SubtitleFormatSpec(MimeTypes.APPLICATION_SUBRIP, "srt")
                }
            }

            val headSample = String(
                utf8Bytes,
                0,
                minOf(utf8Bytes.size, 512),
                StandardCharsets.UTF_8,
            ).trimStart()
            return when {
                headSample.startsWith("WEBVTT", ignoreCase = true) -> {
                    SubtitleFormatSpec(MimeTypes.TEXT_VTT, "vtt")
                }
                headSample.contains("[Script Info]", ignoreCase = true) -> {
                    SubtitleFormatSpec(MimeTypes.TEXT_SSA, "ass")
                }
                else -> {
                    SubtitleFormatSpec(MimeTypes.APPLICATION_SUBRIP, "srt")
                }
            }
        }

        internal fun downloadSubtitleBytes(initialUrl: String): DownloadedSubtitlePayload {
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
                    connection.setRequestProperty("Accept", "text/plain, text/vtt, application/x-subrip, */*")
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
                    if (declaredLength > MAX_SUBTITLE_BYTES.toLong()) {
                        throw IOException("Subtitle exceeds 2 MB limit")
                    }

                    val bytes = connection.inputStream.use { input ->
                        readBoundedBytes(input, MAX_SUBTITLE_BYTES)
                    }
                    return DownloadedSubtitlePayload(
                        bytes = bytes,
                        contentType = connection.contentType,
                    )
                } finally {
                    connection.disconnect()
                }
            }
        }

        private fun readBoundedBytes(inputStream: InputStream, maxBytes: Int): ByteArray {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(READ_BUFFER_BYTES)
            var totalBytes = 0
            while (true) {
                val read = inputStream.read(buffer)
                if (read == -1) break
                totalBytes += read
                if (totalBytes > maxBytes) {
                    throw IOException("Subtitle exceeds 2 MB limit")
                }
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }

        private fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(StandardCharsets.UTF_8))
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(String.format(Locale.US, "%02x", b))
            }
            return sb.toString()
        }
    }
}
