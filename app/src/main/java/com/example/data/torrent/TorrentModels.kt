package com.example.data.torrent

import androidx.compose.runtime.Immutable
import java.io.File
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

sealed interface TorrentInput {
    data class Magnet(
        val rawUri: String,
        val infoHashHex: String,
        val displayName: String?,
        val trackers: List<String>,
        val preferredFileIndex: Int? = null,
    ) : TorrentInput

    data class TorrentUrl(
        val url: String,
        val displayName: String?,
    ) : TorrentInput
}

sealed interface TorrentParseResult {
    data class Valid(val input: TorrentInput) : TorrentParseResult
    data class Invalid(val errorMessage: String) : TorrentParseResult
}

@Immutable
data class TorrentVideoFile(
    val index: Int,
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val offsetBytes: Long = 0L,
    val firstPiece: Int = 0,
    val lastPiece: Int = 0,
) {
    val extension: String
        get() = name.substringAfterLast('.', "").uppercase(Locale.ROOT)
}

sealed interface TorrentFileSelectionResult {
    data class AutoSelected(val file: TorrentVideoFile) : TorrentFileSelectionResult
    data class RequiresUserChoice(val candidates: List<TorrentVideoFile>) : TorrentFileSelectionResult
    data object NoSupportedVideo : TorrentFileSelectionResult
}

enum class TorrentErrorType {
    NO_NETWORK,
    INSUFFICIENT_STORAGE,
    LOW_MEMORY,
    NO_PEERS,
    UNSUPPORTED_FILE,
    INVALID_SOURCE,
    TORRENT_DOWNLOAD_FAILED,
    SEEK_TIMEOUT,
    NATIVE_ENGINE_ERROR,
    UNKNOWN,
}

interface TorrentPieceAccess {
    val file: File
    val fileSizeBytes: Long
    val fileOffsetBytes: Long
    val pieceLengthBytes: Int
    val firstPieceIndex: Int
    val lastPieceIndex: Int

    fun hasPiece(pieceIndex: Int): Boolean

    fun prioritizeForByteOffset(byteOffsetInFile: Long)

    fun awaitPiece(
        pieceIndex: Int,
        timeoutMs: Long,
        isCancelled: () -> Boolean,
    ): Boolean

    fun pieceIndexForFileByte(byteOffsetInFile: Long): Int {
        val safePieceLength = pieceLengthBytes.coerceAtLeast(1).toLong()
        val absoluteOffset = (fileOffsetBytes + byteOffsetInFile.coerceAtLeast(0L))
        return (absoluteOffset / safePieceLength)
            .toInt()
            .coerceIn(firstPieceIndex, lastPieceIndex.coerceAtLeast(firstPieceIndex))
    }
}

sealed interface TorrentStreamState {
    data object Idle : TorrentStreamState

    data object CheckingResources : TorrentStreamState

    data class SearchingPeers(
        val displayName: String?,
        val peers: Int = 0,
        val downloadRateBytesPerSec: Long = 0L,
    ) : TorrentStreamState

    data class AwaitingFileSelection(
        val torrentName: String?,
        val candidates: List<TorrentVideoFile>,
    ) : TorrentStreamState

    data class Buffering(
        val fileName: String,
        val peers: Int,
        val downloadRateBytesPerSec: Long,
        val bufferProgressPercent: Int,
        val isSeeking: Boolean = false,
    ) : TorrentStreamState

    data class ReadyToPlay(
        val pieceAccess: TorrentPieceAccess,
        val fileName: String,
        val canonicalProgressKey: String,
        val peers: Int,
        val downloadRateBytesPerSec: Long,
        val isBufferingMore: Boolean = false,
    ) : TorrentStreamState

    data class Error(
        val type: TorrentErrorType,
        val message: String,
    ) : TorrentStreamState
}

object TorrentSourceParser {

    private val HEX_40_REGEX = Regex("^[0-9a-fA-F]{40}$")
    private val BASE32_32_REGEX = Regex("^[A-Za-z2-7]{32}$")
    private val HEX_64_REGEX = Regex("^[0-9a-fA-F]{64}$")

