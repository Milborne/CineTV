package com.example.data.streams

import com.example.data.catalog.CatalogMediaType
import com.example.data.settings.PreferredQuality
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

object StreamSourceParser {

    const val MAX_TOTAL_STREAMS: Int = 200
    const val SUSPICIOUS_MOVIE_4K_MIN_BYTES: Long = 1L * 1024L * 1024L * 1024L // 1 GB
    const val SUSPICIOUS_MOVIE_1080P_MIN_BYTES: Long = 400L * 1024L * 1024L   // 400 MB

    private val REGEX_4K = Regex("""(?i)(?:^|[^a-z0-9])(2160p|4k|uhd)(?:$|[^a-z0-9])""")
    private val REGEX_1080P = Regex("""(?i)(?:^|[^a-z0-9])(1080p|fhd)(?:$|[^a-z0-9])""")
    private val REGEX_720P = Regex("""(?i)(?:^|[^a-z0-9])(720p)(?:$|[^a-z0-9])""")
    private val REGEX_480P = Regex("""(?i)(?:^|[^a-z0-9])(480p)(?:$|[^a-z0-9])""")

    // Patrones de seeders en texto (emojis de persona/planta/flecha, etiquetas explícitas y "S: N")
    private val REGEX_SEEDERS_EMOJI = Regex("""(?:👤|👥|🌱|⬆|🔼)\uFE0F?\s*(\d{1,3}(?:,\d{3})+|\d+)""")
    private val REGEX_SEEDERS_LABEL_PREFIX = Regex(
        """(?iu)(?:^|[^\p{L}\p{Nd}])(?:seeders?|seeds|semillas)\s*[:=]\s*(\d{1,3}(?:,\d{3})+|\d+)(?=$|[^\p{L}\p{Nd}])""",
    )
    private val REGEX_SEEDERS_LABEL_SUFFIX = Regex(
        """(?iu)(?:^|[^\p{L}\p{Nd}])(\d{1,3}(?:,\d{3})+|\d+)\s+(?:seeders?|seeds|semillas)(?=$|[^\p{L}\p{Nd}])""",
    )
    private val REGEX_SEEDERS_SHORT_S = Regex(
        """(?iu)(?:^|[^\p{L}\p{Nd}])S\s*:\s*(\d{1,3}(?:,\d{3})+|\d+)(?=$|[^\p{L}\p{Nd}])""",
    )

    private val REGEX_SIZE_TAGGED = Regex(
        """(?iu)(?:(?:💾|📦)\uFE0F?|(?:size|tama[ñn]o)\s*[:=])\s*(\d+(?:[.,]\d+)?)\s*(TB|TiB|GB|GiB|MB|MiB|KB|KiB|B)(?=$|[^\p{L}\p{Nd}])""",
    )
    private val REGEX_SIZE_PLAIN = Regex(
        """(?iu)(?:^|[^\p{L}\p{Nd}])(\d+(?:[.,]\d+)?)\s*(TB|TiB|GB|GiB|MB|MiB)(?=$|[^\p{L}\p{Nd}])""",
    )

    private val REGEX_HEX_INFO_HASH = Regex("^[a-fA-F0-9]{40}$")
    private val REGEX_BASE32_INFO_HASH = Regex("^[A-Za-z2-7]{32}$")

