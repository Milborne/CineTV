package com.example.data.catalog

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.MediaType
import com.example.data.local.entity.Addon
import com.example.data.local.entity.Channel
import com.example.data.local.entity.Favorite
import com.example.data.local.entity.IptvList
import com.example.data.local.entity.PlaybackProgress
import com.example.data.repository.MediaRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CatalogFavoriteToggleTest {

    private lateinit var database: AppDatabase
    private lateinit var mediaRepository: MediaRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        mediaRepository = MediaRepository(
            favoriteDao = database.favoriteDao(),
            playbackProgressDao = database.playbackProgressDao(),
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `toggling catalog favorite adds and removes cinemeta key while preserving existing Room v3 data`() = runTest {
        // Seed existing data across all tables to ensure zero interference
        val existingStreamFav = Favorite(
            title = "Existing Live Stream",
            streamUrl = "https://example.com/live.m3u8",
            mediaType = MediaType.LIVE_TV,
        )
        mediaRepository.saveFavorite(existingStreamFav)
        mediaRepository.savePlaybackProgress(
            PlaybackProgress(
                streamUrl = "https://example.com/video.mp4",
                positionMs = 45_000L,
                durationMs = 120_000L,
                lastUpdated = 1_700_000_000_000L,
            ),
        )
        database.addonDao().insert(
            Addon(
                url = "https://addon.test/manifest.json",
                baseUrl = "https://addon.test",
                name = "Test Addon",
                version = "1.0.0",
                enabled = true,
            ),
        )
        val listId = database.iptvListDao().insert(
            IptvList(name = "Mi IPTV", url = "https://iptv.test/list.m3u"),
        )
        database.channelDao().insertBatch(
            listOf(
                Channel(
                    listId = listId,
                    name = "Canal 1",
                    groupTitle = "General",
                    logoUrl = null,
                    streamUrl = "https://iptv.test/c1.m3u8",
                    tvgId = null,
                    position = 0,
                ),
            ),
        )

        val movieKey = CatalogFavoriteKey.buildKey(CatalogMediaType.MOVIE, "tt0133093")
        assertFalse(mediaRepository.observeIsFavorite(movieKey).first())

        // Toggle ON
        val added = mediaRepository.toggleCatalogFavorite(
            favoriteKey = movieKey,
            title = "The Matrix",
            mediaType = CatalogMediaType.MOVIE.roomMediaType,
        )
        assertTrue(added)
        assertTrue(mediaRepository.observeIsFavorite(movieKey).first())

        val allFavsAfterAdd = mediaRepository.getFavorites(DEFAULT_USER_ID)
        assertEquals(2, allFavsAfterAdd.size)
        assertTrue(allFavsAfterAdd.any { it.streamUrl == movieKey && it.mediaType == MediaType.MOVIE })
        assertTrue(allFavsAfterAdd.any { it.streamUrl == existingStreamFav.streamUrl })

        // Toggle OFF
        val stillFavorite = mediaRepository.toggleCatalogFavorite(
            favoriteKey = movieKey,
            title = "The Matrix",
            mediaType = CatalogMediaType.MOVIE.roomMediaType,
        )
        assertFalse(stillFavorite)
        assertFalse(mediaRepository.observeIsFavorite(movieKey).first())

        // All previously existing records remain intact
        assertEquals(1, mediaRepository.getFavorites(DEFAULT_USER_ID).size)
        assertEquals(45_000L, mediaRepository.getPlaybackProgress("https://example.com/video.mp4")?.positionMs)
        assertEquals(1, database.addonDao().observeAll().first().size)
        assertEquals(1, database.iptvListDao().observeAll().first().size)
        assertEquals(1, database.channelDao().observeChannelsByCategory(listId, "General").first().size)
    }
}
