package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.local.DEFAULT_USER_ID

@Entity(
    tableName = "playback_progress",
    indices = [
        Index(value = ["userId"]),
    ],
)
data class PlaybackProgress(
    @PrimaryKey
    val streamUrl: String,
    val positionMs: Long,
    val durationMs: Long,
    val lastUpdated: Long,
    val userId: String = DEFAULT_USER_ID,
)
