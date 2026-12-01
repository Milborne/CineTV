package com.example.data.iptv

import com.example.data.local.entity.DEFAULT_CHANNEL_GROUP
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

const val UNCATEGORIZED_CATEGORY_KEY: String = "sin categoria"

/**
 * Utilidades puras y de baja asignación para:
 * - Extraer la primera categoría de `group-title` separando únicamente por `;`, `|` y `,`
 *   (preservando `/` y `-` dentro de nombres reales como "Acción/Aventura" o "Sci-Fi").
 * - Normalizar nombres de canales y categorías sin sensibilidad a mayúsculas, acentos ni espacios
 *   sobrantes (con ruta rápida ASCII sin asignaciones innecesarias para listas de 50 000+ canales).
 * - Mapear claves antiguas de categorías ocultas (p. ej. "Deportes;Noticias") a la clave de primera
 *   categoría para no perder configuraciones previas del usuario.
 */
object ChannelCategoryNormalizer {

    const val MAX_SEARCH_TOKENS: Int = 3

    fun isCategorySeparator(ch: Char): Boolean = ch == ';' || ch == '|' || ch == ','

    /**
     * Divide un `group-title` por `;`, `|` y `,` (nunca por `/` ni `-`), recorta espacios
     * y descarta partes vacías.
     */
    fun splitCategories(rawGroupTitle: String?): List<String> {
        if (rawGroupTitle.isNullOrBlank()) return emptyList()
        val result = ArrayList<String>(2)
        val len = rawGroupTitle.length
        var start = 0
        for (i in 0..len) {
            if (i == len || isCategorySeparator(rawGroupTitle[i])) {
                val part = rawGroupTitle.substring(start, i).trim()
                if (part.isNotEmpty()) {
                    result.add(part)
                }
                start = i + 1
            }
        }
        return result
    }

    /**
     * Extrae únicamente la primera categoría no vacía de `group-title`, sin crear listas
     * intermedias. Si falta o solo contiene separadores/espacios, devuelve [DEFAULT_CHANNEL_GROUP].
     */
    fun extractFirstCategoryDisplay(rawGroupTitle: String?): String {
        if (rawGroupTitle.isNullOrBlank()) return DEFAULT_CHANNEL_GROUP
        val len = rawGroupTitle.length
        var tokenStart = 0
        for (i in 0..len) {
            if (i == len || isCategorySeparator(rawGroupTitle[i])) {
                var left = tokenStart
                var right = i
                while (left < right && rawGroupTitle[left].isWhitespace()) left += 1
                while (right > left && rawGroupTitle[right - 1].isWhitespace()) right -= 1
                if (right > left) {
                    return rawGroupTitle.substring(left, right)
                }
                tokenStart = i + 1
            }
        }
        return DEFAULT_CHANNEL_GROUP
    }

    /**
     * Normaliza un texto para búsqueda o clave de categoría:
     * sin acentos/diacríticos, en minúsculas y con espacios múltiples colapsados.
     */
    fun normalizeForSearch(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val len = raw.length
        var isAscii = true
        for (i in 0 until len) {
            if (raw[i].code >= 128) {
                isAscii = false
                break
            }
        }
        if (isAscii) {
            val sb = StringBuilder(len)
            var pendingSpace = false
            for (i in 0 until len) {
                val ch = raw[i]
                if (ch.isWhitespace()) {
                    if (sb.isNotEmpty()) pendingSpace = true
                } else {
                    if (pendingSpace) {
                        sb.append(' ')
                        pendingSpace = false
                    }
                    sb.append(if (ch in 'A'..'Z') (ch.code + 32).toChar() else ch)
                }
            }
            return sb.toString()
        }

        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        var pendingSpace = false
        for (i in 0 until decomposed.length) {
            val ch = decomposed[i]
            if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
            if (ch.isWhitespace()) {
                if (sb.isNotEmpty()) pendingSpace = true
            } else {
                if (pendingSpace) {
                    sb.append(' ')
                    pendingSpace = false
                }
                sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString().lowercase(Locale.ROOT)
    }

    fun normalizeCategoryKey(categoryDisplay: String?): String {
        val normalized = normalizeForSearch(categoryDisplay)
        return normalized.ifEmpty { UNCATEGORIZED_CATEGORY_KEY }
    }

    /**
     * Convierte cualquier `group-title` (antiguo completo o ya agrupado) en su clave normalizada
     * de primera categoría. Ejemplo: `"Deportes;Noticias"` -> `"deportes"`, `"Deportés"` -> `"deportes"`.
     */
    fun toFirstCategoryKey(rawGroupTitle: String?): String {
        val first = extractFirstCategoryDisplay(rawGroupTitle)
        return normalizeCategoryKey(first)
    }

    /**
     * Divide una consulta de búsqueda normalizada en hasta [maxTokens] palabras para búsqueda
     * por prefijos/palabras completas en SQLite.
     */
    fun tokenizeSearchQuery(
        rawQuery: String,
        maxTokens: Int = MAX_SEARCH_TOKENS,
    ): List<String> {
        val normalized = normalizeForSearch(rawQuery)
        if (normalized.isEmpty()) return emptyList()
        return normalized
            .split(' ')
            .filter { it.isNotEmpty() }
            .take(maxTokens.coerceAtLeast(1))
    }

    fun escapeLikePattern(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch == '\\' || ch == '%' || ch == '_') {
                sb.append('\\')
            }
            sb.append(ch)
        }
        return sb.toString()
    }

