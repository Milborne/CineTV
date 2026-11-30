package com.example.data.settings

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.media3.common.C
import androidx.test.core.app.ApplicationProvider
import com.example.ui.player.ExoPlayerFactory
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsRepositoryTest {

    @Test
    fun `persists all settings in DataStore and survives repository restart`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File(context.cacheDir, "test_settings_${UUID.randomUUID()}.preferences_pb")
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        try {
            val dataStore1 = PreferenceDataStoreFactory.create(
                scope = scope1,
                produceFile = { tempFile },
            )
            val repo1 = SettingsRepository(dataStore1)

            // Valores predeterminados
            val defaults = repo1.getCurrentSettings()
            assertEquals(PreferredQuality.AUTO, defaults.preferredQuality)
            assertTrue(defaults.autoPlayNextEpisode)
            assertTrue(defaults.resumePlayback)
            assertEquals(MediaLanguage.ES, defaults.subtitleLanguage)
            assertEquals(MediaLanguage.ES, defaults.audioLanguage)
            assertEquals(SubtitleSize.MEDIUM, defaults.subtitleSize)
            assertEquals(SubtitleTextColor.WHITE, defaults.subtitleTextColor)
            assertEquals(SubtitleBackground.SEMI_TRANSPARENT, defaults.subtitleBackground)
            assertEquals(SubtitleEdge.SHADOW, defaults.subtitleEdge)
            assertEquals(SubtitleVerticalPosition.LOW, defaults.subtitleVerticalPosition)
            assertFalse(defaults.autoEnableSubtitles)
            assertEquals(BufferSize.MEDIUM, defaults.bufferSize)
            assertFalse(defaults.lowMemoryMode)
            assertEquals(TorrentMaxCacheSize.GB_1, defaults.torrentMaxCacheSize)
            assertEquals(TorrentDownloadLimit.UNLIMITED, defaults.torrentDownloadLimit)
            assertEquals(TorrentUploadLimit.KBPS_100, defaults.torrentUploadLimit)
            assertTrue(defaults.torrentWifiOnly)
            assertTrue(defaults.torrentDeleteOnExit)

            // Guardar cada ajuste
            repo1.setPreferredQuality(PreferredQuality.P720)
            repo1.setAutoPlayNextEpisode(false)
            repo1.setResumePlayback(false)
            repo1.setSubtitleLanguage(MediaLanguage.PT)
            repo1.setAudioLanguage(MediaLanguage.EN)
            repo1.setSubtitleSize(SubtitleSize.LARGE)
            repo1.setSubtitleTextColor(SubtitleTextColor.YELLOW)
            repo1.setSubtitleBackground(SubtitleBackground.SOLID)
            repo1.setSubtitleEdge(SubtitleEdge.OUTLINE)
            repo1.setSubtitleVerticalPosition(SubtitleVerticalPosition.HIGH)
            repo1.setAutoEnableSubtitles(true)
            repo1.setBufferSize(BufferSize.LARGE)
            repo1.setLowMemoryMode(true)

            // Guardar ajustes de Torrents (Paso 7C)
            repo1.setTorrentMaxCacheSize(TorrentMaxCacheSize.GB_2)
            repo1.setTorrentDownloadLimit(TorrentDownloadLimit.MBPS_10)
            repo1.setTorrentUploadLimit(TorrentUploadLimit.NO_UPLOAD)
            repo1.setTorrentWifiOnly(false)
            repo1.setTorrentDeleteOnExit(false)

            // Guardar ajustes de TV en Vivo (Paso 6B)
            repo1.setDefaultIptvListId(42L)
            repo1.setIptvAutoUpdateInterval(IptvAutoUpdateInterval.HOURS_24)
            repo1.setEpgUrl("https://epg.example.com/guide.xml")
            repo1.setListLastUpdated(42L, 1_732_710_000_000L)
            repo1.setCategoryHidden(42L, "Adultos", hidden = true)
            repo1.setCategoryHidden(42L, "Pruebas", hidden = true)

            // Guardar exclusión de addons de fuentes
            repo1.setExcludedStreamAddonIds(setOf(7L, 19L))

            val updated = repo1.getCurrentSettings()
            assertEquals(PreferredQuality.P720, updated.preferredQuality)
            assertFalse(updated.autoPlayNextEpisode)
            assertFalse(updated.resumePlayback)
            assertEquals(MediaLanguage.PT, updated.subtitleLanguage)
            assertEquals(MediaLanguage.EN, updated.audioLanguage)
            assertEquals(SubtitleSize.LARGE, updated.subtitleSize)
            assertEquals(SubtitleTextColor.YELLOW, updated.subtitleTextColor)
            assertEquals(SubtitleBackground.SOLID, updated.subtitleBackground)
            assertEquals(SubtitleEdge.OUTLINE, updated.subtitleEdge)
            assertEquals(SubtitleVerticalPosition.HIGH, updated.subtitleVerticalPosition)
            assertTrue(updated.autoEnableSubtitles)
            assertEquals(BufferSize.LARGE, updated.bufferSize)
            assertTrue(updated.lowMemoryMode)
            // Modo ahorro de memoria siempre fuerza buffer efectivo Pequeño
            assertEquals(BufferSize.SMALL, updated.effectiveBufferSize)
            assertEquals(TorrentMaxCacheSize.GB_2, updated.torrentMaxCacheSize)
            assertEquals(TorrentDownloadLimit.MBPS_10, updated.torrentDownloadLimit)
            assertEquals(TorrentUploadLimit.NO_UPLOAD, updated.torrentUploadLimit)
            assertFalse(updated.torrentWifiOnly)
            assertFalse(updated.torrentDeleteOnExit)
            assertEquals(42L, updated.defaultIptvListId)
            assertEquals(IptvAutoUpdateInterval.HOURS_24, updated.iptvAutoUpdateInterval)
            assertEquals("https://epg.example.com/guide.xml", updated.epgUrl)
            assertEquals(1_732_710_000_000L, updated.lastUpdatedFor(42L))
            assertEquals(setOf("Adultos", "Pruebas"), updated.hiddenCategoriesFor(42L))
            assertEquals(setOf(7L, 19L), updated.excludedStreamAddonIds)

            // Cancelar primer DataStore y reabrir desde el mismo archivo simulando reinicio de app
            scope1.cancel()

            val dataStore2 = PreferenceDataStoreFactory.create(
                scope = scope2,
                produceFile = { tempFile },
            )
            val repo2 = SettingsRepository(dataStore2)
            val reloaded = repo2.getCurrentSettings()

            assertEquals(updated, reloaded)

            // Limpiar al eliminar lista IPTV borra defaultId, timestamp y categorías ocultas de esa lista
            repo2.cleanupDeletedList(42L)
            val afterDelete = repo2.getCurrentSettings()
            assertEquals(null, afterDelete.defaultIptvListId)
            assertEquals(null, afterDelete.lastUpdatedFor(42L))
            assertTrue(afterDelete.hiddenCategoriesFor(42L).isEmpty())
            assertEquals("https://epg.example.com/guide.xml", afterDelete.epgUrl)
        } finally {
            scope1.cancel()
            scope2.cancel()
            tempFile.delete()
        }
    }

    @Test
    fun `buffer profiles preserve exact existing Medium budget and scale Small and Large`() {
        val medium = ExoPlayerFactory.bufferProfileFor(BufferSize.MEDIUM)
        assertEquals(15_000, medium.minBufferMs)
        assertEquals(30_000, medium.maxBufferMs)
        assertEquals(1_500, medium.bufferForPlaybackMs)
        assertEquals(3_000, medium.bufferForPlaybackAfterRebufferMs)
        assertEquals(5_000, medium.backBufferDurationMs)
        assertEquals(12 * 1024 * 1024, medium.targetBufferBytes)

        val small = ExoPlayerFactory.bufferProfileFor(BufferSize.SMALL)
        val large = ExoPlayerFactory.bufferProfileFor(BufferSize.LARGE)
        assertTrue(small.targetBufferBytes < medium.targetBufferBytes)
        assertTrue(large.targetBufferBytes > medium.targetBufferBytes)
    }

    @Test
    fun `initial TrackSelectionParameters never permanently disables text tracks`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val autoOffSettings = AppSettings(
            audioLanguage = MediaLanguage.EN,
            subtitleLanguage = MediaLanguage.ES,
            autoEnableSubtitles = false,
        )
        val offParams = ExoPlayerFactory.buildInitialTrackSelectionParameters(context, autoOffSettings)
        assertFalse(offParams.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT))
        assertEquals(listOf("en"), offParams.preferredAudioLanguages)
        assertTrue(offParams.preferredTextLanguages.isEmpty())
        assertEquals(C.SELECTION_FLAG_DEFAULT, offParams.ignoredTextSelectionFlags)

        val autoOnSettings = AppSettings(
            audioLanguage = MediaLanguage.AUTO,
            subtitleLanguage = MediaLanguage.PT,
            autoEnableSubtitles = true,
        )
        val onParams = ExoPlayerFactory.buildInitialTrackSelectionParameters(context, autoOnSettings)
        assertFalse(onParams.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT))
        assertTrue(onParams.preferredAudioLanguages.isEmpty())
        assertEquals(listOf("pt"), onParams.preferredTextLanguages)
        assertEquals(0, onParams.ignoredTextSelectionFlags)
    }

    @Test
    fun `cache cleaner deletes temp cache while preserving SimpleCache Room and DataStore`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sandbox = File(context.cacheDir, "cleaner_sandbox_${UUID.randomUUID()}").apply { mkdirs() }
        val appCache = File(sandbox, "cache").apply { mkdirs() }
        val imageCache = File(appCache, "image_cache").apply { mkdirs() }
        val tempImage = File(imageCache, "poster.jpg").apply { writeBytes(ByteArray(2048)) }
        val subtitlesCache = File(appCache, "subtitles").apply { mkdirs() }
        val tempSubtitle = File(subtitlesCache, "sub_cached.srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHola\n") }
        val tempFile = File(appCache, "temp_response.tmp").apply { writeText("temp") }

        val simpleCacheByName = File(appCache, "exoplayer").apply { mkdirs() }
        val simpleCacheChunk = File(simpleCacheByName, "chunk_0.exo").apply { writeText("chunk") }

        val simpleCacheByIndex = File(appCache, "custom_media_dir").apply { mkdirs() }
        val indexFile = File(simpleCacheByIndex, "cached_content_index.exi").apply { writeText("idx") }

        val roomDbDir = File(sandbox, "databases").apply { mkdirs() }
        val roomDbFile = File(roomDbDir, "cinetv.db").apply { writeText("room") }
        val dataStoreDir = File(sandbox, "files/datastore").apply { mkdirs() }
        val dataStoreFile = File(dataStoreDir, "cinetv_settings.preferences_pb").apply { writeText("prefs") }

        try {
            val result = CacheCleaner.clearDirectories(listOf(appCache))

            assertEquals(3, result.deletedFiles)
            assertTrue(result.freedBytes >= 2048L)
            assertFalse(tempImage.exists())
            assertFalse(tempSubtitle.exists())
            assertFalse(tempFile.exists())

            // SimpleCache, Room y DataStore deben permanecer intactos
            assertTrue(simpleCacheChunk.exists())
            assertTrue(indexFile.exists())
            assertTrue(roomDbFile.exists())
            assertTrue(dataStoreFile.exists())
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun `series track memory persists across restart and caps at 200 newest entries`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File(context.cacheDir, "test_series_tracks_${UUID.randomUUID()}.preferences_pb")
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var nowMs = 1_000L

        try {
            val dataStore1 = PreferenceDataStoreFactory.create(
                scope = scope1,
                produceFile = { tempFile },
            )
            val repo1 = SettingsRepository(dataStore1, clock = { nowMs })

            for (i in 1..205) {
                nowMs += 10L
                val id = "tt%07d".format(i)
                repo1.saveSeriesAudioChoice(id, if (i % 2 == 0) "en" else "es")
                repo1.saveSeriesSubtitleChoice(
                    id,
                    if (i % 3 == 0) SeriesTrackChoice.SUBTITLE_OFF_VALUE else "es",
                )
            }

            scope1.cancel()

            val dataStore2 = PreferenceDataStoreFactory.create(
                scope = scope2,
                produceFile = { tempFile },
            )
            val repo2 = SettingsRepository(dataStore2, clock = { nowMs })

            // Los 5 más antiguos (1..5) deben haberse purgado para respetar el tope de 200
            for (i in 1..5) {
                val evicted = repo2.getSeriesTrackChoice("tt%07d".format(i))
                assertEquals(null, evicted)
            }
            // Los 200 más recientes (6..205) deben persistir íntegros
            val keptOldest = repo2.getSeriesTrackChoice("tt%07d".format(6))
            assertEquals("en", keptOldest?.audioLanguage)
            assertEquals(SeriesTrackChoice.SUBTITLE_OFF_VALUE, keptOldest?.subtitleChoice)

            val keptNewest = repo2.getSeriesTrackChoice("tt%07d".format(205))
            assertEquals("es", keptNewest?.audioLanguage)
            assertEquals("es", keptNewest?.subtitleChoice)
        } finally {
            scope1.cancel()
            scope2.cancel()
            tempFile.delete()
        }
    }
}
