package com.fritz.gilomonitor.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncHistoryDao {
    @Insert
    suspend fun insert(event: SyncHistoryEntity)

    @Query("SELECT * FROM sync_history ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecent(limit: Int = 100): Flow<List<SyncHistoryEntity>>

    @Query("SELECT * FROM sync_history WHERE repository = :repository ORDER BY timestamp DESC LIMIT :limit")
    fun observeRepository(repository: String, limit: Int = 50): Flow<List<SyncHistoryEntity>>

    @Query("DELETE FROM sync_history WHERE timestamp < :cutoff")
    suspend fun deleteBefore(cutoff: Long): Int

    @Query("SELECT COUNT(*) FROM sync_history")
    suspend fun count(): Int
}
