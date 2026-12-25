package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [DubProjectEntity::class, DialogueSegmentEntity::class],
    version = 2,
    exportSchema = false
)
abstract class VoxDubDatabase : RoomDatabase() {
    abstract fun dubDao(): DubDao

    companion object {
        @Volatile
        private var INSTANCE: VoxDubDatabase? = null

        fun getInstance(context: Context): VoxDubDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoxDubDatabase::class.java,
                    "voxdub_studio.db"
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build().also { INSTANCE = it }
            }
        }
    }
}
