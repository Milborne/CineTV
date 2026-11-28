package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.entity.Favorite
import com.example.data.local.entity.PlaybackProgress
import com.example.data.repository.MediaRepository
import com.example.ui.home.CatalogTab
import com.example.ui.home.HomeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CineTvPersistenceTest {

    private lateinit var database: AppDatabase
    private lateinit var repository: MediaRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(
            context = context,
            klass = AppDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()
        repository = MediaRepository(
            favoriteDao = database.favoriteDao(),
            playbackProgressDao = database.playbackProgressDao(),
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `favorite inserts updates without duplicates and deletes by user`() = runTest {
        val url = "https://example.com/streams/interstellar.m3u8"
        repository.saveFavorite(
            Favorite(
                title = "Interstellar",
                streamUrl = url,
                mediaType = MediaType.MOVIE,
            ),
        )
        // Re-inserting same (userId, streamUrl) should replace instead of duplicating
        repository.saveFavorite(
            Favorite(
                title = "Interstellar (4K)",
                streamUrl = url,
                mediaType = MediaType.MOVIE,
            ),
        )
        // Different user with same URL should remain isolated
        repository.saveFavorite(
            Favorite(
                title = "Interstellar Other User",
                streamUrl = url,
                mediaType = MediaType.MOVIE,
                userId = "cloud_user_2",
            ),
        )

        val localFavorites = repository.getFavorites(DEFAULT_USER_ID)
        assertEquals(1, localFavorites.size)
        assertEquals("Interstellar (4K)", localFavorites.first().title)
        assertEquals(MediaType.MOVIE, localFavorites.first().mediaType)
        assertEquals(DEFAULT_USER_ID, localFavorites.first().userId)

        val observed = repository.observeFavorites(DEFAULT_USER_ID).first()
        assertEquals(1, observed.size)

        repository.removeFavorite(localFavorites.first())
        assertEquals(0, repository.getFavorites(DEFAULT_USER_ID).size)
        assertEquals(1, repository.getFavorites("cloud_user_2").size)
    }

    @Test
    fun `playback progress upserts and queries by streamUrl`() = runTest {
        val url = "https://example.com/streams/series_ep1.mp4"
        assertNull(repository.getPlaybackProgress(url))

        repository.savePlaybackProgress(
            PlaybackProgress(
                streamUrl = url,
                positionMs = 120_000L,
                durationMs = 2_700_000L,
                lastUpdated = 1_700_000_000_000L,
            ),
        )

        val initial = repository.getPlaybackProgress(url)
        assertNotNull(initial)
        assertEquals(120_000L, initial?.positionMs)
        assertEquals(DEFAULT_USER_ID, initial?.userId)

        repository.savePlaybackProgress(
            PlaybackProgress(
                streamUrl = url,
                positionMs = 540_000L,
                durationMs = 2_700_000L,
                lastUpdated = 1_700_000_060_000L,
            ),
        )

        val updated = repository.getPlaybackProgress(url)
        assertNotNull(updated)
        assertEquals(540_000L, updated?.positionMs)
        assertEquals(2_700_000L, updated?.durationMs)
    }

    @Test
    fun `homeViewModel temporary seed avoids duplicates and preserves tab navigation`() = runTest {
        val viewModel = HomeViewModel(
            mediaRepository = repository,
            ioDispatcher = Dispatchers.Unconfined,
            runStartupVerification = false,
        )

        val firstRun = viewModel.seedAndLogSamplePersistenceData()
        val secondRun = viewModel.seedAndLogSamplePersistenceData()

        assertEquals(1, firstRun.favorites.size)
        assertEquals(1, secondRun.favorites.size)
        assertEquals(HomeViewModel.SAMPLE_FAVORITE_TITLE, secondRun.favorites.first().title)
        assertNotNull(secondRun.playbackProgress)
        assertEquals(HomeViewModel.SAMPLE_POSITION_MS, secondRun.playbackProgress?.positionMs)

        // Ensure Step 1 tab state navigation still behaves identically
        assertEquals(CatalogTab.MOVIES, viewModel.uiState.value.selectedTab)
        viewModel.selectTab(CatalogTab.SERIES)
        assertEquals(CatalogTab.SERIES, viewModel.uiState.value.selectedTab)
        viewModel.selectTab(CatalogTab.LIVE_TV)
        assertEquals(CatalogTab.LIVE_TV, viewModel.uiState.value.selectedTab)
        viewModel.resetToDefaultTab()
        assertEquals(CatalogTab.MOVIES, viewModel.uiState.value.selectedTab)
    }
}
