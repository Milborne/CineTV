package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.entity.PlaybackProgress
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaybackProgressDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgress(progress: PlaybackProgress)

    @Query("SELECT * FROM playback_progress WHERE streamUrl = :streamUrl LIMIT 1")
    suspend fun getProgressByStreamUrl(streamUrl: String): PlaybackProgress?

    @Query("SELECT * FROM playback_progress WHERE userId = :userId ORDER BY lastUpdated DESC")
    fun observeProgressByUser(userId: String = DEFAULT_USER_ID): Flow<List<PlaybackProgress>>

    @Query("DELETE FROM playback_progress WHERE streamUrl = :streamUrl")
    suspend fun deleteProgressByStreamUrl(streamUrl: String)
}
