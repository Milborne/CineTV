package com.example.ui.favorites

import androidx.compose.runtime.Immutable
import com.example.data.catalog.CatalogFavoriteKey
import com.example.data.catalog.CatalogItem
import com.example.data.catalog.CatalogMediaType
import com.example.data.local.entity.Channel
import com.example.data.local.entity.Favorite
import com.example.data.local.entity.PlaybackProgress
import com.example.data.streams.StreamTarget

@Immutable
enum class FavoritesFeedbackKind {
    FAVORITE_REMOVED,
    CONTINUE_WATCHING_REMOVED,
    MARKED_AS_WATCHED,
    CHANNEL_UNAVAILABLE,
}

@Immutable
data class ContinueWatchingItem(
    val itemKey: String,
    val progress: PlaybackProgress,
    val title: String,
    val posterUrl: String?,
    val mediaType: CatalogMediaType?,
    val imdbId: String?,
    val season: Int?,
    val episode: Int?,
    val episodeTitle: String?,
    val progressFraction: Float,
) {
    val episodeBadge: String?
        get() = if (mediaType == CatalogMediaType.SERIES && season != null && episode != null) {
            "T$season E$episode"
        } else {
            null
        }

    val isDirectPlayable: Boolean
        get() = CatalogFavoriteKey.isPlayableStreamUrl(progress.streamUrl)

    fun toStreamTarget(): StreamTarget? {
        val type = mediaType ?: return null
        val cleanImdbId = imdbId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return StreamTarget(
            mediaType = type,
            imdbId = cleanImdbId,
            title = title,
            season = if (type == CatalogMediaType.SERIES) season else null,
            episode = if (type == CatalogMediaType.SERIES) episode else null,
            episodeTitle = if (type == CatalogMediaType.SERIES) episodeTitle else null,
            episodeId = if (type == CatalogMediaType.SERIES && season != null && episode != null) {
                "$cleanImdbId:$season:$episode"
            } else {
                null
            },
            posterUrl = posterUrl,
        )
    }
}

@Immutable
data class FavoriteMediaItem(
    val itemKey: String,
    val favorite: Favorite,
    val title: String,
    val posterUrl: String?,
    val catalogItem: CatalogItem?,
)

@Immutable
data class FavoriteChannelItem(
    val itemKey: String,
    val favorite: Favorite,
    val name: String,
    val logoUrl: String?,
    val resolvedChannel: Channel?,
) {
    val isAvailable: Boolean
        get() = resolvedChannel != null
}

@Immutable
data class FavoritesUiState(
    val hasLoaded: Boolean = false,
    val continueWatching: List<ContinueWatchingItem> = emptyList(),
    val movies: List<FavoriteMediaItem> = emptyList(),
    val series: List<FavoriteMediaItem> = emptyList(),
    val channels: List<FavoriteChannelItem> = emptyList(),
    val feedbackKind: FavoritesFeedbackKind? = null,
    val feedbackTick: Int = 0,
) {
    val isCompletelyEmpty: Boolean
        get() = hasLoaded &&
            continueWatching.isEmpty() &&
            movies.isEmpty() &&
            series.isEmpty() &&
            channels.isEmpty()

    fun orderedSectionKeys(): List<List<String>> = listOf(
        continueWatching.map { it.itemKey },
        movies.map { it.itemKey },
        series.map { it.itemKey },
        channels.map { it.itemKey },
    ).filter { it.isNotEmpty() }
}

/**
 * Resolución determinista de foco para la pantalla de Favoritos:
 * - Al volver desde Detalle o Reproductor, enfoca el mismo ítem si aún existe.
 * - Al eliminar un ítem, mueve el foco al vecino (siguiente en la sección, luego anterior,
 *   luego sección adyacente, o null para enfocar el botón Volver si quedó vacío).
 */
object FavoritesFocusResolver {

    fun resolveInitialFocus(
        sections: List<List<String>>,
        preferredKey: String?,
    ): String? {
        if (preferredKey != null && sections.any { preferredKey in it }) {
            return preferredKey
        }
        return sections.firstOrNull { it.isNotEmpty() }?.firstOrNull()
    }

    fun resolveNextFocusAfterRemoval(
        sections: List<List<String>>,
        removedKey: String,
    ): String? {
        val sectionIndex = sections.indexOfFirst { removedKey in it }
        if (sectionIndex < 0) {
            return sections.firstOrNull { it.isNotEmpty() }?.firstOrNull()
        }
        val section = sections[sectionIndex]
        val itemIndex = section.indexOf(removedKey)
        if (itemIndex + 1 < section.size) {
            return section[itemIndex + 1]
        }
        if (itemIndex - 1 >= 0) {
            return section[itemIndex - 1]
        }
        // La sección quedará vacía: buscar siguiente sección no vacía, o la anterior.
        for (nextIdx in (sectionIndex + 1) until sections.size) {
            val candidate = sections[nextIdx].firstOrNull()
            if (candidate != null) return candidate
        }
        for (prevIdx in (sectionIndex - 1) downTo 0) {
            val candidate = sections[prevIdx].lastOrNull()
            if (candidate != null) return candidate
        }
        return null
    }
}
