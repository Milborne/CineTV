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

        // 2. Abrir con Room v3 usando MIGRATION_1_2 y MIGRATION_2_3 (sin fallbackToDestructiveMigration).
        val migratedDb = Room.databaseBuilder(
            context = context,
            klass = AppDatabase::class.java,
            name = dbName,
        )
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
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

        // 2. Migrar a versión 3 con MIGRATION_2_3 sin destructive migration.
        val migratedDb = Room.databaseBuilder(
            context = context,
            klass = AppDatabase::class.java,
            name = dbName,
        )
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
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
}
