package com.lukichova.lifebuddy.data.history

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [HistoryRecordEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class LifeBuddyDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao

    companion object {
        private const val DB_NAME = "lifebuddy.db"

        @Volatile
        private var instance: LifeBuddyDatabase? = null

        fun getInstance(context: Context): LifeBuddyDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LifeBuddyDatabase::class.java,
                    DB_NAME,
                ).build().also { instance = it }
            }
    }
}
