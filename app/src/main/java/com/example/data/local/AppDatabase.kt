package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.iptv.ChannelCategoryNormalizer
import com.example.data.iptv.CompactChannelDedupSet
import com.example.data.local.dao.AddonDao
import com.example.data.local.dao.ChannelDao
import com.example.data.local.dao.FavoriteDao
import com.example.data.local.dao.IptvListDao
import com.example.data.local.dao.PlaybackProgressDao
import com.example.data.local.entity.Addon
import com.example.data.local.entity.Channel
import com.example.data.local.entity.Favorite
import com.example.data.local.entity.IptvList
import com.example.data.local.entity.PlaybackProgress

@Database(
    entities = [
        Favorite::class,
        PlaybackProgress::class,
        Addon::class,
        IptvList::class,
        Channel::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun favoriteDao(): FavoriteDao

    abstract fun playbackProgressDao(): PlaybackProgressDao

    abstract fun addonDao(): AddonDao

    abstract fun iptvListDao(): IptvListDao

    abstract fun channelDao(): ChannelDao

    companion object {
        const val DATABASE_NAME = "cinetv_local.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `addons` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `url` TEXT NOT NULL,
                        `baseUrl` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `version` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS `index_addons_url`
                    ON `addons` (`url`)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `iptv_lists` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `url` TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `channels` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `listId` INTEGER NOT NULL,
                        `name` TEXT NOT NULL,
                        `groupTitle` TEXT NOT NULL,
                        `logoUrl` TEXT,
                        `streamUrl` TEXT NOT NULL,
                        `tvgId` TEXT,
                        `position` INTEGER NOT NULL,
                        FOREIGN KEY(`listId`) REFERENCES `iptv_lists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_channels_listId_groupTitle`
                    ON `channels` (`listId`, `groupTitle`)
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `favorites` ADD COLUMN `posterUrl` TEXT")
                db.execSQL("ALTER TABLE `favorites` ADD COLUMN `iptvListId` INTEGER")
                db.execSQL("ALTER TABLE `favorites` ADD COLUMN `channelNormalizedName` TEXT")
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_favorites_userId_mediaType`
                    ON `favorites` (`userId`, `mediaType`)
                    """.trimIndent(),
                )

                db.execSQL("ALTER TABLE `playback_progress` ADD COLUMN `title` TEXT")
                db.execSQL("ALTER TABLE `playback_progress` ADD COLUMN `posterUrl` TEXT")
                db.execSQL("ALTER TABLE `playback_progress` ADD COLUMN `mediaType` TEXT")
                db.execSQL("ALTER TABLE `playback_progress` ADD COLUMN `seriesId` TEXT")
                db.execSQL("ALTER TABLE `playback_progress` ADD COLUMN `season` INTEGER")
                db.execSQL("ALTER TABLE `playback_progress` ADD COLUMN `episode` INTEGER")
                db.execSQL("ALTER TABLE `playback_progress` ADD COLUMN `episodeTitle` TEXT")
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_playback_progress_userId_lastUpdated`
                    ON `playback_progress` (`userId`, `lastUpdated`)
                    """.trimIndent(),
                )

                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_channels_listId_name`
                    ON `channels` (`listId`, `name`)
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `channels` ADD COLUMN `primaryCategory` TEXT NOT NULL DEFAULT 'Sin categoría'",
                )
                db.execSQL(
                    "ALTER TABLE `channels` ADD COLUMN `primaryCategoryKey` TEXT NOT NULL DEFAULT 'sin categoria'",
                )
                db.execSQL(
                    "ALTER TABLE `channels` ADD COLUMN `normalizedName` TEXT NOT NULL DEFAULT ''",
                )
                db.execSQL(
                    "ALTER TABLE `channels` ADD COLUMN `normalizedGroupTitle` TEXT NOT NULL DEFAULT 'sin categoria'",
                )
                db.execSQL(
                    "ALTER TABLE `channels` ADD COLUMN `isDuplicate` INTEGER NOT NULL DEFAULT 0",
                )

                // Backfill incremental sin cargar todos los canales en memoria: ordena por lista y posición.
                val updateStmt = db.compileStatement(
                    """
                    UPDATE `channels`
                    SET `primaryCategory` = ?,
                        `primaryCategoryKey` = ?,
                        `normalizedName` = ?,
                        `normalizedGroupTitle` = ?,
                        `isDuplicate` = ?
                    WHERE `id` = ?
                    """.trimIndent(),
                )
                try {
                    val canonicalNames = HashMap<String, String>(32)
                    val dedupSet = CompactChannelDedupSet()
                    var currentListId = Long.MIN_VALUE

                    db.query(
                        """
                        SELECT `id`, `listId`, `name`, `groupTitle`, `streamUrl`
                        FROM `channels`
                        ORDER BY `listId` ASC, `position` ASC, `id` ASC
                        """.trimIndent(),
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            val id = cursor.getLong(0)
                            val listId = cursor.getLong(1)
                            val name = cursor.getString(2).orEmpty()
                            val groupTitle = cursor.getString(3).orEmpty()
                            val streamUrl = cursor.getString(4).orEmpty()

                            if (listId != currentListId) {
                                currentListId = listId
                                canonicalNames.clear()
                                dedupSet.clear()
                            }

                            val rawFirst = ChannelCategoryNormalizer.extractFirstCategoryDisplay(groupTitle)
                            val primaryKey = ChannelCategoryNormalizer.normalizeCategoryKey(rawFirst)
                            val canonicalPrimary = canonicalNames.getOrPut(primaryKey) { rawFirst }
                            val normName = ChannelCategoryNormalizer.normalizeForSearch(name)
                            val normGroup = ChannelCategoryNormalizer.normalizeForSearch(groupTitle)
                            val isDup = if (dedupSet.add(normName, streamUrl)) 0L else 1L

                            updateStmt.clearBindings()
                            updateStmt.bindString(1, canonicalPrimary)
                            updateStmt.bindString(2, primaryKey)
                            updateStmt.bindString(3, normName)
                            updateStmt.bindString(4, normGroup)
                            updateStmt.bindLong(5, isDup)
                            updateStmt.bindLong(6, id)
                            updateStmt.executeUpdateDelete()
                        }
                    }
                } finally {
                    updateStmt.close()
                }

                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_channels_listId_isDuplicate_primaryCategoryKey_position`
                    ON `channels` (`listId`, `isDuplicate`, `primaryCategoryKey`, `position`)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_channels_normalizedName`
                    ON `channels` (`normalizedName`)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_channels_primaryCategoryKey`
                    ON `channels` (`primaryCategoryKey`)
                    """.trimIndent(),
                )
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: buildDatabase(context.applicationContext).also { db ->
                    instance = db
                }
            }
        }

        private fun buildDatabase(appContext: Context): AppDatabase {
            return Room.databaseBuilder(
                context = appContext,
                klass = AppDatabase::class.java,
                name = DATABASE_NAME,
            )
                // JournalMode.TRUNCATE avoids WAL/SHM extra shared memory buffers on 1 GB RAM TV sticks.
                .setJournalMode(JournalMode.TRUNCATE)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()
        }
    }
}
