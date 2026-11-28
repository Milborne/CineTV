package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.entity.Channel
import com.example.data.local.entity.ChannelCategory
import kotlinx.coroutines.flow.Flow

@Dao
interface ChannelDao {

    @Query(
        """
        SELECT groupTitle, COUNT(*) AS channelCount
        FROM channels
        WHERE listId = :listId
        GROUP BY groupTitle
        ORDER BY MIN(position) ASC
        """,
    )
    fun observeCategories(listId: Long): Flow<List<ChannelCategory>>

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle
        ORDER BY position ASC
        """,
    )
    fun observeChannelsByCategory(
        listId: Long,
        groupTitle: String,
    ): Flow<List<Channel>>

    @Query("SELECT COUNT(*) FROM channels WHERE listId = :listId")
    fun observeChannelCount(listId: Long): Flow<Int>

    @Query("SELECT * FROM channels WHERE id = :id LIMIT 1")
    suspend fun getChannelById(id: Long): Channel?

    @Query(
        """
        SELECT COUNT(*)
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle
        """,
    )
    suspend fun getCategoryChannelCount(
        listId: Long,
        groupTitle: String,
    ): Int

    @Query(
        """
        SELECT COUNT(*)
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle AND position <= :position
        """,
    )
    suspend fun getCategoryNumberForPosition(
        listId: Long,
        groupTitle: String,
        position: Int,
    ): Int

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle AND position > :currentPosition
        ORDER BY position ASC
        LIMIT 1
        """,
    )
    suspend fun getNextChannelInCategory(
        listId: Long,
        groupTitle: String,
        currentPosition: Int,
    ): Channel?

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle
        ORDER BY position ASC
        LIMIT 1
        """,
    )
    suspend fun getFirstChannelInCategory(
        listId: Long,
        groupTitle: String,
    ): Channel?

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle AND position < :currentPosition
        ORDER BY position DESC
        LIMIT 1
        """,
    )
    suspend fun getPreviousChannelInCategory(
        listId: Long,
        groupTitle: String,
        currentPosition: Int,
    ): Channel?

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle
        ORDER BY position DESC
        LIMIT 1
        """,
    )
    suspend fun getLastChannelInCategory(
        listId: Long,
        groupTitle: String,
    ): Channel?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBatch(channels: List<Channel>)

    @Query("DELETE FROM channels WHERE listId = :listId")
    suspend fun deleteByListId(listId: Long)
}
