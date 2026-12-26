package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [DubProjectEntity::class, DialogueSegmentEntity::class],
    version = 3,
    exportSchema = false
)
abstract class VoxDubDatabase : RoomDatabase() {
    abstract fun dubDao(): DubDao

    companion object {
        @Volatile
        private var INSTANCE: VoxDubDatabase? = null

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE dialogue_segments ADD COLUMN inflectionCurveJson TEXT NOT NULL DEFAULT ''"
                )
            }
        }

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
