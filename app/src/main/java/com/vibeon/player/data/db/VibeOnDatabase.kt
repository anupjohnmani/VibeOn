package com.vibeon.player.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [PlaybackEntity::class, PosterEntity::class, WatchHistoryEntity::class],
    version = 6,
    exportSchema = false,
)
abstract class VibeOnDatabase : RoomDatabase() {

    abstract fun playbackDao(): PlaybackDao
    abstract fun posterDao(): PosterDao
    abstract fun watchHistoryDao(): WatchHistoryDao

    companion object {
        @Volatile
        private var instance: VibeOnDatabase? = null

        /** v1 → v2: add the cached movie-poster table; leaves playback_state (resume positions) intact. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `poster` (" +
                        "`videoId` INTEGER NOT NULL, " +
                        "`posterUrl` TEXT, " +
                        "`title` TEXT, " +
                        "`status` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`videoId`))",
                )
            }
        }

        /** v2 → v3: upgrade already-cached poster URLs from the w500 to the w780 size, in place. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "UPDATE `poster` SET `posterUrl` = " +
                        "REPLACE(`posterUrl`, '/t/p/w500', '/t/p/w780') " +
                        "WHERE `posterUrl` LIKE '%/t/p/w500%'",
                )
            }
        }

        /** v3 → v4: add the watch-history table (timeline of watched videos with cached artwork). */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `watch_history` (" +
                        "`videoId` INTEGER NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`path` TEXT NOT NULL, " +
                        "`posterUrl` TEXT, " +
                        "`thumbPath` TEXT, " +
                        "`durationMs` INTEGER NOT NULL, " +
                        "`lastWatchedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`videoId`))",
                )
            }
        }

        /** v4 → v5: remember the user's audio/subtitle track choice per video so resume restores it. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playback_state` ADD COLUMN `audioLanguage` TEXT")
                db.execSQL("ALTER TABLE `playback_state` ADD COLUMN `subtitleLanguage` TEXT")
                db.execSQL(
                    "ALTER TABLE `playback_state` ADD COLUMN `subtitlesDisabled` " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /**
         * v5 → v6: also save each chosen track's position within its type, so the choice can be
         * restored for untagged tracks (no language) and same-language duplicates.
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playback_state` ADD COLUMN `audioTrackIndex` INTEGER")
                db.execSQL("ALTER TABLE `playback_state` ADD COLUMN `subtitleTrackIndex` INTEGER")
            }
        }

        fun get(context: Context): VibeOnDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VibeOnDatabase::class.java,
                    "vibeon.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build()
                    .also { instance = it }
            }
    }
}
