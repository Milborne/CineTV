package com.example.data.catalog

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import org.json.JSONArray
import org.json.JSONObject

/**
 * Constructor de URLs y parser JSON (`org.json`) para el protocolo Stremio / Cinemeta.
 */
object CinemetaParser {

    const val DEFAULT_BASE_URL = "https://v3-cinemeta.strem.io"

    private val GENRE_SPANISH_MAP: Map<String, String> = mapOf(
        "Action" to "Acción",
        "Adventure" to "Aventura",
        "Animation" to "Animación",
        "Biography" to "Biografía",
        "Comedy" to "Comedia",
        "Crime" to "Crimen",
        "Documentary" to "Documental",
        "Drama" to "Drama",
        "Family" to "Familia",
        "Fantasy" to "Fantasía",
        "Film-Noir" to "Cine negro",
        "Game-Show" to "Concursos",
        "History" to "Historia",
        "Horror" to "Terror",
        "Music" to "Música",
        "Musical" to "Musical",
        "Mystery" to "Misterio",
        "News" to "Noticias",
        "Reality-TV" to "Reality",
        "Romance" to "Romance",
        "Sci-Fi" to "Ciencia ficción",
        "Short" to "Cortos",
        "Sport" to "Deportes",
        "Talk-Show" to "Entrevistas",
        "Thriller" to "Suspenso",
        "War" to "Bélica",
        "Western" to "Western",
    )

    private val FALLBACK_MOVIE_GENRE_SLUGS = listOf(
        "Action",
        "Adventure",
        "Animation",
        "Biography",
        "Comedy",
        "Crime",
        "Documentary",
        "Drama",
        "Family",
        "Fantasy",
        "History",
        "Horror",
        "Music",
        "Mystery",
        "Romance",
        "Sci-Fi",
        "Sport",
        "Thriller",
        "War",
        "Western",
    )

    private val FALLBACK_SERIES_GENRE_SLUGS = listOf(
        "Action",
        "Adventure",
        "Animation",
        "Biography",
        "Comedy",
        "Crime",
        "Documentary",
        "Drama",
        "Family",
        "Fantasy",
        "History",
        "Horror",
        "Mystery",
        "Reality-TV",
        "Romance",
        "Sci-Fi",
        "Sport",
        "Talk-Show",
        "Thriller",
        "War",
        "Western",
    )

    fun localizeGenre(slug: String): CatalogGenre {
        val cleanSlug = slug.trim()
        val localized = GENRE_SPANISH_MAP[cleanSlug]
            ?: GENRE_SPANISH_MAP.entries.firstOrNull { it.key.equals(cleanSlug, ignoreCase = true) }?.value
            ?: cleanSlug
        return CatalogGenre(slug = cleanSlug, displayName = localized)
    }

    fun fallbackGenres(type: CatalogMediaType): List<CatalogGenre> {
        val slugs = when (type) {
            CatalogMediaType.MOVIE -> FALLBACK_MOVIE_GENRE_SLUGS
            CatalogMediaType.SERIES -> FALLBACK_SERIES_GENRE_SLUGS
        }
        return slugs.map { localizeGenre(it) }
    }

    fun buildManifestUrl(baseUrl: String = DEFAULT_BASE_URL): String {
        val normalized = baseUrl.trim().trimEnd('/')
        return "$normalized/manifest.json"
    }

    fun buildCatalogUrl(
        type: CatalogMediaType,
        genre: String? = null,
        searchQuery: String? = null,
        skip: Int = 0,
        baseUrl: String = DEFAULT_BASE_URL,
    ): String {
        val normalizedBase = baseUrl.trim().trimEnd('/')
        val safeSkip = skip.coerceAtLeast(0)
        val cleanSearch = searchQuery?.trim().takeUnless { it.isNullOrEmpty() }
        val cleanGenre = genre?.trim().takeUnless { it.isNullOrEmpty() }

        val extraParts = mutableListOf<String>()
        if (cleanSearch != null) {
            extraParts.add("search=${encodePathParam(cleanSearch)}")
            if (safeSkip > 0) {
                extraParts.add("skip=$safeSkip")
            }
        } else {
            if (cleanGenre != null) {
                extraParts.add("genre=${encodePathParam(cleanGenre)}")
            }
            if (safeSkip > 0) {
                extraParts.add("skip=$safeSkip")
            }
        }

        return if (extraParts.isEmpty()) {
            "$normalizedBase/catalog/${type.apiValue}/top.json"
        } else {
            "$normalizedBase/catalog/${type.apiValue}/top/${extraParts.joinToString("&")}.json"
        }
    }

    fun buildMetaUrl(
        type: CatalogMediaType,
        imdbId: String,
        baseUrl: String = DEFAULT_BASE_URL,
    ): String {
        val normalizedBase = baseUrl.trim().trimEnd('/')
        val cleanId = imdbId.trim()
        return "$normalizedBase/meta/${type.apiValue}/${encodePathParam(cleanId)}.json"
    }

