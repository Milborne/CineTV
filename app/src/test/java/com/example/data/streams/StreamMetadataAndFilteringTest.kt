package com.example.data.streams

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.catalog.CatalogMediaType
import com.example.data.local.AppDatabase
import com.example.data.local.entity.Addon
import com.example.data.settings.PreferredQuality
import com.example.data.settings.SettingsRepository
import com.example.ui.streams.StreamSourcesViewModel
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StreamMetadataAndFilteringTest {

    private val mainDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUpMain() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDownMain() {
        Dispatchers.resetMain()
    }

    // -------------------------------------------------------------------------
    // 1. Pruebas del detector de idiomas y falsos positivos
    // -------------------------------------------------------------------------

    @Test
    fun `language parser detects Spanish, Latin Spanish, English, Multi, Subtitles and flag emojis`() {
        assertEquals(listOf(StreamLanguage.SPANISH), StreamMetadataExtractor.detectLanguages("Movie.2024.1080p.ESP.mkv"))
        assertEquals(listOf(StreamLanguage.SPANISH), StreamMetadataExtractor.detectLanguages("Movie [SPA] BluRay"))
        assertEquals(listOf(StreamLanguage.SPANISH), StreamMetadataExtractor.detectLanguages("Movie Spanish 1080p"))
        assertEquals(listOf(StreamLanguage.SPANISH), StreamMetadataExtractor.detectLanguages("Pelicula Castellano 4K"))
        assertEquals(listOf(StreamLanguage.SPANISH), StreamMetadataExtractor.detectLanguages("Pelicula Español HD"))
        assertEquals(listOf(StreamLanguage.SPANISH), StreamMetadataExtractor.detectLanguages("Movie.2024.ES.1080p.WEB-DL"))
        assertEquals(listOf(StreamLanguage.SPANISH), StreamMetadataExtractor.detectLanguages("Torrentio 🇪🇸 1080p"))

        assertEquals(listOf(StreamLanguage.LATIN_SPANISH), StreamMetadataExtractor.detectLanguages("Movie.2024.LATINO.1080p"))
        assertEquals(listOf(StreamLanguage.LATIN_SPANISH), StreamMetadataExtractor.detectLanguages("Movie [LAT] 1080p"))
        assertEquals(listOf(StreamLanguage.LATIN_SPANISH), StreamMetadataExtractor.detectLanguages("Movie.LATAM.WEB-DL"))
        assertEquals(listOf(StreamLanguage.LATIN_SPANISH), StreamMetadataExtractor.detectLanguages("Movie.ES-LAT.1080p"))
        assertEquals(listOf(StreamLanguage.LATIN_SPANISH), StreamMetadataExtractor.detectLanguages("Comet 🇲🇽 1080p"))
        assertEquals(listOf(StreamLanguage.LATIN_SPANISH), StreamMetadataExtractor.detectLanguages("Comet 🇦🇷 1080p"))

        assertEquals(listOf(StreamLanguage.ENGLISH), StreamMetadataExtractor.detectLanguages("Movie.2024.ENG.BluRay"))
        assertEquals(listOf(StreamLanguage.ENGLISH), StreamMetadataExtractor.detectLanguages("Movie English 4K"))
        assertEquals(listOf(StreamLanguage.ENGLISH), StreamMetadataExtractor.detectLanguages("Torrentio 🇺🇸 1080p"))
        assertEquals(listOf(StreamLanguage.ENGLISH), StreamMetadataExtractor.detectLanguages("Torrentio 🇬🇧 1080p"))

        assertEquals(listOf(StreamLanguage.MULTI), StreamMetadataExtractor.detectLanguages("Movie.2024.MULTI.1080p"))
        assertEquals(listOf(StreamLanguage.MULTI), StreamMetadataExtractor.detectLanguages("Movie.DUAL.BluRay"))
        assertEquals(listOf(StreamLanguage.MULTI), StreamMetadataExtractor.detectLanguages("Movie Dual Audio 2160p"))

        assertEquals(listOf(StreamLanguage.SUBTITLES), StreamMetadataExtractor.detectLanguages("Movie.VOSE.1080p"))
        assertEquals(listOf(StreamLanguage.SUBTITLES), StreamMetadataExtractor.detectLanguages("Movie [SUB] 1080p"))
        assertEquals(listOf(StreamLanguage.SUBTITLES), StreamMetadataExtractor.detectLanguages("Movie SUBS 1080p"))
        assertEquals(listOf(StreamLanguage.SUBTITLES), StreamMetadataExtractor.detectLanguages("Pelicula Subtitulado HD"))
        assertEquals(listOf(StreamLanguage.SUBTITLES), StreamMetadataExtractor.detectLanguages("Movie SUBS ES 1080p"))

        // Combinación múltiple en orden canónico
        assertEquals(
            listOf(
                StreamLanguage.SPANISH,
                StreamLanguage.LATIN_SPANISH,
                StreamLanguage.ENGLISH,
                StreamLanguage.MULTI,
                StreamLanguage.SUBTITLES,
            ),
            StreamMetadataExtractor.detectLanguages("🇪🇸 🇲🇽 🇺🇸 DUAL AUDIO VOSE"),
        )
    }

    @Test
    fun `language parser avoids false positives inside longer words and returns empty when none detected`() {
        val falsePositiveInputs = listOf(
            "The.Best.Series.Files.2024.1080p.WEB-DL.x264-Releases",
            "Heroes.of.the.West.2023.2160p.BluRay.x265",
            "Yes.Man.2008.1080p.BluRay.DD5.1",
            "ESPN.30.for.30.1080p.HDTV",
            "The.Lathe.of.Heaven.1980.1080p.Plate.Edition",
            "The.Hunt.for.Red.Submarine.1990.Subject.1080p",
            "Atrapado.en.el.Tiempo.1993.1080p.BluRay",
            "The.Engine.of.England.2022.1080p.REMUX",
            "Multiple.Worlds.Dualism.2021.1080p",
            "The.Matrix.1999.2160p.UHD.BluRay.REMUX.HEVC.Atmos",
            "",
            "   ",
        )
        for (input in falsePositiveInputs) {
            assertEquals(
                "No debe detectar idiomas en '$input'",
                emptyList<StreamLanguage>(),
                StreamMetadataExtractor.detectLanguages(input),
            )
        }
    }

    @Test
    fun `tech tag parser detects HDR, Dolby Vision, 10-bit, HEVC, Atmos, REMUX without DVD false positive`() {
        assertEquals(
            listOf(
                StreamTechTag.HDR,
                StreamTechTag.DOLBY_VISION,
                StreamTechTag.BIT_10,
                StreamTechTag.HEVC,
                StreamTechTag.ATMOS,
                StreamTechTag.REMUX,
            ),
            StreamMetadataExtractor.detectTechTags(
                "Dune.2021.2160p.UHD.BluRay.REMUX.HDR10+.Dolby.Vision.10bit.HEVC.TrueHD.Atmos",
            ),
        )
        assertEquals(
            listOf(StreamTechTag.DOLBY_VISION, StreamTechTag.HEVC),
            StreamMetadataExtractor.detectTechTags("Movie.2024.DV.x265.mkv"),
        )
        assertEquals(
            emptyList<StreamTechTag>(),
            StreamMetadataExtractor.detectTechTags("Movie.2004.DVDRip.x264.avi"),
        )
    }

    // -------------------------------------------------------------------------
    // 2. Pruebas del parser de seeders y ordenamiento de desconocidos (?)
    // -------------------------------------------------------------------------

    @Test
    fun `seeders parser extracts numeric JSON fields and varied text formats, returns null when unknown`() {
        assertEquals(42, StreamSourceParser.extractSeeders("👤 42 💾 4.2 GB"))
        assertEquals(1250, StreamSourceParser.extractSeeders("👤 1,250 💾 12.5 GB"))
        assertEquals(88, StreamSourceParser.extractSeeders("👥 88 • TorrentGalaxy"))
        assertEquals(15, StreamSourceParser.extractSeeders("🌱 15 | 2.1 GB"))
        assertEquals(63, StreamSourceParser.extractSeeders("Seeders: 63 | Leechers: 5"))
        assertEquals(12, StreamSourceParser.extractSeeders("Seeds=12 • 1080p"))
        assertEquals(7, StreamSourceParser.extractSeeders("Semillas: 7"))
        assertEquals(19, StreamSourceParser.extractSeeders("19 seeders • YTS"))
        assertEquals(34, StreamSourceParser.extractSeeders("S: 34 / L: 2"))
        assertEquals(0, StreamSourceParser.extractSeeders("👤 0 💾 2.0 GB"))

        // Casos donde NO debe confundirse con episodios ni inventar 0
        assertNull(StreamSourceParser.extractSeeders("Breaking.Bad.S01E02.1080p.WEB-DL.mkv"))
        assertNull(StreamSourceParser.extractSeeders("Movie.2024.1080p.BluRay.x264"))
        assertNull(StreamSourceParser.extractSeeders("👤 ? 💾 4.5 GB"))
        assertNull(StreamSourceParser.extractSeeders("Seeders: N/A"))

        // JSON con campo numérico "seeders" sin emoji en el texto
        val jsonNumeric = """
            {
              "streams": [
                {
                  "name": "Comet 1080p",
                  "description": "Movie.2024.1080p.LATINO.mkv\n💾 3.2 GB",
                  "seeders": 77,
                  "infoHash": "0123456789abcdef0123456789abcdef01234567"
                },
                {
                  "name": "Comet 1080p",
                  "description": "Movie.2024.1080p.ESP.mkv\n💾 3.5 GB",
                  "infoHash": "abcdef0123456789abcdef0123456789abcdef01"
                }
              ]
            }
        """.trimIndent()
        val parsed = StreamSourceParser.parseStreamsJson(jsonNumeric, addonName = "Comet", addonId = 10L)
        assertEquals(2, parsed.size)
        assertEquals(77, parsed[0].seeders)
        assertNull(parsed[1].seeders)
    }

    @Test
    fun `sorting ranks positive seeders desc, then unknown, then confirmed zero`() {
        val hashA = "0123456789abcdef0123456789abcdef01234567"
        val hashB = "1123456789abcdef0123456789abcdef01234567"
        val hashC = "2123456789abcdef0123456789abcdef01234567"
        val hashD = "3123456789abcdef0123456789abcdef01234567"

        val zeroSeeds = StreamSource(
            id = "s_zero",
            addonName = "Comet",
            quality = StreamQuality.FHD_1080P,
            title = "Zero",
            sizeBytes = 5_000_000_000L,
            seeders = 0,
            kind = StreamSourceKind.Torrent(hashA),
        )
        val unknownSeeds = StreamSource(
            id = "s_unknown",
            addonName = "Comet",
            quality = StreamQuality.FHD_1080P,
            title = "Unknown",
            sizeBytes = 3_000_000_000L,
            seeders = null,
            kind = StreamSourceKind.Torrent(hashB),
        )
        val lowSeeds = StreamSource(
            id = "s_12",
            addonName = "Comet",
            quality = StreamQuality.FHD_1080P,
            title = "Twelve",
            sizeBytes = 2_000_000_000L,
            seeders = 12,
            kind = StreamSourceKind.Torrent(hashC),
        )
        val highSeeds = StreamSource(
            id = "s_90",
            addonName = "Comet",
            quality = StreamQuality.FHD_1080P,
            title = "Ninety",
            sizeBytes = 2_000_000_000L,
            seeders = 90,
            kind = StreamSourceKind.Torrent(hashD),
        )

        val sorted = StreamSourceParser.sortSources(
            listOf(zeroSeeds, unknownSeeds, lowSeeds, highSeeds),
            PreferredQuality.AUTO,
        )
        assertEquals(listOf("s_90", "s_12", "s_unknown", "s_zero"), sorted.map { it.id })
    }

    // -------------------------------------------------------------------------
    // 3. Pruebas de tamaño sospechoso (solo películas) y ordenamiento
    // -------------------------------------------------------------------------

    @Test
    fun `suspicious size flags implausible movie sizes, ignores series, and sorts after normal within tier`() {
        val mb = 1024L * 1024L
        val gb = 1024L * mb

        // Películas 4K < 1 GB -> sospechoso; >= 1 GB -> normal
        assertTrue(StreamSourceParser.isSuspiciousSize(CatalogMediaType.MOVIE, StreamQuality.UHD_4K, 900L * mb))
        assertFalse(StreamSourceParser.isSuspiciousSize(CatalogMediaType.MOVIE, StreamQuality.UHD_4K, gb))

        // Películas 1080p < 400 MB -> sospechoso; >= 400 MB -> normal
        assertTrue(StreamSourceParser.isSuspiciousSize(CatalogMediaType.MOVIE, StreamQuality.FHD_1080P, 399L * mb))
        assertFalse(StreamSourceParser.isSuspiciousSize(CatalogMediaType.MOVIE, StreamQuality.FHD_1080P, 400L * mb))

        // 720p y tamaño desconocido no se marcan
        assertFalse(StreamSourceParser.isSuspiciousSize(CatalogMediaType.MOVIE, StreamQuality.HD_720P, 200L * mb))
        assertFalse(StreamSourceParser.isSuspiciousSize(CatalogMediaType.MOVIE, StreamQuality.UHD_4K, null))

        // Series NUNCA se marcan aunque sean pequeñas
        assertFalse(StreamSourceParser.isSuspiciousSize(CatalogMediaType.SERIES, StreamQuality.UHD_4K, 500L * mb))
        assertFalse(StreamSourceParser.isSuspiciousSize(CatalogMediaType.SERIES, StreamQuality.FHD_1080P, 200L * mb))

        // Verificación integrada en parseStreamsJson + sortSources
        val movieJson = """
            {
              "streams": [
                {
                  "name": "Addon 4K",
                  "title": "Fake.4K.Movie.2160p.mkv\n💾 500 MB",
                  "url": "https://cdn.example.com/fake4k.mkv"
                },
                {
                  "name": "Addon 4K",
                  "title": "Real.4K.Movie.2160p.mkv\n👤 40 💾 12.0 GB",
                  "infoHash": "0123456789abcdef0123456789abcdef01234567"
                },
                {
                  "name": "Addon 1080p",
                  "title": "Real.1080p.Movie.mkv\n💾 2.5 GB",
                  "url": "https://cdn.example.com/real1080.mkv"
                }
              ]
            }
        """.trimIndent()

        val parsedMovie = StreamSourceParser.parseStreamsJson(
            rawJson = movieJson,
            addonName = "Addon",
            addonId = 1L,
            mediaType = CatalogMediaType.MOVIE,
        )
        assertTrue(parsedMovie[0].isSuspiciousSize)
        assertFalse(parsedMovie[1].isSuspiciousSize)
        assertFalse(parsedMovie[2].isSuspiciousSize)

        val sortedMovie = StreamSourceParser.sortSources(parsedMovie, PreferredQuality.AUTO)
        // Dentro del tier 4K: normal (Torrent 12 GB) antes que sospechoso (Directo 500 MB), y ambos antes de 1080p
        assertEquals(
            listOf("Real.4K.Movie.2160p.mkv", "Fake.4K.Movie.2160p.mkv", "Real.1080p.Movie.mkv"),
            sortedMovie.map { it.title },
        )

        // El mismo JSON para SERIES no debe marcar ninguno como sospechoso
        val parsedSeries = StreamSourceParser.parseStreamsJson(
            rawJson = movieJson,
            addonName = "Addon",
            addonId = 1L,
            mediaType = CatalogMediaType.SERIES,
        )
        assertTrue(parsedSeries.none { it.isSuspiciousSize })
    }

    // -------------------------------------------------------------------------
    // 4. Pruebas de filtro de addons, filtro de idiomas y DataStore en ViewModel
    // -------------------------------------------------------------------------

    @Test
    fun `StreamSourcesViewModel filters by addon and single-select language and persists Buscar en choice`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        val tempCache = File(context.cacheDir, "vm_test_${UUID.randomUUID()}").apply { mkdirs() }
        val prefsFile = File(context.cacheDir, "vm_prefs_${UUID.randomUUID()}.preferences_pb")
        val dsScope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val testDispatcher = mainDispatcher

        try {
            val addonDao = db.addonDao()
            val cometId = addonDao.insert(
                Addon(
                    url = "https://comet.test/manifest.json",
                    baseUrl = "https://comet.test",
                    name = "Comet",
                    version = "1.0",
                    enabled = true,
                ),
            )
            val torrentioId = addonDao.insert(
                Addon(
                    url = "https://torrentio.test/manifest.json",
                    baseUrl = "https://torrentio.test",
                    name = "Torrentio",
                    version = "1.0",
                    enabled = true,
                ),
            )

            val manifestCache = AddonManifestCache(
                cacheRootDir = tempCache,
                ioDispatcher = testDispatcher,
                fetcher = {
                    """{"id":"x","name":"X","version":"1","resources":["stream"],"types":["movie"],"idPrefixes":["tt"]}"""
                },
            )
            val streamClient = StremioStreamClient(
                ioDispatcher = testDispatcher,
                rawDownloader = { url ->
                    if (url.contains("comet.test")) {
                        """
                        {
                          "streams": [
                            { "name": "Comet 1080p", "title": "Film.2024.1080p.ESP.mkv\n👤 50 💾 4.0 GB", "url": "https://cdn.comet/1.mkv" },
                            { "name": "Comet 1080p", "title": "Film.2024.1080p.LATINO.mkv\n👤 30 💾 3.8 GB", "url": "https://cdn.comet/2.mkv" }
                          ]
                        }
                        """.trimIndent()
                    } else {
                        """
                        {
                          "streams": [
                            { "name": "Torrentio 4K", "title": "Film.2024.2160p.ENG.HDR.mkv\n👤 120 💾 18.0 GB", "infoHash": "0123456789abcdef0123456789abcdef01234567" }
                          ]
                        }
                        """.trimIndent()
                    }
                },
            )

            val streamRepo = StreamRepository(
                addonDao = addonDao,
                manifestCache = manifestCache,
                streamClient = streamClient,
                ioDispatcher = testDispatcher,
            )
            val dataStore = PreferenceDataStoreFactory.create(scope = dsScope, produceFile = { prefsFile })
            val settingsRepo = SettingsRepository(dataStore)

            val vm = StreamSourcesViewModel(
                target = StreamTarget(CatalogMediaType.MOVIE, "tt0133093", "The Matrix"),
                streamRepository = streamRepo,
                settingsRepository = settingsRepo,
            )

            // Esperar a que terminen de cargar ambos addons (3 fuentes totales)
            val loaded = vm.uiState.first { !it.isLoading && it.totalUnfilteredCount == 3 }
            assertEquals(3, loaded.sources.size)
            assertEquals(2, loaded.activeAddons.size)
            assertEquals(3, loaded.availableLanguages.size) // Español, Latino, Inglés

            // Filtrar por addon Comet -> solo 2 fuentes, solo idiomas Español y Latino
            vm.selectAddonFilter(cometId)
            val cometFiltered = vm.uiState.first { it.selectedAddonId == cometId }
            assertEquals(2, cometFiltered.sources.size)
            assertTrue(cometFiltered.sources.all { it.addonId == cometId })
            assertEquals(
                listOf(StreamLanguage.SPANISH, StreamLanguage.LATIN_SPANISH),
                cometFiltered.availableLanguages.map { it.language },
            )

            // Filtrar además por idioma Latino (selección única)
            vm.selectLanguageFilter(StreamLanguage.LATIN_SPANISH)
            val latinoFiltered = vm.uiState.first { it.selectedLanguage == StreamLanguage.LATIN_SPANISH }
            assertEquals(1, latinoFiltered.sources.size)
            assertTrue(latinoFiltered.sources.first().title.contains("LATINO"))

            // Volver a pulsar Latino limpia el filtro de idioma
            vm.selectLanguageFilter(StreamLanguage.LATIN_SPANISH)
            val clearedLang = vm.uiState.first { it.selectedLanguage == null }
            assertEquals(2, clearedLang.sources.size)

            // Cambiar "Buscar en…" a solo Torrentio -> persiste exclusión de Comet en DataStore y re-consulta
            vm.applyQueriedAddons(setOf(torrentioId))
            val onlyTorrentio = vm.uiState.first { !it.isLoading && it.excludedAddonIds == setOf(cometId) && it.totalUnfilteredCount == 1 }
            assertEquals(1, onlyTorrentio.sources.size)
            assertEquals(torrentioId, onlyTorrentio.sources.first().addonId)
            assertEquals(setOf(cometId), settingsRepo.getCurrentSettings().excludedStreamAddonIds)
        } finally {
            dsScope.cancel()
            db.close()
            tempCache.deleteRecursively()
            prefsFile.delete()
        }
    }
}