    /**
     * Detecta si una URL/URI corresponde a una fuente torrent (magnet:, enlace .torrent o
     * URI interna `torrent://`).
     */
    fun isTorrentSource(rawInput: String?): Boolean {
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("magnet:?")) return true
        if (lower.startsWith("torrent://")) return true
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            val pathOnly = lower.substringBefore('?').substringBefore('#')
            if (pathOnly.endsWith(".torrent")) return true
        }
        return false
    }

    /**
     * Construye una URI magnet estándar a partir de un infoHash (p. ej. desde un stream de addon
     * Stremio) para conectarlo directamente con el motor de torrents.
     */
    fun buildMagnetFromInfoHash(
        infoHash: String,
        displayName: String? = null,
        trackers: List<String> = emptyList(),
        fileIndex: Int? = null,
    ): String? {
        val normalizedHex = normalizeInfoHashToHex(infoHash) ?: return null
        val parts = mutableListOf("xt=urn:btih:$normalizedHex")
        val cleanName = displayName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanName != null) {
            parts.add("dn=${URLEncoder.encode(cleanName, StandardCharsets.UTF_8.name())}")
        }
        trackers
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .forEach { tracker ->
                parts.add("tr=${URLEncoder.encode(tracker, StandardCharsets.UTF_8.name())}")
            }
        if (fileIndex != null && fileIndex >= 0) {
            parts.add("so=$fileIndex")
        }
        return "magnet:?${parts.joinToString("&")}"
    }

    /**
     * Clave canónica estable para guardar y reanudar progreso en Room (`playback_progress`)
     * sin crear tablas nuevas ni depender de rutas temporales en caché.
     */
    fun canonicalProgressKey(infoHashHex: String, fileIndex: Int): String {
        val normalized = infoHashHex.trim().lowercase(Locale.ROOT)
        val safeIndex = fileIndex.coerceAtLeast(0)
        return "torrent://$normalized/$safeIndex"
    }

    /**
     * Normaliza un infoHash en formato hexadecimal (40 chars) o Base32 (32 chars) a hexadecimal
     * en minúsculas de 40 caracteres.
     */
    fun normalizeInfoHashToHex(rawHash: String): String? {
        val trimmed = rawHash.trim()
        if (HEX_40_REGEX.matches(trimmed)) {
            return trimmed.lowercase(Locale.ROOT)
        }
        if (BASE32_32_REGEX.matches(trimmed)) {
            val decoded = decodeBase32(trimmed) ?: return null
            if (decoded.size != 20) return null
            return decoded.joinToString(separator = "") { byte ->
                String.format(Locale.ROOT, "%02x", byte.toInt() and 0xFF)
            }
        }
        return null
    }

    fun parse(rawInput: String): TorrentParseResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return TorrentParseResult.Invalid("Ingresa un enlace magnet o una URL .torrent.")
        }

        // Permitir pegar directamente un infoHash (40 hex o 32 Base32) para pruebas rápidas o addons.
        if (!trimmed.contains("://") && !trimmed.startsWith("magnet:", ignoreCase = true)) {
            val directHash = normalizeInfoHashToHex(trimmed)
            if (directHash != null) {
                val magnet = buildMagnetFromInfoHash(directHash)
                    ?: return TorrentParseResult.Invalid(TorrentErrorMapper.messageFor(TorrentErrorType.INVALID_SOURCE))
                return TorrentParseResult.Valid(
                    TorrentInput.Magnet(
                        rawUri = magnet,
                        infoHashHex = directHash,
                        displayName = null,
                        trackers = emptyList(),
                    ),
                )
            }
        }

        if (trimmed.regionMatches(0, "magnet:", 0, "magnet:".length, ignoreCase = true)) {
            return parseMagnet(trimmed)
        }

        if (trimmed.regionMatches(0, "http://", 0, "http://".length, ignoreCase = true) ||
            trimmed.regionMatches(0, "https://", 0, "https://".length, ignoreCase = true)
        ) {
            return parseTorrentUrl(trimmed)
        }

        return TorrentParseResult.Invalid(
            "El enlace debe comenzar con magnet:? o ser una URL http(s) de un archivo .torrent.",
        )
    }

    private fun parseMagnet(rawUri: String): TorrentParseResult {
        val queryIndex = rawUri.indexOf('?')
        if (queryIndex < 0 || queryIndex == rawUri.lastIndex) {
            return TorrentParseResult.Invalid("El enlace magnet está incompleto.")
        }
        val query = rawUri.substring(queryIndex + 1)
        val params = query.split('&')

        var infoHashHex: String? = null
        var displayName: String? = null
        var preferredFileIndex: Int? = null
        val trackers = mutableListOf<String>()

        for (pair in params) {
            if (pair.isBlank()) continue
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val key = pair.substring(0, eqIdx).trim().lowercase(Locale.ROOT)
            val rawValue = pair.substring(eqIdx + 1).trim()
            val decodedValue = decodeQueryComponent(rawValue)

            when (key) {
                "xt" -> {
                    val lowerVal = decodedValue.lowercase(Locale.ROOT)
                    if (lowerVal.startsWith("urn:btih:")) {
                        val candidate = decodedValue.substring("urn:btih:".length).trim()
                        val normalized = normalizeInfoHashToHex(candidate)
                        if (normalized != null) {
                            infoHashHex = normalized
                        }
                    } else if (lowerVal.startsWith("urn:btmh:1220")) {
                        val v2Hash = decodedValue.substring("urn:btmh:1220".length).trim()
                        if (HEX_64_REGEX.matches(v2Hash) && infoHashHex == null) {
                            infoHashHex = v2Hash.lowercase(Locale.ROOT)
                        }
                    }
                }

                "dn" -> {
                    if (decodedValue.isNotBlank() && displayName == null) {
                        displayName = decodedValue.trim()
                    }
                }

                "tr" -> {
                    if (decodedValue.isNotBlank()) {
                        trackers.add(decodedValue.trim())
                    }
                }

                "so" -> {
                    val idx = decodedValue.toIntOrNull()
                    if (idx != null && idx >= 0) {
                        preferredFileIndex = idx
                    }
                }
            }
        }

        val resolvedHash = infoHashHex
            ?: return TorrentParseResult.Invalid(
                "El enlace magnet no contiene un infoHash válido (xt=urn:btih:…).",
            )

        return TorrentParseResult.Valid(
            TorrentInput.Magnet(
                rawUri = rawUri,
                infoHashHex = resolvedHash,
                displayName = displayName,
                trackers = trackers.distinct(),
                preferredFileIndex = preferredFileIndex,
            ),
        )
    }

    private fun parseTorrentUrl(rawUrl: String): TorrentParseResult {
        if (rawUrl.any { it.isWhitespace() }) {
            return TorrentParseResult.Invalid("La URL .torrent no puede contener espacios.")
        }
        val parsed = try {
            URL(rawUrl)
        } catch (_: Exception) {
            return TorrentParseResult.Invalid("La URL .torrent no tiene un formato válido.")
        }
        val protocol = parsed.protocol?.lowercase(Locale.ROOT)
        if ((protocol != "http" && protocol != "https") || parsed.host.isNullOrBlank()) {
            return TorrentParseResult.Invalid("La URL debe incluir un servidor http:// o https:// válido.")
        }

        val lastSegment = parsed.path
            .substringAfterLast('/')
            .takeIf { it.isNotBlank() }
            ?.let(::decodeQueryComponent)
            ?.removeSuffix(".torrent")
            ?.takeIf { it.isNotBlank() }

        return TorrentParseResult.Valid(
            TorrentInput.TorrentUrl(
                url = rawUrl,
                displayName = lastSegment,
            ),
        )
    }

    private fun decodeQueryComponent(raw: String): String {
        return try {
            URLDecoder.decode(raw, StandardCharsets.UTF_8.name())
        } catch (_: Exception) {
            raw
        }
    }

    private fun decodeBase32(input: String): ByteArray? {
        val clean = input.uppercase(Locale.ROOT)
        val output = ByteArray((clean.length * 5) / 8)
        var buffer = 0
        var bitsLeft = 0
        var outIndex = 0
        for (ch in clean) {
            val value = when (ch) {
                in 'A'..'Z' -> ch - 'A'
                in '2'..'7' -> (ch - '2') + 26
                else -> return null
            }
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                if (outIndex < output.size) {
                    output[outIndex++] = ((buffer shr bitsLeft) and 0xFF).toByte()
                }
            }
        }
        return if (outIndex == output.size) output else null
    }
}