    fun parseStreamsJson(
        rawJson: String,
        addonName: String,
        addonKey: String = addonName,
        addonId: Long = addonKey.toLongOrNull() ?: 0L,
        mediaType: CatalogMediaType = CatalogMediaType.MOVIE,
        maxStreams: Int = MAX_TOTAL_STREAMS,
    ): List<StreamSource> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty() || maxStreams <= 0) return emptyList()

        val root = try {
            JSONObject(trimmed)
        } catch (_: JSONException) {
            return emptyList()
        }

        val streamsArray = root.optJSONArray("streams") ?: return emptyList()
        val results = ArrayList<StreamSource>(minOf(streamsArray.length(), maxStreams))
        val idCounts = HashMap<String, Int>()

        for (index in 0 until streamsArray.length()) {
            if (results.size >= maxStreams) break
            val item = streamsArray.optJSONObject(index) ?: continue
            val parsed = parseSingleStream(
                item = item,
                addonName = addonName,
                addonKey = addonKey,
                addonId = addonId,
                mediaType = mediaType,
                idCounts = idCounts,
            ) ?: continue
            results.add(parsed)
        }

        return results
    }

    private fun parseSingleStream(
        item: JSONObject,
        addonName: String,
        addonKey: String,
        addonId: Long,
        mediaType: CatalogMediaType,
        idCounts: MutableMap<String, Int>,
    ): StreamSource? {
        val rawName = optNonBlankString(item, "name")
        val rawTitle = optNonBlankString(item, "title")
        val rawDescription = optNonBlankString(item, "description")
        val rawUrl = optNonBlankString(item, "url")
        val rawInfoHash = optNonBlankString(item, "infoHash")
        val fileIdx = optNonNegativeInt(item, "fileIdx")

        val behaviorHints = item.optJSONObject("behaviorHints")
        val filename = behaviorHints?.let { optNonBlankString(it, "filename") }
        val hintVideoSize = behaviorHints?.let { optPositiveLong(it, "videoSize") }
        val bingeGroup = behaviorHints?.let { optNonBlankString(it, "bingeGroup") }
        val requestHeaders = parseRequestHeaders(behaviorHints)

        val directUrl = rawUrl?.takeIf { isValidDirectHttpUrl(it) }
        val validInfoHash = rawInfoHash?.takeIf { isValidInfoHash(it) }?.lowercase(Locale.ROOT)

        // Ignorar entradas que únicamente tienen externalUrl o ytId (ni URL HTTP directa ni infoHash válido).
        val kind: StreamSourceKind = when {
            directUrl != null -> StreamSourceKind.DirectUrl(
                url = directUrl,
                headers = requestHeaders,
            )

            validInfoHash != null -> {
                val parsedSources = parseSources(item.optJSONArray("sources"))
                StreamSourceKind.Torrent(
                    infoHash = validInfoHash,
                    fileIdx = fileIdx,
                    trackers = parsedSources.first,
                    filename = filename,
                    dhtNodes = parsedSources.second,
                )
            }

            else -> return null
        }

        val combinedMetadata = listOfNotNull(rawName, rawTitle, rawDescription, filename)
            .joinToString(separator = "\n")

        val quality = extractQuality(combinedMetadata)
        val jsonSeeders = optNonNegativeInt(item, "seeders")
            ?: optNonNegativeInt(item, "seeds")
            ?: behaviorHints?.let { optNonNegativeInt(it, "seeders") ?: optNonNegativeInt(it, "seeds") }
        val textSeeders = extractSeeders(combinedMetadata)
        val seeders = jsonSeeders?.takeIf { it > 0 } ?: textSeeders ?: jsonSeeders

        val sizeBytes = hintVideoSize ?: extractSizeBytes(combinedMetadata)
        val displayTitle = buildDisplayTitle(
            filename = filename,
            rawTitle = rawTitle,
            rawDescription = rawDescription,
            rawName = rawName,
            addonName = addonName,
        )
        val rawDetails = buildRawDetails(
            displayTitle = displayTitle,
            rawTitle = rawTitle,
            rawDescription = rawDescription,
            rawName = rawName,
            addonName = addonName,
        )
        val extractedMetadata = StreamMetadataExtractor.extractAll(combinedMetadata)
        val suspiciousSize = isSuspiciousSize(
            mediaType = mediaType,
            quality = quality,
            sizeBytes = sizeBytes,
        )

        val stableId = buildStableId(
            addonKey = addonKey,
            kind = kind,
            idCounts = idCounts,
        )

        return StreamSource(
            id = stableId,
            addonName = addonName,
            quality = quality,
            title = displayTitle,
            sizeBytes = sizeBytes,
            seeders = seeders,
            kind = kind,
            bingeGroup = bingeGroup,
            addonId = addonId,
            rawDetails = rawDetails,
            languages = extractedMetadata.languages,
            techTags = extractedMetadata.techTags,
            isSuspiciousSize = suspiciousSize,
        )
    }

    fun extractQuality(text: String?): StreamQuality {
        if (text.isNullOrBlank()) return StreamQuality.OTHER
        return when {
            REGEX_4K.containsMatchIn(text) -> StreamQuality.UHD_4K
            REGEX_1080P.containsMatchIn(text) -> StreamQuality.FHD_1080P
            REGEX_720P.containsMatchIn(text) -> StreamQuality.HD_720P
            REGEX_480P.containsMatchIn(text) -> StreamQuality.SD_480P
            else -> StreamQuality.OTHER
        }
    }

    fun extractSeeders(text: String?): Int? {
        if (text.isNullOrBlank()) return null
        val patterns = listOf(
            REGEX_SEEDERS_EMOJI,
            REGEX_SEEDERS_LABEL_PREFIX,
            REGEX_SEEDERS_LABEL_SUFFIX,
            REGEX_SEEDERS_SHORT_S,
        )
        for (regex in patterns) {
            val match = regex.find(text) ?: continue
            val rawDigits = match.groupValues.getOrNull(1)?.replace(",", "") ?: continue
            val parsed = rawDigits.toIntOrNull()?.takeIf { it >= 0 }
            if (parsed != null) return parsed
        }
        return null
    }

    fun extractSizeBytes(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        val match = REGEX_SIZE_TAGGED.find(text) ?: REGEX_SIZE_PLAIN.find(text) ?: return null
        val rawNumber = match.groupValues.getOrNull(1)?.replace(',', '.') ?: return null
        val unit = match.groupValues.getOrNull(2)?.lowercase(Locale.ROOT) ?: return null
        val numericValue = rawNumber.toDoubleOrNull() ?: return null
        if (!numericValue.isFinite() || numericValue <= 0.0) return null

        val multiplier = when (unit) {
            "tb", "tib" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
            "gb", "gib" -> 1024.0 * 1024.0 * 1024.0
            "mb", "mib" -> 1024.0 * 1024.0
            "kb", "kib" -> 1024.0
            "b" -> 1.0
            else -> return null
        }
        val bytes = numericValue * multiplier
        return if (bytes.isFinite() && bytes >= 1.0 && bytes <= Long.MAX_VALUE.toDouble()) {
            bytes.toLong()
        } else {
            null
        }
    }

    /**
     * Marca tamaños improbables únicamente en películas:
     * - 4K por debajo de 1 GB
     * - 1080p por debajo de 400 MB
     * Nunca marca episodios de series.
     */
    fun isSuspiciousSize(
        mediaType: CatalogMediaType,
        quality: StreamQuality,
        sizeBytes: Long?,
    ): Boolean {
        if (mediaType != CatalogMediaType.MOVIE) return false
        if (sizeBytes == null || sizeBytes <= 0L) return false
        return when (quality) {
            StreamQuality.UHD_4K -> sizeBytes < SUSPICIOUS_MOVIE_4K_MIN_BYTES
            StreamQuality.FHD_1080P -> sizeBytes < SUSPICIOUS_MOVIE_1080P_MIN_BYTES
            else -> false
        }
    }

    /**
     * Clasificación de seeders para ordenamiento:
     * 0 = conocidos y positivos (> 0)
     * 1 = desconocidos (`null`, mostrados como "?")
     * 2 = confirmados en 0
     */
    internal fun seedersSortBucket(seeders: Int?): Int = when {
        seeders != null && seeders > 0 -> 0
        seeders == null -> 1
        else -> 2
    }

    /**
     * Ordena las fuentes según:
     * 1. Fuentes compatibles con el dispositivo ANTES que fuentes marcadas como posiblemente incompatibles.
     * 2. Nivel de calidad preferida configurada en Ajustes (Auto / 1080p / 720p).
     * 3. Fuentes normales ANTES que fuentes con tamaño sospechoso.
     * 4. Fuentes DirectUrl ANTES que fuentes Torrent.
     * 5. Seeders: positivos descendente, luego desconocidos (?), luego 0 confirmados.
     * 6. Tamaño en bytes descendente (sin dato al final).
     */
    fun sortSources(
        sources: List<StreamSource>,
        preferredQuality: PreferredQuality,
    ): List<StreamSource> {
        if (sources.size <= 1) return sources
        return sources.sortedWith(
            compareBy<StreamSource> { if (it.isLikelyIncompatible) 1 else 0 }
                .thenBy { qualityRank(it.quality, preferredQuality) }
                .thenBy { if (it.isSuspiciousSize) 1 else 0 }
                .thenBy { if (it.isDirect) 0 else 1 }
                .thenBy { seedersSortBucket(it.seeders) }
                .thenByDescending { it.seeders ?: 0 }
                .thenByDescending { it.sizeBytes ?: -1L }
                .thenBy { it.addonName.lowercase(Locale.ROOT) }
                .thenBy { it.id },
        )
    }

    fun qualityRank(
        quality: StreamQuality,
        preferredQuality: PreferredQuality,
    ): Int {
        return when (preferredQuality) {
            PreferredQuality.AUTO -> when (quality) {
                StreamQuality.UHD_4K -> 0
                StreamQuality.FHD_1080P -> 1
                StreamQuality.HD_720P -> 2
                StreamQuality.SD_480P -> 3
                StreamQuality.OTHER -> 4
            }

            PreferredQuality.P1080 -> when (quality) {
                StreamQuality.FHD_1080P -> 0
                StreamQuality.UHD_4K -> 1
                StreamQuality.HD_720P -> 2
                StreamQuality.SD_480P -> 3
                StreamQuality.OTHER -> 4
            }

            PreferredQuality.P720 -> when (quality) {
                StreamQuality.HD_720P -> 0
                StreamQuality.FHD_1080P -> 1
                StreamQuality.UHD_4K -> 2
                StreamQuality.SD_480P -> 3
                StreamQuality.OTHER -> 4
            }
        }
    }

    fun formatFileSize(bytes: Long?): String? {
        if (bytes == null || bytes <= 0L) return null
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        val tb = gb * 1024.0
        return when {
            bytes >= tb -> String.format(Locale.US, "%.2f TB", bytes / tb)
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.0f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    private fun buildDisplayTitle(
        filename: String?,
        rawTitle: String?,
        rawDescription: String?,
        rawName: String?,
        addonName: String,
    ): String {
        val candidateFromFilename = filename?.trim()?.takeIf { it.isNotEmpty() }
        if (candidateFromFilename != null) return candidateFromFilename

        val firstMeaningfulLine = listOfNotNull(rawTitle, rawDescription, rawName)
            .asSequence()
            .flatMap { text -> text.lineSequence() }
            .map { line -> line.trim() }
            .firstOrNull { line ->
                line.isNotEmpty() &&
                    !line.startsWith("👤") &&
                    !line.startsWith("💾") &&
                    !line.equals(addonName, ignoreCase = true)
            }
        if (firstMeaningfulLine != null) return firstMeaningfulLine

        return listOfNotNull(rawTitle, rawDescription, rawName)
            .map { it.replace('\n', ' ').trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: addonName
    }

    private fun buildRawDetails(
        displayTitle: String,
        rawTitle: String?,
        rawDescription: String?,
        rawName: String?,
        addonName: String,
    ): String? {
        val seen = LinkedHashSet<String>()
        val lines = ArrayList<String>()
        listOfNotNull(rawTitle, rawDescription, rawName).forEach { block ->
            block.lineSequence()
                .map { it.trim() }
                .filter { line ->
                    line.isNotEmpty() &&
                        !line.equals(displayTitle, ignoreCase = true) &&
                        !line.equals(addonName, ignoreCase = true)
                }
                .forEach { line ->
                    if (seen.add(line.lowercase(Locale.ROOT))) {
                        lines.add(line)
                    }
                }
        }
        return lines.take(6).joinToString(separator = "\n").takeIf { it.isNotBlank() }
    }

    private fun parseRequestHeaders(behaviorHints: JSONObject?): Map<String, String> {
        val proxyHeaders = behaviorHints?.optJSONObject("proxyHeaders") ?: return emptyMap()
        val requestObj = proxyHeaders.optJSONObject("request") ?: return emptyMap()
        val headers = LinkedHashMap<String, String>()
        val keys = requestObj.keys()
        while (keys.hasNext()) {
            val rawKey = keys.next() ?: continue
            val cleanKey = sanitizeHeaderToken(rawKey) ?: continue
            if (requestObj.isNull(rawKey)) continue
            val rawVal = requestObj.opt(rawKey)
            val valStr = (rawVal as? String)?.let { sanitizeHeaderValue(it) } ?: continue
            headers[cleanKey] = valStr
        }
        return headers
    }

    private fun sanitizeHeaderToken(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it == '\r' || it == '\n' }) return null
        return trimmed
    }

    private fun sanitizeHeaderValue(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it == '\r' || it == '\n' }) return null
        return trimmed
    }

    private fun parseSources(sourcesArray: JSONArray?): Pair<List<String>, List<String>> {
        if (sourcesArray == null || sourcesArray.length() == 0) return emptyList<String>() to emptyList()
        val trackers = ArrayList<String>()
        val seenTrackers = HashSet<String>()
        val dhtNodes = ArrayList<String>()
        val seenDht = HashSet<String>()
        for (i in 0 until sourcesArray.length()) {
            val raw = sourcesArray.opt(i) as? String ?: continue
            val trimmed = raw.trim()
            if (trimmed.startsWith("dht:", ignoreCase = true)) {
                val normalizedNode = StreamSourceKind.normalizeDhtNode(trimmed) ?: continue
                if (seenDht.add(normalizedNode)) {
                    dhtNodes.add(normalizedNode)
                }
            } else {
                val normalized = StreamSourceKind.normalizeTrackerUri(trimmed) ?: continue
                if (seenTrackers.add(normalized)) {
                    trackers.add(normalized)
                }
            }
        }
        return trackers to dhtNodes
    }

    private fun isValidDirectHttpUrl(rawUrl: String): Boolean {
        val lower = rawUrl.trim().lowercase(Locale.ROOT)
        return (lower.startsWith("http://") || lower.startsWith("https://")) &&
            !rawUrl.any { it.isWhitespace() }
    }

    private fun isValidInfoHash(rawHash: String): Boolean {
        val trimmed = rawHash.trim()
        return REGEX_HEX_INFO_HASH.matches(trimmed) || REGEX_BASE32_INFO_HASH.matches(trimmed)
    }

    private fun optNonBlankString(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val raw = obj.opt(key) as? String ?: return null
        return raw.trim().takeIf { it.isNotEmpty() }
    }

    private fun optNonNegativeInt(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return when (val value = obj.opt(key)) {
            is Number -> value.toInt().takeIf { it >= 0 }
            is String -> value.trim().toIntOrNull()?.takeIf { it >= 0 }
            else -> null
        }
    }

    private fun optPositiveLong(obj: JSONObject, key: String): Long? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return when (val value = obj.opt(key)) {
            is Number -> value.toLong().takeIf { it > 0L }
            is String -> value.trim().toLongOrNull()?.takeIf { it > 0L }
            else -> null
        }
    }

    private fun buildStableId(
        addonKey: String,
        kind: StreamSourceKind,
        idCounts: MutableMap<String, Int>,
    ): String {
        val fingerprint = when (kind) {
            is StreamSourceKind.DirectUrl -> "direct:${sha256Short(kind.url)}"
            is StreamSourceKind.Torrent -> "torrent:${kind.infoHash}:${kind.fileIdx ?: -1}"
        }
        val baseKey = "${sha256Short(addonKey)}:$fingerprint"
        val occurrence = idCounts[baseKey] ?: 0
        idCounts[baseKey] = occurrence + 1
        return if (occurrence == 0) baseKey else "$baseKey#$occurrence"
    }

    private fun sha256Short(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
        val sb = StringBuilder(16)
        for (i in 0 until minOf(8, digest.size)) {
            sb.append(String.format(Locale.US, "%02x", digest[i]))
        }
        return sb.toString()
    }
}
