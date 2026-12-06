package com.vibeon.player.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PlaybackEntity::class,
        PosterEntity::class,
        WatchHistoryEntity::class,
        WatchlistEntity::class,
        WatchedTitleEntity::class,
    ],
    version = 11,
    exportSchema = false,
)
abstract class VibeOnDatabase : RoomDatabase() {

    abstract fun playbackDao(): PlaybackDao
    abstract fun posterDao(): PosterDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun watchlistDao(): WatchlistDao
    abstract fun watchedTitleDao(): WatchedTitleDao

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

        /** v6 → v7: add the Watch List table (TMDB titles the user plans to watch). */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `watchlist` (" +
                        "`tmdbId` INTEGER NOT NULL, " +
                        "`mediaType` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`year` INTEGER, " +
                        "`posterUrl` TEXT, " +
                        "`overview` TEXT NOT NULL, " +
                        "`addedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`tmdbId`, `mediaType`))",
                )
            }
        }

        /**
         * v7 → v8: remember which filename each cached poster was resolved from. Existing rows stay
         * NULL and are stamped with their current name on the next scan, so only names that change
         * *after* the upgrade trigger a re-lookup.
         */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `poster` ADD COLUMN `fileName` TEXT")
            }
        }

        /** v8 → v9: Watch List release / streaming / next-episode dates, filled by pull-to-refresh. */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf("releaseDate", "digitalReleaseDate", "nextEpisodeDate", "nextEpisode", "status")
                    .forEach { db.execSQL("ALTER TABLE `watchlist` ADD COLUMN `$it` TEXT") }
            }
        }

        /** v9 → v10: Watch List titles marked as watched, shown on the History timeline. */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `watched_title` (" +
                        "`tmdbId` INTEGER NOT NULL, " +
                        "`mediaType` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`year` INTEGER, " +
                        "`posterUrl` TEXT, " +
                        "`overview` TEXT NOT NULL, " +
                        "`addedAt` INTEGER NOT NULL, " +
                        "`releaseDate` TEXT, " +
                        "`digitalReleaseDate` TEXT, " +
                        "`nextEpisodeDate` TEXT, " +
                        "`nextEpisode` TEXT, " +
                        "`status` TEXT, " +
                        "`watchedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`tmdbId`, `mediaType`))",
                )
            }
        }

        /**
         * v10 → v11: user-picked ("Fix artwork") posters, and the matcher version behind each
         * automatic one. Existing rows start at version 0, so all are re-checked once by the
         * improved matcher.
         */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `poster` ADD COLUMN `isManual` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `poster` ADD COLUMN `resolverVersion` INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun get(context: Context): VibeOnDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VibeOnDatabase::class.java,
                    "vibeon.db",
                ).addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6,
                    MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10,
                    MIGRATION_10_11,
                ).build()
                    .also { instance = it }
            }
    }
}