object TorrentFileSelector {

    private val SUPPORTED_VIDEO_EXTENSIONS = setOf(
        "mp4",
        "mkv",
        "webm",
        "m4v",
        "avi",
        "ts",
        "m2ts",
        "mov",
        "mpeg",
        "mpg",
        "flv",
        "wmv",
        "3gp",
    )

    private const val MIN_SIGNIFICANT_VIDEO_BYTES = 5L * 1024L * 1024L // 5 MB
    private const val MULTI_CANDIDATE_MIN_BYTES = 50L * 1024L * 1024L // 50 MB
    private const val DOMINANT_MAIN_VIDEO_RATIO = 0.75
    private const val SUBSTANTIAL_SECONDARY_RATIO = 0.20

    fun isSupportedVideoFile(fileNameOrPath: String): Boolean {
        val ext = fileNameOrPath
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .substringAfterLast('.', "")
            .lowercase(Locale.ROOT)
        return ext in SUPPORTED_VIDEO_EXTENSIONS
    }

    private fun isLikelySampleOrExtra(file: TorrentVideoFile): Boolean {
        val normalized = file.path.lowercase(Locale.ROOT)
        return normalized.contains("sample") ||
            normalized.contains("trailer") ||
            normalized.contains("rarbg.com")
    }

    /**
     * Selecciona el archivo de video a reproducir:
     * - Si no hay archivos de video compatibles -> [TorrentFileSelectionResult.NoSupportedVideo].
     * - Si hay un único archivo principal (o un video principal claramente dominante frente a
     *   clips pequeños/sample) -> [TorrentFileSelectionResult.AutoSelected].
     * - Si hay varios videos candidatos reales (p. ej. temporada con múltiples episodios o
     *   colección de películas) -> [TorrentFileSelectionResult.RequiresUserChoice] ordenado de
     *   forma natural para el diálogo D-Pad.
     */
    fun selectVideoFile(
        files: List<TorrentVideoFile>,
        preferredFileIndex: Int? = null,
    ): TorrentFileSelectionResult {
        val videoFiles = files
            .filter { it.sizeBytes > 0L && isSupportedVideoFile(it.name.ifBlank { it.path }) }

        if (videoFiles.isEmpty()) {
            return TorrentFileSelectionResult.NoSupportedVideo
        }

        if (preferredFileIndex != null) {
            val preferred = videoFiles.firstOrNull { it.index == preferredFileIndex }
            if (preferred != null) {
                return TorrentFileSelectionResult.AutoSelected(preferred)
            }
        }

        if (videoFiles.size == 1) {
            return TorrentFileSelectionResult.AutoSelected(videoFiles.first())
        }

        val sortedBySizeDesc = videoFiles.sortedByDescending { it.sizeBytes }
        val largest = sortedBySizeDesc.first()

        // Filtrar muestras o clips diminutos cuando existe un video grande real
        val nonSampleVideos = sortedBySizeDesc.filterNot { candidate ->
            candidate.index != largest.index &&
                (isLikelySampleOrExtra(candidate) ||
                    (largest.sizeBytes >= MULTI_CANDIDATE_MIN_BYTES && candidate.sizeBytes < MIN_SIGNIFICANT_VIDEO_BYTES))
        }

        if (nonSampleVideos.size <= 1) {
            return TorrentFileSelectionResult.AutoSelected(largest)
        }

        val totalBytes = nonSampleVideos.sumOf { it.sizeBytes }.coerceAtLeast(1L)
        val largestShare = largest.sizeBytes.toDouble() / totalBytes.toDouble()
        val secondLargest = nonSampleVideos[1]
        val secondRatioToLargest = secondLargest.sizeBytes.toDouble() / largest.sizeBytes.toDouble()

        val isSingleDominantVideo =
            largestShare >= DOMINANT_MAIN_VIDEO_RATIO &&
                (secondLargest.sizeBytes < MULTI_CANDIDATE_MIN_BYTES || secondRatioToLargest < SUBSTANTIAL_SECONDARY_RATIO)

        return if (isSingleDominantVideo) {
            TorrentFileSelectionResult.AutoSelected(largest)
        } else {
            val orderedForDisplay = nonSampleVideos.sortedWith(
                compareBy<TorrentVideoFile> { it.name.lowercase(Locale.ROOT) }
                    .thenByDescending { it.sizeBytes },
            )
            TorrentFileSelectionResult.RequiresUserChoice(orderedForDisplay)
        }
    }
}

