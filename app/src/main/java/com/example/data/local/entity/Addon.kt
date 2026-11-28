package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "addons",
    indices = [
        Index(value = ["url"], unique = true),
    ],
)
data class Addon(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val url: String,
    val baseUrl: String,
    val name: String,
    val version: String,
    val enabled: Boolean = true,
)
