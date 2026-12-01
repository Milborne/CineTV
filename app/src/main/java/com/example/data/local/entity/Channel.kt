package com.example.data.local.entity

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.iptv.ChannelCategoryNormalizer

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
        Index(value = ["listId", "name"]),
        Index(value = ["listId", "isDuplicate", "primaryCategoryKey", "position"]),
        Index(value = ["normalizedName"]),
        Index(value = ["primaryCategoryKey"]),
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
    @ColumnInfo(defaultValue = "'Sin categoría'")
    val primaryCategory: String = ChannelCategoryNormalizer.extractFirstCategoryDisplay(groupTitle),
    @ColumnInfo(defaultValue = "'sin categoria'")
    val primaryCategoryKey: String = ChannelCategoryNormalizer.normalizeCategoryKey(primaryCategory),
    @ColumnInfo(defaultValue = "''")
    val normalizedName: String = ChannelCategoryNormalizer.normalizeForSearch(name),
    @ColumnInfo(defaultValue = "'sin categoria'")
    val normalizedGroupTitle: String = ChannelCategoryNormalizer.normalizeForSearch(groupTitle),
    @ColumnInfo(defaultValue = "0")
    val isDuplicate: Boolean = false,
) {
    fun displayCategory(groupByFirstCategory: Boolean): String =
        if (groupByFirstCategory) primaryCategory else groupTitle

    fun effectiveCategoryKey(groupByFirstCategory: Boolean): String =
        if (groupByFirstCategory) primaryCategoryKey else groupTitle
}

@Immutable
data class ChannelCategory(
    val groupTitle: String,
    val channelCount: Int,
    val categoryKey: String = groupTitle,
)
