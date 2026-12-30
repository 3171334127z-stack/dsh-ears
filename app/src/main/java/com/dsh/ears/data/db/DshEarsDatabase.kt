package com.dsh.ears.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [TranscriptEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class DshEarsDatabase : RoomDatabase() {
    abstract fun transcriptDao(): TranscriptDao

    companion object {
        @Volatile
        private var instance: DshEarsDatabase? = null

        fun getInstance(context: Context): DshEarsDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    DshEarsDatabase::class.java,
                    "dsh_ears.db",
                ).build().also { instance = it }
            }
        }
    }
}
