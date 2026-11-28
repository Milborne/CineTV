package com.example.data.local.entity

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

const val DEFAULT_CHANNEL_GROUP: String = "Sin categoría"

@Immutable
@Entity(
    tableName = "channels",
    foreignKeys = [
        ForeignKey(
            entity = IptvList::class,
            parentColumns = ["id"],
            childColumns = ["listId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["listId", "groupTitle"]),
    ],
)
data class Channel(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val listId: Long,
    val name: String,
    val groupTitle: String = DEFAULT_CHANNEL_GROUP,
    val logoUrl: String? = null,
    val streamUrl: String,
    val tvgId: String? = null,
    val position: Int,
)

@Immutable
data class ChannelCategory(
    val groupTitle: String,
    val channelCount: Int,
)
