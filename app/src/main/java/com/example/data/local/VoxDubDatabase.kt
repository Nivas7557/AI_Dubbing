// File: VoxDubDatabase.kt
// Purpose: Room database holder managing the SQLite schema, version migrations,
// and thread-safe singleton access to DubDao.
package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// Local SQLite database storing dubbing projects and dialogue cue segments.
@Database(
    entities = [DubProjectEntity::class, DialogueSegmentEntity::class],
    version = 3,
    exportSchema = false
)
abstract class VoxDubDatabase : RoomDatabase() {
    // Provides access to project and segment SQL operations.
    abstract fun dubDao(): DubDao

    companion object {
        @Volatile
        private var INSTANCE: VoxDubDatabase? = null

        // Migration v2 -> v3 adds per-word inflection curve JSON storage without wiping user data.
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE dialogue_segments ADD COLUMN inflectionCurveJson TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        // Lazily creates a single Room database instance using double-checked locking.
        fun getInstance(context: Context): VoxDubDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoxDubDatabase::class.java,
                    "voxdub_studio.db"
                ).addMigrations(MIGRATION_2_3)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build().also { INSTANCE = it }
            }
        }
    }
}
