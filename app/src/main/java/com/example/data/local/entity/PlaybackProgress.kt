package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.local.DEFAULT_USER_ID

@Entity(
    tableName = "playback_progress",
    indices = [
        Index(value = ["userId"]),
        Index(value = ["userId", "lastUpdated"]),
    ],
)
data class PlaybackProgress(
    @PrimaryKey
    val streamUrl: String,
    val positionMs: Long,
    val durationMs: Long,
    val lastUpdated: Long,
    val userId: String = DEFAULT_USER_ID,
    val title: String? = null,
    val posterUrl: String? = null,
    val mediaType: String? = null,
    val seriesId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
)
