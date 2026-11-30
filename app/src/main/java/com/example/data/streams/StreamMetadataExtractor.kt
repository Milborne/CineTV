package com.example.data.streams

import androidx.compose.runtime.Immutable

/**
 * Idiomas de audio / subtítulos detectados en el texto de una fuente Stremio.
 * Se renderizan siempre como etiquetas de texto (nunca solo emojis de bandera) para compatibilidad en TV boxes.
 */
@Immutable
enum class StreamLanguage {
    SPANISH,
    LATIN_SPANISH,
    ENGLISH,
    MULTI,
    SUBTITLES,
}

/**
 * Etiquetas técnicas de video/audio detectadas en una fuente Stremio.
 */
@Immutable
enum class StreamTechTag(
    val badgeLabel: String,
) {
    HDR("HDR"),
    DOLBY_VISION("Dolby Vision"),
    BIT_10("10-bit"),
    HEVC("HEVC"),
    AV1("AV1"),
    ATMOS("Atmos"),
    REMUX("REMUX"),
}

@Immutable
data class ParsedStreamMetadata(
    val languages: List<StreamLanguage> = emptyList(),
    val techTags: List<StreamTechTag> = emptyList(),
)

/**
 * Extractor puro y sin dependencias de Android para detectar idiomas y etiquetas técnicas
 * a partir del texto de una fuente (`name`, `title`, `description`, `filename`).
 *
 * - Sensibilidad a mayúsculas/minúsculas desactivada.
 * - Coincidencia estricta por tokens completos para evitar falsos positivos
 *   (por ejemplo, nunca coincide "es" dentro de "series", "files", "best", "releases").
 * - Evalúa tokens compuestos antes que tokens simples (por ejemplo "ES-LAT" o "SUBS ES"
 *   no marcan erróneamente español castellano).
 */
object StreamMetadataExtractor {

    // Delimitadores de token completo compatibles con letras Unicode (incluyendo ñ y vocales acentuadas).
    private const val BOUNDARY_START = """(?:^|[^\p{L}\p{Nd}])"""
    private const val BOUNDARY_END = """(?=$|[^\p{L}\p{Nd}])"""

    // Emojis de bandera soportados
    private const val FLAG_SPAIN = "\uD83C\uDDEA\uD83C\uDDF8"
    private const val FLAG_MEXICO = "\uD83C\uDDF2\uD83C\uDDFD"
    private const val FLAG_ARGENTINA = "\uD83C\uDDE6\uD83C\uDDF7"
    private const val FLAG_COLOMBIA = "\uD83C\uDDE8\uD83C\uDDF4"
    private const val FLAG_CHILE = "\uD83C\uDDE8\uD83C\uDDF1"
    private const val FLAG_PERU = "\uD83C\uDDF5\uD83C\uDDEA"
    private const val FLAG_US = "\uD83C\uDDFA\uD83C\uDDF8"
    private const val FLAG_UK = "\uD83C\uDDEC\uD83C\uDDE7"

    // Tokens compuestos (se evalúan y enmascaran primero para evitar falsos positivos en subtokens)
    private val REGEX_SUBS_COMPOUND = Regex(
        """(?iu)$BOUNDARY_START(subs?[\s._/\-]+(?:es|esp|spa|lat|latino|latam|eng|en)|es[\s._/\-]+subs?)$BOUNDARY_END""",
    )
    private val REGEX_LATIN_COMPOUND = Regex(
        """(?iu)$BOUNDARY_START(es[\s._/\-]+lat(?:ino|am)?|esp[\s._/\-]+lat(?:ino|am)?|es[\s._/\-]+mx|es[\s._/\-]+419|spanish[\s._/\-]+latino|español[\s._/\-]+latino|espanol[\s._/\-]+latino|latino[\s._/\-]+spanish)$BOUNDARY_END""",
    )
    private val REGEX_MULTI_COMPOUND = Regex(
        """(?iu)$BOUNDARY_START(dual[\s._/\-]+audio|multi[\s._/\-]+audio|multi[\s._/\-]+lang(?:uage)?)$BOUNDARY_END""",
    )
    private val REGEX_SPANISH_COMPOUND = Regex(
        """(?iu)$BOUNDARY_START(es[\s._/\-]+es|esp[\s._/\-]+es)$BOUNDARY_END""",
    )
    private val REGEX_ENGLISH_COMPOUND = Regex(
        """(?iu)$BOUNDARY_START(en[\s._/\-]+us|en[\s._/\-]+gb|en[\s._/\-]+uk)$BOUNDARY_END""",
    )

    // Tokens individuales con límites de palabra estrictos
    private val REGEX_LATIN_SINGLE = Regex(
        """(?iu)$BOUNDARY_START(latino|latam|lat)$BOUNDARY_END""",
    )
    private val REGEX_SPANISH_SINGLE = Regex(
        """(?iu)$BOUNDARY_START(esp|spa|spanish|castellano|español|espanol|es)$BOUNDARY_END""",
    )
    private val REGEX_ENGLISH_SINGLE = Regex(
        """(?iu)$BOUNDARY_START(eng|english|inglés|ingles)$BOUNDARY_END""",
    )
    private val REGEX_MULTI_SINGLE = Regex(
        """(?iu)$BOUNDARY_START(multi|dual)$BOUNDARY_END""",
    )
    private val REGEX_SUBS_SINGLE = Regex(
        """(?iu)$BOUNDARY_START(vose|subtitulado|subtitulada|subtitulados|subtituladas|subtitles|esubs|subs|sub)$BOUNDARY_END""",
    )

