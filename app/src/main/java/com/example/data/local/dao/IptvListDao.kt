package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.local.entity.IptvList
import kotlinx.coroutines.flow.Flow

@Dao
interface IptvListDao {

    @Query("SELECT * FROM iptv_lists ORDER BY id DESC")
    fun observeAll(): Flow<List<IptvList>>

    @Query("SELECT COUNT(*) FROM iptv_lists")
    fun observeCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(iptvList: IptvList): Long

    @Update
    suspend fun update(iptvList: IptvList)

    @Delete
    suspend fun delete(iptvList: IptvList)

    @Query("DELETE FROM iptv_lists WHERE id = :id")
    suspend fun deleteById(id: Long)
}