    fun encodePathParam(value: String): String {
        return URLEncoder.encode(value, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
    }

    fun parseCatalogPage(
        jsonText: String,
        fallbackType: CatalogMediaType,
        isSearch: Boolean = false,
    ): CatalogPage {
        val root = JSONObject(jsonText)
        val metasArray = root.optJSONArray("metas") ?: return CatalogPage(
            items = emptyList(),
            hasMore = false,
            receivedCount = 0,
        )

        val rawCount = metasArray.length()
        val items = ArrayList<CatalogItem>(rawCount)
        val seenIds = HashSet<String>(rawCount)

        for (index in 0 until rawCount) {
            val obj = metasArray.optJSONObject(index) ?: continue
            val item = parseCatalogItem(obj, fallbackType) ?: continue
            if (seenIds.add(item.id)) {
                items.add(item)
            }
        }

        // Búsquedas en Cinemeta no se paginan a menos que el servidor indique explícitamente más páginas.
        val hasMoreFromServer = if (root.has("hasMore")) {
            root.optBoolean("hasMore", false)
        } else {
            !isSearch && items.isNotEmpty()
        }

        return CatalogPage(
            items = items,
            hasMore = if (items.isEmpty()) false else hasMoreFromServer,
            receivedCount = rawCount,
        )
    }

    fun parseMediaDetail(
        jsonText: String,
        fallbackType: CatalogMediaType,
        fallbackId: String,
    ): MediaDetail {
        val root = JSONObject(jsonText)
        val metaObj = root.optJSONObject("meta") ?: root

        val id = metaObj.optNonBlankString("id") ?: fallbackId
        val resolvedType = CatalogMediaType.fromApiValue(metaObj.optNonBlankString("type")) ?: fallbackType
        val name = metaObj.optNonBlankString("name") ?: id
        val posterUrl = normalizeImageUrl(metaObj.optNonBlankString("poster"))
        val backgroundUrl = normalizeImageUrl(metaObj.optNonBlankString("background"))
        val year = extractYearDisplay(metaObj)
        val description = metaObj.optNonBlankString("description")
        val genres = parseStringList(metaObj.optJSONArray("genres"))
        val imdbRating = normalizeRating(metaObj.optNonBlankString("imdbRating"))
        val runtime = normalizeRuntime(metaObj.optNonBlankString("runtime"))
        val seasons = if (resolvedType == CatalogMediaType.SERIES) {
            parseSeasons(metaObj.optJSONArray("videos"), fallbackId = id)
        } else {
            emptyList()
        }

        return MediaDetail(
            id = id,
            type = resolvedType,
            name = name,
            posterUrl = posterUrl,
            backgroundUrl = backgroundUrl,
            year = year,
            description = description,
            genres = genres,
            imdbRating = imdbRating,
            runtime = runtime,
            seasons = seasons,
        )
    }

    fun parseManifestGenres(
        jsonText: String,
        type: CatalogMediaType,
    ): List<CatalogGenre> {
        val root = JSONObject(jsonText)
        val catalogs = root.optJSONArray("catalogs") ?: return emptyList()

        var bestCatalog: JSONObject? = null
        for (index in 0 until catalogs.length()) {
            val catalog = catalogs.optJSONObject(index) ?: continue
            val catalogType = catalog.optNonBlankString("type")
            if (!catalogType.equals(type.apiValue, ignoreCase = true)) continue
            val catalogId = catalog.optNonBlankString("id")
            if (catalogId.equals("top", ignoreCase = true)) {
                bestCatalog = catalog
                break
            }
            if (bestCatalog == null) {
                bestCatalog = catalog
            }
        }

        val targetCatalog = bestCatalog ?: return emptyList()
        val rawSlugs = mutableListOf<String>()

        // Formato estándar Stremio v3: extra[].options cuando name == "genre"
        val extraArray = targetCatalog.optJSONArray("extra")
        if (extraArray != null) {
            for (i in 0 until extraArray.length()) {
                val extraObj = extraArray.optJSONObject(i) ?: continue
                if (extraObj.optNonBlankString("name").equals("genre", ignoreCase = true)) {
                    rawSlugs.addAll(parseStringList(extraObj.optJSONArray("options")))
                    break
                }
            }
        }

        // Respaldo Stremio clásico: genres[] en el objeto de catálogo
        if (rawSlugs.isEmpty()) {
            rawSlugs.addAll(parseStringList(targetCatalog.optJSONArray("genres")))
        }

        return rawSlugs
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .map { localizeGenre(it) }
    }

    internal fun parseSeasons(
        videosArray: JSONArray?,
        fallbackId: String = "",
    ): List<SeasonGroup> {
        if (videosArray == null || videosArray.length() == 0) return emptyList()

        val grouped = LinkedHashMap<Int, MutableList<EpisodeItem>>()
        for (index in 0 until videosArray.length()) {
            val video = videosArray.optJSONObject(index) ?: continue
            val season = video.optIntOrNull("season") ?: continue
            if (season < 0) continue

            val episodeNumber = video.optIntOrNull("episode")
                ?: video.optIntOrNull("number")
                ?: (index + 1)
            val episodeId = video.optNonBlankString("id")
                ?: "$fallbackId:$season:$episodeNumber"
            val title = video.optNonBlankString("title")
                ?: video.optNonBlankString("name")
                ?: "Episodio $episodeNumber"
            val released = formatReleaseDate(video.optNonBlankString("released"))

            val list = grouped.getOrPut(season) { mutableListOf() }
            list.add(
                EpisodeItem(
                    id = episodeId,
                    season = season,
                    episode = episodeNumber,
                    title = title,
                    released = released,
                ),
            )
        }

        if (grouped.isEmpty()) return emptyList()

        val hasRegularSeasons = grouped.keys.any { it > 0 }
        val filteredSeasons = if (hasRegularSeasons) {
            grouped.filterKeys { it > 0 }
        } else {
            grouped
        }

        return filteredSeasons.entries
            .sortedBy { it.key }
            .map { (seasonNumber, episodes) ->
                SeasonGroup(
                    seasonNumber = seasonNumber,
                    episodes = episodes.sortedWith(
                        compareBy<EpisodeItem> { it.episode }.thenBy { it.id },
                    ),
                )
            }
    }

    private fun parseCatalogItem(
        obj: JSONObject,
        fallbackType: CatalogMediaType,
    ): CatalogItem? {
        val id = obj.optNonBlankString("id") ?: return null
        val name = obj.optNonBlankString("name") ?: return null
        val type = CatalogMediaType.fromApiValue(obj.optNonBlankString("type")) ?: fallbackType

        return CatalogItem(
            id = id,
            type = type,
            name = name,
            posterUrl = normalizeImageUrl(obj.optNonBlankString("poster")),
            backgroundUrl = normalizeImageUrl(obj.optNonBlankString("background")),
            year = extractYearDisplay(obj),
            description = obj.optNonBlankString("description"),
            genres = parseStringList(obj.optJSONArray("genres")),
            imdbRating = normalizeRating(obj.optNonBlankString("imdbRating")),
            runtime = normalizeRuntime(obj.optNonBlankString("runtime")),
        )
    }

    private fun extractYearDisplay(obj: JSONObject): String? {
        val releaseInfo = obj.optNonBlankString("releaseInfo")
        if (releaseInfo != null) {
            val cleaned = releaseInfo.trim().trimEnd('-', '–', '—')
            if (cleaned.isNotEmpty()) return cleaned
        }
        val rawYear = obj.opt("year")
        return when (rawYear) {
            is Number -> rawYear.toInt().takeIf { it > 0 }?.toString()
            is String -> rawYear.trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            else -> null
        }
    }

    private fun normalizeImageUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            null
        }
    }

    private fun normalizeRating(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() ||
            trimmed.equals("N/A", ignoreCase = true) ||
            trimmed.equals("null", ignoreCase = true)
        ) {
            return null
        }
        return trimmed
    }

    private fun normalizeRuntime(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() ||
            trimmed.equals("N/A", ignoreCase = true) ||
            trimmed.equals("null", ignoreCase = true)
        ) {
            return null
        }
        return trimmed
    }

    internal fun formatReleaseDate(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        // Formato ISO típico de Cinemeta: 2008-01-20T05:00:00.000Z -> 20/01/2008
        val isoMatch = ISO_DATE_PREFIX_REGEX.find(trimmed)
        if (isoMatch != null) {
            val year = isoMatch.groupValues[1]
            val month = isoMatch.groupValues[2]
            val day = isoMatch.groupValues[3]
            return "$day/$month/$year"
        }
        return trimmed
    }

    private fun parseStringList(array: JSONArray?): List<String> {
        if (array == null || array.length() == 0) return emptyList()
        val result = ArrayList<String>(array.length())
        for (i in 0 until array.length()) {
            val raw = array.optString(i, "").trim()
            if (raw.isNotEmpty() && !raw.equals("null", ignoreCase = true)) {
                result.add(raw)
            }
        }
        return result
    }

    private fun JSONObject.optNonBlankString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val value = opt(key) ?: return null
        val text = value.toString().trim()
        if (text.isEmpty() || text.equals("null", ignoreCase = true)) return null
        return text
    }

    private fun JSONObject.optIntOrNull(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        val raw = opt(key) ?: return null
        return when (raw) {
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull()
            else -> null
        }
    }

    private val ISO_DATE_PREFIX_REGEX = Regex("^(\\d{4})-(\\d{2})-(\\d{2})")
}
