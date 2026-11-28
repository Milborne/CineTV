package com.example.data.streams

import com.example.data.settings.PreferredQuality
import java.security.MessageDigest
import java.nio.charset.StandardCharsets
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

object StreamSourceParser {

    const val MAX_TOTAL_STREAMS: Int = 200

    private val REGEX_4K = Regex("""(?i)(?:^|[^a-z0-9])(2160p|4k|uhd)(?:$|[^a-z0-9])""")
    private val REGEX_1080P = Regex("""(?i)(?:^|[^a-z0-9])(1080p|fhd)(?:$|[^a-z0-9])""")
    private val REGEX_720P = Regex("""(?i)(?:^|[^a-z0-9])(720p)(?:$|[^a-z0-9])""")
    private val REGEX_480P = Regex("""(?i)(?:^|[^a-z0-9])(480p)(?:$|[^a-z0-9])""")

    private val REGEX_SEEDERS = Regex("""👤\uFE0F?\s*(\d+)""")
    private val REGEX_SIZE = Regex(
        """(?i)💾\uFE0F?\s*(\d+(?:[.,]\d+)?)\s*(TB|TiB|GB|GiB|MB|MiB|KB|KiB|B)\b""",
    )

    private val REGEX_HEX_INFO_HASH = Regex("^[a-fA-F0-9]{40}$")
    private val REGEX_BASE32_INFO_HASH = Regex("^[A-Za-z2-7]{32}$")

    fun parseStreamsJson(
        rawJson: String,
        addonName: String,
        addonKey: String = addonName,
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

            validInfoHash != null -> StreamSourceKind.Torrent(
                infoHash = validInfoHash,
                fileIdx = fileIdx,
                trackers = parseTrackers(item.optJSONArray("sources")),
                filename = filename,
            )

            else -> return null
        }

        val combinedMetadata = listOfNotNull(rawName, rawTitle, rawDescription, filename)
            .joinToString(separator = "\n")

        val quality = extractQuality(combinedMetadata)
        val seeders = extractSeeders(combinedMetadata)
        val sizeBytes = hintVideoSize ?: extractSizeBytes(combinedMetadata)
        val displayTitle = buildDisplayTitle(
            filename = filename,
            rawTitle = rawTitle,
            rawDescription = rawDescription,
            rawName = rawName,
            addonName = addonName,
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
        val match = REGEX_SEEDERS.find(text) ?: return null
        return match.groupValues.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 }
    }

    fun extractSizeBytes(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        val match = REGEX_SIZE.find(text) ?: return null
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
     * Ordena las fuentes según:
     * 1. Nivel de calidad preferida configurada en Ajustes (Auto / 1080p / 720p).
     * 2. Dentro de cada nivel de calidad: fuentes DirectUrl ANTES que fuentes Torrent.
     * 3. Seeders descendente (sin dato al final).
     * 4. Tamaño en bytes descendente (sin dato al final).
     */
    fun sortSources(
        sources: List<StreamSource>,
        preferredQuality: PreferredQuality,
    ): List<StreamSource> {
        if (sources.size <= 1) return sources
        return sources.sortedWith(
            compareBy<StreamSource> { qualityRank(it.quality, preferredQuality) }
                .thenBy { if (it.isDirect) 0 else 1 }
                .thenByDescending { it.seeders ?: -1 }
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

    private fun parseTrackers(sourcesArray: JSONArray?): List<String> {
        if (sourcesArray == null || sourcesArray.length() == 0) return emptyList()
        val trackers = ArrayList<String>()
        val seen = HashSet<String>()
        for (i in 0 until sourcesArray.length()) {
            val raw = sourcesArray.opt(i) as? String ?: continue
            val normalized = StreamSourceKind.normalizeTrackerUri(raw) ?: continue
            if (seen.add(normalized)) {
                trackers.add(normalized)
            }
        }
        return trackers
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