    // Etiquetas técnicas
    private val REGEX_TECH_HDR = Regex(
        """(?iu)$BOUNDARY_START(hdr10\+?|hdr)$BOUNDARY_END""",
    )
    private val REGEX_TECH_DV = Regex(
        """(?iu)$BOUNDARY_START(dolby[\s._/\-]+vision|dovi|dv)$BOUNDARY_END""",
    )
    private val REGEX_TECH_10BIT = Regex(
        """(?iu)$BOUNDARY_START(10[\s._/\-]?bit|hi10p?)$BOUNDARY_END""",
    )
    private val REGEX_TECH_HEVC = Regex(
        """(?iu)$BOUNDARY_START(x265|h[\s._/\-]?265|hevc)$BOUNDARY_END""",
    )
    private val REGEX_TECH_AV1 = Regex(
        """(?iu)$BOUNDARY_START(av1|av01)$BOUNDARY_END""",
    )
    private val REGEX_TECH_ATMOS = Regex(
        """(?iu)$BOUNDARY_START(dolby[\s._/\-]+atmos|atmos)$BOUNDARY_END""",
    )
    private val REGEX_TECH_REMUX = Regex(
        """(?iu)$BOUNDARY_START(remux)$BOUNDARY_END""",
    )

    fun extractAll(text: String?): ParsedStreamMetadata {
        if (text.isNullOrBlank()) return ParsedStreamMetadata()
        return ParsedStreamMetadata(
            languages = detectLanguages(text),
            techTags = detectTechTags(text),
        )
    }

    fun detectLanguages(text: String?): List<StreamLanguage> {
        if (text.isNullOrBlank()) return emptyList()

        val detected = LinkedHashSet<StreamLanguage>(5)

        // 1. Emojis de bandera
        if (text.contains(FLAG_SPAIN)) {
            detected.add(StreamLanguage.SPANISH)
        }
        if (
            text.contains(FLAG_MEXICO) ||
            text.contains(FLAG_ARGENTINA) ||
            text.contains(FLAG_COLOMBIA) ||
            text.contains(FLAG_CHILE) ||
            text.contains(FLAG_PERU)
        ) {
            detected.add(StreamLanguage.LATIN_SPANISH)
        }
        if (text.contains(FLAG_US) || text.contains(FLAG_UK)) {
            detected.add(StreamLanguage.ENGLISH)
        }

        // 2. Tokens compuestos (se reemplazan por espacios para que sus subtokens no disparen falsos positivos)
        var remaining = text
        remaining = matchAndMask(remaining, REGEX_SUBS_COMPOUND) {
            detected.add(StreamLanguage.SUBTITLES)
        }
        remaining = matchAndMask(remaining, REGEX_LATIN_COMPOUND) {
            detected.add(StreamLanguage.LATIN_SPANISH)
        }
        remaining = matchAndMask(remaining, REGEX_MULTI_COMPOUND) {
            detected.add(StreamLanguage.MULTI)
        }
        remaining = matchAndMask(remaining, REGEX_SPANISH_COMPOUND) {
            detected.add(StreamLanguage.SPANISH)
        }
        remaining = matchAndMask(remaining, REGEX_ENGLISH_COMPOUND) {
            detected.add(StreamLanguage.ENGLISH)
        }

        // 3. Tokens individuales con coincidencia estricta de palabra completa
        if (REGEX_LATIN_SINGLE.containsMatchIn(remaining)) {
            detected.add(StreamLanguage.LATIN_SPANISH)
        }
        if (REGEX_SPANISH_SINGLE.containsMatchIn(remaining)) {
            detected.add(StreamLanguage.SPANISH)
        }
        if (REGEX_ENGLISH_SINGLE.containsMatchIn(remaining)) {
            detected.add(StreamLanguage.ENGLISH)
        }
        if (REGEX_MULTI_SINGLE.containsMatchIn(remaining)) {
            detected.add(StreamLanguage.MULTI)
        }
        if (REGEX_SUBS_SINGLE.containsMatchIn(remaining)) {
            detected.add(StreamLanguage.SUBTITLES)
        }

        if (detected.isEmpty()) return emptyList()

        // Orden canónico estable
        return StreamLanguage.entries.filter { it in detected }
    }

    fun detectTechTags(text: String?): List<StreamTechTag> {
        if (text.isNullOrBlank()) return emptyList()

        val tags = ArrayList<StreamTechTag>(7)
        if (REGEX_TECH_HDR.containsMatchIn(text)) tags.add(StreamTechTag.HDR)
        if (REGEX_TECH_DV.containsMatchIn(text)) tags.add(StreamTechTag.DOLBY_VISION)
        if (REGEX_TECH_10BIT.containsMatchIn(text)) tags.add(StreamTechTag.BIT_10)
        if (REGEX_TECH_HEVC.containsMatchIn(text)) tags.add(StreamTechTag.HEVC)
        if (REGEX_TECH_AV1.containsMatchIn(text)) tags.add(StreamTechTag.AV1)
        if (REGEX_TECH_ATMOS.containsMatchIn(text)) tags.add(StreamTechTag.ATMOS)
        if (REGEX_TECH_REMUX.containsMatchIn(text)) tags.add(StreamTechTag.REMUX)
        return tags
    }

    private fun matchAndMask(
        input: String,
        regex: Regex,
        onMatch: () -> Unit,
    ): String {
        if (!regex.containsMatchIn(input)) return input
        onMatch()
        return regex.replace(input) { match ->
            // Preserva el primer carácter si era un delimitador para no unir tokens vecinos.
            val group = match.groups[1] ?: return@replace " "
            val prefixLen = group.range.first - match.range.first
            val prefix = if (prefixLen > 0) match.value.substring(0, prefixLen) else ""
            "$prefix "
        }
    }
}