    /**
     * Comprueba si [normalizedText] contiene una palabra que comience por [normalizedToken],
     * tratando espacios, `-` y `/` como delimitadores de palabra (idéntico a las consultas SQL).
     */
    fun matchesWordPrefix(normalizedText: String, normalizedToken: String): Boolean {
        if (normalizedToken.isEmpty() || normalizedText.isEmpty()) return false
        if (normalizedText.startsWith(normalizedToken)) return true
        var index = normalizedText.indexOf(normalizedToken, startIndex = 1)
        while (index >= 0) {
            val prev = normalizedText[index - 1]
            if (prev == ' ' || prev == '-' || prev == '/') {
                return true
            }
            index = normalizedText.indexOf(normalizedToken, startIndex = index + 1)
        }
        return false
    }

    fun matchesChannelTokens(
        normalizedName: String,
        normalizedCategory: String,
        tokens: List<String>,
    ): Boolean {
        if (tokens.isEmpty()) return false
        for (token in tokens) {
            val matched = matchesWordPrefix(normalizedName, token) ||
                matchesWordPrefix(normalizedCategory, token)
            if (!matched) return false
        }
        return true
    }
}

/**
 * Conjunto hash abierto de 128 bits (SHA-256 truncado a 2 `Long`) respaldado por `LongArray`.
 * Detecta duplicados `(nombreNormalizado, streamUrl)` en streaming durante el parseo M3U o la
 * migración de Room sin retener URLs ni objetos `Channel` en memoria (<= ~2 MB para 50 000 canales).
 */
class CompactChannelDedupSet(
    initialCapacity: Int = 256,
) {
    private var capacity: Int = nextPowerOfTwo(initialCapacity.coerceAtLeast(16))
    private var mask: Int = capacity - 1
    private var keys: LongArray = LongArray(capacity * 2)
    private var occupied: BooleanArray = BooleanArray(capacity)
    private var size: Int = 0
    private var threshold: Int = (capacity * 0.65f).toInt().coerceAtLeast(8)
    private val digest: MessageDigest = MessageDigest.getInstance("SHA-256")

    fun clear() {
        keys.fill(0L)
        occupied.fill(false)
        size = 0
    }

    /**
     * Inserta el par `(normalizedName, streamUrl)` y devuelve `true` si es la primera aparición,
     * o `false` si ya existía en la lista actual.
     */
    fun add(normalizedName: String, streamUrl: String): Boolean {
        digest.reset()
        digest.update(normalizedName.toByteArray(StandardCharsets.UTF_8))
        digest.update(0)
        digest.update(streamUrl.toByteArray(StandardCharsets.UTF_8))
        val hash = digest.digest()
        val hi = bytesToLong(hash, 0)
        val lo = bytesToLong(hash, 8)
        return insertPair(hi, lo)
    }

    private fun insertPair(hi: Long, lo: Long): Boolean {
        if (size >= threshold) {
            rehash(capacity * 2)
        }
        var slot = (hi xor (hi ushr 32) xor lo).toInt() and mask
        while (occupied[slot]) {
            val base = slot shl 1
            if (keys[base] == hi && keys[base + 1] == lo) {
                return false
            }
            slot = (slot + 1) and mask
        }
        val base = slot shl 1
        keys[base] = hi
        keys[base + 1] = lo
        occupied[slot] = true
        size += 1
        return true
    }

    private fun rehash(newCapacity: Int) {
        val oldKeys = keys
        val oldOccupied = occupied
        val oldCapacity = capacity

        capacity = newCapacity
        mask = newCapacity - 1
        keys = LongArray(newCapacity * 2)
        occupied = BooleanArray(newCapacity)
        threshold = (newCapacity * 0.65f).toInt().coerceAtLeast(8)

        for (i in 0 until oldCapacity) {
            if (!oldOccupied[i]) continue
            val oldBase = i shl 1
            val hi = oldKeys[oldBase]
            val lo = oldKeys[oldBase + 1]
            var slot = (hi xor (hi ushr 32) xor lo).toInt() and mask
            while (occupied[slot]) {
                slot = (slot + 1) and mask
            }
            val newBase = slot shl 1
            keys[newBase] = hi
            keys[newBase + 1] = lo
            occupied[slot] = true
        }
    }

    private fun bytesToLong(bytes: ByteArray, offset: Int): Long {
        var result = 0L
        for (i in 0 until 8) {
            result = (result shl 8) or (bytes[offset + i].toLong() and 0xFFL)
        }
        return result
    }

    private fun nextPowerOfTwo(value: Int): Int {
        var n = 1
        while (n < value) n = n shl 1
        return n
    }
}
