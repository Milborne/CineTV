package com.example.ui.favorites

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.catalog.CatalogErrorType
import com.example.data.catalog.CatalogFavoriteKey
import com.example.data.catalog.CatalogGenre
import com.example.data.catalog.CatalogMediaType
import com.example.data.catalog.CatalogPage
import com.example.data.catalog.CatalogProvider
import com.example.data.catalog.CatalogRepository
import com.example.data.catalog.CatalogResult
import com.example.data.catalog.EpisodeItem
import com.example.data.catalog.MediaDetail
import com.example.data.catalog.SeasonGroup
import com.example.data.iptv.ChannelFavoriteKey
import com.example.data.local.AppDatabase
import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.MediaType
import com.example.data.local.entity.Channel
import com.example.data.local.entity.IptvList
import com.example.data.local.entity.PlaybackProgress
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.MediaRepository
import com.example.data.settings.SettingsRepository
import com.example.ui.livetv.LiveTvViewModel
import com.example.ui.player.PlayerViewModel
import com.example.ui.theme.CineTvTheme
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FavoritesViewModelAndFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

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
        settingsFile = File(context.cacheDir, "test_favorites_settings_${System.nanoTime()}.preferences_pb")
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

    // --- 1. Focus resolver deterministic unit tests ---

    @Test
    fun `focus resolver restores preferred item when still present and falls back to first item`() {
        val sections = listOf(
            listOf("cw:1", "cw:2"),
            listOf("movie:1", "movie:2"),
        )
        assertEquals("movie:2", FavoritesFocusResolver.resolveInitialFocus(sections, "movie:2"))
        assertEquals("cw:1", FavoritesFocusResolver.resolveInitialFocus(sections, "missing:key"))
        assertEquals("cw:1", FavoritesFocusResolver.resolveInitialFocus(sections, null))
        assertNull(FavoritesFocusResolver.resolveInitialFocus(emptyList(), "movie:1"))
    }

    @Test
    fun `focus resolver moves to next sibling then previous sibling then adjacent section on removal`() {
        val sections = listOf(
            listOf("cw:1", "cw:2"),
            listOf("movie:1", "movie:2", "movie:3"),
            listOf("channel:1"),
        )
        // Middle item -> next sibling
        assertEquals("movie:3", FavoritesFocusResolver.resolveNextFocusAfterRemoval(sections, "movie:2"))
        // Last item in section -> previous sibling
        assertEquals("movie:2", FavoritesFocusResolver.resolveNextFocusAfterRemoval(sections, "movie:3"))
        // Only item in last section -> last item of previous section
        assertEquals("movie:3", FavoritesFocusResolver.resolveNextFocusAfterRemoval(sections, "channel:1"))
        // Only item in first section -> first item of next section
        val singleFirst = listOf(listOf("cw:1"), listOf("movie:1"))
        assertEquals("movie:1", FavoritesFocusResolver.resolveNextFocusAfterRemoval(singleFirst, "cw:1"))
        // Last remaining item on whole screen -> null (focus falls back to Back button)
        assertNull(FavoritesFocusResolver.resolveNextFocusAfterRemoval(listOf(listOf("cw:1")), "cw:1"))
    }

    // --- 2. FavoritesViewModel tests ---

    @Test
    fun `favorites view model populates sections live handles unavailable channels and respects resume setting`() = runBlocking {
        val listId = database.iptvListDao().insert(IptvList(name = "TV", url = "https://tv.example/m3u"))
        database.channelDao().insertBatch(
            listOf(
                Channel(listId = listId, name = "Canal Uno", groupTitle = "General", streamUrl = "https://tv.example/1.m3u8", position = 0),
                Channel(listId = listId, name = "Canal Dos", groupTitle = "General", streamUrl = "https://tv.example/2.m3u8", position = 1),
            ),
        )
        val channels = database.channelDao().observeChannelsByCategory(listId, "General").first()
        val ch1 = channels.first { it.name == "Canal Uno" }
        val ch2 = channels.first { it.name == "Canal Dos" }

        mediaRepository.toggleCatalogFavorite("cinemeta:movie:tt0111161", "Cadena Perpetua", MediaType.MOVIE, "https://img/1.jpg")
        mediaRepository.toggleCatalogFavorite("cinemeta:series:tt0903747", "Breaking Bad", MediaType.SERIES, "https://img/2.jpg")
        mediaRepository.toggleChannelFavorite(ch1)
        mediaRepository.toggleChannelFavorite(ch2)
        mediaRepository.savePlaybackProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:series:tt0903747:1:3",
                positionMs = 600_000L,
                durationMs = 3_000_000L,
                lastUpdated = 5_000L,
                title = "Breaking Bad",
                posterUrl = "https://img/2.jpg",
                mediaType = MediaType.SERIES,
                seriesId = "tt0903747",
                season = 1,
                episode = 3,
                episodeTitle = "And the Bag's in the River",
            ),
        )

        val vm = FavoritesViewModel(
            mediaRepository = mediaRepository,
            liveTvRepository = liveTvRepository,
            catalogRepository = null,
            settingsRepository = settingsRepository,
            ioDispatcher = Dispatchers.Unconfined,
        )

        val state = waitForState(vm.uiState) {
            it.hasLoaded && it.continueWatching.size == 1 && it.movies.size == 1 && it.series.size == 1 && it.channels.size == 2
        }
        assertFalse(state.isCompletelyEmpty)
        assertEquals("T1 E3", state.continueWatching.first().episodeBadge)
        assertTrue(state.channels.all { it.isAvailable })

        // Remove ch2 from list (simulating list update where channel disappeared): must show dimmed as unavailable
        database.channelDao().deleteByListId(listId)
        database.channelDao().insertBatch(
            listOf(
                Channel(listId = listId, name = "Canal Uno", groupTitle = "General", streamUrl = "https://tv.example/1.m3u8", position = 0),
            ),
        )
        val afterListReload = waitForState(vm.uiState) {
            it.channels.count { c -> c.isAvailable } == 1 && it.channels.count { c -> !c.isAvailable } == 1
        }
        val missingChannel = afterListReload.channels.first { !it.isAvailable }
        assertEquals("Canal Dos", missingChannel.name)
        assertNull(missingChannel.resolvedChannel)

        vm.onUnavailableChannelClicked()
        val withFeedback = waitForState(vm.uiState) {
            it.feedbackKind == FavoritesFeedbackKind.CHANNEL_UNAVAILABLE
        }
        assertEquals(FavoritesFeedbackKind.CHANNEL_UNAVAILABLE, withFeedback.feedbackKind)

        // Disabling resumePlayback hides Continue Watching section
        settingsRepository.setResumePlayback(false)
        val resumeDisabled = waitForState(vm.uiState) { it.continueWatching.isEmpty() }
        assertTrue(resumeDisabled.continueWatching.isEmpty())
    }

    @Test
    fun `favorites view model backfills legacy v3 progress rows lazily without calling network for v4 rows`() = runBlocking {
        // V4 row already has title -> should NOT trigger catalog getMeta
        mediaRepository.savePlaybackProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:movie:tt_ready",
                positionMs = 400_000L,
                durationMs = 3_600_000L,
                lastUpdated = 2_000L,
                title = "Película Lista",
                posterUrl = "https://img/ready.jpg",
                mediaType = MediaType.MOVIE,
            ),
        )
        // Legacy v3 row missing metadata -> should trigger lazy backfill and appear once persisted
        mediaRepository.savePlaybackProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:series:tt_legacy:1:2",
                positionMs = 500_000L,
                durationMs = 2_400_000L,
                lastUpdated = 3_000L,
                title = null,
                posterUrl = null,
                mediaType = null,
                seriesId = null,
            ),
        )
        // Legacy v3 row whose metadata fails to resolve -> must be skipped, never shown broken
        mediaRepository.savePlaybackProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:movie:tt_broken",
                positionMs = 500_000L,
                durationMs = 2_400_000L,
                lastUpdated = 4_000L,
                title = null,
            ),
        )

        val metaCalls = AtomicInteger(0)
        val calledIds = mutableListOf<String>()
        val fakeProvider = object : CatalogProvider {
            override val providerId: String = "fake"
            override suspend fun getCatalog(type: CatalogMediaType, genre: String?, searchQuery: String?, skip: Int): CatalogResult<CatalogPage> =
                CatalogResult.Success(CatalogPage(emptyList(), hasMore = false))

            override suspend fun getMeta(type: CatalogMediaType, imdbId: String): CatalogResult<MediaDetail> {
                metaCalls.incrementAndGet()
                synchronized(calledIds) { calledIds.add(imdbId) }
                return when (imdbId) {
                    "tt_legacy" -> CatalogResult.Success(
                        MediaDetail(
                            id = "tt_legacy",
                            type = CatalogMediaType.SERIES,
                            name = "Serie Rescatada",
                            posterUrl = "https://img/legacy.jpg",
                            seasons = listOf(
                                SeasonGroup(
                                    seasonNumber = 1,
                                    episodes = listOf(
                                        EpisodeItem(id = "tt_legacy:1:2", season = 1, episode = 2, title = "Episodio Dos"),
                                    ),
                                ),
                            ),
                        ),
                    )
                    else -> CatalogResult.Error(CatalogErrorType.HTTP_ERROR, "Not found")
                }
            }

            override suspend fun getGenres(type: CatalogMediaType): List<CatalogGenre> = emptyList()
        }

        val vm = FavoritesViewModel(
            mediaRepository = mediaRepository,
            liveTvRepository = liveTvRepository,
            catalogRepository = CatalogRepository(fakeProvider),
            settingsRepository = settingsRepository,
            ioDispatcher = Dispatchers.IO,
        )

        val state = waitForState(vm.uiState, timeoutMs = 4_000L) {
            it.continueWatching.size == 2 && it.continueWatching.any { item -> item.title == "Serie Rescatada" }
        }

        assertFalse("V4 row with title must not call getMeta", "tt_ready" in calledIds)
        assertTrue("Legacy row must be backfilled", "tt_legacy" in calledIds)
        assertFalse("Broken row must be skipped", state.continueWatching.any { it.imdbId == "tt_broken" })

        val backfilled = state.continueWatching.first { it.imdbId == "tt_legacy" }
        assertEquals("T1 E2", backfilled.episodeBadge)
        assertEquals("Episodio Dos", backfilled.episodeTitle)
        assertEquals("https://img/legacy.jpg", backfilled.posterUrl)

        // Persisted into Room so subsequent opens require no network call
        val persisted = mediaRepository.getPlaybackProgress("cinemeta:series:tt_legacy:1:2")
        assertEquals("Serie Rescatada", persisted?.title)
        assertEquals("tt_legacy", persisted?.seriesId)
    }

    // --- 3. PlayerViewModel & LiveTvViewModel favorites integration tests ---

    @Test
    fun `player view model toggles series favorite for episode saves progress metadata and toggles live channel across zap`() = runBlocking {
        // Episode playback: favorite MUST be stored as the series (`cinemeta:series:<imdbId>`)
        val epVm = PlayerViewModel(
            initialStreamUrl = "https://cdn.example/bb_s1e3.mp4",
            initialTitle = "Breaking Bad • T1 E3",
            mediaRepository = mediaRepository,
            settingsRepository = settingsRepository,
            initialProgressKey = "cinemeta:series:tt0903747:1:3",
            initialContentMediaType = CatalogMediaType.SERIES,
            initialStremioContentId = "tt0903747:1:3",
            initialContentTitle = "Breaking Bad",
            initialPosterUrl = "https://img/bb.jpg",
            initialSeason = 1,
            initialEpisode = 3,
            initialEpisodeTitle = "Bag in the River",
            ioDispatcher = Dispatchers.Unconfined,
            clock = { 123_456L },
        )

        waitForState(epVm.uiState) { !it.isCheckingSavedProgress && it.canToggleFavorite }
        assertFalse(epVm.uiState.value.isFavorite)

        epVm.toggleFavorite()
        waitForState(epVm.uiState) { it.isFavorite }

        val seriesFavKey = CatalogFavoriteKey.buildKey(CatalogMediaType.SERIES, "tt0903747")
        assertTrue(mediaRepository.isFavorite(seriesFavKey))
        val storedFav = mediaRepository.getFavorites().single()
        assertEquals("Breaking Bad", storedFav.title)
        assertEquals(MediaType.SERIES, storedFav.mediaType)
        assertEquals("https://img/bb.jpg", storedFav.posterUrl)

        // Saving playback progress persists rich metadata for Continue Watching
        epVm.saveProgress(positionMs = 450_000L, durationMs = 2_800_000L, force = true)
        val savedProgress = mediaRepository.getPlaybackProgress("cinemeta:series:tt0903747:1:3")
        assertNotNull(savedProgress)
        assertEquals("Breaking Bad", savedProgress!!.title)
        assertEquals(MediaType.SERIES, savedProgress.mediaType)
        assertEquals("tt0903747", savedProgress.seriesId)
        assertEquals(1, savedProgress.season)
        assertEquals(3, savedProgress.episode)
        assertEquals("Bag in the River", savedProgress.episodeTitle)
        assertEquals("https://img/bb.jpg", savedProgress.posterUrl)

        // Live TV playback: toggling favorite and zapping updates favorite state live
        val listId = database.iptvListDao().insert(IptvList(name = "Lista", url = "https://iptv.example/list.m3u"))
        database.channelDao().insertBatch(
            listOf(
                Channel(listId = listId, name = "Canal A", groupTitle = "Cine", streamUrl = "https://live.example/a.m3u8", position = 0),
                Channel(listId = listId, name = "Canal B", groupTitle = "Cine", streamUrl = "https://live.example/b.m3u8", position = 1),
            ),
        )
        val channels = database.channelDao().observeChannelsByCategory(listId, "Cine").first()
        val chA = channels.first { it.name == "Canal A" }
        val chB = channels.first { it.name == "Canal B" }

        val liveVm = PlayerViewModel(
            initialStreamUrl = chA.streamUrl,
            initialTitle = chA.name,
            mediaRepository = mediaRepository,
            settingsRepository = settingsRepository,
            liveTvRepository = liveTvRepository,
            initialLiveChannelId = chA.id,
            ioDispatcher = Dispatchers.Unconfined,
        )

        waitForState(liveVm.uiState) { it.canToggleFavorite && it.liveChannelId == chA.id }
        liveVm.toggleFavorite()
        waitForState(liveVm.uiState) { it.isFavorite }
        assertTrue(mediaRepository.isFavorite(ChannelFavoriteKey.buildKey(chA)))

        // Zap to Canal B -> isFavorite must become false automatically
        liveVm.zapChannel(next = true)
        val afterZap = waitForState(liveVm.uiState) { it.liveChannelId == chB.id && !it.isFavorite }
        assertEquals("Canal B", afterZap.title)
        assertFalse(afterZap.isFavorite)
    }

    @Test
    fun `live tv view model exposes Favoritos category at top toggles channel favorites and survives list reload`() = runBlocking {
        val listId = database.iptvListDao().insert(IptvList(name = "Principal", url = "https://iptv.example/main.m3u"))
        database.channelDao().insertBatch(
            listOf(
                Channel(listId = listId, name = "Deportes 1", groupTitle = "Deportes", streamUrl = "https://live.example/d1.m3u8", position = 0),
                Channel(listId = listId, name = "Noticias 1", groupTitle = "Noticias", streamUrl = "https://live.example/n1.m3u8", position = 1),
            ),
        )
        val vm = LiveTvViewModel(
            liveTvRepository = liveTvRepository,
            settingsRepository = settingsRepository,
            mediaRepository = mediaRepository,
        )

        val initial = waitForState(vm.uiState) { it.hasChannels && it.channels.isNotEmpty() }
        assertEquals(LiveTvViewModel.FAVORITES_CATEGORY_KEY, initial.displayedCategories.first().groupTitle)
        assertEquals(0, initial.displayedCategories.first().channelCount)

        val targetChannel = initial.channels.first()
        vm.toggleChannelFavorite(targetChannel)
        val withFav = waitForState(vm.uiState) { it.favoriteChannels.size == 1 }
        assertTrue(withFav.isChannelFavorite(targetChannel))
        assertEquals(1, withFav.displayedCategories.first().channelCount)

        vm.selectCategory(LiveTvViewModel.FAVORITES_CATEGORY_KEY)
        val favTab = waitForState(vm.uiState) { it.isFavoritesCategorySelected && it.channels.size == 1 }
        assertEquals(targetChannel.name, favTab.channels.single().name)

        // Reload M3U list with new channel IDs -> favorite channel still appears under Favoritos
        database.channelDao().deleteByListId(listId)
        database.channelDao().insertBatch(
            listOf(
                Channel(listId = listId, name = "Deportes 1", groupTitle = "Deportes", streamUrl = "https://live.example/d1.m3u8", position = 0),
            ),
        )
        val afterReload = waitForState(vm.uiState) {
            it.isFavoritesCategorySelected && it.channels.size == 1 && it.channels.single().id != targetChannel.id
        }
        assertEquals("Deportes 1", afterReload.channels.single().name)
    }

    // --- 4. Robolectric Compose UI & focus restoration tests on FavoritesScreen ---

    @Test
    @Config(sdk = [36], qualifiers = "w1280dp-h720dp-land-television-mdpi")
    fun `favorites screen shows single empty state when all sections are empty`() {
        val vm = FavoritesViewModel(
            mediaRepository = mediaRepository,
            liveTvRepository = liveTvRepository,
            catalogRepository = null,
            settingsRepository = settingsRepository,
            ioDispatcher = Dispatchers.Unconfined,
        )

        composeRule.setContent {
            CineTvTheme {
                FavoritesScreen(
                    onBack = {},
                    onOpenCatalogDetail = { _, _ -> },
                    onOpenLiveChannel = { _, _ -> },
                    onResumeContinueWatching = {},
                    viewModel = vm,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 3_000L) {
            vm.uiState.value.isCompletelyEmpty
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("favorites_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("favorites_back_button").assertIsFocused()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w1280dp-h720dp-land-television-mdpi")
    fun `favorites screen renders sections in order restores focus on return and shifts focus to neighbor on removal`() {
        val movie1Key = "cinemeta:movie:tt_m1"
        val movie2Key = "cinemeta:movie:tt_m2"
        runBlocking {
            val listId = database.iptvListDao().insert(IptvList(name = "TV", url = "https://tv.example/m3u"))
            database.channelDao().insertBatch(
                listOf(
                    Channel(listId = listId, name = "Canal Uno", groupTitle = "General", streamUrl = "https://tv.example/1.m3u8", position = 0),
                ),
            )
            val ch1 = database.channelDao().observeChannelsByCategory(listId, "General").first().single()

            mediaRepository.savePlaybackProgress(
                PlaybackProgress(
                    streamUrl = "cinemeta:movie:tt_cw_1",
                    positionMs = 400_000L,
                    durationMs = 3_600_000L,
                    lastUpdated = 5_000L,
                    title = "Película en Curso",
                    mediaType = MediaType.MOVIE,
                ),
            )
            mediaRepository.toggleCatalogFavorite(movie1Key, "Película Uno", MediaType.MOVIE)
            mediaRepository.toggleCatalogFavorite(movie2Key, "Película Dos", MediaType.MOVIE)
            mediaRepository.toggleCatalogFavorite("cinemeta:series:tt_s1", "Serie Uno", MediaType.SERIES)
            mediaRepository.toggleChannelFavorite(ch1)
        }

        val vm = FavoritesViewModel(
            mediaRepository = mediaRepository,
            liveTvRepository = liveTvRepository,
            catalogRepository = null,
            settingsRepository = settingsRepository,
            ioDispatcher = Dispatchers.Unconfined,
        )

        var returnKey by mutableStateOf<String?>(null)

        composeRule.setContent {
            CineTvTheme {
                FavoritesScreen(
                    onBack = {},
                    onOpenCatalogDetail = { _, _ -> },
                    onOpenLiveChannel = { _, _ -> },
                    onResumeContinueWatching = {},
                    returnFocusItemKey = returnKey,
                    onReturnFocusConsumed = { returnKey = null },
                    viewModel = vm,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 3_000L) {
            vm.uiState.value.hasLoaded && vm.uiState.value.movies.size == 2
        }
        composeRule.waitForIdle()

        // Initial open: Continuar viendo is at top above Películas, and first CW card receives initial focus
        val cwBounds = composeRule.onNodeWithTag("favorites_section_continue_watching").assertIsDisplayed().getUnclippedBoundsInRoot()
        val moviesBounds = composeRule.onNodeWithTag("favorites_section_movies").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Continuar viendo (${cwBounds.top}) debe aparecer arriba de Películas (${moviesBounds.top})",
            cwBounds.top < moviesBounds.top,
        )
        composeRule.onNodeWithTag("favorites_cw_card_cinemeta:movie:tt_cw_1").assertIsFocused()

        // Simulate returning from Película Uno detail -> screen scrolls to Películas and restores focus to that exact card
        composeRule.runOnUiThread {
            returnKey = "movie:$movie1Key"
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("favorites_media_card_$movie1Key").assertIsFocused()

        // Remove Película Uno via its D-Pad-reachable secondary remove button -> focus moves to neighbor Película Dos + snackbar appears
        composeRule.onNodeWithTag("favorites_remove_$movie1Key").performClick()

        composeRule.waitUntil(timeoutMillis = 3_000L) {
            vm.uiState.value.movies.size == 1
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("favorites_feedback_snackbar").assertIsDisplayed()
        composeRule.onNodeWithTag("favorites_media_card_$movie2Key").assertIsFocused()
    }

    private suspend fun <T> waitForState(
        flow: kotlinx.coroutines.flow.StateFlow<T>,
        timeoutMs: Long = 3_000L,
        predicate: (T) -> Boolean,
    ): T {
        val collectorJob = CoroutineScope(Dispatchers.Unconfined).launch {
            flow.collect { }
        }
        try {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper()
                val value = flow.value
                if (predicate(value)) return value
                delay(20L)
            }
            ShadowLooper.idleMainLooper()
            return flow.value.also { current ->
                assertTrue("Timeout esperando estado deseado; último estado=$current", predicate(current))
            }
        } finally {
            collectorJob.cancel()
        }
    }
}
