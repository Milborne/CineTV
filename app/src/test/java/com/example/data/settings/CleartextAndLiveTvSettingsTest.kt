package com.example.data.settings

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.data.addons.ManifestFetchResult
import com.example.data.addons.StremioAddonValidator
import com.example.data.iptv.M3uDownloader
import com.example.data.local.AppDatabase
import com.example.data.local.entity.Channel
import com.example.data.local.entity.ChannelCategory
import com.example.data.local.entity.IptvList
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.M3uRefreshResult
import com.example.data.repository.SourcesRepository
import com.example.ui.livetv.LiveTvViewModel
import com.example.ui.player.ExoPlayerFactory
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.Executors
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CleartextAndLiveTvSettingsTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var tempPrefsFile: File
    private lateinit var dsScope: CoroutineScope
    private lateinit var settingsRepository: SettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        tempPrefsFile = File(context.cacheDir, "livetv_settings_${UUID.randomUUID()}.preferences_pb")
        dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { tempPrefsFile },
        )
        settingsRepository = SettingsRepository(dataStore)
    }

    @After
    fun tearDown() {
        database.close()
        dsScope.cancel()
        tempPrefsFile.delete()
        Dispatchers.resetMain()
    }

    @Test
    fun `manifest and network_security_config permit cleartext HTTP traffic consistently`() {
        val appInfo = context.applicationInfo
        val usesCleartext = (appInfo.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) != 0
        assertTrue("Manifest should permit cleartext traffic consistently", usesCleartext)

        val parser = context.resources.getXml(R.xml.network_security_config)
        var foundBaseConfig = false
        var cleartextPermittedAttr: Boolean? = null

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG && parser.name == "base-config") {
                foundBaseConfig = true
                for (i in 0 until parser.attributeCount) {
                    if (parser.getAttributeName(i) == "cleartextTrafficPermitted") {
                        cleartextPermittedAttr = parser.getAttributeBooleanValue(i, false)
                    }
                }
            }
            eventType = parser.next()
        }

        assertTrue("network_security_config.xml must declare <base-config>", foundBaseConfig)
        assertEquals(true, cleartextPermittedAttr)
    }

    @Test
    fun `ExoPlayer error mapping provides clear Spanish errors without blocked cleartext text`() {
        val timeoutError = PlaybackException(
            "timeout",
            null,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )
        val timeoutMsg = ExoPlayerFactory.mapPlaybackErrorToSpanish(timeoutError, true, "fallback")
        assertTrue(timeoutMsg.contains("Tiempo de espera", ignoreCase = true))

        val http404Cause = HttpDataSource.InvalidResponseCodeException(
            404,
            "Not Found",
            null,
            emptyMap(),
            DataSpec.Builder().setUri("http://example.com/channel.m3u8").build(),
            ByteArray(0),
        )
        val http404Error = PlaybackException(
            "404",
            http404Cause,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        )
        val notFoundMsg = ExoPlayerFactory.mapPlaybackErrorToSpanish(http404Error, true, "fallback")
        assertTrue(notFoundMsg.contains("404"))

        val unsupportedError = PlaybackException(
            "unsupported",
            null,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        )
        val unsupportedMsg = ExoPlayerFactory.mapPlaybackErrorToSpanish(unsupportedError, false, "fallback")
        assertTrue(unsupportedMsg.contains("Formato", ignoreCase = true))

        // Asegurar que el mensaje antiguo de HTTP bloqueado ya no aparece
        val cleartextError = PlaybackException(
            "cleartext",
            null,
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
        )
        val cleartextFallback = ExoPlayerFactory.mapPlaybackErrorToSpanish(cleartextError, true, "Error genérico")
        assertFalse(cleartextFallback.contains("sin cifrar está bloqueado", ignoreCase = true))
        assertEquals("Error genérico", cleartextFallback)
    }

    @Test
    fun `M3uDownloader and StremioAddonValidator both work with plain http URLs`() = runTest {
        val m3uBody = "#EXTM3U\n#EXTINF:-1 group-title=\"TV\",Canal HTTP\nhttp://example.com/live.ts\n"
        val manifestBody = """{"id":"http.addon","name":"Addon HTTP","version":"1.2.0","resources":["stream"]}"""

        val executor = Executors.newSingleThreadExecutor()
        val server = ServerSocket(0)
        try {
            val port = server.localPort
            executor.submit {
                repeat(2) {
                    server.accept().use { socket ->
                        val requestLine = socket.getInputStream().bufferedReader().readLine().orEmpty()
                        val body = if (requestLine.contains("manifest.json")) manifestBody else m3uBody
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        val response = buildString {
                            append("HTTP/1.1 200 OK\r\n")
                            append("Content-Length: ${bytes.size}\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        socket.getOutputStream().write(response.toByteArray(StandardCharsets.UTF_8))
                        socket.getOutputStream().write(bytes)
                        socket.getOutputStream().flush()
                    }
                }
            }

            val downloadedLines = M3uDownloader.openStreamReader(
                initialUrl = "http://127.0.0.1:$port/list.m3u",
                ioDispatcher = Dispatchers.IO,
            ) { reader ->
                reader.readLines()
            }
            assertTrue(downloadedLines.any { it.contains("Canal HTTP") })

            val manifestResult = StremioAddonValidator.fetchAndValidateManifest(
                manifestUrl = "http://127.0.0.1:$port/manifest.json",
                ioDispatcher = Dispatchers.IO,
            )
            assertTrue(manifestResult is ManifestFetchResult.Success)
            val parsed = (manifestResult as ManifestFetchResult.Success).manifest
            assertEquals("Addon HTTP", parsed.name)
            assertEquals("1.2.0", parsed.version)
        } finally {
            runCatching { server.close() }
            executor.shutdownNow()
        }
    }

    @Test
    fun `auto-update interval policy uses injected clock and blocks while video is playing`() {
        val baseTime = 1_700_000_000_000L
        val twelveHoursMs = 12L * 60L * 60L * 1_000L
        val twentyFourHoursMs = 24L * 60L * 60L * 1_000L
        val sevenDaysMs = 7L * 24L * 60L * 60L * 1_000L

        // Desactivada nunca actualiza
        assertFalse(
            LiveTvSettingsPolicy.shouldAutoUpdateList(
                interval = IptvAutoUpdateInterval.DISABLED,
                lastUpdatedMs = null,
                nowMs = baseTime,
                isVideoPlaying = false,
            ),
        )

        // Nunca actualizada con intervalo activo -> debe actualizar si no reproduce video
        assertTrue(
            LiveTvSettingsPolicy.shouldAutoUpdateList(
                interval = IptvAutoUpdateInterval.HOURS_12,
                lastUpdatedMs = null,
                nowMs = baseTime,
                isVideoPlaying = false,
            ),
        )

        // Si un video está reproduciéndose -> nunca actualiza
        assertFalse(
            LiveTvSettingsPolicy.shouldAutoUpdateList(
                interval = IptvAutoUpdateInterval.HOURS_12,
                lastUpdatedMs = null,
                nowMs = baseTime,
                isVideoPlaying = true,
            ),
        )

        // Límite exacto de 12 h
        assertFalse(
            LiveTvSettingsPolicy.shouldAutoUpdateList(
                interval = IptvAutoUpdateInterval.HOURS_12,
                lastUpdatedMs = baseTime,
                nowMs = baseTime + twelveHoursMs - 1L,
                isVideoPlaying = false,
            ),
        )
        assertTrue(
            LiveTvSettingsPolicy.shouldAutoUpdateList(
                interval = IptvAutoUpdateInterval.HOURS_12,
                lastUpdatedMs = baseTime,
                nowMs = baseTime + twelveHoursMs,
                isVideoPlaying = false,
            ),
        )

        // Límite exacto de 24 h
        assertFalse(
            LiveTvSettingsPolicy.shouldAutoUpdateList(
                interval = IptvAutoUpdateInterval.HOURS_24,
                lastUpdatedMs = baseTime,
                nowMs = baseTime + twentyFourHoursMs - 1_000L,
                isVideoPlaying = false,
            ),
        )
        assertTrue(
            LiveTvSettingsPolicy.shouldAutoUpdateList(
                interval = IptvAutoUpdateInterval.HOURS_24,
                lastUpdatedMs = baseTime,
                nowMs = baseTime + twentyFourHoursMs,
                isVideoPlaying = false,
            ),
        )

        // Límite exacto de 7 días
        assertFalse(
            LiveTvSettingsPolicy.shouldAutoUpdateList(
                interval = IptvAutoUpdateInterval.DAYS_7,
                lastUpdatedMs = baseTime,
                nowMs = baseTime + sevenDaysMs - 1L,
                isVideoPlaying = false,
            ),
        )
        assertTrue(
            LiveTvSettingsPolicy.shouldAutoUpdateList(
                interval = IptvAutoUpdateInterval.DAYS_7,
                lastUpdatedMs = baseTime,
                nowMs = baseTime + sevenDaysMs,
                isVideoPlaying = false,
            ),
        )
    }

    @Test
    fun `default list falls back to first saved list when unset or deleted and cleans up DataStore`() = runTest {
        val sourcesRepo = SourcesRepository(
            addonDao = database.addonDao(),
            iptvListDao = database.iptvListDao(),
            settingsRepository = settingsRepository,
        )
        val firstId = database.iptvListDao().insert(IptvList(name = "Lista A", url = "http://a.example/list.m3u"))
        val secondId = database.iptvListDao().insert(IptvList(name = "Lista B", url = "http://b.example/list.m3u"))
        val lists = database.iptvListDao().observeAll().first()

        // Sin lista por defecto configurada o con un ID inexistente -> fallback a la primera lista guardada (observeAll ordena por id DESC)
        val expectedFirst = lists.first()
        val otherList = lists.last()
        assertEquals(expectedFirst.id, LiveTvSettingsPolicy.resolveDefaultIptvList(lists, null)?.id)
        assertEquals(expectedFirst.id, LiveTvSettingsPolicy.resolveDefaultIptvList(lists, 9999L)?.id)

        // Con la otra lista (Lista A) configurada como por defecto -> LiveTvViewModel abre Lista A
        settingsRepository.setDefaultIptvListId(otherList.id)
        settingsRepository.setListLastUpdated(otherList.id, 1_730_000_000_000L)
        settingsRepository.setCategoryHidden(otherList.id, "Adultos", hidden = true)

        val liveTvRepo = LiveTvRepository(
            database = database,
            settingsRepository = settingsRepository,
            ioDispatcher = testDispatcher,
        )
        val viewModel = LiveTvViewModel(
            liveTvRepository = liveTvRepo,
            settingsRepository = settingsRepository,
        )

        val stateWithDefault = viewModel.uiState.first { it.hasLoadedLists && it.activeList?.id == otherList.id }
        assertEquals(otherList.name, stateWithDefault.activeList?.name)
        assertEquals(1_730_000_000_000L, stateWithDefault.activeListLastUpdatedMs)

        // Al eliminar la lista por defecto -> se limpian sus ajustes en DataStore y Live TV cae a la primera lista restante sin crashear
        sourcesRepo.deleteIptvList(otherList)

        val cleaned = settingsRepository.getCurrentSettings()
        assertNull(cleaned.defaultIptvListId)
        assertNull(cleaned.lastUpdatedFor(otherList.id))
        assertTrue(cleaned.hiddenCategoriesFor(otherList.id).isEmpty())

        val fallbackState = viewModel.uiState.first { it.activeList?.id == expectedFirst.id }
        assertEquals(expectedFirst.name, fallbackState.activeList?.name)
    }

    @Test
    fun `hidden categories are excluded from Live TV categories pane and from zapping`() = runTest {
        val listId = database.iptvListDao().insert(
            IptvList(name = "Principal", url = "http://example.com/tv.m3u"),
        )
        database.channelDao().insertBatch(
            listOf(
                Channel(listId = listId, name = "Cine 1", groupTitle = "Cine", streamUrl = "http://ex/c1.m3u8", position = 0),
                Channel(listId = listId, name = "Adulto 1", groupTitle = "Adultos", streamUrl = "http://ex/a1.m3u8", position = 1),
                Channel(listId = listId, name = "Adulto 2", groupTitle = "Adultos", streamUrl = "http://ex/a2.m3u8", position = 2),
                Channel(listId = listId, name = "Deporte 1", groupTitle = "Deportes", streamUrl = "http://ex/d1.m3u8", position = 3),
            ),
        )

        // Filtro puro
        val allCats = listOf(
            ChannelCategory("Cine", 1),
            ChannelCategory("Adultos", 2),
            ChannelCategory("Deportes", 1),
        )
        val visiblePure = LiveTvSettingsPolicy.filterVisibleCategories(allCats, setOf("Adultos"))
        assertEquals(listOf("Cine", "Deportes"), visiblePure.map { it.groupTitle })

        // En LiveTvViewModel: ocultar "Adultos" la quita del panel de categorías
        settingsRepository.setCategoryHidden(listId, "Adultos", hidden = true)

        val liveTvRepo = LiveTvRepository(
            database = database,
            settingsRepository = settingsRepository,
            ioDispatcher = testDispatcher,
        )
        val viewModel = LiveTvViewModel(
            liveTvRepository = liveTvRepo,
            settingsRepository = settingsRepository,
        )

        val state = viewModel.uiState.first { it.hasLoadedLists && it.totalCategoryCount == 3 }
        assertEquals(listOf("Cine", "Deportes"), state.categories.map { it.groupTitle })
        assertEquals(1, state.hiddenCategoryCount)

        // En zapping: si un canal pertenece a una categoría oculta, getAdjacentChannel nunca devuelve un canal oculto
        val hiddenChannel = database.channelDao().observeChannelsByCategory(listId, "Adultos").first().first()
        val zapped = liveTvRepo.getAdjacentChannel(
            currentChannel = hiddenChannel,
            next = true,
            hiddenCategories = setOf("Adultos"),
        )
        assertNotNull(zapped)
        assertEquals("Cine", zapped?.channel?.groupTitle)
        assertEquals("Cine 1", zapped?.channel?.name)

        // Mostrar todas restaura las 3 categorías
        viewModel.showAllCategoriesForActiveList()
        val restored = viewModel.uiState.first { it.categories.size == 3 }
        assertEquals(0, restored.hiddenCategoryCount)
    }

    @Test
    fun `autoRefreshListIfDue refreshes atomically, updates timestamp on success, and keeps channels on failure`() = runTest {
        val listId = database.iptvListDao().insert(
            IptvList(name = "Auto TV", url = "http://example.com/auto.m3u"),
        )
        val iptvList = IptvList(id = listId, name = "Auto TV", url = "http://example.com/auto.m3u")
        var currentNowMs = 1_730_000_000_000L

        settingsRepository.setIptvAutoUpdateInterval(IptvAutoUpdateInterval.HOURS_12)

        val validM3u = "#EXTM3U\n#EXTINF:-1 group-title=\"Noticias\",Canal 1\nhttp://ex/1.m3u8\n"
        var shouldFail = false
        val repo = LiveTvRepository(
            database = database,
            settingsRepository = settingsRepository,
            ioDispatcher = testDispatcher,
            clock = { currentNowMs },
            streamOpener = { _, block ->
                if (shouldFail) throw IOException("Red caída")
                block(BufferedReader(StringReader(validM3u)))
            },
        )

        // Si un video está reproduciéndose -> no se ejecuta auto-refresh
        assertNull(repo.autoRefreshListIfDue(iptvList, isVideoPlaying = true))
        assertNull(settingsRepository.getCurrentSettings().lastUpdatedFor(listId))

        // Cuando está inactivo -> ejecuta auto-refresh y guarda timestamp
        val firstRefresh = repo.autoRefreshListIfDue(iptvList, isVideoPlaying = false)
        assertEquals(M3uRefreshResult.Success(1), firstRefresh)
        assertEquals(currentNowMs, settingsRepository.getCurrentSettings().lastUpdatedFor(listId))

        // 1 hora después -> todavía no venció el intervalo de 12 h
        currentNowMs += 60L * 60L * 1_000L
        assertNull(repo.autoRefreshListIfDue(iptvList, isVideoPlaying = false))

        // 12 horas después con fallo de red -> devuelve Error, NO sobrescribe timestamp y NO vacía los canales
        currentNowMs += 12L * 60L * 60L * 1_000L
        shouldFail = true
        val failedRefresh = repo.autoRefreshListIfDue(iptvList, isVideoPlaying = false)
        assertTrue(failedRefresh is M3uRefreshResult.Error)
        val channelsAfterFail = database.channelDao().observeChannelsByCategory(listId, "Noticias").first()
        assertEquals(1, channelsAfterFail.size)
        assertEquals("Canal 1", channelsAfterFail.first().name)
    }

    @Test
    fun `EPG URL validation accepts http, https, and blank while rejecting invalid schemes`() {
        assertEquals(
            EpgUrlValidationResult.Valid(""),
            LiveTvSettingsPolicy.validateEpgUrl("   "),
        )
        assertEquals(
            EpgUrlValidationResult.Valid("http://epg.local/xmltv.xml"),
            LiveTvSettingsPolicy.validateEpgUrl("HTTP://epg.local/xmltv.xml"),
        )
        assertEquals(
            EpgUrlValidationResult.Valid("https://epg.example.com/guide.xml.gz"),
            LiveTvSettingsPolicy.validateEpgUrl("  https://epg.example.com/guide.xml.gz  "),
        )
        assertTrue(LiveTvSettingsPolicy.validateEpgUrl("ftp://epg.example.com/guide.xml") is EpgUrlValidationResult.Invalid)
        assertTrue(LiveTvSettingsPolicy.validateEpgUrl("stremio://epg.example.com/guide.xml") is EpgUrlValidationResult.Invalid)
        assertTrue(LiveTvSettingsPolicy.validateEpgUrl("not a url") is EpgUrlValidationResult.Invalid)
    }
}
