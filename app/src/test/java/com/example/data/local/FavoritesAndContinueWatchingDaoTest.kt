package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.catalog.CatalogFavoriteKey
import com.example.data.catalog.CatalogMediaType
import com.example.data.iptv.ChannelFavoriteKey
import com.example.data.local.dao.FavoriteDao
import com.example.data.local.dao.PlaybackProgressDao
import com.example.data.local.entity.Channel
import com.example.data.local.entity.Favorite
import com.example.data.local.entity.IptvList
import com.example.data.local.entity.PlaybackProgress
import com.example.data.repository.MediaRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FavoritesAndContinueWatchingDaoTest {

    private lateinit var database: AppDatabase
    private lateinit var favoriteDao: FavoriteDao
    private lateinit var progressDao: PlaybackProgressDao
    private lateinit var mediaRepository: MediaRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        favoriteDao = database.favoriteDao()
        progressDao = database.playbackProgressDao()
        mediaRepository = MediaRepository(
            favoriteDao = favoriteDao,
            playbackProgressDao = progressDao,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `favorites add remove and isolate per userId and mediaType`() = runBlocking {
        val movieKey = CatalogFavoriteKey.buildKey(CatalogMediaType.MOVIE, "tt0111161")
        val seriesKey = CatalogFavoriteKey.buildKey(CatalogMediaType.SERIES, "tt0903747")

        val addedMovie = mediaRepository.toggleCatalogFavorite(
            favoriteKey = movieKey,
            title = "Cadena Perpetua",
            mediaType = MediaType.MOVIE,
            posterUrl = "https://img.example/shawshank.jpg",
            userId = "user_a",
        )
        val addedSeries = mediaRepository.toggleCatalogFavorite(
            favoriteKey = seriesKey,
            title = "Breaking Bad",
            mediaType = MediaType.SERIES,
            posterUrl = "https://img.example/bb.jpg",
            userId = "user_a",
        )
        mediaRepository.toggleCatalogFavorite(
            favoriteKey = movieKey,
            title = "Cadena Perpetua",
            mediaType = MediaType.MOVIE,
            userId = "user_b",
        )

        assertTrue(addedMovie)
        assertTrue(addedSeries)

        val userAMovies = mediaRepository.observeFavoritesByType(MediaType.MOVIE, userId = "user_a").first()
        val userASeries = mediaRepository.observeFavoritesByType(MediaType.SERIES, userId = "user_a").first()
        val userBMovies = mediaRepository.observeFavoritesByType(MediaType.MOVIE, userId = "user_b").first()
        val userBSeries = mediaRepository.observeFavoritesByType(MediaType.SERIES, userId = "user_b").first()

        assertEquals(1, userAMovies.size)
        assertEquals("https://img.example/shawshank.jpg", userAMovies.first().posterUrl)
        assertEquals(1, userASeries.size)
        assertEquals(1, userBMovies.size)
        assertTrue(userBSeries.isEmpty())

        // Removing for user_a must not affect user_b
        val afterToggle = mediaRepository.toggleCatalogFavorite(
            favoriteKey = movieKey,
            title = "Cadena Perpetua",
            mediaType = MediaType.MOVIE,
            userId = "user_a",
        )
        assertFalse(afterToggle)
        assertFalse(mediaRepository.isFavorite(movieKey, userId = "user_a"))
        assertTrue(mediaRepository.isFavorite(movieKey, userId = "user_b"))
    }

    @Test
    fun `favorites query respects LIMIT parameter`() = runBlocking {
        for (i in 1..15) {
            favoriteDao.insertFavorite(
                Favorite(
                    title = "Película $i",
                    streamUrl = "cinemeta:movie:tt00000$i",
                    mediaType = MediaType.MOVIE,
                    userId = DEFAULT_USER_ID,
                ),
            )
        }
        val limited = favoriteDao.observeFavoritesByUserAndType(
            userId = DEFAULT_USER_ID,
            mediaType = MediaType.MOVIE,
            limit = 5,
        ).first()
        assertEquals(5, limited.size)
        // Newest inserted first (id DESC)
        assertEquals("Película 15", limited.first().title)
    }

    @Test
    fun `channel favorite key survives full M3U reload and never stores cleartext stream URL`() = runBlocking {
        val listId = database.iptvListDao().insert(
            IptvList(name = "Lista IPTV", url = "https://iptv.example/list.m3u"),
        )
        val secretStreamUrl = "https://secret.stream.host/live/token12345/noticias.m3u8"
        val channelDao = database.channelDao()

        channelDao.insertBatch(
            listOf(
                Channel(
                    listId = listId,
                    name = "  Noticias 24H  ",
                    logoUrl = "https://img.example/n24.png",
                    groupTitle = "Noticias",
                    streamUrl = secretStreamUrl,
                    position = 0,
                ),
                Channel(
                    listId = listId,
                    name = "Deportes HD",
                    logoUrl = null,
                    groupTitle = "Deportes",
                    streamUrl = "https://secret.stream.host/live/deportes.m3u8",
                    position = 1,
                ),
            ),
        )

        val originalChannel = channelDao.observeChannelsByCategory(listId, "Noticias").first().single()
        val added = mediaRepository.toggleChannelFavorite(originalChannel)
        assertTrue(added)

        val storedFav = favoriteDao.observeChannelFavoritesByList(listId = listId).first().single()
        assertEquals(MediaType.LIVE_TV, storedFav.mediaType)
        assertEquals(listId, storedFav.iptvListId)
        assertEquals("noticias 24h", storedFav.channelNormalizedName)
        assertFalse(
            "La clave persistida no debe contener la URL del stream en texto claro",
            storedFav.streamUrl.contains("secret.stream.host") || storedFav.streamUrl.contains("token12345"),
        )
        assertTrue(ChannelFavoriteKey.isChannelKey(storedFav.streamUrl))

        // Simulate full M3U reload: delete all channels and re-insert with new auto-generated IDs
        channelDao.deleteByListId(listId)
        channelDao.insertBatch(
            listOf(
                Channel(
                    listId = listId,
                    name = "Noticias 24H",
                    logoUrl = "https://img.example/n24-new.png",
                    groupTitle = "Informativos",
                    streamUrl = secretStreamUrl,
                    position = 0,
                ),
            ),
        )
        val reloadedChannel = channelDao.observeChannelsByCategory(listId, "Informativos").first().single()
        assertNotEquals(originalChannel.id, reloadedChannel.id)

        // Same stable key matches reloaded channel even though id and groupTitle changed
        assertEquals(ChannelFavoriteKey.buildKey(originalChannel), ChannelFavoriteKey.buildKey(reloadedChannel))
        assertTrue(mediaRepository.isFavorite(ChannelFavoriteKey.buildKey(reloadedChannel)))

        // Bounded lookup resolves the reloaded channel
        val matched = channelDao.observeChannelsByListAndNames(
            listId = listId,
            exactNames = listOf(storedFav.title),
            lowerNames = listOfNotNull(storedFav.channelNormalizedName),
        ).first()
        assertEquals(1, matched.size)
        assertEquals(reloadedChannel.id, matched.first().id)
    }

    @Test
    fun `continue watching filters thresholds excludes live tv and orders newest first`() = runBlocking {
        val twoHours = 7_200_000L
        val tenMinutes = 600_000L

        // Excluded: too early (< 2 min AND < 3%) -> 1 min of 2h = 0.83%
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:movie:tt_too_early",
                positionMs = 60_000L,
                durationMs = twoHours,
                lastUpdated = 1_000L,
                title = "Muy al inicio",
                mediaType = MediaType.MOVIE,
            ),
        )
        // Excluded: >= 3% of a very short clip (100s) is 3s, below 5s floor
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:movie:tt_below_floor",
                positionMs = 4_000L,
                durationMs = 100_000L,
                lastUpdated = 1_500L,
                title = "Debajo de 5s",
                mediaType = MediaType.MOVIE,
            ),
        )
        // Included via >= 2 min threshold even if < 3%: 2m05s of 2h = 1.73%
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:movie:tt_over_2min",
                positionMs = 125_000L,
                durationMs = twoHours,
                lastUpdated = 2_000L,
                title = "Película >2m",
                mediaType = MediaType.MOVIE,
            ),
        )
        // Included via >= 3% threshold even if < 2 min: 25s of 10m = 4.1%
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:movie:tt_over_3pct",
                positionMs = 25_000L,
                durationMs = tenMinutes,
                lastUpdated = 5_000L,
                title = "Corto >3%",
                mediaType = MediaType.MOVIE,
            ),
        )
        // Excluded: >= 95% completed
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:movie:tt_finished",
                positionMs = (twoHours * 95) / 100,
                durationMs = twoHours,
                lastUpdated = 9_000L,
                title = "Terminada",
                mediaType = MediaType.MOVIE,
            ),
        )
        // Excluded: Live TV mediaType
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "https://live.example/channel.m3u8",
                positionMs = 300_000L,
                durationMs = twoHours,
                lastUpdated = 8_000L,
                title = "Canal Vivo",
                mediaType = MediaType.LIVE_TV,
            ),
        )
        // Excluded: channel: prefix
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "channel:1:abc:def",
                positionMs = 300_000L,
                durationMs = twoHours,
                lastUpdated = 8_500L,
                title = "Canal Clave",
                mediaType = null,
            ),
        )
        // Excluded: different userId
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:movie:tt_other_user",
                positionMs = 500_000L,
                durationMs = twoHours,
                lastUpdated = 10_000L,
                userId = "other_user",
                title = "Otro Usuario",
                mediaType = MediaType.MOVIE,
            ),
        )

        val result = progressDao.observeContinueWatching(userId = DEFAULT_USER_ID).first()
        assertEquals(
            listOf("cinemeta:movie:tt_over_3pct", "cinemeta:movie:tt_over_2min"),
            result.map { it.streamUrl },
        )
    }

    @Test
    fun `continue watching keeps only latest episode per series for both v4 and legacy v3 rows`() = runBlocking {
        val duration = 3_000_000L

        // V4 series rows with seriesId populated
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:series:tt0903747:1:1",
                positionMs = 600_000L,
                durationMs = duration,
                lastUpdated = 1_000L,
                title = "Breaking Bad",
                mediaType = MediaType.SERIES,
                seriesId = "tt0903747",
                season = 1,
                episode = 1,
            ),
        )
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:series:tt0903747:1:3",
                positionMs = 900_000L,
                durationMs = duration,
                lastUpdated = 3_000L,
                title = "Breaking Bad",
                mediaType = MediaType.SERIES,
                seriesId = "tt0903747",
                season = 1,
                episode = 3,
            ),
        )

        // Legacy v3 series rows with seriesId == null (must deduplicate via cinemeta:series:<id> prefix)
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:series:tt0944947:2:1",
                positionMs = 400_000L,
                durationMs = duration,
                lastUpdated = 2_000L,
                title = null,
                mediaType = null,
                seriesId = null,
            ),
        )
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:series:tt0944947:2:5",
                positionMs = 500_000L,
                durationMs = duration,
                lastUpdated = 4_000L,
                title = null,
                mediaType = null,
                seriesId = null,
            ),
        )
        // Episode 6 of same series is finished (>= 95%), so episode 5 must remain the latest eligible episode
        progressDao.upsertProgress(
            PlaybackProgress(
                streamUrl = "cinemeta:series:tt0944947:2:6",
                positionMs = (duration * 97) / 100,
                durationMs = duration,
                lastUpdated = 6_000L,
                title = "Game of Thrones",
                mediaType = MediaType.SERIES,
                seriesId = "tt0944947",
                season = 2,
                episode = 6,
            ),
        )

        val result = progressDao.observeContinueWatching().first()
        assertEquals(
            listOf(
                "cinemeta:series:tt0944947:2:5",
                "cinemeta:series:tt0903747:1:3",
            ),
            result.map { it.streamUrl },
        )
    }

    @Test
    fun `continue watching enforces maximum limit of 30 items ordered newest first`() = runBlocking {
        for (i in 1..40) {
            progressDao.upsertProgress(
                PlaybackProgress(
                    streamUrl = "cinemeta:movie:tt${1000000 + i}",
                    positionMs = 300_000L,
                    durationMs = 3_600_000L,
                    lastUpdated = i * 1_000L,
                    title = "Película $i",
                    mediaType = MediaType.MOVIE,
                ),
            )
        }

        val result = progressDao.observeContinueWatching().first()
        assertEquals(PlaybackProgressDao.CONTINUE_WATCHING_LIMIT, result.size)
        assertEquals("cinemeta:movie:tt1000040", result.first().streamUrl)
        assertEquals("cinemeta:movie:tt1000011", result.last().streamUrl)
    }

    @Test
    fun `removeContinueWatchingItem removes all episodes of a series and markAsWatched hides entry`() = runBlocking {
        val ep1 = PlaybackProgress(
            streamUrl = "cinemeta:series:tt0903747:1:1",
            positionMs = 400_000L,
            durationMs = 2_400_000L,
            lastUpdated = 1_000L,
            title = "Breaking Bad",
            mediaType = MediaType.SERIES,
            seriesId = "tt0903747",
            season = 1,
            episode = 1,
        )
        val ep2 = PlaybackProgress(
            streamUrl = "cinemeta:series:tt0903747:1:2",
            positionMs = 600_000L,
            durationMs = 2_400_000L,
            lastUpdated = 2_000L,
            title = "Breaking Bad",
            mediaType = MediaType.SERIES,
            seriesId = "tt0903747",
            season = 1,
            episode = 2,
        )
        val movie = PlaybackProgress(
            streamUrl = "cinemeta:movie:tt0133093",
            positionMs = 900_000L,
            durationMs = 7_200_000L,
            lastUpdated = 3_000L,
            title = "Matrix",
            mediaType = MediaType.MOVIE,
        )
        progressDao.upsertProgress(ep1)
        progressDao.upsertProgress(ep2)
        progressDao.upsertProgress(movie)

        // Removing series removes both episodes so ep1 does not resurface
        mediaRepository.removeContinueWatchingItem(ep2)
        val afterRemove = mediaRepository.observeContinueWatching().first()
        assertEquals(listOf("cinemeta:movie:tt0133093"), afterRemove.map { it.streamUrl })

        // Marking movie as watched sets position == duration and hides it from Continue Watching
        mediaRepository.markContinueWatchingAsWatched(movie, nowMs = 9_999L)
        val afterWatched = mediaRepository.observeContinueWatching().first()
        assertTrue(afterWatched.isEmpty())

        val storedMovie = progressDao.getProgressByStreamUrl("cinemeta:movie:tt0133093")
        assertNotNull(storedMovie)
        assertEquals(7_200_000L, storedMovie!!.positionMs)
        assertEquals(7_200_000L, storedMovie.durationMs)
    }
}
