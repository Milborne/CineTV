package com.example.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.entity.Addon
import com.example.data.local.entity.IptvList
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppDatabaseMigrationTest {

    @Test
    fun `migration 1 to 2 preserves favorites and playback progress and creates new tables`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_test_${UUID.randomUUID()}.db"

        // 1. Crear una base de datos real versión 1 con el esquema exacto previo y datos existentes.
        val v1Config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `favorites` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `title` TEXT NOT NULL,
                                `streamUrl` TEXT NOT NULL,
                                `mediaType` TEXT NOT NULL,
                                `userId` TEXT NOT NULL
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE UNIQUE INDEX IF NOT EXISTS `index_favorites_userId_streamUrl`
                            ON `favorites` (`userId`, `streamUrl`)
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `playback_progress` (
                                `streamUrl` TEXT NOT NULL,
                                `positionMs` INTEGER NOT NULL,
                                `durationMs` INTEGER NOT NULL,
                                `lastUpdated` INTEGER NOT NULL,
                                `userId` TEXT NOT NULL,
                                PRIMARY KEY(`streamUrl`)
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE INDEX IF NOT EXISTS `index_playback_progress_userId`
                            ON `playback_progress` (`userId`)
                            """.trimIndent(),
                        )

                        // Insertar datos previos de v1
                        db.execSQL(
                            """
                            INSERT INTO `favorites` (`title`, `streamUrl`, `mediaType`, `userId`)
                            VALUES ('Sintel', 'https://example.com/sintel.m3u8', '${MediaType.MOVIE}', '$DEFAULT_USER_ID')
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `playback_progress` (`streamUrl`, `positionMs`, `durationMs`, `lastUpdated`, `userId`)
                            VALUES ('https://example.com/sintel.m3u8', 325000, 888000, 1700000000000, '$DEFAULT_USER_ID')
                            """.trimIndent(),
                        )
                    }

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int,
                    ) = Unit
                },
            )
            .build()

        val v1Helper = FrameworkSQLiteOpenHelperFactory().create(v1Config)
        v1Helper.writableDatabase // Fuerza la creación e inserción de filas v1
        v1Helper.close()

        // 2. Abrir con Room v5 usando todas las migraciones encadenadas (sin fallbackToDestructiveMigration).
        val migratedDb = Room.databaseBuilder(
            context = context,
            klass = AppDatabase::class.java,
            name = dbName,
        )
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5,
            )
            .allowMainThreadQueries()
            .build()

        try {
            // 3. Verificar que favoritos y progreso de reproducción sobrevivieron intactos.
            val favorites = migratedDb.favoriteDao().getFavoritesByUser(DEFAULT_USER_ID)
            assertEquals(1, favorites.size)
            assertEquals("Sintel", favorites.first().title)
            assertEquals("https://example.com/sintel.m3u8", favorites.first().streamUrl)
            assertEquals(MediaType.MOVIE, favorites.first().mediaType)

            val progress = migratedDb.playbackProgressDao()
                .getProgressByStreamUrl("https://example.com/sintel.m3u8")
            assertNotNull(progress)
            assertEquals(325_000L, progress?.positionMs)
            assertEquals(888_000L, progress?.durationMs)

            // 4. Verificar que las tablas addons e iptv_lists funcionan correctamente.
            val addonId = migratedDb.addonDao().insert(
                Addon(
                    url = "https://v3-cinemeta.strem.io/manifest.json",
                    baseUrl = "https://v3-cinemeta.strem.io",
                    name = "Cinemeta",
                    version = "3.0.1",
                    enabled = true,
                ),
            )
            assertTrue(addonId > 0L)
            assertEquals(1, migratedDb.addonDao().observeAll().first().size)

            // Confirmar índice único en addons.url
            try {
                migratedDb.addonDao().insert(
                    Addon(
                        url = "https://v3-cinemeta.strem.io/manifest.json",
                        baseUrl = "https://v3-cinemeta.strem.io",
                        name = "Cinemeta Duplicate",
                        version = "3.0.1",
                        enabled = true,
                    ),
                )
                fail("Expected SQLiteConstraintException for duplicate addon url")
            } catch (_: SQLiteConstraintException) {
                // Esperado
            }

            val listId = migratedDb.iptvListDao().insert(
                IptvList(
                    name = "Canales Libres",
                    url = "https://example.com/tv.m3u",
                ),
            )
            assertTrue(listId > 0L)
            val lists = migratedDb.iptvListDao().observeAll().first()
            assertEquals(1, lists.size)
            assertEquals("Canales Libres", lists.first().name)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `migration 2 to 3 preserves all existing tables and creates channels with cascade delete`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v2_v3_${UUID.randomUUID()}.db"

        // 1. Crear una base de datos real versión 2 con favoritos, progreso, addons y listas IPTV.
        val v2Config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `favorites` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `title` TEXT NOT NULL,
                                `streamUrl` TEXT NOT NULL,
                                `mediaType` TEXT NOT NULL,
                                `userId` TEXT NOT NULL
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE UNIQUE INDEX IF NOT EXISTS `index_favorites_userId_streamUrl`
                            ON `favorites` (`userId`, `streamUrl`)
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `playback_progress` (
                                `streamUrl` TEXT NOT NULL,
                                `positionMs` INTEGER NOT NULL,
                                `durationMs` INTEGER NOT NULL,
                                `lastUpdated` INTEGER NOT NULL,
                                `userId` TEXT NOT NULL,
                                PRIMARY KEY(`streamUrl`)
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE INDEX IF NOT EXISTS `index_playback_progress_userId`
                            ON `playback_progress` (`userId`)
                            """.trimIndent(),
                        )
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

                        db.execSQL(
                            """
                            INSERT INTO `favorites` (`title`, `streamUrl`, `mediaType`, `userId`)
                            VALUES ('Sintel', 'https://example.com/sintel.mp4', '${MediaType.MOVIE}', '$DEFAULT_USER_ID')
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `playback_progress` (`streamUrl`, `positionMs`, `durationMs`, `lastUpdated`, `userId`)
                            VALUES ('https://example.com/sintel.mp4', 120000, 888000, 1700000000000, '$DEFAULT_USER_ID')
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `addons` (`url`, `baseUrl`, `name`, `version`, `enabled`)
                            VALUES ('https://v3-cinemeta.strem.io/manifest.json', 'https://v3-cinemeta.strem.io', 'Cinemeta', '3.0.1', 1)
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `iptv_lists` (`id`, `name`, `url`)
                            VALUES (42, 'TV Abierta', 'https://example.com/abierta.m3u')
                            """.trimIndent(),
                        )
                    }

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int,
                    ) = Unit
                },
            )
            .build()

        val v2Helper = FrameworkSQLiteOpenHelperFactory().create(v2Config)
        v2Helper.writableDatabase
        v2Helper.close()

        // 2. Migrar a versión 5 con MIGRATION_2_3, MIGRATION_3_4 y MIGRATION_4_5 sin destructive migration.
        val migratedDb = Room.databaseBuilder(
            context = context,
            klass = AppDatabase::class.java,
            name = dbName,
        )
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5,
            )
            .allowMainThreadQueries()
            .build()

        try {
            // 3. Verificar que los 4 registros previos sobreviven intactos.
            val favorites = migratedDb.favoriteDao().getFavoritesByUser(DEFAULT_USER_ID)
            assertEquals(1, favorites.size)
            assertEquals("Sintel", favorites.first().title)

            val progress = migratedDb.playbackProgressDao()
                .getProgressByStreamUrl("https://example.com/sintel.mp4")
            assertNotNull(progress)
            assertEquals(120_000L, progress?.positionMs)

            val addons = migratedDb.addonDao().observeAll().first()
            assertEquals(1, addons.size)
            assertEquals("Cinemeta", addons.first().name)

            val lists = migratedDb.iptvListDao().observeAll().first()
            assertEquals(1, lists.size)
            assertEquals(42L, lists.first().id)
            assertEquals("TV Abierta", lists.first().name)

            // 4. Insertar canales asociados a la lista 42 y verificar consultas por categoría y zapping.
            val channelDao = migratedDb.channelDao()
            channelDao.insertBatch(
                listOf(
                    com.example.data.local.entity.Channel(
                        listId = 42L,
                        name = "Canal Deportes 1",
                        groupTitle = "Deportes",
                        logoUrl = "https://example.com/d1.png",
                        streamUrl = "https://example.com/d1.m3u8",
                        tvgId = "d1",
                        position = 0,
                    ),
                    com.example.data.local.entity.Channel(
                        listId = 42L,
                        name = "Canal Deportes 2",
                        groupTitle = "Deportes",
                        logoUrl = null,
                        streamUrl = "https://example.com/d2.ts",
                        tvgId = null,
                        position = 1,
                    ),
                    com.example.data.local.entity.Channel(
                        listId = 42L,
                        name = "Noticias 24h",
                        groupTitle = "Noticias",
                        logoUrl = null,
                        streamUrl = "https://example.com/n1.m3u8",
                        tvgId = "n1",
                        position = 2,
                    ),
                ),
            )

            val categories = channelDao.observeCategories(42L).first()
            assertEquals(2, categories.size)
            assertEquals("Deportes", categories[0].groupTitle)
            assertEquals(2, categories[0].channelCount)
            assertEquals("Noticias", categories[1].groupTitle)
            assertEquals(1, categories[1].channelCount)

            val sportsChannels = channelDao.observeChannelsByCategory(42L, "Deportes").first()
            assertEquals(2, sportsChannels.size)
            assertEquals("Canal Deportes 1", sportsChannels[0].name)
            assertEquals("Canal Deportes 2", sportsChannels[1].name)

            val next = channelDao.getNextChannelInCategory(42L, "Deportes", sportsChannels[0].position)
            assertEquals("Canal Deportes 2", next?.name)

            // 5. Confirmar ON DELETE CASCADE: al eliminar la lista IPTV, sus canales desaparecen.
            migratedDb.iptvListDao().deleteById(42L)
            assertEquals(0, channelDao.observeChannelCount(42L).first())
            assertTrue(channelDao.observeCategories(42L).first().isEmpty())
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `migration 3 to 4 preserves existing favorites, playback progress, channels and adds metadata columns`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v3_v4_${UUID.randomUUID()}.db"

        // 1. Crear una base de datos real versión 3 con el esquema exacto previo y datos existentes.
        val v3Config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `favorites` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `title` TEXT NOT NULL,
                                `streamUrl` TEXT NOT NULL,
                                `mediaType` TEXT NOT NULL,
                                `userId` TEXT NOT NULL
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE UNIQUE INDEX IF NOT EXISTS `index_favorites_userId_streamUrl`
                            ON `favorites` (`userId`, `streamUrl`)
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `playback_progress` (
                                `streamUrl` TEXT NOT NULL,
                                `positionMs` INTEGER NOT NULL,
                                `durationMs` INTEGER NOT NULL,
                                `lastUpdated` INTEGER NOT NULL,
                                `userId` TEXT NOT NULL,
                                PRIMARY KEY(`streamUrl`)
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE INDEX IF NOT EXISTS `index_playback_progress_userId`
                            ON `playback_progress` (`userId`)
                            """.trimIndent(),
                        )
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

                        // Insertar datos v3 existentes: favoritos de película/serie + progreso v3 de película y episodios
                        db.execSQL(
                            """
                            INSERT INTO `favorites` (`title`, `streamUrl`, `mediaType`, `userId`)
                            VALUES ('Inception', 'cinemeta:movie:tt1375666', '${MediaType.MOVIE}', '$DEFAULT_USER_ID')
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `favorites` (`title`, `streamUrl`, `mediaType`, `userId`)
                            VALUES ('Breaking Bad', 'cinemeta:series:tt0903747', '${MediaType.SERIES}', '$DEFAULT_USER_ID')
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `playback_progress` (`streamUrl`, `positionMs`, `durationMs`, `lastUpdated`, `userId`)
                            VALUES ('cinemeta:movie:tt1375666', 1800000, 7200000, 1700000001000, '$DEFAULT_USER_ID')
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `playback_progress` (`streamUrl`, `positionMs`, `durationMs`, `lastUpdated`, `userId`)
                            VALUES ('cinemeta:series:tt0903747:1:2', 600000, 2700000, 1700000002000, '$DEFAULT_USER_ID')
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `playback_progress` (`streamUrl`, `positionMs`, `durationMs`, `lastUpdated`, `userId`)
                            VALUES ('cinemeta:series:tt0903747:1:3', 900000, 2700000, 1700000005000, '$DEFAULT_USER_ID')
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `iptv_lists` (`id`, `name`, `url`)
                            VALUES (7, 'Lista TV', 'https://example.com/tv.m3u')
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `channels` (`listId`, `name`, `groupTitle`, `logoUrl`, `streamUrl`, `tvgId`, `position`)
                            VALUES (7, 'Canal Cine', 'Cine', 'https://example.com/cine.png', 'https://example.com/cine.m3u8', 'cine1', 0)
                            """.trimIndent(),
                        )
                    }

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int,
                    ) = Unit
                },
            )
            .build()

        val v3Helper = FrameworkSQLiteOpenHelperFactory().create(v3Config)
        v3Helper.writableDatabase
        v3Helper.close()

        // 2. Migrar 3 -> 5 con MIGRATION_3_4 y MIGRATION_4_5 sin fallbackToDestructiveMigration.
        val migratedDb = Room.databaseBuilder(
            context = context,
            klass = AppDatabase::class.java,
            name = dbName,
        )
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5,
            )
            .allowMainThreadQueries()
            .build()

        try {
            // 3. Verificar que todos los favoritos v3 sobreviven intactos con las nuevas columnas en null.
            val favorites = migratedDb.favoriteDao().getFavoritesByUser(DEFAULT_USER_ID)
            assertEquals(2, favorites.size)
            val movieFav = favorites.first { it.mediaType == MediaType.MOVIE }
            assertEquals("Inception", movieFav.title)
            assertEquals("cinemeta:movie:tt1375666", movieFav.streamUrl)
            assertNull(movieFav.posterUrl)
            assertNull(movieFav.iptvListId)
            assertNull(movieFav.channelNormalizedName)

            // 4. Verificar que las filas v3 de progreso sobreviven y son reconocidas por observeContinueWatching
            // (mostrando solo el episodio más reciente por serie aunque seriesId sea null en v3).
            val cw = migratedDb.playbackProgressDao().observeContinueWatching(DEFAULT_USER_ID).first()
            assertEquals(2, cw.size)
            assertEquals("cinemeta:series:tt0903747:1:3", cw[0].streamUrl)
            assertEquals(900_000L, cw[0].positionMs)
            assertNull(cw[0].title)
            assertNull(cw[0].seriesId)
            assertEquals("cinemeta:movie:tt1375666", cw[1].streamUrl)
            assertEquals(1_800_000L, cw[1].positionMs)

            // 5. Verificar que updateMetadata y las nuevas columnas de favoritos funcionan tras migrar.
            migratedDb.playbackProgressDao().updateMetadata(
                streamUrl = "cinemeta:movie:tt1375666",
                title = "Inception",
                posterUrl = "https://example.com/inception.jpg",
                mediaType = MediaType.MOVIE,
                seriesId = null,
                season = null,
                episode = null,
                episodeTitle = null,
            )
            val enriched = migratedDb.playbackProgressDao().getProgressByStreamUrl("cinemeta:movie:tt1375666")
            assertEquals("Inception", enriched?.title)
            assertEquals("https://example.com/inception.jpg", enriched?.posterUrl)

            // 6. Verificar que canales existentes sobreviven y funcionan con el nuevo índice (listId, name).
            val matched = migratedDb.channelDao()
                .observeChannelsByListAndNames(7L, listOf("Canal Cine"), listOf("canal cine"))
                .first()
            assertEquals(1, matched.size)
            assertEquals("Canal Cine", matched.first().name)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `migration 4 to 5 preserves all data and backfills primary categories, duplicates, normalized search columns and indices`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v4_v5_${UUID.randomUUID()}.db"

        val v4Config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `favorites` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `title` TEXT NOT NULL,
                                `streamUrl` TEXT NOT NULL,
                                `mediaType` TEXT NOT NULL,
                                `userId` TEXT NOT NULL,
                                `posterUrl` TEXT,
                                `iptvListId` INTEGER,
                                `channelNormalizedName` TEXT
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE UNIQUE INDEX IF NOT EXISTS `index_favorites_userId_streamUrl`
                            ON `favorites` (`userId`, `streamUrl`)
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE INDEX IF NOT EXISTS `index_favorites_userId_mediaType`
                            ON `favorites` (`userId`, `mediaType`)
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `playback_progress` (
                                `streamUrl` TEXT NOT NULL,
                                `positionMs` INTEGER NOT NULL,
                                `durationMs` INTEGER NOT NULL,
                                `lastUpdated` INTEGER NOT NULL,
                                `userId` TEXT NOT NULL,
                                `title` TEXT,
                                `posterUrl` TEXT,
                                `mediaType` TEXT,
                                `seriesId` TEXT,
                                `season` INTEGER,
                                `episode` INTEGER,
                                `episodeTitle` TEXT,
                                PRIMARY KEY(`streamUrl`)
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE INDEX IF NOT EXISTS `index_playback_progress_userId`
                            ON `playback_progress` (`userId`)
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE INDEX IF NOT EXISTS `index_playback_progress_userId_lastUpdated`
                            ON `playback_progress` (`userId`, `lastUpdated`)
                            """.trimIndent(),
                        )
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
                        db.execSQL(
                            """
                            CREATE INDEX IF NOT EXISTS `index_channels_listId_name`
                            ON `channels` (`listId`, `name`)
                            """.trimIndent(),
                        )

                        db.execSQL(
                            """
                            INSERT INTO `iptv_lists` (`id`, `name`, `url`)
                            VALUES (10, 'Lista Global', 'https://example.invalid/global.m3u')
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `favorites` (`title`, `streamUrl`, `mediaType`, `userId`, `iptvListId`, `channelNormalizedName`)
                            VALUES ('Fútbol Plus', 'iptv:channel:10:futbol plus', '${MediaType.LIVE_TV}', '$DEFAULT_USER_ID', 10, 'futbol plus')
                            """.trimIndent(),
                        )
                        // 1. Primera aparición con múltiples categorías separadas por ';'
                        db.execSQL(
                            """
                            INSERT INTO `channels` (`listId`, `name`, `groupTitle`, `logoUrl`, `streamUrl`, `tvgId`, `position`)
                            VALUES (10, 'Fútbol Plus', 'Deportes;Noticias', NULL, 'https://example.invalid/fut.m3u8', 'fp1', 0)
                            """.trimIndent(),
                        )
                        // 2. Variante de grafía y acento de "Deportes" -> debe fusionarse mostrando la primera grafía ("Deportes")
                        db.execSQL(
                            """
                            INSERT INTO `channels` (`listId`, `name`, `groupTitle`, `logoUrl`, `streamUrl`, `tvgId`, `position`)
                            VALUES (10, 'Tenis HD', 'DEPORTÉS | En Vivo', NULL, 'https://example.invalid/tenis.m3u8', 't1', 1)
                            """.trimIndent(),
                        )
                        // 3. Duplicado exacto (mismo nombre normalizado + misma URL) en otra categoría -> marcado isDuplicate=1
                        db.execSQL(
                            """
                            INSERT INTO `channels` (`listId`, `name`, `groupTitle`, `logoUrl`, `streamUrl`, `tvgId`, `position`)
                            VALUES (10, '  FUTBOL PLUS ', 'Noticias', NULL, 'https://example.invalid/fut.m3u8', 'fp1', 2)
                            """.trimIndent(),
                        )
                        // 4. Categoría con '/' y '-' que NO debe dividirse
                        db.execSQL(
                            """
                            INSERT INTO `channels` (`listId`, `name`, `groupTitle`, `logoUrl`, `streamUrl`, `tvgId`, `position`)
                            VALUES (10, 'Sci-Fi Action', 'Acción/Sci-Fi, Otros', NULL, 'https://example.invalid/scifi.m3u8', NULL, 3)
                            """.trimIndent(),
                        )
                        // 5. Sin categoría -> "Sin categoría" al final
                        db.execSQL(
                            """
                            INSERT INTO `channels` (`listId`, `name`, `groupTitle`, `logoUrl`, `streamUrl`, `tvgId`, `position`)
                            VALUES (10, 'Canal Libre', '', NULL, 'https://example.invalid/libre.m3u8', NULL, 4)
                            """.trimIndent(),
                        )
                    }

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int,
                    ) = Unit
                },
            )
            .build()

        val v4Helper = FrameworkSQLiteOpenHelperFactory().create(v4Config)
        v4Helper.writableDatabase
        v4Helper.close()

        val migratedDb = Room.databaseBuilder(
            context = context,
            klass = AppDatabase::class.java,
            name = dbName,
        )
            .addMigrations(AppDatabase.MIGRATION_4_5)
            .allowMainThreadQueries()
            .build()

        try {
            val channelDao = migratedDb.channelDao()

            // Favoritos existentes intactos
            val favorites = migratedDb.favoriteDao().getFavoritesByUser(DEFAULT_USER_ID)
            assertEquals(1, favorites.size)
            assertEquals("Fútbol Plus", favorites.first().title)

            // Categorías primarias en orden M3U: "Deportes" (2, fusionando DEPORTÉS), "Acción/Sci-Fi" (1), y "Sin categoría" (1) AL FINAL.
            // El duplicado "FUTBOL PLUS" en "Noticias" NO genera categoría ni duplica conteo.
            val primaryCats = channelDao.observePrimaryCategories(10L).first()
            assertEquals(listOf("Deportes", "Acción/Sci-Fi", "Sin categoría"), primaryCats.map { it.groupTitle })
            assertEquals(listOf("deportes", "accion/sci-fi", "sin categoria"), primaryCats.map { it.categoryKey })
            assertEquals(listOf(2, 1, 1), primaryCats.map { it.channelCount })

            // El modo sin agrupar (OFF) conserva todas las filas originales intactas (incluyendo el duplicado).
            val rawCats = channelDao.observeCategories(10L).first()
            assertEquals(5, rawCats.sumOf { it.channelCount })

            // Búsqueda normalizada sin acentos por nombre ("futbol") encuentra "Fútbol Plus" sin duplicarlo.
            val searchResults = channelDao.observeSearchChannelsGrouped(
                listIds = listOf(10L),
                fullQueryRaw = "futbol",
                fullQueryEscaped = "futbol",
                token1 = "futbol",
                token2 = "",
                token3 = "",
                categoryKeyFilter = "",
                hasHiddenExclusions = 0,
                hiddenListCategoryPairs = listOf(""),
                limit = 20,
            ).first()
            assertEquals(listOf("Fútbol Plus"), searchResults.map { it.name })
            assertEquals("futbol plus", searchResults.first().normalizedName)
            assertEquals("Deportes", searchResults.first().primaryCategory)
            assertEquals("deportes", searchResults.first().primaryCategoryKey)

            // Confirmar que los 3 índices nuevos existen en SQLite.
            val indexNames = mutableSetOf<String>()
            migratedDb.openHelper.readableDatabase.query("PRAGMA index_list(`channels`)").use { cursor ->
                val nameCol = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameCol >= 0) indexNames.add(cursor.getString(nameCol))
                }
            }
            assertTrue("index_channels_listId_isDuplicate_primaryCategoryKey_position" in indexNames)
            assertTrue("index_channels_normalizedName" in indexNames)
            assertTrue("index_channels_primaryCategoryKey" in indexNames)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }
}
