package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.entity.Favorite
import kotlinx.coroutines.flow.Flow

@Dao
interface FavoriteDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFavorite(favorite: Favorite): Long

    @Delete
    suspend fun deleteFavorite(favorite: Favorite)

    @Query("DELETE FROM favorites WHERE streamUrl = :streamUrl AND userId = :userId")
    suspend fun deleteFavoriteByStreamUrl(
        streamUrl: String,
        userId: String = DEFAULT_USER_ID,
    )

    @Query("SELECT * FROM favorites WHERE userId = :userId ORDER BY id DESC")
    suspend fun getFavoritesByUser(userId: String = DEFAULT_USER_ID): List<Favorite>

    @Query("SELECT * FROM favorites WHERE userId = :userId ORDER BY id DESC")
    fun observeFavoritesByUser(userId: String = DEFAULT_USER_ID): Flow<List<Favorite>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE streamUrl = :streamUrl AND userId = :userId)")
    fun observeIsFavorite(
        streamUrl: String,
        userId: String = DEFAULT_USER_ID,
    ): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE streamUrl = :streamUrl AND userId = :userId)")
    suspend fun isFavorite(
        streamUrl: String,
        userId: String = DEFAULT_USER_ID,
    ): Boolean

    @Query(
        """
        SELECT * FROM favorites
        WHERE userId = :userId AND mediaType = :mediaType
        ORDER BY id DESC
        LIMIT :limit
        """,
    )
    fun observeFavoritesByUserAndType(
        userId: String = DEFAULT_USER_ID,
        mediaType: String,
        limit: Int = DEFAULT_FAVORITES_LIMIT,
    ): Flow<List<Favorite>>

    @Query(
        """
        SELECT * FROM favorites
        WHERE userId = :userId AND mediaType = 'LIVE_TV' AND iptvListId = :listId
        ORDER BY id DESC
        LIMIT :limit
        """,
    )
    fun observeChannelFavoritesByList(
        userId: String = DEFAULT_USER_ID,
        listId: Long,
        limit: Int = DEFAULT_CHANNEL_FAVORITES_LIMIT,
    ): Flow<List<Favorite>>

    @Query(
        """
        UPDATE favorites
        SET posterUrl = :posterUrl
        WHERE streamUrl = :streamUrl AND userId = :userId
        """,
    )
    suspend fun updatePosterUrl(
        streamUrl: String,
        posterUrl: String,
        userId: String = DEFAULT_USER_ID,
    )

    companion object {
        const val DEFAULT_FAVORITES_LIMIT = 100
        const val DEFAULT_CHANNEL_FAVORITES_LIMIT = 200
    }
}
