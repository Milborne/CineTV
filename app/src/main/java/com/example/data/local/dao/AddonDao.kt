package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.entity.Addon
import kotlinx.coroutines.flow.Flow

@Dao
interface AddonDao {

    @Query("SELECT * FROM addons ORDER BY id DESC")
    fun observeAll(): Flow<List<Addon>>

    @Query("SELECT COUNT(*) FROM addons")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM addons WHERE url = :url LIMIT 1")
    suspend fun findByUrl(url: String): Addon?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(addon: Addon): Long

    @Query("UPDATE addons SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Delete
    suspend fun delete(addon: Addon)

    @Query("DELETE FROM addons WHERE id = :id")
    suspend fun deleteById(id: Long)
}
