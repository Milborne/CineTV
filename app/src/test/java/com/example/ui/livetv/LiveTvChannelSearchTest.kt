package com.example.ui.livetv

import android.content.Context
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.Channel
import com.example.data.local.entity.IptvList
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.MediaRepository
import com.example.data.settings.SettingsRepository
import com.example.ui.theme.CineTvTheme
import java.io.File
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
@Config(sdk = [36], qualifiers = "w960dp-h540dp-tvdpi")
class LiveTvChannelSearchTest {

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
        settingsFile = File(context.cacheDir, "test_livetv_search_${System.nanoTime()}.preferences_pb")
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

    private suspend fun seedListWithChannels(
        listName: String = "Lista Principal",
        channels: List<Channel>,
    ): Long {
        val listId = database.iptvListDao().insert(
            IptvList(
                name = listName,
                url = "https://example.invalid/$listName.m3u",
            ),
        )
        database.channelDao().insertBatch(channels.map { it.copy(listId = listId) })
        return listId
    }

    private fun awaitCondition(
        timeoutMs: Long = 3_000L,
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
    fun `repository channel search matches name and category, ranks prefix first, escapes wildcards and honors limit`() =
        runBlocking {
            val list1 = seedListWithChannels(
                listName = "Lista 1",
                channels = listOf(
                    Channel(
                        listId = 0,
                        name = "Super ESPN Plus",
                        streamUrl = "https://example.invalid/s1.m3u8",
                        groupTitle = "Deportes",
                        position = 0,
                    ),
                    Channel(
                        listId = 0,
                        name = "ESPN 2 HD",
                        streamUrl = "https://example.invalid/s2.m3u8",
                        groupTitle = "Deportes",
                        position = 1,
                    ),
                    Channel(
                        listId = 0,
                        name = "Canal 100% Cine",
                        streamUrl = "https://example.invalid/s3.m3u8",
                        groupTitle = "Películas",
                        position = 2,
                    ),
                    Channel(
                        listId = 0,
                        name = "Canal 1000 Noticias",
                        streamUrl = "https://example.invalid/s4.m3u8",
                        groupTitle = "Noticias",
                        position = 3,
                    ),
                    Channel(
                        listId = 0,
                        name = "Fox Deportes",
                        streamUrl = "https://example.invalid/s5.m3u8",
                        groupTitle = "Deportes",
                        position = 4,
                    ),
                ),
            )
            seedListWithChannels(
                listName = "Lista 2",
                channels = listOf(
                    Channel(
                        listId = 0,
                        name = "ESPN Otro",
                        streamUrl = "https://example.invalid/other.m3u8",
                        groupTitle = "Deportes",
                        position = 0,
                    ),
                ),
            )

            // Prefix match ("ESPN 2 HD") must rank ahead of substring match ("Super ESPN Plus")
            // and never include channels from list 2.
            val espnResults = liveTvRepository.observeSearchChannels(list1, "espn").first()
            assertEquals(listOf("ESPN 2 HD", "Super ESPN Plus"), espnResults.map { it.name })

            // Category match ("Noticias") finds channels in that group.
            val newsResults = liveTvRepository.observeSearchChannels(list1, "noticias").first()
            assertEquals(listOf("Canal 1000 Noticias"), newsResults.map { it.name })

            // Literal '%' wildcard must NOT act as SQL wildcard matching "1000".
            val percentResults = liveTvRepository.observeSearchChannels(list1, "100%").first()
            assertEquals(listOf("Canal 100% Cine"), percentResults.map { it.name })

            // Limit is strictly enforced.
            val limited = liveTvRepository.observeSearchChannels(list1, "deportes", limit = 2).first()
            assertEquals(2, limited.size)
        }

    @Test
    fun `viewModel search filters across categories, excludes hidden categories, and supports favoriting results`() {
        val listId = runBlocking {
            seedListWithChannels(
                channels = listOf(
                    Channel(
                        listId = 0,
                        name = "ESPN HD",
                        streamUrl = "https://example.invalid/espn.m3u8",
                        groupTitle = "Deportes",
                        position = 0,
                    ),
                    Channel(
                        listId = 0,
                        name = "HBO Cine",
                        streamUrl = "https://example.invalid/hbo.m3u8",
                        groupTitle = "Cine",
                        position = 1,
                    ),
                    Channel(
                        listId = 0,
                        name = "Cine Privado",
                        streamUrl = "https://example.invalid/hidden.m3u8",
                        groupTitle = "Ocultos",
                        position = 2,
                    ),
                ),
            )
        }
        runBlocking {
            settingsRepository.setCategoryHidden(listId, "Ocultos", true)
        }

        val viewModel = LiveTvViewModel(
            liveTvRepository = liveTvRepository,
            settingsRepository = settingsRepository,
            mediaRepository = mediaRepository,
        )
        val collectorScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val job = collectorScope.launch { viewModel.uiState.collect {} }

        try {
            awaitCondition { viewModel.uiState.value.hasChannels }

            // Search for "cine": must find HBO Cine but exclude hidden category "Ocultos".
            viewModel.submitSearch("cine")
            awaitCondition {
                viewModel.uiState.value.activeSearchQuery == "cine" &&
                    viewModel.uiState.value.channels.map { it.name } == listOf("HBO Cine")
            }
            assertTrue(viewModel.uiState.value.isSearchActive)

            // Favorite the channel directly from search results.
            val hboChannel = viewModel.uiState.value.channels.first()
            viewModel.toggleChannelFavorite(hboChannel)
            awaitCondition { viewModel.uiState.value.isChannelFavorite(hboChannel) }

            // Selecting Favorites pseudo-category clears search and displays the favorited channel.
            viewModel.selectCategory(LiveTvViewModel.FAVORITES_CATEGORY_KEY)
            awaitCondition {
                !viewModel.uiState.value.isSearchActive &&
                    viewModel.uiState.value.isFavoritesCategorySelected &&
                    viewModel.uiState.value.channels.map { it.name } == listOf("HBO Cine")
            }

            // Clearing search from another search returns to normal category view.
            viewModel.submitSearch("espn")
            awaitCondition { viewModel.uiState.value.channels.map { it.name } == listOf("ESPN HD") }
            viewModel.clearSearch()
            awaitCondition { !viewModel.uiState.value.isSearchActive }
            assertNull(viewModel.uiState.value.activeSearchQuery)
        } finally {
            job.cancel()
            collectorScope.cancel()
        }
    }

    @Test
    fun `liveTvPane search filters channels, toggles favorites, handles empty search, and shows Favoritos`() {
        runBlocking {
            seedListWithChannels(
                channels = listOf(
                    Channel(
                        listId = 0,
                        name = "ESPN Deportes",
                        streamUrl = "https://example.invalid/espn1.m3u8",
                        groupTitle = "Deportes",
                        position = 0,
                    ),
                    Channel(
                        listId = 0,
                        name = "CNN Noticias",
                        streamUrl = "https://example.invalid/cnn.m3u8",
                        groupTitle = "Noticias",
                        position = 1,
                    ),
                ),
            )
        }

        val viewModel = LiveTvViewModel(
            liveTvRepository = liveTvRepository,
            settingsRepository = settingsRepository,
            mediaRepository = mediaRepository,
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
        composeRule.waitForIdle()

        // Search button is visible in the toolbar; clear button is hidden initially.
        composeRule.onNodeWithTag("livetv_search_button").assertIsDisplayed()
        composeRule.onNodeWithTag("livetv_clear_search_button").assertDoesNotExist()

        // Submit search for "CNN" -> filters across categories and shows clear button + header.
        viewModel.submitSearch("CNN")
        awaitCondition {
            viewModel.uiState.value.activeSearchQuery == "CNN" &&
                viewModel.uiState.value.channels.size == 1
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("livetv_clear_search_button").assertIsDisplayed()
        composeRule.onNodeWithTag("livetv_channels_header").assertIsDisplayed()
        val matchedChannelId = viewModel.uiState.value.channels.single().id
        composeRule.onNodeWithTag("livetv_channel_$matchedChannelId").assertIsDisplayed()

        // Favorite the searched channel via the visible heart button in preview bar.
        composeRule.onNodeWithTag("livetv_focused_favorite_button").assertIsDisplayed().performClick()
        awaitCondition { viewModel.uiState.value.favoriteChannels.size == 1 }
        composeRule.waitForIdle()

        // Search for something that doesn't exist -> shows empty search pane with clear button.
        viewModel.submitSearch("ZZZ_NO_MATCH")
        awaitCondition {
            viewModel.uiState.value.channels.isEmpty() && viewModel.uiState.value.isSearchActive
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("livetv_search_empty_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("livetv_search_empty_clear_button").assertIsDisplayed().performClick()
        awaitCondition { !viewModel.uiState.value.isSearchActive }
        composeRule.waitForIdle()

        // Verify Favoritos category in Live TV contains the favorited channel.
        composeRule.onNodeWithTag("livetv_category_favorites").assertIsDisplayed().performClick()
        awaitCondition {
            viewModel.uiState.value.isFavoritesCategorySelected &&
                viewModel.uiState.value.channels.map { it.name } == listOf("CNN Noticias")
        }
        composeRule.waitForIdle()
        assertFalse(viewModel.uiState.value.isSearchActive)
    }

    @Test
    fun `liveTvChannelSearchCard validates blank input, submits trimmed query, and cancels`() {
        var submittedQuery: String? = null
        var dismissed = false

        composeRule.setContent {
            CineTvTheme {
                LiveTvChannelSearchCard(
                    initialQuery = "",
                    onSearch = { submittedQuery = it },
                    onDismiss = { dismissed = true },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("livetv_search_dialog").assertIsDisplayed()

        // Submitting empty input displays inline validation error without firing callback.
        composeRule.onNodeWithTag("livetv_search_confirm_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("livetv_search_error").assertIsDisplayed()
        assertNull(submittedQuery)

        // Entering padded text clears error and submits trimmed query.
        composeRule.onNodeWithTag("livetv_search_input").performTextReplacement("  ESPN  ")
        composeRule.onNodeWithTag("livetv_search_confirm_button").performClick()
        composeRule.waitForIdle()
        assertEquals("ESPN", submittedQuery)

        // Cancel button triggers onDismiss.
        composeRule.onNodeWithTag("livetv_search_cancel_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed)
    }
}
