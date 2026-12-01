package com.example.data.iptv

import com.example.data.local.entity.Channel
import com.example.data.local.entity.DEFAULT_CHANNEL_GROUP
import java.io.BufferedReader
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val UTF8_BOM = '\uFEFF'
private const val EXTINF_PREFIX = "#EXTINF:"
private const val EXTGRP_PREFIX = "#EXTGRP:"
private const val CANCELLATION_CHECK_STRIDE = 128

private data class PendingExtInf(
    val name: String,
    val groupTitle: String?,
    val logoUrl: String?,
    val tvgId: String?,
)

/**
 * Parser incremental línea por línea de listas M3U/M3U8.
 * Mantiene únicamente los metadatos del `#EXTINF` pendiente en memoria,
 * permitiendo procesar decenas de miles de canales en dispositivos con 1 GB de RAM.
 */
class M3uLineParser(
    private val listId: Long,
) {
    private var pending: PendingExtInf? = null
    private var nextPosition: Int = 0
    private var isFirstLine: Boolean = true
    private val canonicalCategoryNames: HashMap<String, String> = HashMap(32)
    private val seenChannels: CompactChannelDedupSet = CompactChannelDedupSet()

    fun feedLine(rawLine: String): Channel? {
        val cleaned = if (isFirstLine) {
            isFirstLine = false
            rawLine.removePrefix(UTF8_BOM.toString()).trim()
        } else {
            rawLine.trim()
        }

        if (cleaned.isEmpty()) return null

        if (cleaned[0] == '#') {
            when {
                cleaned.startsWith(EXTINF_PREFIX, ignoreCase = true) -> {
                    pending = parseExtInfLine(cleaned.substring(EXTINF_PREFIX.length))
                }
                cleaned.startsWith(EXTGRP_PREFIX, ignoreCase = true) -> {
                    val currentPending = pending
                    if (currentPending != null && currentPending.groupTitle.isNullOrBlank()) {
                        val grp = cleaned.substring(EXTGRP_PREFIX.length).trim()
                        if (grp.isNotEmpty()) {
                            pending = currentPending.copy(groupTitle = grp)
                        }
                    }
                }
                // #EXTM3U, #EXTVLCOPT, #KODIPROP u otros comentarios se ignoran sin perder el #EXTINF pendiente.
            }
            return null
        }

        val currentPending = pending ?: return null
        pending = null

        val normalizedUrl = M3uParser.normalizeValidHttpUrl(cleaned) ?: return null
        val position = nextPosition
        nextPosition += 1

        val resolvedName = currentPending.name.ifBlank { "Canal ${position + 1}" }
        val resolvedGroup = currentPending.groupTitle
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_CHANNEL_GROUP

        val normalizedName = ChannelCategoryNormalizer.normalizeForSearch(resolvedName)
        val normalizedGroup = ChannelCategoryNormalizer.normalizeForSearch(resolvedGroup)
        val rawFirstCategory = ChannelCategoryNormalizer.extractFirstCategoryDisplay(currentPending.groupTitle)
        val primaryKey = ChannelCategoryNormalizer.normalizeCategoryKey(rawFirstCategory)
        val canonicalPrimary = canonicalCategoryNames.getOrPut(primaryKey) { rawFirstCategory }
        val isDuplicate = !seenChannels.add(normalizedName, normalizedUrl)

        return Channel(
            listId = listId,
            name = resolvedName,
            groupTitle = resolvedGroup,
            logoUrl = currentPending.logoUrl,
            streamUrl = normalizedUrl,
            tvgId = currentPending.tvgId,
            position = position,
            primaryCategory = canonicalPrimary,
            primaryCategoryKey = primaryKey,
            normalizedName = normalizedName,
            normalizedGroupTitle = normalizedGroup,
            isDuplicate = isDuplicate,
        )
    }

    private fun parseExtInfLine(body: String): PendingExtInf {
        val separatorIndex = findSeparatorCommaIndex(body)
        val headerPart: String
        val rawDisplayName: String
        if (separatorIndex >= 0) {
            headerPart = body.substring(0, separatorIndex)
            rawDisplayName = body.substring(separatorIndex + 1).trim()
        } else {
            headerPart = body
            rawDisplayName = ""
        }

        var tvgId: String? = null
        var tvgName: String? = null
        var tvgLogo: String? = null
        var groupTitle: String? = null

        parseAttributes(headerPart) { key, value ->
            when (key) {
                "tvg-id" -> tvgId = value.trim().takeIf { it.isNotEmpty() }
                "tvg-name" -> tvgName = value.trim().takeIf { it.isNotEmpty() }
                "tvg-logo" -> tvgLogo = M3uParser.normalizeValidHttpUrl(value.trim())
                "group-title" -> groupTitle = value.trim().takeIf { it.isNotEmpty() }
            }
        }

        val resolvedName = rawDisplayName.ifBlank { tvgName.orEmpty() }
        return PendingExtInf(
            name = resolvedName,
            groupTitle = groupTitle,
            logoUrl = tvgLogo,
            tvgId = tvgId,
        )
    }

    /**
     * Encuentra la primera coma fuera de comillas que separa los atributos `#EXTINF` del nombre
     * visible del canal (preservando comas tanto dentro de atributos entrecomillados como dentro
     * del propio nombre del canal). Si hay comillas sin cerrar, recurre a la última coma.
     */
    private fun findSeparatorCommaIndex(body: String): Int {
        var openQuote: Char? = null
        var i = 0
        val len = body.length
        while (i < len) {
            val ch = body[i]
            if (openQuote == null) {
                when (ch) {
                    '"', '\'' -> openQuote = ch
                    ',' -> return i
                }
            } else {
                if (ch == '\\' && i + 1 < len && body[i + 1] == openQuote) {
                    i += 2
                    continue
                }
                if (ch == openQuote) {
                    openQuote = null
                }
            }
            i += 1
        }
        return body.lastIndexOf(',')
    }

    private inline fun parseAttributes(
        headerPart: String,
        onAttribute: (keyLower: String, value: String) -> Unit,
    ) {
        val len = headerPart.length
        var i = 0

        // Saltar espacios iniciales
        while (i < len && headerPart[i].isWhitespace()) i += 1

        // Saltar duración inicial (p. ej. "-1", "0", "-1.0") si no forma parte de un par clave=valor
        val tokenStart = i
        while (i < len && !headerPart[i].isWhitespace() && headerPart[i] != '=') {
            i += 1
        }
        if (i < len && headerPart[i] == '=') {
            // No había duración: empezar a leer atributos desde tokenStart
            i = tokenStart
        }

        while (i < len) {
            while (i < len && headerPart[i].isWhitespace()) i += 1
            if (i >= len) break

            val keyStart = i
            while (i < len && headerPart[i] != '=' && !headerPart[i].isWhitespace()) {
                i += 1
            }
            val keyEnd = i

            while (i < len && headerPart[i].isWhitespace()) i += 1
            if (i >= len || headerPart[i] != '=') {
                // Token suelto sin '=': ignorar con seguridad
                continue
            }
            i += 1 // consumir '='

            while (i < len && headerPart[i].isWhitespace()) i += 1
            if (i >= len) break

            val value: String
            val quoteChar = headerPart[i]
            if (quoteChar == '"' || quoteChar == '\'') {
                i += 1
                val sb = StringBuilder()
                while (i < len) {
                    val c = headerPart[i]
                    if (c == '\\' && i + 1 < len && headerPart[i + 1] == quoteChar) {
                        sb.append(quoteChar)
                        i += 2
                        continue
                    }
                    if (c == quoteChar) {
                        i += 1
                        break
                    }
                    sb.append(c)
                    i += 1
                }
                value = sb.toString()
            } else {
                val valStart = i
                while (i < len && !headerPart[i].isWhitespace()) {
                    i += 1
                }
                value = headerPart.substring(valStart, i)
            }

            if (keyEnd > keyStart) {
                val keyLower = headerPart.substring(keyStart, keyEnd).lowercase(Locale.ROOT)
                onAttribute(keyLower, value)
            }
        }
    }
}

