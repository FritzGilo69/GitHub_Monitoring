package com.fritz.gilomonitor.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "sync_history",
    indices = [Index(value = ["repository", "timestamp"]), Index(value = ["timestamp"])]
)
data class SyncHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val repository: String,
    val status: String,
    val detail: String,
    val timestamp: Long = System.currentTimeMillis()
)