object TorrentErrorMapper {

    fun messageFor(type: TorrentErrorType): String = when (type) {
        TorrentErrorType.NO_NETWORK ->
            "Sin conexión a internet. Verifica tu red e intenta de nuevo."
        TorrentErrorType.INSUFFICIENT_STORAGE ->
            "Espacio de almacenamiento insuficiente para reproducir este torrent."
        TorrentErrorType.LOW_MEMORY ->
            "Memoria insuficiente en el dispositivo para reproducir este torrent."
        TorrentErrorType.NO_PEERS ->
            "No se encontraron pares disponibles para este torrent."
        TorrentErrorType.UNSUPPORTED_FILE ->
            "Este torrent no contiene un archivo de video compatible."
        TorrentErrorType.INVALID_SOURCE ->
            "El enlace magnet o la URL .torrent no es válido."
        TorrentErrorType.TORRENT_DOWNLOAD_FAILED ->
            "No se pudo descargar el archivo .torrent desde la URL indicada."
        TorrentErrorType.SEEK_TIMEOUT ->
            "Tiempo de espera agotado al descargar ese tramo del video. Intenta de nuevo."
        TorrentErrorType.NATIVE_ENGINE_ERROR ->
            "No se pudo iniciar el motor de torrents en este dispositivo."
        TorrentErrorType.UNKNOWN ->
            "Ocurrió un error al reproducir el torrent. Intenta nuevamente."
    }

