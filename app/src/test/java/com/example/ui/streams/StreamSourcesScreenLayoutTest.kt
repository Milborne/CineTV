package com.example.ui.streams

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.catalog.CatalogMediaType
import com.example.data.local.AppDatabase
import com.example.data.local.entity.Addon
import com.example.data.settings.SettingsRepository
import com.example.data.streams.AddonManifestCache
import com.example.data.streams.StreamQuality
import com.example.data.streams.StreamRepository
import com.example.data.streams.StreamSource
import com.example.data.streams.StreamSourceKind
import com.example.data.streams.StreamTarget
import com.example.data.streams.StreamTechTag
import com.example.data.streams.StremioStreamClient
import com.example.data.torrent.TorrentNativeStatus
import com.example.ui.theme.CineTvTheme
import com.example.ui.util.TvDisplayDefaults
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StreamSourcesScreenLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var tempCache: File
    private lateinit var prefsFile: File
    private lateinit var dsScope: CoroutineScope
    private lateinit var viewModel: StreamSourcesViewModel
    private var cometId: Long = 0L
    private var failedAddonId: Long = 0L

    private val target = StreamTarget(
        mediaType = CatalogMediaType.MOVIE,
        imdbId = "tt0133093",
        title = "The Lord of the Rings: The Fellowship of the Ring",
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        tempCache = File(context.cacheDir, "sources_ui_test_${UUID.randomUUID()}").apply { mkdirs() }
        prefsFile = File(context.cacheDir, "sources_ui_prefs_${UUID.randomUUID()}.preferences_pb")
        dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        val testDispatcher = UnconfinedTestDispatcher()
        runBlocking {
            cometId = db.addonDao().insert(
                Addon(
                    url = "https://comet.ui.test/manifest.json",
                    baseUrl = "https://comet.ui.test",
                    name = "Comet",
                    version = "1.0",
                    enabled = true,
                ),
            )
            failedAddonId = db.addonDao().insert(
                Addon(
                    url = "https://broken.ui.test/manifest.json",
                    baseUrl = "https://broken.ui.test",
                    name = "BrokenAddon",
                    version = "1.0",
                    enabled = true,
                ),
            )
        }

        val manifestCache = AddonManifestCache(
            cacheRootDir = tempCache,
            ioDispatcher = testDispatcher,
            fetcher = {
                """{"id":"s","name":"Stream","version":"1","resources":["stream"],"types":["movie"],"idPrefixes":["tt"]}"""
            },
        )
        val streamClient = StremioStreamClient(
            ioDispatcher = testDispatcher,
            rawDownloader = { url ->
                if (url.contains("broken.ui.test")) {
                    throw IOException("HTTP 502")
                }
                """
                {
                  "streams": [
                    {
                      "name": "Comet\n4K HDR",
                      "title": "The.Lord.of.the.Rings.2001.Extended.2160p.UHD.BluRay.REMUX.HDR.Atmos.ESP.DUAL.mkv\n💾 16.4 GB\n⚙️ TorrentGalaxy",
                      "url": "https://cdn.comet.ui.test/lotr-4k-esp.mkv"
                    },
                    {
                      "name": "Comet\n1080p",
                      "title": "The.Lord.of.the.Rings.2001.1080p.WEB-DL.LATINO.x265.mkv\n👤 84 💾 350 MB",
                      "infoHash": "0123456789abcdef0123456789abcdef01234567"
                    }
                  ]
                }
                """.trimIndent()
            },
        )
        val streamRepo = StreamRepository(
            addonDao = db.addonDao(),
            manifestCache = manifestCache,
            streamClient = streamClient,
            ioDispatcher = testDispatcher,
        )
        val dataStore = PreferenceDataStoreFactory.create(scope = dsScope, produceFile = { prefsFile })
        val settingsRepo = SettingsRepository(dataStore)
        viewModel = StreamSourcesViewModel(
            target = target,
            streamRepository = streamRepo,
            settingsRepository = settingsRepo,
        )
    }

    @After
    fun tearDown() {
        dsScope.cancel()
        db.close()
        tempCache.deleteRecursively()
        prefsFile.delete()
    }

    private fun enableTelevisionMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        shadowOf(uiModeManager).currentModeType = Configuration.UI_MODE_TYPE_TELEVISION
    }

    private fun mountScreen() {
        composeRule.setContent {
            CineTvTheme {
                StreamSourcesScreen(
                    target = target,
                    onBack = {},
                    onPlayDirectSource = { _, _ -> },
                    onPlayTorrentSource = { _, _ -> },
                    onOpenAddonsSettings = {},
                    torrentNativeStatusOverride = TorrentNativeStatus.Available,
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun assertCommonHeaderAndFiltersWithinBounds(expectTvOverscan: Boolean) {
        val rootBounds = composeRule.onNodeWithTag("stream_sources_screen").getUnclippedBoundsInRoot()
        val backBounds = composeRule.onNodeWithTag("sources_back_button").assertIsDisplayed().getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithTag("sources_header_title").assertIsDisplayed().getUnclippedBoundsInRoot()
        val searchInBounds = composeRule.onNodeWithTag("sources_search_in_button").assertIsDisplayed().getUnclippedBoundsInRoot()
        val retryBounds = composeRule.onNodeWithTag("sources_retry_button").assertIsDisplayed().getUnclippedBoundsInRoot()

        val tolerance = 1.dp
        for ((name, bounds) in listOf(
            "back" to backBounds,
            "title" to titleBounds,
            "searchIn" to searchInBounds,
            "retry" to retryBounds,
        )) {
            assertTrue("$name left dentro de pantalla", bounds.left >= rootBounds.left - tolerance)
            assertTrue("$name right dentro de pantalla", bounds.right <= rootBounds.right + tolerance)
            assertTrue("$name width positivo", (bounds.right - bounds.left) > 0.dp)
        }

        // Orden horizontal sin solapamiento
        assertTrue("back a la izquierda del título", backBounds.right <= titleBounds.left + tolerance)
        assertTrue("título a la izquierda de Buscar en", titleBounds.right <= searchInBounds.left + tolerance)
        assertTrue("Buscar en a la izquierda de Reintentar", searchInBounds.right <= retryBounds.left + tolerance)

        // Franja de addons con chip de fallo visible y franja de idiomas
        composeRule.onNodeWithTag("sources_addon_filter_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("sources_addon_chip_all").assertIsDisplayed()
        composeRule.onNodeWithTag("sources_addon_chip_$cometId").assertIsDisplayed()
        composeRule.onNodeWithTag("sources_addon_chip_$failedAddonId").assertIsDisplayed()
        composeRule.onNodeWithTag("sources_language_filter_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("sources_list").assertIsDisplayed()

        if (expectTvOverscan) {
            assertTrue(
                "En TV el botón Volver respeta margen seguro horizontal",
                backBounds.left >= TvDisplayDefaults.OverscanHorizontal - tolerance,
            )
            assertTrue(
                "En TV el botón Reintentar respeta margen seguro derecho",
                (rootBounds.right - retryBounds.right) >= TvDisplayDefaults.OverscanHorizontal - tolerance,
            )
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h800dp-port-xxhdpi")
    fun `phone portrait renders compact header, wrapped rows, unknown seeders question mark, language filter and addon picker`() {
        mountScreen()
        assertCommonHeaderAndFiltersWithinBounds(expectTvOverscan = false)

        // En teléfono vertical no hay panel lateral de TV
        composeRule.onNodeWithTag("sources_tv_detail_panel").assertDoesNotExist()

        // Seeders desconocidos muestran "?" (no "0") y tamaño sospechoso muestra badge
        assertTrue(composeRule.onAllNodesWithText("?").fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithTag("sources_list").performScrollToIndex(1)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("source_suspicious_size_badge", useUnmergedTree = true).assertIsDisplayed()

        // Chip de idioma Español filtra a 1 fuente; pulsar "Todos" vuelve a mostrar las 2
        composeRule.onNodeWithTag("sources_lang_chip_spanish").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("source_suspicious_size_badge", useUnmergedTree = true).assertDoesNotExist()

        composeRule.onNodeWithTag("sources_lang_chip_all").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sources_list").performScrollToIndex(1)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("source_suspicious_size_badge", useUnmergedTree = true).assertIsDisplayed()

        // Abrir diálogo "Buscar en…"
        composeRule.onNodeWithTag("sources_search_in_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sources_addon_picker_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("addon_picker_row_$cometId").assertIsDisplayed()
        composeRule.onNodeWithTag("addon_picker_cancel_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sources_addon_picker_dialog").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w800dp-h360dp-land-xhdpi")
    fun `phone landscape renders wide labeled header buttons cleanly without clipping`() {
        mountScreen()
        assertCommonHeaderAndFiltersWithinBounds(expectTvOverscan = false)
        composeRule.onNodeWithText("Volver").assertIsDisplayed()
        composeRule.onNodeWithText("Buscar en…").assertIsDisplayed()
        composeRule.onNodeWithText("Reintentar").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w962dp-h541dp-land-television-tvdpi")
    fun `tv 1280x720 renders overscan safe layout with right side focused source detail panel`() {
        enableTelevisionMode()
        mountScreen()
        assertCommonHeaderAndFiltersWithinBounds(expectTvOverscan = true)

        val listBounds = composeRule.onNodeWithTag("sources_list").assertIsDisplayed().getUnclippedBoundsInRoot()
        val detailBounds = composeRule.onNodeWithTag("sources_tv_detail_panel").assertIsDisplayed().getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("sources_detail_full_title").assertIsDisplayed()

        assertTrue(
            "El panel de detalle en TV debe situarse a la derecha de la lista",
            listBounds.right <= detailBounds.left + 1.dp,
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w960dp-h540dp-land-television-xhdpi")
    fun `tv 1920x1080 renders overscan safe layout with right side focused source detail panel`() {
        enableTelevisionMode()
        mountScreen()
        assertCommonHeaderAndFiltersWithinBounds(expectTvOverscan = true)

        val listBounds = composeRule.onNodeWithTag("sources_list").assertIsDisplayed().getUnclippedBoundsInRoot()
        val detailBounds = composeRule.onNodeWithTag("sources_tv_detail_panel").assertIsDisplayed().getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("sources_detail_full_title").assertIsDisplayed()

        assertTrue(
            "El panel de detalle en TV 1080p debe situarse a la derecha de la lista",
            listBounds.right <= detailBounds.left + 1.dp,
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w800dp-h450dp-land-xhdpi")
    fun `IncompatibleSourceWarningDialog confirms before launching incompatible source and allows cancel or proceed`() {
        val sampleSource = StreamSource(
            id = "bad_4k",
            addonName = "Comet",
            quality = StreamQuality.UHD_4K,
            title = "Movie.2024.2160p.HEVC.10bit.HDR.mkv",
            sizeBytes = 15_000_000_000L,
            seeders = 50,
            kind = StreamSourceKind.Torrent(infoHash = "0123456789abcdef0123456789abcdef01234567"),
            techTags = listOf(StreamTechTag.HEVC, StreamTechTag.BIT_10, StreamTechTag.HDR),
            isLikelyIncompatible = true,
            incompatibilityReason = "HEVC 4K 10-bit (High Tier) puede fallar en este dispositivo",
        )
        var chosenCancelCount = 0
        var tryAnywayCount = 0

        composeRule.setContent {
            CineTvTheme {
                IncompatibleSourceWarningDialog(
                    source = sampleSource,
                    onChooseAnotherSource = { chosenCancelCount++ },
                    onTryAnyway = { tryAnywayCount++ },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("incompatible_source_warning_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Formato posiblemente incompatible").assertIsDisplayed()
        composeRule.onNodeWithTag("incompatible_source_cancel_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("incompatible_source_proceed_button").assertIsDisplayed().performClick()

        assertTrue(chosenCancelCount == 1)
        assertTrue(tryAnywayCount == 1)
    }
}
