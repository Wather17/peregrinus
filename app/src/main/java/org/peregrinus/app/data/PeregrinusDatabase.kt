package org.peregrinus.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

@Database(
    entities = [
        CorpusVerseEntity::class,
        ReadingPlanEntity::class,
        CompletedRangeEntity::class,
        ReadingEventEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class PeregrinusDatabase : RoomDatabase() {
    abstract fun peregrinusDao(): PeregrinusDao

    companion object {
        const val DATABASE_NAME: String = "peregrinus.db"

        /**
         * All schema upgrades must be added explicitly here.
         * Never enable fallbackToDestructiveMigration().
         */
        val MIGRATIONS: Array<Migration> = emptyArray()

        fun build(context: Context): PeregrinusDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                PeregrinusDatabase::class.java,
                DATABASE_NAME,
            )
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
