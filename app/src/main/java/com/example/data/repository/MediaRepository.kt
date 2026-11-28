package com.example.data.repository

import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.dao.FavoriteDao
import com.example.data.local.dao.PlaybackProgressDao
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
                ),
            )
            true
        }
    }

    suspend fun savePlaybackProgress(progress: PlaybackProgress) =
        playbackProgressDao.upsertProgress(progress)

    suspend fun getPlaybackProgress(streamUrl: String): PlaybackProgress? =
        playbackProgressDao.getProgressByStreamUrl(streamUrl)

    fun observePlaybackProgress(userId: String = DEFAULT_USER_ID): Flow<List<PlaybackProgress>> =
        playbackProgressDao.observeProgressByUser(userId)

    suspend fun removePlaybackProgress(streamUrl: String) =
        playbackProgressDao.deleteProgressByStreamUrl(streamUrl)
}