    fun mapThrowable(error: Throwable): Pair<TorrentErrorType, String> {
        val message = error.message.orEmpty().lowercase(Locale.ROOT)
        val type = when {
            error is TorrentSeekTimeoutException -> TorrentErrorType.SEEK_TIMEOUT
            error is OutOfMemoryError -> TorrentErrorType.LOW_MEMORY
            error is UnsatisfiedLinkError -> TorrentErrorType.NATIVE_ENGINE_ERROR
            error is java.net.UnknownHostException ||
                error is java.net.ConnectException ||
                error is java.net.NoRouteToHostException -> TorrentErrorType.NO_NETWORK
            message.contains("enospc") ||
                message.contains("no space left") ||
                message.contains("disk full") -> TorrentErrorType.INSUFFICIENT_STORAGE
            message.contains("unknownhost") ||
                message.contains("network is unreachable") ||
                message.contains("no route to host") -> TorrentErrorType.NO_NETWORK
            else -> TorrentErrorType.UNKNOWN
        }
        return type to messageFor(type)
    }

    fun formatSpeedBytesPerSec(bytesPerSec: Long): String {
        val safe = bytesPerSec.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", safe / (1024.0 * 1024.0))
            safe >= 1024L -> String.format(Locale.US, "%.0f KB/s", safe / 1024.0)
            else -> "$safe B/s"
        }
    }

    fun formatFileSizeBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L ->
                String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L ->
                String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L ->
                String.format(Locale.US, "%.0f KB", safe / 1024.0)
            else -> "$safe B"
        }
    }
}

class TorrentSeekTimeoutException(
    message: String = TorrentErrorMapper.messageFor(TorrentErrorType.SEEK_TIMEOUT),
) : java.io.IOException(message)
