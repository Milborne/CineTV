package com.example.data.catalog

import androidx.compose.runtime.Immutable
import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.MediaType
import com.example.data.local.entity.Favorite

enum class CatalogMediaType(
    val apiValue: String,
    val roomMediaType: String,
) {
    MOVIE(apiValue = "movie", roomMediaType = MediaType.MOVIE),
    SERIES(apiValue = "series", roomMediaType = MediaType.SERIES);

    companion object {
        fun fromApiValue(raw: String?): CatalogMediaType? {
            return when (raw?.trim()?.lowercase()) {
                "movie" -> MOVIE
                "series" -> SERIES
                else -> null
            }
        }
    }
}

@Immutable
data class CatalogGenre(
    val slug: String,
    val displayName: String,
)

@Immutable
data class CatalogItem(
    val id: String,
    val type: CatalogMediaType,
    val name: String,
    val posterUrl: String? = null,
    val backgroundUrl: String? = null,
    val year: String? = null,
    val description: String? = null,
    val genres: List<String> = emptyList(),
    val imdbRating: String? = null,
    val runtime: String? = null,
)

@Immutable
data class CatalogPage(
    val items: List<CatalogItem>,
    val hasMore: Boolean,
    val receivedCount: Int = items.size,
)

@Immutable
data class EpisodeItem(
    val id: String,
    val season: Int,
    val episode: Int,
    val title: String,
    val released: String? = null,
)

@Immutable
data class SeasonGroup(
    val seasonNumber: Int,
    val episodes: List<EpisodeItem>,
)

@Immutable
data class MediaDetail(
    val id: String,
    val type: CatalogMediaType,
    val name: String,
    val posterUrl: String? = null,
    val backgroundUrl: String? = null,
    val year: String? = null,
    val description: String? = null,
    val genres: List<String> = emptyList(),
    val imdbRating: String? = null,
    val runtime: String? = null,
    val seasons: List<SeasonGroup> = emptyList(),
)

enum class CatalogErrorType {
    NO_NETWORK,
    TIMEOUT,
    HTTP_ERROR,
    BAD_RESPONSE,
    UNKNOWN,
}

sealed interface CatalogResult<out T> {
    data class Success<T>(val data: T) : CatalogResult<T>
    data class Error(
        val type: CatalogErrorType,
        val message: String,
    ) : CatalogResult<Nothing>
}

data class ParsedCatalogFavoriteKey(
    val type: CatalogMediaType,
    val imdbId: String,
)

/**
 * Helper para reutilizar la tabla `favorites` de Room v3 sin cambiar el esquema.
 *
 * Clave canónica en `Favorite.streamUrl`: `"cinemeta:<type>:<imdbId>"` (ej. `"cinemeta:movie:tt1234567"`).
 * Nota: la entidad `Favorite` actual solo posee `id`, `title`, `streamUrl`, `mediaType` y `userId`,
 * sin columna para póster; para mantener Room en v3 sin migraciones, el póster se obtiene desde el
 * catálogo/caché por IMDb ID.
 *
 * También expone [isCatalogKey] e [isPlayableStreamUrl] para garantizar que ninguna pantalla ni
 * reproductor intente abrir esta clave lógica como si fuera una URL reproducible.
 */
object CatalogFavoriteKey {
    private const val PREFIX = "cinemeta:"

    fun buildKey(type: CatalogMediaType, imdbId: String): String {
        val cleanId = imdbId.trim()
        require(cleanId.isNotEmpty()) { "imdbId no puede estar vacío" }
        return "$PREFIX${type.apiValue}:$cleanId"
    }

    fun isCatalogKey(rawUrl: String?): Boolean {
        return rawUrl?.trim()?.startsWith(PREFIX, ignoreCase = true) == true
    }

    fun isPlayableStreamUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty() || isCatalogKey(trimmed)) return false
        return trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("magnet:", ignoreCase = true) ||
            trimmed.startsWith("rtsp://", ignoreCase = true) ||
            trimmed.startsWith("rtmp://", ignoreCase = true) ||
            trimmed.startsWith("content://", ignoreCase = true) ||
            trimmed.startsWith("file://", ignoreCase = true)
    }

    fun parseKey(rawUrl: String?): ParsedCatalogFavoriteKey? {
        val trimmed = rawUrl?.trim() ?: return null
        if (!trimmed.startsWith(PREFIX, ignoreCase = true)) return null
        val remainder = trimmed.substring(PREFIX.length)
        val sepIndex = remainder.indexOf(':')
        if (sepIndex <= 0 || sepIndex >= remainder.lastIndex) return null
        val type = CatalogMediaType.fromApiValue(remainder.substring(0, sepIndex)) ?: return null
        val imdbId = remainder.substring(sepIndex + 1).trim()
        if (imdbId.isEmpty()) return null
        return ParsedCatalogFavoriteKey(type = type, imdbId = imdbId)
    }

    fun toFavorite(
        item: CatalogItem,
        userId: String = DEFAULT_USER_ID,
    ): Favorite = Favorite(
        title = item.name,
        streamUrl = buildKey(item.type, item.id),
        mediaType = item.type.roomMediaType,
        userId = userId,
        posterUrl = item.posterUrl,
    )

    fun toFavorite(
        detail: MediaDetail,
        userId: String = DEFAULT_USER_ID,
    ): Favorite = Favorite(
        title = detail.name,
        streamUrl = buildKey(detail.type, detail.id),
        mediaType = detail.type.roomMediaType,
        userId = userId,
        posterUrl = detail.posterUrl,
    )
}

data class ParsedCatalogProgressKey(
    val mediaType: CatalogMediaType,
    val imdbId: String,
    val season: Int? = null,
    val episode: Int? = null,
)

/**
 * Interpreta las claves estables de progreso guardadas en `PlaybackProgress.streamUrl`:
 * - Películas: `cinemeta:movie:<imdbId>`
 * - Episodios de series: `cinemeta:series:<imdbId>:<season>:<episode>`
 */
object CatalogProgressKey {
    private const val PREFIX = "cinemeta:"

    fun parse(rawKey: String?): ParsedCatalogProgressKey? {
        val trimmed = rawKey?.trim() ?: return null
        if (!trimmed.startsWith(PREFIX, ignoreCase = true)) return null
        val parts = trimmed.substring(PREFIX.length).split(':')
        if (parts.size < 2) return null
        val type = CatalogMediaType.fromApiValue(parts[0]) ?: return null
        val imdbId = parts[1].trim()
        if (imdbId.isEmpty()) return null
        return when (type) {
            CatalogMediaType.MOVIE -> ParsedCatalogProgressKey(
                mediaType = CatalogMediaType.MOVIE,
                imdbId = imdbId,
            )

            CatalogMediaType.SERIES -> ParsedCatalogProgressKey(
                mediaType = CatalogMediaType.SERIES,
                imdbId = imdbId,
                season = parts.getOrNull(2)?.toIntOrNull(),
                episode = parts.getOrNull(3)?.toIntOrNull(),
            )
        }
    }
}
