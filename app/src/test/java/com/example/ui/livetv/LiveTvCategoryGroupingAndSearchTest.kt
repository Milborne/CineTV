package com.example.ui.livetv

import android.content.Context
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.iptv.ChannelCategoryNormalizer
import com.example.data.iptv.ChannelFavoriteKey
import com.example.data.iptv.M3uLineParser
import com.example.data.iptv.UNCATEGORIZED_CATEGORY_KEY
import com.example.data.local.AppDatabase
import com.example.data.local.entity.Channel
import com.example.data.local.entity.DEFAULT_CHANNEL_GROUP
import com.example.data.local.entity.IptvList
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.MediaRepository
import com.example.data.settings.LiveTvSettingsPolicy
import com.example.data.settings.SettingsRepository
import com.example.ui.player.PlayerViewModel
import com.example.ui.theme.CineTvTheme
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w960dp-h540dp-tvdpi")
class LiveTvCategoryGroupingAndSearchTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var mediaRepository: MediaRepository
    private lateinit var liveTvRepository: LiveTvRepository
    private lateinit var settingsScope: CoroutineScope
    private lateinit var settingsFile: File
    private lateinit var settingsRepository: SettingsRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        mediaRepository = MediaRepository(
            favoriteDao = database.favoriteDao(),
            playbackProgressDao = database.playbackProgressDao(),
        )
        settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        settingsFile = File(context.cacheDir, "test_step9b_${System.nanoTime()}.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = settingsScope,
            produceFile = { settingsFile },
        )
        settingsRepository = SettingsRepository(dataStore)
        liveTvRepository = LiveTvRepository(
            database = database,
            iptvListDao = database.iptvListDao(),
            channelDao = database.channelDao(),
            settingsRepository = settingsRepository,
            ioDispatcher = Dispatchers.Unconfined,
        )
    }

    @After
    fun tearDown() {
        database.close()
        settingsScope.cancel()
        settingsFile.delete()
    }

    private suspend fun seedListFromM3u(
        name: String,
        m3uContent: String,
    ): Long {
        val listId = database.iptvListDao().insert(
            IptvList(name = name, url = "https://example.invalid/${name.hashCode()}.m3u"),
        )
        val parser = M3uLineParser(listId = listId)
        val parsed = mutableListOf<Channel>()
        m3uContent.lineSequence().forEach { line ->
            parser.feedLine(line)?.let { parsed.add(it) }
        }
        database.channelDao().insertBatch(parsed)
        return listId
    }

    private suspend fun seedList(
        name: String,
        channels: List<Channel>,
    ): Long {
        val listId = database.iptvListDao().insert(
            IptvList(name = name, url = "https://example.invalid/${name.hashCode()}.m3u"),
        )
        database.channelDao().insertBatch(channels.map { it.copy(listId = listId) })
        return listId
    }

    private fun awaitCondition(
        timeoutMs: Long = 3_500L,
        predicate: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (predicate()) return
            Thread.sleep(15L)
        }
        ShadowLooper.idleMainLooper()
        assertTrue("Condition was not satisfied within ${timeoutMs}ms", predicate())
    }

    @Test
    fun `groupTitle parsing handles all separators, preserves slash and hyphen, trims empty parts, merges case and accents, deduplicates across groups and orders Sin categoria last`() =
        runBlocking {
            assertEquals(
                listOf("Deportes", "Noticias"),
                ChannelCategoryNormalizer.splitCategories("  Deportes ; ; Noticias ; "),
            )
            assertEquals(
                listOf("Cine", "Series"),
                ChannelCategoryNormalizer.splitCategories(" | Cine | | Series | "),
            )
            assertEquals(
                listOf("Kids", "Familia"),
                ChannelCategoryNormalizer.splitCategories("Kids, , Familia,"),
            )
            assertEquals(
                listOf("Acción/Aventura", "Sci-Fi"),
                ChannelCategoryNormalizer.splitCategories("Acción/Aventura ; Sci-Fi"),
            )
            assertEquals(
                DEFAULT_CHANNEL_GROUP,
                ChannelCategoryNormalizer.extractFirstCategoryDisplay(" ; | , "),
            )

            val m3u = """
                #EXTM3U
                #EXTINF:-1 group-title="  ; Deportes ; Noticias ",Canal Futbol
                https://example.invalid/fut.m3u8
                #EXTINF:-1 group-title="DEPORTÉS | En Vivo",Canal Tenis
                https://example.invalid/tenis.m3u8
                #EXTINF:-1 group-title="Noticias | Deportes",  CANAL   FÚTBOL 
                https://example.invalid/fut.m3u8
                #EXTINF:-1 group-title="Sports, Live",ESPN USA
                https://example.invalid/espn_usa.m3u8
                #EXTINF:-1 group-title="Acción/Sci-Fi;Drama",Canal Cine
                https://example.invalid/cine.m3u8
                #EXTINF:-1,Canal Sin Grupo
                https://example.invalid/nogroup.m3u8
            """.trimIndent()

            val listId = seedListFromM3u("Lista Completa", m3u)

            // Agrupado por primera categoría:
            // - "Deportes" y "DEPORTÉS" se fusionan mostrando la primera grafía ("Deportes") con conteo 2
            // - "Sports" permanece separado de "Deportes" (no se fusiona por significado)
            // - "Acción/Sci-Fi" conserva '/' y '-'
            // - El duplicado "CANAL FÚTBOL" con la misma URL en "Noticias" se omite (no crea categoría Noticias)
            // - "Sin categoría" aparece AL FINAL
            val primaryCategories = liveTvRepository.observeCategories(
                listId = listId,
                groupByFirstCategory = true,
            ).first()
            assertEquals(
                listOf("Deportes", "Sports", "Acción/Sci-Fi", DEFAULT_CHANNEL_GROUP),
                primaryCategories.map { it.groupTitle },
            )
            assertEquals(
                listOf("deportes", "sports", "accion/sci-fi", UNCATEGORIZED_CATEGORY_KEY),
                primaryCategories.map { it.categoryKey },
            )
            assertEquals(listOf(2, 1, 1, 1), primaryCategories.map { it.channelCount })

            val deportesChannels = liveTvRepository.observeChannelsByCategory(
                listId = listId,
                groupTitle = "deportes",
                groupByFirstCategory = true,
            ).first()
            assertEquals(listOf("Canal Futbol", "Canal Tenis"), deportesChannels.map { it.name })

            // Cuando el ajuste está OFF, se conserva el comportamiento anterior con los group-title sin agrupar.
            val rawCategories = liveTvRepository.observeCategories(
                listId = listId,
                groupByFirstCategory = false,
            ).first()
            assertEquals(6, rawCategories.sumOf { it.channelCount })
            assertTrue(rawCategories.any { it.groupTitle == "Noticias | Deportes" })
        }

    @Test
    fun `hidden category legacy keys map cleanly to first category key and favorites survive regrouping`() =
        runBlocking {
            val m3u = """
                #EXTM3U
                #EXTINF:-1 group-title="Deportes;Noticias",ESPN 1
                https://example.invalid/espn1.m3u8
                #EXTINF:-1 group-title="DEPORTÉS | Extra",ESPN 2
                https://example.invalid/espn2.m3u8
                #EXTINF:-1 group-title="Cine | Series",HBO HD
                https://example.invalid/hbo.m3u8
            """.trimIndent()
            val listId = seedListFromM3u("Lista Legacy", m3u)

            // Guardamos una clave oculta antigua completa ("Deportes;Noticias")
            settingsRepository.setCategoryHidden(listId, "Deportes;Noticias", hidden = true, groupByFirstCategory = false)

            // Mapeo unitario de claves antiguas -> clave de primera categoría
            val mapped = LiveTvSettingsPolicy.mapHiddenCategoriesToPrimaryKeys(setOf("Deportes;Noticias"))
            assertEquals(setOf("deportes"), mapped)

            // Guardar favorito sobre HBO HD y verificar que su clave NO depende de la categoría
            val hbo = liveTvRepository.observeChannelsByCategory(listId, "cine", groupByFirstCategory = true)
                .first()
                .single()
            assertEquals(
                ChannelFavoriteKey.buildKey(hbo),
                ChannelFavoriteKey.buildKey(hbo.copy(groupTitle = "Otra;Categoria", primaryCategory = "Otra")),
            )
            mediaRepository.toggleChannelFavorite(hbo)

            // Con ajuste "Agrupar por primera categoría" ON (por defecto), "Deportes" queda oculta por la clave legacy
            val viewModel = LiveTvViewModel(
                liveTvRepository = liveTvRepository,
                settingsRepository = settingsRepository,
                mediaRepository = mediaRepository,
            )
            val collectorScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
            val job = collectorScope.launch { viewModel.uiState.collect {} }

            try {
                awaitCondition { viewModel.uiState.value.hasChannels }
                assertTrue(viewModel.uiState.value.groupByFirstCategory)
                assertEquals(listOf("Cine"), viewModel.uiState.value.categories.map { it.groupTitle })
                // "Favoritos" permanece primero en displayedCategories y conserva el canal favorito
                assertEquals(
                    LiveTvViewModel.FAVORITES_CATEGORY_KEY,
                    viewModel.uiState.value.displayedCategories.first().categoryKey,
                )
                assertEquals(listOf("HBO HD"), viewModel.uiState.value.favoriteChannels.map { it.name })

                // La búsqueda también excluye la categoría oculta heredada ("ESPN 1" y "ESPN 2" ocultos)
                viewModel.submitSearch("espn")
                awaitCondition { viewModel.uiState.value.isSearchActive }
                assertTrue(viewModel.uiState.value.channels.isEmpty())

                // Mostrar de nuevo la categoría "deportes" limpia también la clave legacy "Deportes;Noticias"
                settingsRepository.setCategoryHidden(listId, "deportes", hidden = false, groupByFirstCategory = true)
                awaitCondition { viewModel.uiState.value.categories.size == 2 }
                awaitCondition { viewModel.uiState.value.channels.size == 2 }

                // Alternar el ajuste en DataStore a OFF y verificar que persiste y que favoritos siguen intactos
                settingsRepository.setGroupByFirstCategory(false)
                assertFalse(settingsRepository.getCurrentSettings().groupByFirstCategory)
                awaitCondition { !viewModel.uiState.value.groupByFirstCategory }
                assertEquals(listOf("HBO HD"), viewModel.uiState.value.favoriteChannels.map { it.name })
            } finally {
                job.cancel()
                collectorScope.cancel()
            }
        }

    @Test
    fun `search normalizes accents and case, matches category name, spans multiple lists, honors Solo esta categoria and 200 result limit with load more`() =
        runBlocking {
            val list1 = seedList(
                name = "Lista España",
                channels = listOf(
                    Channel(
                        listId = 0,
                        name = "Fútbol Acción HD",
                        groupTitle = "Deportes;Extra",
                        streamUrl = "https://example.invalid/l1_1.m3u8",
                        position = 0,
                    ),
                    Channel(
                        listId = 0,
                        name = "Canal Películas",
                        groupTitle = "Películas | Estrenos",
                        streamUrl = "https://example.invalid/l1_2.m3u8",
                        position = 1,
                    ),
                ),
            )
            val list2 = seedList(
                name = "Lista Latam",
                channels = (1..210).map { i ->
                    Channel(
                        listId = 0,
                        name = "Futbol Canal $i",
                        groupTitle = "Deportes",
                        streamUrl = "https://example.invalid/l2_$i.m3u8",
                        position = i,
                    )
                },
            )
            val allListIds = listOf(list1, list2)

            // Normalización de acentos y mayúsculas
            assertEquals("futbol accion hd", ChannelCategoryNormalizer.normalizeForSearch("  Fútbol   Acción HD "))
            assertEquals("peliculas", ChannelCategoryNormalizer.normalizeForSearch("PELÍCULAS"))

            // Búsqueda por defecto abarca todas las listas y limita a 200 con hasMore = true
            val page1 = liveTvRepository.observeSearchChannelsPage(
                listIds = allListIds,
                query = "FUTBOL",
                groupByFirstCategory = true,
                limit = 200,
            ).first()
            assertEquals(200, page1.channels.size)
            assertTrue(page1.hasMore)
            assertTrue(page1.channels.any { it.name == "Fútbol Acción HD" && it.listId == list1 })

            // Cargar más (+200) devuelve todos los 211 canales coincidentes y hasMore = false
            val page2 = liveTvRepository.observeSearchChannelsPage(
                listIds = allListIds,
                query = "futbol",
                groupByFirstCategory = true,
                limit = 400,
            ).first()
            assertEquals(211, page2.channels.size)
            assertFalse(page2.hasMore)

            // Búsqueda por nombre de categoría sin acentos ("peliculas")
            val byCategory = liveTvRepository.observeSearchChannelsPage(
                listIds = allListIds,
                query = "peliculas",
                groupByFirstCategory = true,
                limit = 200,
            ).first()
            assertEquals(listOf("Canal Películas"), byCategory.channels.map { it.name })

            // Scope "Solo esta categoría" filtra únicamente la lista y categoría activas
            val scoped = liveTvRepository.observeSearchChannelsPage(
                listIds = listOf(list1),
                query = "futbol",
                groupByFirstCategory = true,
                categoryKeyFilter = "deportes",
                limit = 200,
            ).first()
            assertEquals(listOf("Fútbol Acción HD"), scoped.channels.map { it.name })
        }

    @Test
    fun `viewModel debounces search input and cancels previous pending query when new letters arrive`() {
        runBlocking {
            seedList(
                name = "Lista Debounce",
                channels = listOf(
                    Channel(
                        listId = 0,
                        name = "Canal Alfa",
                        groupTitle = "Cine",
                        streamUrl = "https://example.invalid/alfa.m3u8",
                        position = 0,
                    ),
                    Channel(
                        listId = 0,
                        name = "Canal Beta",
                        groupTitle = "Noticias",
                        streamUrl = "https://example.invalid/beta.m3u8",
                        position = 1,
                    ),
                ),
            )
        }

        val viewModel = LiveTvViewModel(
            liveTvRepository = liveTvRepository,
            settingsRepository = settingsRepository,
            mediaRepository = mediaRepository,
            searchDebounceMs = 220L,
        )
        val collectorScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val observedActiveQueries = mutableListOf<String>()
        val job = collectorScope.launch {
            viewModel.uiState.collect { state ->
                val q = state.activeSearchQuery
                if (q != null && observedActiveQueries.lastOrNull() != q) {
                    observedActiveQueries.add(q)
                }
            }
        }

        try {
            awaitCondition { viewModel.uiState.value.hasChannels }

            // Escribir letras seguidas antes del debounce: las búsquedas intermedias se cancelan
            viewModel.onSearchInputChanged("a")
            ShadowLooper.idleMainLooper(60L, TimeUnit.MILLISECONDS)
            viewModel.onSearchInputChanged("al")
            ShadowLooper.idleMainLooper(60L, TimeUnit.MILLISECONDS)
            viewModel.onSearchInputChanged("alf")

            // Antes de cumplirse los 220 ms aún no se disparó la búsqueda final
            ShadowLooper.idleMainLooper(100L, TimeUnit.MILLISECONDS)
            assertFalse(viewModel.uiState.value.isSearchActive)

            // Al cumplirse el debounce solo debe ejecutarse "alf"
            ShadowLooper.idleMainLooper(200L, TimeUnit.MILLISECONDS)
            awaitCondition {
                viewModel.uiState.value.activeSearchQuery == "alf" &&
                    viewModel.uiState.value.channels.map { it.name } == listOf("Canal Alfa")
            }
            assertEquals(listOf("alf"), observedActiveQueries)
        } finally {
            job.cancel()
            collectorScope.cancel()
        }
    }

    @Test
    fun `player zapChannel navigates only through search results when launched from search`() {
        val listId = runBlocking {
            seedList(
                name = "Lista Zapping",
                channels = listOf(
                    Channel(
                        listId = 0,
                        name = "ESPN Futbol",
                        groupTitle = "Deportes",
                        streamUrl = "https://example.invalid/z1.m3u8",
                        position = 0,
                    ),
                    Channel(
                        listId = 0,
                        name = "Tenis TV",
                        groupTitle = "Deportes",
                        streamUrl = "https://example.invalid/z2.m3u8",
                        position = 1,
                    ),
                    Channel(
                        listId = 0,
                        name = "Cine Futbol",
                        groupTitle = "Cine",
                        streamUrl = "https://example.invalid/z3.m3u8",
                        position = 2,
                    ),
                ),
            )
        }

        val allChannels = runBlocking {
            liveTvRepository.observeSearchChannelsPage(
                listIds = listOf(listId),
                query = "futbol",
                groupByFirstCategory = true,
            ).first().channels
        }
        assertEquals(2, allChannels.size)
        val searchResultIds = allChannels.map { it.id }

        val playerViewModel = PlayerViewModel(
            initialStreamUrl = allChannels[0].streamUrl,
            initialTitle = allChannels[0].name,
            mediaRepository = mediaRepository,
            settingsRepository = settingsRepository,
            liveTvRepository = liveTvRepository,
            initialLiveChannelId = allChannels[0].id,
            initialLiveZapChannelIds = searchResultIds,
            ioDispatcher = Dispatchers.Unconfined,
        )

        awaitCondition {
            playerViewModel.uiState.value.liveChannelId == allChannels[0].id &&
                playerViewModel.uiState.value.liveCategoryTotal == 2
        }
        assertEquals(1, playerViewModel.uiState.value.liveChannelNumber)
        assertEquals("Deportes", playerViewModel.uiState.value.liveCategoryName)

        // Siguiente (Arriba) salta directamente al 2º resultado ("Cine Futbol"), omitiendo "Tenis TV"
        playerViewModel.zapChannel(next = true)
        awaitCondition { playerViewModel.uiState.value.liveChannelId == allChannels[1].id }
        assertEquals("Cine Futbol", playerViewModel.uiState.value.title)
        assertEquals(2, playerViewModel.uiState.value.liveChannelNumber)
        assertEquals(2, playerViewModel.uiState.value.liveCategoryTotal)
        assertEquals("Cine", playerViewModel.uiState.value.liveCategoryName)

        // Siguiente otra vez hace wrap-around al 1º resultado ("ESPN Futbol")
        playerViewModel.zapChannel(next = true)
        awaitCondition { playerViewModel.uiState.value.liveChannelId == allChannels[0].id }
        assertEquals("ESPN Futbol", playerViewModel.uiState.value.title)
        assertEquals(1, playerViewModel.uiState.value.liveChannelNumber)

        // Anterior (Abajo) hace wrap-around al 2º resultado ("Cine Futbol")
        playerViewModel.zapChannel(next = false)
        awaitCondition { playerViewModel.uiState.value.liveChannelId == allChannels[1].id }
        assertEquals("Cine Futbol", playerViewModel.uiState.value.title)
        assertTrue(listId > 0L)
    }

    @Test
    fun `inline search supports 3-step Back without focus trap, D-Pad Down to results, chips, and restores search plus channel focus after player`() {
        runBlocking {
            seedList(
                name = "Lista Uno",
                channels = listOf(
                    Channel(
                        listId = 0,
                        name = "Fútbol Estelar",
                        groupTitle = "Deportes;Noticias",
                        streamUrl = "https://example.invalid/p1.m3u8",
                        position = 0,
                    ),
                ),
            )
            seedList(
                name = "Lista Dos",
                channels = listOf(
                    Channel(
                        listId = 0,
                        name = "Fútbol Internacional",
                        groupTitle = "Cine | Deportes",
                        streamUrl = "https://example.invalid/p2.m3u8",
                        position = 0,
                    ),
                ),
            )
        }

        val viewModel = LiveTvViewModel(
            liveTvRepository = liveTvRepository,
            settingsRepository = settingsRepository,
            mediaRepository = mediaRepository,
            searchDebounceMs = 0L,
        )

        var inPlayer by mutableStateOf(false)
        var returnFocusChannelId by mutableStateOf<Long?>(null)
        var capturedZapIds by mutableStateOf<List<Long>>(emptyList())

        composeRule.setContent {
            CineTvTheme {
                if (!inPlayer) {
                    LiveTvPane(
                        contentFocusRequester = FocusRequester(),
                        activeTabFocusRequester = FocusRequester(),
                        onFocusStateChanged = {},
                        onOpenIptvSettings = {},
                        onPlayChannel = {},
                        onPlayChannelWithContext = { channel, zapIds ->
                            capturedZapIds = zapIds
                            inPlayer = true
                            returnFocusChannelId = channel.id
                        },
                        returnFocusToChannelId = returnFocusChannelId,
                        onChannelFocusRestored = { returnFocusChannelId = null },
                        viewModel = viewModel,
                    )
                } else {
                    Box(modifier = Modifier.size(200.dp))
                }
            }
        }

        awaitCondition { viewModel.uiState.value.hasChannels }
        composeRule.waitForIdle()

        // 1. Abrir búsqueda en línea pulsando la entrada superior del panel de categorías
        composeRule.onNodeWithTag("livetv_search_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("livetv_inline_search_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("livetv_search_input").assertIsFocused()

        // 2. Escribir "futbol" -> busca en ambas listas y muestra chip de categoría y chip de lista
        composeRule.onNodeWithTag("livetv_search_input").performTextReplacement("futbol")
        awaitCondition { viewModel.uiState.value.channels.size == 2 }
        composeRule.waitForIdle()

        val firstChannel = viewModel.uiState.value.channels[0]
        val secondChannel = viewModel.uiState.value.channels[1]
        composeRule.onNodeWithTag("livetv_channel_${firstChannel.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("livetv_channel_category_chip_${firstChannel.id}", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("livetv_channel_list_chip_${firstChannel.id}", useUnmergedTree = true)
            .assertIsDisplayed()

        // 3. D-Pad Abajo desde el campo de búsqueda mueve el foco directamente al primer resultado
        composeRule.onNodeWithTag("livetv_search_input").performKeyPress(
            KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_DOWN)),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("livetv_channel_${firstChannel.id}").assertIsFocused()

        // 4. Reproducir el 2º canal desde resultados -> captura lista de zapping y luego simula volver del reproductor
        composeRule.onNodeWithTag("livetv_channel_${secondChannel.id}").performClick()
        composeRule.waitForIdle()
        assertTrue(inPlayer)
        assertEquals(listOf(firstChannel.id, secondChannel.id), capturedZapIds)

        // Volver del reproductor: se restauran el texto de búsqueda, resultados y foco en el mismo canal
        inPlayer = false
        composeRule.waitForIdle()
        awaitCondition { returnFocusChannelId == null }
        composeRule.waitForIdle()
        assertEquals("futbol", viewModel.uiState.value.activeSearchQuery)
        assertEquals("futbol", viewModel.uiState.value.searchInputText)
        assertEquals(2, viewModel.uiState.value.channels.size)
        composeRule.onNodeWithTag("livetv_channel_${secondChannel.id}").assertIsFocused()

        // 5. Reabrir teclado y probar Atrás en 3 pasos:
        //    Paso 1: cierra teclado (texto intacto, foco en el campo)
        //    Paso 2: borra texto (barra sigue abierta, foco en el campo)
        //    Paso 3: cierra buscador y restaura foco en la entrada "Buscar canal"
        composeRule.onNodeWithTag("livetv_search_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("livetv_search_input").assertIsFocused()

        // Paso 1 de Atrás: cierra teclado, conserva "futbol"
        composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertTrue(viewModel.uiState.value.isSearchOpen)
        assertEquals("futbol", viewModel.uiState.value.searchInputText)
        composeRule.onNodeWithTag("livetv_search_input").assertIsFocused()

        // Paso 2 de Atrás: limpia texto y resultados, mantiene buscador abierto y foco en el campo
        composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertTrue(viewModel.uiState.value.isSearchOpen)
        assertEquals("", viewModel.uiState.value.searchInputText)
        assertFalse(viewModel.uiState.value.isSearchActive)
        composeRule.onNodeWithTag("livetv_search_input").assertIsFocused()

        // Paso 3 de Atrás: cierra buscador y devuelve el foco a livetv_search_button
        composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertFalse(viewModel.uiState.value.isSearchOpen)
        composeRule.onNodeWithTag("livetv_search_button").assertIsFocused()
    }

    @Test
    fun `solo esta categoria chip filters search results to current category`() {
        runBlocking {
            seedList(
                name = "Lista Chip",
                channels = listOf(
                    Channel(
                        listId = 0,
                        name = "Canal Gol Deportes",
                        groupTitle = "Deportes",
                        streamUrl = "https://example.invalid/c1.m3u8",
                        position = 0,
                    ),
                    Channel(
                        listId = 0,
                        name = "Canal Gol Cine",
                        groupTitle = "Cine",
                        streamUrl = "https://example.invalid/c2.m3u8",
                        position = 1,
                    ),
                ),
            )
        }

        val viewModel = LiveTvViewModel(
            liveTvRepository = liveTvRepository,
            settingsRepository = settingsRepository,
            mediaRepository = mediaRepository,
            searchDebounceMs = 0L,
        )

        composeRule.setContent {
            CineTvTheme {
                LiveTvPane(
                    contentFocusRequester = FocusRequester(),
                    activeTabFocusRequester = FocusRequester(),
                    onFocusStateChanged = {},
                    onOpenIptvSettings = {},
                    onPlayChannel = {},
                    viewModel = viewModel,
                )
            }
        }

        awaitCondition { viewModel.uiState.value.hasChannels }
        // Seleccionar categoría "Cine"
        viewModel.selectCategory("cine")
        awaitCondition { viewModel.uiState.value.selectedCategory == "cine" }

        composeRule.onNodeWithTag("livetv_search_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("livetv_search_input").performTextReplacement("gol")
        awaitCondition { viewModel.uiState.value.channels.size == 2 }
        composeRule.waitForIdle()

        // Activar "Solo esta categoría" -> reduce de 2 canales a solo "Canal Gol Cine"
        composeRule.onNodeWithTag("livetv_search_only_category_chip").assertIsDisplayed().performClick()
        awaitCondition { viewModel.uiState.value.channels.map { it.name } == listOf("Canal Gol Cine") }
        composeRule.waitForIdle()
        val matchedChannel = viewModel.uiState.value.channels.single()
        composeRule.onNodeWithTag("livetv_channel_${matchedChannel.id}").assertIsDisplayed()
    }
}
