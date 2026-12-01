package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.local.DEFAULT_USER_ID

@Entity(
    tableName = "favorites",
    indices = [
        Index(value = ["userId", "streamUrl"], unique = true),
        Index(value = ["userId", "mediaType"]),
    ],
)
data class Favorite(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val title: String,
    val streamUrl: String,
    val mediaType: String,
    val userId: String = DEFAULT_USER_ID,
    val posterUrl: String? = null,
    val iptvListId: Long? = null,
    val channelNormalizedName: String? = null,
)
