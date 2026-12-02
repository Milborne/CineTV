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
        val dhtNodes: List<String> = emptyList(),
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
    NETWORK_LOST,
    WIFI_ONLY_BLOCKED,
    INSUFFICIENT_STORAGE,
    LOW_MEMORY,
    NO_PEERS,
    NO_SOURCES_TIMEOUT,
    METADATA_TIMEOUT,
    TRACKERS_FAILED,
    DOWNLOAD_STALLED,
    NO_DIRECT_VIDEO,
    UNSUPPORTED_FILE,
    INVALID_SOURCE,
    TORRENT_DOWNLOAD_FAILED,
    SEEK_TIMEOUT,
    NATIVE_ENGINE_ERROR,
    UNKNOWN,
}

sealed interface TorrentPlayableSelectionOutcome {
    data class Selected(val file: TorrentVideoFile) : TorrentPlayableSelectionOutcome

    data class NoDirectVideo(
        val hasArchivesOrDiscStructure: Boolean,
        val reason: String,
    ) : TorrentPlayableSelectionOutcome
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
        val dhtNodes = mutableListOf<String>()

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
                    sanitizeTrackerUrl(decodedValue)?.let { trackers.add(it) }
                }

                "x.dht", "dht" -> {
                    sanitizeDhtNode(decodedValue)?.let { dhtNodes.add(it) }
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
                dhtNodes = dhtNodes.distinct(),
            ),
        )
    }

    /**
     * Limpia y valida una URL de tracker (descarta esquemas no soportados, espacios o caracteres
     * de control que podrían hacer fallar al parser nativo de magnets).
     */
    fun sanitizeTrackerUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val withoutPrefix = if (trimmed.startsWith("tracker:", ignoreCase = true)) {
            trimmed.substring("tracker:".length).trim()
        } else {
            trimmed
        }
        if (withoutPrefix.isEmpty() || withoutPrefix.length > 512) return null
        if (withoutPrefix.any { it.isWhitespace() || it.isISOControl() }) return null
        val lower = withoutPrefix.lowercase(Locale.ROOT)
        val schemePrefix = when {
            lower.startsWith("udp://") -> "udp://"
            lower.startsWith("http://") -> "http://"
            lower.startsWith("https://") -> "https://"
            lower.startsWith("ws://") -> "ws://"
            lower.startsWith("wss://") -> "wss://"
            else -> return null
        }
        val authority = withoutPrefix.substring(schemePrefix.length).substringBefore('/').substringBefore('?')
        val host = authority.substringBefore(':').trim()
        if (host.isEmpty() || host.contains('@')) return null
        return withoutPrefix
    }

    fun sanitizeDhtNode(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val withoutPrefix = if (trimmed.startsWith("dht:", ignoreCase = true)) {
            trimmed.substring("dht:".length).trim()
        } else {
            trimmed
        }
        if (withoutPrefix.isEmpty() || withoutPrefix.length > 255) return null
        if (withoutPrefix.any { it.isWhitespace() || it.isISOControl() }) return null
        val lastColon = withoutPrefix.lastIndexOf(':')
        if (lastColon <= 0 || lastColon == withoutPrefix.lastIndex) return null
        val host = withoutPrefix.substring(0, lastColon).trim()
        val port = withoutPrefix.substring(lastColon + 1).toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        return "$host:$port"
    }

    /**
     * Reconstruye un enlace magnet canónico y limpio (`xt`, `dn`, `tr`) combinando siempre los
     * trackers del magnet con [fallbackTrackers] deduplicados para entregar a `libtorrent.parse_magnet_uri`.
     */
    fun buildCanonicalMagnetUri(
        magnet: TorrentInput.Magnet,
        fallbackTrackers: List<String> = TorrentTrackerMerger.FALLBACK_PUBLIC_UDP_TRACKERS,
    ): String {
        val cleanHash = magnet.infoHashHex.trim().lowercase(Locale.ROOT)
        val xtPart = if (cleanHash.length == 64 && HEX_64_REGEX.matches(cleanHash)) {
            "xt=urn:btmh:1220$cleanHash"
        } else {
            "xt=urn:btih:$cleanHash"
        }
        val parts = mutableListOf(xtPart)
        val cleanName = magnet.displayName
            ?.trim()
            ?.filterNot { it.isISOControl() }
            ?.take(200)
            ?.takeIf { it.isNotEmpty() }
        if (cleanName != null) {
            parts.add("dn=${URLEncoder.encode(cleanName, StandardCharsets.UTF_8.name())}")
        }
        val validTrackers = TorrentTrackerMerger.mergeTrackers(
            primaryTrackers = magnet.trackers,
            fallbackTrackers = fallbackTrackers,
        )
        validTrackers.forEach { tracker ->
            parts.add("tr=${URLEncoder.encode(tracker, StandardCharsets.UTF_8.name())}")
        }
        return "magnet:?${parts.joinToString("&")}"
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

/**
 * Combina siempre los trackers propios del magnet/addon Stremio con una lista de respaldo de
 * trackers públicos UDP estables, saneados y deduplicados.
 */
object TorrentTrackerMerger {

    val FALLBACK_PUBLIC_UDP_TRACKERS: List<String> = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.tracker.cl:1337/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://open.stealth.si:80/announce",
    )

    fun mergeTrackers(
        primaryTrackers: List<String>,
        fallbackTrackers: List<String> = FALLBACK_PUBLIC_UDP_TRACKERS,
    ): List<String> {
        val result = ArrayList<String>(primaryTrackers.size + fallbackTrackers.size)
        val seenKeys = LinkedHashSet<String>()
        for (raw in primaryTrackers) {
            val clean = TorrentSourceParser.sanitizeTrackerUrl(raw) ?: continue
            val key = normalizeDedupeKey(clean)
            if (seenKeys.add(key)) {
                result.add(clean)
            }
        }
        for (raw in fallbackTrackers) {
            val clean = TorrentSourceParser.sanitizeTrackerUrl(raw) ?: continue
            val key = normalizeDedupeKey(clean)
            if (seenKeys.add(key)) {
                result.add(clean)
            }
        }
        return result
    }

    fun extractTrackerHost(trackerUrl: String): String {
        val clean = trackerUrl.trim()
        val afterScheme = clean.substringAfter("://", clean)
        val authority = afterScheme.substringBefore('/').substringBefore('?')
        return authority.ifBlank { clean.take(40) }
    }

    private fun normalizeDedupeKey(cleanUrl: String): String {
        return cleanUrl.trim().trimEnd('/').lowercase(Locale.ROOT)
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

    private val ARCHIVE_OR_DISC_EXTENSIONS = setOf(
        "rar",
        "zip",
        "7z",
        "tar",
        "gz",
        "bz2",
        "xz",
        "iso",
        "img",
        "bin",
        "cue",
        "mdf",
        "mds",
        "nrg",
        "ifo",
        "bup",
        "vob",
    )

    private val NON_VIDEO_IGNORED_EXTENSIONS = setOf(
        "exe",
        "msi",
        "apk",
        "bat",
        "cmd",
        "sh",
        "nfo",
        "txt",
        "md",
        "jpg",
        "jpeg",
        "png",
        "gif",
        "webp",
        "bmp",
        "srt",
        "ass",
        "ssa",
        "sub",
        "idx",
        "vtt",
        "sup",
        "sfv",
        "par",
        "par2",
        "m3u",
        "url",
        "lnk",
        "pdf",
    )

    private val SPLIT_RAR_EXT_REGEX = Regex("^r\\d{2,3}$")
    private val DISC_STRUCTURE_SEGMENTS = setOf("bdmv", "video_ts", "certificate", "audio_ts")

    private const val MIN_SIGNIFICANT_VIDEO_BYTES = 5L * 1024L * 1024L // 5 MB
    private const val MULTI_CANDIDATE_MIN_BYTES = 50L * 1024L * 1024L // 50 MB
    private const val DOMINANT_MAIN_VIDEO_RATIO = 0.75
    private const val SUBSTANTIAL_SECONDARY_RATIO = 0.20

    private fun extractExtension(fileNameOrPath: String): String {
        val fileName = fileNameOrPath
            .substringAfterLast('/')
            .substringAfterLast('\\')
        return if (fileName.contains('.')) {
            fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        } else {
            ""
        }
    }

    fun isDiscStructurePath(fileNameOrPath: String): Boolean {
        val segments = fileNameOrPath
            .replace('\\', '/')
            .split('/')
            .map { it.trim().lowercase(Locale.ROOT) }
        return segments.any { it in DISC_STRUCTURE_SEGMENTS }
    }

    fun isArchiveOrDiscFile(fileNameOrPath: String): Boolean {
        if (isDiscStructurePath(fileNameOrPath)) return true
        val ext = extractExtension(fileNameOrPath)
        return ext in ARCHIVE_OR_DISC_EXTENSIONS || SPLIT_RAR_EXT_REGEX.matches(ext)
    }

    fun isSupportedVideoFile(fileNameOrPath: String): Boolean {
        if (isDiscStructurePath(fileNameOrPath)) return false
        val ext = extractExtension(fileNameOrPath)
        if (ext.isEmpty()) return false
        if (ext in ARCHIVE_OR_DISC_EXTENSIONS ||
            ext in NON_VIDEO_IGNORED_EXTENSIONS ||
            SPLIT_RAR_EXT_REGEX.matches(ext)
        ) {
            return false
        }
        return ext in SUPPORTED_VIDEO_EXTENSIONS
    }

    fun isSampleOrExtraFile(file: TorrentVideoFile): Boolean {
        val normalizedPath = file.path.replace('\\', '/').lowercase(Locale.ROOT)
        val normalizedName = file.name.lowercase(Locale.ROOT)
        return normalizedPath.contains("sample") ||
            normalizedName.contains("sample") ||
            normalizedPath.contains("trailer") ||
            normalizedName.contains("trailer") ||
            normalizedPath.contains("rarbg.com") ||
            normalizedName.contains("rarbg.com")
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
        val videoFiles = files.filter { file ->
            file.sizeBytes > 0L &&
                isSupportedVideoFile(file.path.ifBlank { file.name }) &&
                !isSampleOrExtraFile(file)
        }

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

        // Filtrar clips diminutos cuando existe un video grande real
        val significantVideos = sortedBySizeDesc.filterNot { candidate ->
            candidate.index != largest.index &&
                largest.sizeBytes >= MULTI_CANDIDATE_MIN_BYTES &&
                candidate.sizeBytes < MIN_SIGNIFICANT_VIDEO_BYTES
        }

        if (significantVideos.size <= 1) {
            return TorrentFileSelectionResult.AutoSelected(largest)
        }

        val totalBytes = significantVideos.sumOf { it.sizeBytes }.coerceAtLeast(1L)
        val largestShare = largest.sizeBytes.toDouble() / totalBytes.toDouble()
        val secondLargest = significantVideos[1]
        val secondRatioToLargest = secondLargest.sizeBytes.toDouble() / largest.sizeBytes.toDouble()

        val isSingleDominantVideo =
            largestShare >= DOMINANT_MAIN_VIDEO_RATIO &&
                (secondLargest.sizeBytes < MULTI_CANDIDATE_MIN_BYTES || secondRatioToLargest < SUBSTANTIAL_SECONDARY_RATIO)

        return if (isSingleDominantVideo) {
            TorrentFileSelectionResult.AutoSelected(largest)
        } else {
            val orderedForDisplay = significantVideos.sortedWith(
                compareBy<TorrentVideoFile> { it.name.lowercase(Locale.ROOT) }
                    .thenByDescending { it.sizeBytes },
            )
            TorrentFileSelectionResult.RequiresUserChoice(orderedForDisplay)
        }
    }

    /**
     * Selección automática para streaming directo (Paso 7E):
     * - Ignora archivos no-video, comprimidos (rar/zip/7z/iso/img), estructuras de disco
     *   (BDMV/VIDEO_TS) y archivos "sample" (incluso si [preferredFileIndex] apunta a ellos).
     * - Si no queda ningún archivo de video directo reproducible, devuelve
     *   [TorrentPlayableSelectionOutcome.NoDirectVideo] indicando si contenía archivos
     *   comprimidos o imagen de disco.
     */
    fun selectPlayableVideoOutcome(
        files: List<TorrentVideoFile>,
        preferredFileIndex: Int? = null,
    ): TorrentPlayableSelectionOutcome {
        if (files.isEmpty()) {
            return TorrentPlayableSelectionOutcome.NoDirectVideo(
                hasArchivesOrDiscStructure = false,
                reason = "empty_file_list",
            )
        }

        val hasArchivesOrDisc = files.any { file ->
            isArchiveOrDiscFile(file.path.ifBlank { file.name })
        }

        val directPlayableVideos = files.filter { file ->
            file.sizeBytes > 0L &&
                isSupportedVideoFile(file.path.ifBlank { file.name }) &&
                !isSampleOrExtraFile(file)
        }

        if (directPlayableVideos.isEmpty()) {
            val reason = when {
                files.any { isDiscStructurePath(it.path.ifBlank { it.name }) } -> "disc_bdmv_or_video_ts"
                hasArchivesOrDisc -> "archive_or_iso"
                files.any { isSampleOrExtraFile(it) } -> "only_sample_files"
                else -> "no_supported_video"
            }
            return TorrentPlayableSelectionOutcome.NoDirectVideo(
                hasArchivesOrDiscStructure = hasArchivesOrDisc,
                reason = reason,
            )
        }

        if (preferredFileIndex != null) {
            val preferred = directPlayableVideos.firstOrNull { it.index == preferredFileIndex }
            if (preferred != null) {
                return TorrentPlayableSelectionOutcome.Selected(preferred)
            }
        }

        val largest = directPlayableVideos.maxByOrNull { it.sizeBytes }
            ?: return TorrentPlayableSelectionOutcome.NoDirectVideo(
                hasArchivesOrDiscStructure = hasArchivesOrDisc,
                reason = "no_supported_video",
            )
        return TorrentPlayableSelectionOutcome.Selected(largest)
    }

    fun selectPlayableVideoFile(
        files: List<TorrentVideoFile>,
        preferredFileIndex: Int? = null,
    ): TorrentVideoFile? {
        return when (val outcome = selectPlayableVideoOutcome(files, preferredFileIndex)) {
            is TorrentPlayableSelectionOutcome.Selected -> outcome.file
            is TorrentPlayableSelectionOutcome.NoDirectVideo -> null
        }
    }

    /**
     * Genera una máscara de prioridades donde todos los archivos no seleccionados quedan en 0
     * (no descargar) y únicamente [selectedFileIndex] recibe prioridad activa (1).
     */
    fun buildFilePriorityMask(
        totalFiles: Int,
        selectedFileIndex: Int,
    ): IntArray {
        val safeTotal = totalFiles.coerceAtLeast(0)
        return IntArray(safeTotal) { idx -> if (idx == selectedFileIndex) 1 else 0 }
    }
}

/**
 * Planificador determinista y testeable de prioridades de piezas para streaming secuencial:
 * - Al iniciar, prioriza los primeros ~8 MB y los últimos ~4 MB del archivo seleccionado
 *   (átomo `moov` de MP4 al final, `Cues` de MKV e índices de AVI/TS).
 * - Al hacer seek, eleva con máxima prioridad y deadlines más cortos las piezas del destino
 *   y mantiene la ventana secuencial hacia adelante.
 */
data class TorrentPiecePriorityPlan(
    val headPieces: IntRange,
    val tailPieces: IntRange,
    val urgentPieces: IntRange,
    val windowPieces: IntRange,
    val pieceDeadlinesMs: Map<Int, Int>,
)

object TorrentPiecePriorityPlanner {
    const val HEAD_PRIORITY_BYTES: Long = 8L * 1024L * 1024L // ~8 MB
    const val TAIL_PRIORITY_BYTES: Long = 4L * 1024L * 1024L // ~4 MB
    const val DEADLINE_STEP_MS: Int = 1_000
    const val TAIL_INITIAL_DEADLINE_BASE_MS: Int = 3_000
    private const val MAX_URGENT_DEADLINE_PIECES: Int = 4
    private const val MAX_TAIL_DEADLINE_PIECES: Int = 2

    fun planForPlaybackPosition(
        firstPieceIndex: Int,
        lastPieceIndex: Int,
        pieceLengthBytes: Int,
        targetPieceIndex: Int,
        readAheadWindowBytes: Long,
        headPriorityBytes: Long = HEAD_PRIORITY_BYTES,
        tailPriorityBytes: Long = TAIL_PRIORITY_BYTES,
        includeInitialHeadAndTail: Boolean = true,
    ): TorrentPiecePriorityPlan {
        val safeFirst = firstPieceIndex.coerceAtLeast(0)
        val safeLast = lastPieceIndex.coerceAtLeast(safeFirst)
        val safePieceLen = pieceLengthBytes.coerceAtLeast(16 * 1024).toLong()
        val clampedTarget = targetPieceIndex.coerceIn(safeFirst, safeLast)

        val headPieceCount = kotlin.math.ceil(headPriorityBytes.toDouble() / safePieceLen.toDouble())
            .toInt()
            .coerceAtLeast(1)
        val tailPieceCount = kotlin.math.ceil(tailPriorityBytes.toDouble() / safePieceLen.toDouble())
            .toInt()
            .coerceAtLeast(1)
        val windowPieceCount = kotlin.math.ceil(readAheadWindowBytes.toDouble() / safePieceLen.toDouble())
            .toInt()
            .coerceAtLeast(headPieceCount)

        val headEnd = (safeFirst + headPieceCount - 1).coerceAtMost(safeLast)
        val headRange = safeFirst..headEnd

        val tailStart = (safeLast - tailPieceCount + 1).coerceAtLeast(safeFirst)
        val tailRange = tailStart..safeLast

        val urgentEnd = (clampedTarget + headPieceCount - 1).coerceAtMost(safeLast)
        val urgentRange = clampedTarget..urgentEnd

        val windowEnd = (clampedTarget + windowPieceCount - 1).coerceAtMost(safeLast)
        val windowRange = clampedTarget..windowEnd

        val deadlines = linkedMapOf<Int, Int>()
        // 1. Plazos escalonados realistas en las piezas más urgentes (evita modo pánico en WiFi lenta).
        var currentDeadline = 0
        var urgentCount = 0
        for (p in urgentRange) {
            if (urgentCount >= MAX_URGENT_DEADLINE_PIECES) break
            deadlines[p] = currentDeadline
            currentDeadline += DEADLINE_STEP_MS
            urgentCount++
        }

        // 2. Cola (~4 MB, priorizando últimas piezas de índice moov/Cues) al iniciar.
        if (includeInitialHeadAndTail) {
            var tailDeadline = TAIL_INITIAL_DEADLINE_BASE_MS
            var tailCount = 0
            for (p in tailRange.reversed()) {
                if (tailCount >= MAX_TAIL_DEADLINE_PIECES) break
                if (p !in deadlines) {
                    deadlines[p] = tailDeadline
                    tailDeadline += DEADLINE_STEP_MS
                    tailCount++
                }
            }
            // Incluir el inicio de tailRange si es pequeño (p. ej. 2 piezas) para que el plan
            // siga cubriendo los extremos críticos del contenedor.
            if (tailRange.first !in deadlines && tailRange.count() <= MAX_TAIL_DEADLINE_PIECES + 2) {
                deadlines[tailRange.first] = tailDeadline
            }
            var headDeadline = TAIL_INITIAL_DEADLINE_BASE_MS
            var headCount = 0
            for (p in headRange) {
                if (headCount >= MAX_URGENT_DEADLINE_PIECES) break
                if (p !in deadlines) {
                    deadlines[p] = headDeadline
                    headDeadline += DEADLINE_STEP_MS
                    headCount++
                }
            }
        }

        return TorrentPiecePriorityPlan(
            headPieces = headRange,
            tailPieces = tailRange,
            urgentPieces = urgentRange,
            windowPieces = windowRange,
            pieceDeadlinesMs = deadlines,
        )
    }
}

object TorrentErrorMapper {

    fun messageFor(type: TorrentErrorType): String = when (type) {
        TorrentErrorType.NO_NETWORK ->
            "Sin conexión a internet. Verifica tu red e intenta de nuevo."
        TorrentErrorType.NETWORK_LOST ->
            "Se perdió la conexión de red durante la descarga."
        TorrentErrorType.WIFI_ONLY_BLOCKED ->
            "La opción «Solo Wi-Fi» está activada. Conéctate a Wi-Fi o Ethernet, o desactívala en Configuración > Torrents."
        TorrentErrorType.INSUFFICIENT_STORAGE ->
            "Espacio de almacenamiento insuficiente para reproducir este torrent."
        TorrentErrorType.LOW_MEMORY ->
            "Memoria insuficiente en el dispositivo para reproducir este torrent."
        TorrentErrorType.NO_PEERS ->
            "No se encontraron pares disponibles para este torrent."
        TorrentErrorType.NO_SOURCES_TIMEOUT ->
            "Sin fuentes disponibles"
        TorrentErrorType.METADATA_TIMEOUT ->
            "No se pudo obtener la información del torrent (tiempo agotado)"
        TorrentErrorType.TRACKERS_FAILED ->
            "Ningún tracker respondió y DHT no encontró nodos."
        TorrentErrorType.DOWNLOAD_STALLED ->
            "La descarga se detuvo"
        TorrentErrorType.NO_DIRECT_VIDEO ->
            "Este torrent no contiene un video directo"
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

    fun engineFailureMessage(shortReason: String): String {
        val clean = shortReason.trim().ifBlank { "error interno inesperado" }
        return "El motor de torrents falló: $clean"
    }

    fun shortReasonForThrowable(error: Throwable): String = when (error) {
        is UnsatisfiedLinkError -> "librería nativa no compatible"
        is ExceptionInInitializerError -> "error de inicialización nativa"
        is LinkageError -> "error de enlace nativo"
        is OutOfMemoryError -> "memoria insuficiente"
        is IllegalArgumentException -> "enlace magnet o parámetros inválidos"
        is SecurityException -> "permiso denegado"
        is java.io.IOException -> {
            val msg = error.message.orEmpty().lowercase(Locale.ROOT)
            when {
                msg.contains("enospc") || msg.contains("no space") || msg.contains("disk full") ->
                    "sin espacio en disco"
                msg.contains("read-only") || msg.contains("permission") || msg.contains("escribir") ->
                    "almacenamiento temporal no escribible"
                else -> "error de almacenamiento o red"
            }
        }
        else -> error::class.java.simpleName.takeIf { it.isNotBlank() } ?: "error interno"
    }

    fun mapThrowable(error: Throwable): Pair<TorrentErrorType, String> {
        val message = error.message.orEmpty().lowercase(Locale.ROOT)
        return when {
            error is TorrentSeekTimeoutException ->
                TorrentErrorType.SEEK_TIMEOUT to messageFor(TorrentErrorType.SEEK_TIMEOUT)
            error is OutOfMemoryError ->
                TorrentErrorType.LOW_MEMORY to messageFor(TorrentErrorType.LOW_MEMORY)
            error is UnsatisfiedLinkError || error is ExceptionInInitializerError || error is LinkageError ->
                TorrentErrorType.NATIVE_ENGINE_ERROR to engineFailureMessage(shortReasonForThrowable(error))
            error is java.net.UnknownHostException ||
                error is java.net.ConnectException ||
                error is java.net.NoRouteToHostException ->
                TorrentErrorType.NO_NETWORK to messageFor(TorrentErrorType.NO_NETWORK)
            message.contains("enospc") ||
                message.contains("no space left") ||
                message.contains("disk full") ->
                TorrentErrorType.INSUFFICIENT_STORAGE to messageFor(TorrentErrorType.INSUFFICIENT_STORAGE)
            message.contains("unknownhost") ||
                message.contains("network is unreachable") ||
                message.contains("no route to host") ->
                TorrentErrorType.NO_NETWORK to messageFor(TorrentErrorType.NO_NETWORK)
            else ->
                TorrentErrorType.UNKNOWN to engineFailureMessage(shortReasonForThrowable(error))
        }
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
