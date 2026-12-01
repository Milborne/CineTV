package com.example.data.repository

import com.example.data.catalog.CatalogProgressKey
import com.example.data.iptv.ChannelFavoriteKey
import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.MediaType
import com.example.data.local.dao.FavoriteDao
import com.example.data.local.dao.PlaybackProgressDao
import com.example.data.local.entity.Channel
import com.example.data.local.entity.Favorite
import com.example.data.local.entity.PlaybackProgress
import kotlinx.coroutines.flow.Flow

class MediaRepository(
    private val favoriteDao: FavoriteDao,
    private val playbackProgressDao: PlaybackProgressDao,
) {

    suspend fun saveFavorite(favorite: Favorite): Long =
        favoriteDao.insertFavorite(favorite)

    suspend fun removeFavorite(favorite: Favorite) =
        favoriteDao.deleteFavorite(favorite)

    suspend fun removeFavoriteByStreamUrl(
        streamUrl: String,
        userId: String = DEFAULT_USER_ID,
    ) = favoriteDao.deleteFavoriteByStreamUrl(streamUrl = streamUrl, userId = userId)

    suspend fun getFavorites(userId: String = DEFAULT_USER_ID): List<Favorite> =
        favoriteDao.getFavoritesByUser(userId)

    fun observeFavorites(userId: String = DEFAULT_USER_ID): Flow<List<Favorite>> =
        favoriteDao.observeFavoritesByUser(userId)

    fun observeFavoritesByType(
        mediaType: String,
        userId: String = DEFAULT_USER_ID,
        limit: Int = FavoriteDao.DEFAULT_FAVORITES_LIMIT,
    ): Flow<List<Favorite>> = favoriteDao.observeFavoritesByUserAndType(
        userId = userId,
        mediaType = mediaType,
        limit = limit,
    )

    fun observeChannelFavoritesByList(
        listId: Long,
        userId: String = DEFAULT_USER_ID,
        limit: Int = FavoriteDao.DEFAULT_CHANNEL_FAVORITES_LIMIT,
    ): Flow<List<Favorite>> = favoriteDao.observeChannelFavoritesByList(
        userId = userId,
        listId = listId,
        limit = limit,
    )

    fun observeIsFavorite(
        streamUrl: String,
        userId: String = DEFAULT_USER_ID,
    ): Flow<Boolean> = favoriteDao.observeIsFavorite(streamUrl = streamUrl, userId = userId)

    suspend fun isFavorite(
        streamUrl: String,
        userId: String = DEFAULT_USER_ID,
    ): Boolean = favoriteDao.isFavorite(streamUrl = streamUrl, userId = userId)

    /**
     * Alterna un favorito de catálogo usando la clave canónica `cinemeta:<type>:<imdbId>`.
     * Devuelve `true` si quedó guardado en favoritos o `false` si se eliminó.
     */
    suspend fun toggleCatalogFavorite(
        favoriteKey: String,
        title: String,
        mediaType: String,
        posterUrl: String? = null,
        userId: String = DEFAULT_USER_ID,
    ): Boolean {
        return if (favoriteDao.isFavorite(streamUrl = favoriteKey, userId = userId)) {
            favoriteDao.deleteFavoriteByStreamUrl(streamUrl = favoriteKey, userId = userId)
            false
        } else {
            favoriteDao.insertFavorite(
                Favorite(
                    title = title,
                    streamUrl = favoriteKey,
                    mediaType = mediaType,
                    userId = userId,
                    posterUrl = posterUrl,
                ),
            )
            true
        }
    }

    /**
     * Alterna un canal de TV en Vivo usando la clave estable [ChannelFavoriteKey] que sobrevive
     * a recargas de listas M3U sin guardar la URL del stream en texto claro.
     */
    suspend fun toggleChannelFavorite(
        channel: Channel,
        userId: String = DEFAULT_USER_ID,
    ): Boolean {
        val key = ChannelFavoriteKey.buildKey(channel)
        return if (favoriteDao.isFavorite(streamUrl = key, userId = userId)) {
            favoriteDao.deleteFavoriteByStreamUrl(streamUrl = key, userId = userId)
            false
        } else {
            favoriteDao.insertFavorite(ChannelFavoriteKey.toFavorite(channel = channel, userId = userId))
            true
        }
    }

    suspend fun updateFavoritePosterUrl(
        streamUrl: String,
        posterUrl: String,
        userId: String = DEFAULT_USER_ID,
    ) {
        favoriteDao.updatePosterUrl(streamUrl = streamUrl, posterUrl = posterUrl, userId = userId)
    }

    suspend fun savePlaybackProgress(progress: PlaybackProgress) =
        playbackProgressDao.upsertProgress(progress)

    suspend fun getPlaybackProgress(streamUrl: String): PlaybackProgress? =
        playbackProgressDao.getProgressByStreamUrl(streamUrl)

    fun observePlaybackProgress(userId: String = DEFAULT_USER_ID): Flow<List<PlaybackProgress>> =
        playbackProgressDao.observeProgressByUser(userId)

    fun observeContinueWatching(
        userId: String = DEFAULT_USER_ID,
        limit: Int = PlaybackProgressDao.CONTINUE_WATCHING_LIMIT,
    ): Flow<List<PlaybackProgress>> = playbackProgressDao.observeContinueWatching(
        userId = userId,
        limit = limit,
    )

    suspend fun removePlaybackProgress(streamUrl: String) =
        playbackProgressDao.deleteProgressByStreamUrl(streamUrl)

    /**
     * Quita un elemento de "Continuar viendo". Para series limpia todos los episodios en curso
     * de esa serie para que no reaparezca un episodio anterior al quitarla.
     */
    suspend fun removeContinueWatchingItem(
        progress: PlaybackProgress,
        userId: String = DEFAULT_USER_ID,
    ) {
        val resolvedSeriesId = resolveSeriesIdForProgress(progress)
        if (resolvedSeriesId != null) {
            playbackProgressDao.deleteProgressForSeries(
                seriesId = resolvedSeriesId,
                seriesKeyPrefix = "cinemeta:series:$resolvedSeriesId:",
                userId = userId,
            )
        } else {
            playbackProgressDao.deleteProgressByStreamUrl(progress.streamUrl)
        }
    }

    /**
     * Marca un elemento de "Continuar viendo" como visto (progreso al 100%, fuera de la fila).
     * Si es una serie, limpia episodios anteriores en curso para que no reaparezcan.
     */
    suspend fun markContinueWatchingAsWatched(
        progress: PlaybackProgress,
        nowMs: Long = System.currentTimeMillis(),
        userId: String = DEFAULT_USER_ID,
    ) {
        val resolvedSeriesId = resolveSeriesIdForProgress(progress)
        if (resolvedSeriesId != null) {
            playbackProgressDao.deleteProgressForSeries(
                seriesId = resolvedSeriesId,
                seriesKeyPrefix = "cinemeta:series:$resolvedSeriesId:",
                userId = userId,
            )
        }
        val watchedDuration = progress.durationMs.takeIf { it > 0L }
            ?: progress.positionMs.coerceAtLeast(PlaybackProgressDao.CONTINUE_WATCHING_MIN_POSITION_MS)
        playbackProgressDao.upsertProgress(
            progress.copy(
                positionMs = watchedDuration,
                durationMs = watchedDuration,
                lastUpdated = nowMs,
                userId = userId,
            ),
        )
    }

    suspend fun updateProgressMetadata(
        streamUrl: String,
        title: String?,
        posterUrl: String?,
        mediaType: String?,
        seriesId: String?,
        season: Int?,
        episode: Int?,
        episodeTitle: String?,
    ) {
        playbackProgressDao.updateMetadata(
            streamUrl = streamUrl,
            title = title,
            posterUrl = posterUrl,
            mediaType = mediaType,
            seriesId = seriesId,
            season = season,
            episode = episode,
            episodeTitle = episodeTitle,
        )
    }

    private fun resolveSeriesIdForProgress(progress: PlaybackProgress): String? {
        val parsed = CatalogProgressKey.parse(progress.streamUrl)
        if (parsed != null && parsed.mediaType.roomMediaType == MediaType.SERIES) {
            return parsed.imdbId
        }
        if (progress.mediaType == MediaType.SERIES && !progress.seriesId.isNullOrBlank()) {
            return progress.seriesId
        }
        return null
    }
}
