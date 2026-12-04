package com.fritz.gilomonitor.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [SyncHistoryEntity::class], version = 1, exportSchema = false)
abstract class GitMonDatabase : RoomDatabase() {
    abstract fun syncHistoryDao(): SyncHistoryDao

    companion object {
        @Volatile private var INSTANCE: GitMonDatabase? = null

        fun get(context: Context): GitMonDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(
                context.applicationContext,
                GitMonDatabase::class.java,
                "gitmon.db"
            ).build().also { INSTANCE = it }
        }
    }
}