object M3uParser {

    const val DEFAULT_BATCH_SIZE: Int = 500

    /**
     * Lee un [BufferedReader] línea por línea y entrega canales en lotes de [batchSize]
     * sin cargar el archivo completo ni todos los canales en memoria.
     */
    suspend fun parseStream(
        reader: BufferedReader,
        listId: Long,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        onProgress: ((Int) -> Unit)? = null,
        onBatch: suspend (batch: List<Channel>, totalParsed: Int) -> Unit,
    ): Int {
        require(batchSize > 0) { "batchSize must be positive" }
        val lineParser = M3uLineParser(listId = listId)
        val batch = ArrayList<Channel>(batchSize)
        var totalParsed = 0
        var lineCounter = 0

        while (true) {
            if ((lineCounter and (CANCELLATION_CHECK_STRIDE - 1)) == 0) {
                currentCoroutineContext().ensureActive()
            }
            val line = reader.readLine() ?: break
            lineCounter += 1

            val channel = lineParser.feedLine(line) ?: continue
            batch.add(channel)
            totalParsed += 1

            if (batch.size >= batchSize) {
                currentCoroutineContext().ensureActive()
                onBatch(batch.toList(), totalParsed)
                onProgress?.invoke(totalParsed)
                batch.clear()
            }
        }

        if (batch.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            onBatch(batch.toList(), totalParsed)
            onProgress?.invoke(totalParsed)
            batch.clear()
        }

        return totalParsed
    }

    /**
     * Valida rápidamente URLs http(s) sin crear objetos [java.net.URL] por cada canal
     * (evita presión de GC al procesar 50 000+ entradas en 1 GB de RAM).
     */
    fun normalizeValidHttpUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.length < 10) return null

        val schemePrefix: String
        val hostStart: Int
        when {
            trimmed.regionMatches(0, "https://", 0, 8, ignoreCase = true) -> {
                schemePrefix = "https://"
                hostStart = 8
            }
            trimmed.regionMatches(0, "http://", 0, 7, ignoreCase = true) -> {
                schemePrefix = "http://"
                hostStart = 7
            }
            else -> return null
        }

        // Rechazar espacios o caracteres de control
        for (idx in hostStart until trimmed.length) {
            val c = trimmed[idx]
            if (c <= ' ' || c == '\u007F') return null
        }

        // Extraer autoridad (host[:port], opcionalmente user@host)
        var authorityEnd = trimmed.length
        for (idx in hostStart until trimmed.length) {
            val c = trimmed[idx]
            if (c == '/' || c == '?' || c == '#') {
                authorityEnd = idx
                break
            }
        }
        if (authorityEnd <= hostStart) return null

        val authority = trimmed.substring(hostStart, authorityEnd)
        val hostPort = authority.substringAfterLast('@')
        if (hostPort.isEmpty()) return null

        val host = if (hostPort.startsWith("[")) {
            val closeBracket = hostPort.indexOf(']')
            if (closeBracket <= 1) return null
            hostPort.substring(1, closeBracket)
        } else {
            hostPort.substringBefore(':')
        }

        if (host.isBlank()) return null

        // Normalizar esquema en minúsculas sin reasignar innecesariamente si ya coincide
        return if (trimmed.startsWith(schemePrefix)) {
            trimmed
        } else {
            schemePrefix + trimmed.substring(hostStart)
        }
    }
}
