package com.example.ui.player

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PlaybackProgress
import com.example.data.repository.MediaRepository
import com.example.data.settings.SettingsRepository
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
import org.junit.Assert.assertNotNull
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
class PlayerViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var database: AppDatabase
    private lateinit var repository: MediaRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(
            context = context,
            klass = AppDatabase::class.java,
        )
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        repository = MediaRepository(
            favoriteDao = database.favoriteDao(),
            playbackProgressDao = database.playbackProgressDao(),
        )
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `starts playback immediately when no progress exists in Room`() = runTest {
        val url = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4"
        val viewModel = PlayerViewModel(
            initialStreamUrl = url,
            initialTitle = "Big Buck Bunny",
            mediaRepository = repository,
            persistenceScope = CoroutineScope(SupervisorJob() + testDispatcher),
            ioDispatcher = testDispatcher,
        )

        val state = viewModel.uiState.first { !it.isCheckingSavedProgress }
        assertFalse(state.isCheckingSavedProgress)
        assertNull(state.resumePromptPositionMs)
        assertTrue(state.shouldStartPlayback)
        assertEquals(StreamFormat.MP4, state.streamFormat)
    }

    @Test
    fun `pauses and shows resume prompt when saved progress exists in Room`() = runTest {
        val url = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4"
        repository.savePlaybackProgress(
            PlaybackProgress(
                streamUrl = url,
                positionMs = 135_000L, // 2m 15s
                durationMs = 596_000L,
                lastUpdated = 1_700_000_000_000L,
            ),
        )

        val viewModel = PlayerViewModel(
            initialStreamUrl = url,
            initialTitle = "Big Buck Bunny",
            mediaRepository = repository,
            persistenceScope = CoroutineScope(SupervisorJob() + testDispatcher),
            ioDispatcher = testDispatcher,
        )

        val promptState = viewModel.uiState.first { !it.isCheckingSavedProgress }
        assertFalse(promptState.isCheckingSavedProgress)
        assertFalse(promptState.shouldStartPlayback)
        assertEquals(135_000L, promptState.resumePromptPositionMs)
        assertEquals(2, resumeMinutesFromMs(promptState.resumePromptPositionMs!!))

        // Exiting while prompt is visible must NOT overwrite saved progress with 0
        viewModel.saveProgress(positionMs = 0L, durationMs = 596_000L, force = true)
        assertEquals(135_000L, repository.getPlaybackProgress(url)?.positionMs)

        // Confirming resume seeks to saved position and starts playback
        val resumedTarget = viewModel.confirmResume()
        assertEquals(135_000L, resumedTarget)
        assertNull(viewModel.uiState.value.resumePromptPositionMs)
        assertTrue(viewModel.uiState.value.shouldStartPlayback)
        assertEquals(135_000L, viewModel.uiState.value.pendingSeekPositionMs)
    }

    @Test
    fun `saves playback progress and reloads resume overlay on new session`() = runTest {
        val url = "https://example.com/live/channel.m3u8?token=abc"
        val viewModel = PlayerViewModel(
            initialStreamUrl = url,
            initialTitle = "Live HLS",
            mediaRepository = repository,
            persistenceScope = CoroutineScope(SupervisorJob() + testDispatcher),
            ioDispatcher = testDispatcher,
            clock = { 1_700_000_123_000L },
        )

        val initialState = viewModel.uiState.first { !it.isCheckingSavedProgress }
        assertEquals(StreamFormat.HLS, initialState.streamFormat)

        viewModel.saveProgress(positionMs = 92_000L, durationMs = 600_000L, force = true)
        val stored = repository.getPlaybackProgress(url)
        assertNotNull(stored)
        assertEquals(92_000L, stored?.positionMs)
        assertEquals(600_000L, stored?.durationMs)

        // Re-opening stream with a new sessionId queries Room fresh
        viewModel.openStream(streamUrl = url, title = "Live HLS", sessionId = 2L)
        val reloadedState = viewModel.uiState.first { !it.isCheckingSavedProgress }
        assertEquals(92_000L, reloadedState.resumePromptPositionMs)
        assertFalse(reloadedState.shouldStartPlayback)

        // Finishing playback clears progress from Room
        viewModel.startFromBeginning()
        viewModel.onPlaybackEnded()
        assertNull(repository.getPlaybackProgress(url))
    }

    @Test
    fun `formatTimeMs handles minutes and hours cleanly`() {
        assertEquals("00:00", formatTimeMs(0L))
        assertEquals("02:15", formatTimeMs(135_000L))
        assertEquals("1:05:09", formatTimeMs(3_909_000L))
    }

    @Test
    fun `cycleResizeMode transitions cyclically and persists in uiState`() = runTest {
        val url = "https://media.w3.org/2010/05/sintel/trailer.mp4"
        val viewModel = PlayerViewModel(
            initialStreamUrl = url,
            initialTitle = "Sintel",
            mediaRepository = repository,
            persistenceScope = CoroutineScope(SupervisorJob() + testDispatcher),
            ioDispatcher = testDispatcher,
        )

        assertEquals(VideoResizeMode.FIT, viewModel.uiState.value.resizeMode)
        assertEquals(VideoResizeMode.FILL, viewModel.cycleResizeMode())
        assertEquals(VideoResizeMode.FILL, viewModel.uiState.value.resizeMode)
        assertEquals(VideoResizeMode.ZOOM, viewModel.cycleResizeMode())
        assertEquals(VideoResizeMode.FIXED_WIDTH, viewModel.cycleResizeMode())
        assertEquals(VideoResizeMode.FIT, viewModel.cycleResizeMode())
    }

    @Test
    fun `starts from zero when resumePlayback setting is disabled while still saving progress`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File(context.cacheDir, "player_settings_${UUID.randomUUID()}.preferences_pb")
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = dsScope,
                produceFile = { tempFile },
            )
            val settingsRepo = SettingsRepository(dataStore)
            settingsRepo.setResumePlayback(false)

            val url = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4"
            repository.savePlaybackProgress(
                PlaybackProgress(
                    streamUrl = url,
                    positionMs = 180_000L,
                    durationMs = 596_000L,
                    lastUpdated = 1_700_000_000_000L,
                ),
            )

            val viewModel = PlayerViewModel(
                initialStreamUrl = url,
                initialTitle = "Big Buck Bunny",
                mediaRepository = repository,
                settingsRepository = settingsRepo,
                persistenceScope = CoroutineScope(SupervisorJob() + testDispatcher),
                ioDispatcher = testDispatcher,
                clock = { 1_700_000_500_000L },
            )

            val state = viewModel.uiState.first { !it.isCheckingSavedProgress }
            assertNull(state.resumePromptPositionMs)
            assertTrue(state.shouldStartPlayback)
            assertEquals(0L, state.currentPositionMs)
            assertEquals(0L, state.pendingSeekPositionMs)

            // El guardado de progreso en Room sigue funcionando normalmente
            viewModel.saveProgress(positionMs = 45_000L, durationMs = 596_000L, force = true)
            assertEquals(45_000L, repository.getPlaybackProgress(url)?.positionMs)
        } finally {
            dsScope.cancel()
            tempFile.delete()
        }
    }

    @Test
    fun `live channel never shows resume prompt, never saves progress, zaps with wrap-around and resets resizeMode to FIT`() = runTest {
        val listId = database.iptvListDao().insert(
            com.example.data.local.entity.IptvList(
                name = "Lista TV",
                url = "https://example.com/tv.m3u",
            ),
        )
        database.channelDao().insertBatch(
            listOf(
                com.example.data.local.entity.Channel(
                    listId = listId,
                    name = "Noticias 1",
                    groupTitle = "Noticias",
                    streamUrl = "https://example.com/live/n1.m3u8",
                    position = 0,
                ),
                com.example.data.local.entity.Channel(
                    listId = listId,
                    name = "Noticias 2",
                    groupTitle = "Noticias",
                    streamUrl = "https://example.com/live/n2.ts",
                    position = 1,
                ),
            ),
        )
        val channels = database.channelDao().observeChannelsByCategory(listId, "Noticias").first()
        val firstChannel = channels[0]

        // Incluso si existía progreso previo con la misma URL, en modo TV en vivo jamás debe mostrar diálogo de reanudación.
        repository.savePlaybackProgress(
            PlaybackProgress(
                streamUrl = firstChannel.streamUrl,
                positionMs = 95_000L,
                durationMs = 300_000L,
                lastUpdated = 1_700_000_000_000L,
            ),
        )

        val liveTvRepo = com.example.data.repository.LiveTvRepository(
            database = database,
            ioDispatcher = testDispatcher,
        )
        val viewModel = PlayerViewModel(
            initialStreamUrl = firstChannel.streamUrl,
            initialTitle = firstChannel.name,
            mediaRepository = repository,
            liveTvRepository = liveTvRepo,
            initialLiveChannelId = firstChannel.id,
            persistenceScope = CoroutineScope(SupervisorJob() + testDispatcher),
            ioDispatcher = testDispatcher,
        )

        val state = viewModel.uiState.value
        assertTrue(state.isLiveChannel)
        assertFalse(state.isShowingResumePrompt)
        assertNull(state.resumePromptPositionMs)
        assertTrue(state.shouldStartPlayback)
        assertEquals("Noticias 1", state.title)
        assertEquals("Noticias", state.liveCategoryName)
        assertEquals(1, state.liveChannelNumber)
        assertEquals(2, state.liveCategoryTotal)

        // Cambiar modo de relación de aspecto antes de hacer zapping
        viewModel.cycleResizeMode()
        assertEquals(VideoResizeMode.FILL, viewModel.uiState.value.resizeMode)

        // Zapping Arriba -> Noticias 2 (MPEG-TS), restableciendo VideoResizeMode.FIT
        viewModel.zapChannel(next = true)
        val secondState = viewModel.uiState.value
        assertEquals("Noticias 2", secondState.title)
        assertEquals("https://example.com/live/n2.ts", secondState.streamUrl)
        assertEquals(StreamFormat.MPEG_TS, secondState.streamFormat)
        assertEquals(2, secondState.liveChannelNumber)
        assertEquals(2, secondState.liveCategoryTotal)
        assertEquals(VideoResizeMode.FIT, secondState.resizeMode)

        // Guardar progreso en un canal en vivo no debe escribir nada en Room
        viewModel.saveProgress(positionMs = 60_000L, durationMs = 0L, force = true)
        assertNull(repository.getPlaybackProgress("https://example.com/live/n2.ts"))

        // Cambiar a ZOOM y hacer zapping Arriba (wrap-around al primero) -> vuelve a FIT
        viewModel.cycleResizeMode()
        viewModel.cycleResizeMode()
        assertEquals(VideoResizeMode.ZOOM, viewModel.uiState.value.resizeMode)
        viewModel.zapChannel(next = true)
        assertEquals("Noticias 1", viewModel.uiState.value.title)
        assertEquals(1, viewModel.uiState.value.liveChannelNumber)
        assertEquals(VideoResizeMode.FIT, viewModel.uiState.value.resizeMode)

        // Cambiar a FILL y hacer zapping Abajo (wrap-around al último) -> vuelve a FIT
        viewModel.cycleResizeMode()
        assertEquals(VideoResizeMode.FILL, viewModel.uiState.value.resizeMode)
        viewModel.zapChannel(next = false)
        assertEquals("Noticias 2", viewModel.uiState.value.title)
        assertEquals(2, viewModel.uiState.value.liveChannelNumber)
        assertEquals(VideoResizeMode.FIT, viewModel.uiState.value.resizeMode)

        // Abrir otro canal en vivo explícitamente -> vuelve a FIT
        viewModel.cycleResizeMode()
        assertEquals(VideoResizeMode.FILL, viewModel.uiState.value.resizeMode)
        viewModel.openStream(
            streamUrl = firstChannel.streamUrl,
            title = firstChannel.name,
            sessionId = 99L,
            liveChannelId = firstChannel.id,
        )
        assertEquals(VideoResizeMode.FIT, viewModel.uiState.value.resizeMode)
        assertEquals("Noticias 1", viewModel.uiState.value.title)
    }

    @Test
    fun `resets resizeMode to FIT when opening another movie, episode, or automatic next episode`() = runTest {
        val movie1Url = "https://example.com/movies/movie1.mp4"
        val movie2Url = "https://example.com/movies/movie2.mp4"
        val episode2Url = "https://example.com/series/s01e02.m3u8"

        val viewModel = PlayerViewModel(
            initialStreamUrl = movie1Url,
            initialTitle = "Película 1",
            mediaRepository = repository,
            persistenceScope = CoroutineScope(SupervisorJob() + testDispatcher),
            ioDispatcher = testDispatcher,
        )
        viewModel.openStream(streamUrl = movie1Url, title = "Película 1", sessionId = 1L)

        // Usuario elige ZOOM en Película 1
        viewModel.cycleResizeMode()
        viewModel.cycleResizeMode()
        assertEquals(VideoResizeMode.ZOOM, viewModel.uiState.value.resizeMode)

        // Abrir otra película -> reinicia a FIT
        viewModel.openStream(streamUrl = movie2Url, title = "Película 2", sessionId = 2L)
        assertEquals(VideoResizeMode.FIT, viewModel.uiState.value.resizeMode)
        assertEquals("Película 2", viewModel.uiState.value.title)

        // Usuario elige FIXED_WIDTH y ocurre cambio automático al siguiente episodio -> reinicia a FIT
        viewModel.cycleResizeMode()
        viewModel.cycleResizeMode()
        viewModel.cycleResizeMode()
        assertEquals(VideoResizeMode.FIXED_WIDTH, viewModel.uiState.value.resizeMode)

        viewModel.onAutoNextEpisode(streamUrl = episode2Url, title = "Serie S01E02")
        assertEquals(VideoResizeMode.FIT, viewModel.uiState.value.resizeMode)
        assertEquals(episode2Url, viewModel.uiState.value.streamUrl)
        assertEquals("Serie S01E02", viewModel.uiState.value.title)
    }

    @Test
    fun `preserves resizeMode within the same item across pause-resume, rotation, and stream retry`() = runTest {
        val streamUrl = "http://example.com/live/canal1.m3u8"
        val viewModel = PlayerViewModel(
            initialStreamUrl = streamUrl,
            initialTitle = "Canal 1",
            mediaRepository = repository,
            persistenceScope = CoroutineScope(SupervisorJob() + testDispatcher),
            ioDispatcher = testDispatcher,
        )
        viewModel.openStream(streamUrl = streamUrl, title = "Canal 1", sessionId = 10L)

        // Usuario cambia a Rellenar (FILL)
        assertEquals(VideoResizeMode.FILL, viewModel.cycleResizeMode())

        // Pausa y reanudación en el mismo contenido -> mantiene FILL
        viewModel.updatePlaybackSnapshot(
            isPlaying = false,
            isBuffering = false,
            positionMs = 30_000L,
            durationMs = 120_000L,
            bufferedPositionMs = 45_000L,
        )
        assertEquals(VideoResizeMode.FILL, viewModel.uiState.value.resizeMode)

        viewModel.updatePlaybackSnapshot(
            isPlaying = true,
            isBuffering = false,
            positionMs = 31_000L,
            durationMs = 120_000L,
            bufferedPositionMs = 50_000L,
        )
        assertEquals(VideoResizeMode.FILL, viewModel.uiState.value.resizeMode)

        // Simular rotación/re-composición con el mismo sessionId y mismo ítem -> mantiene FILL
        viewModel.openStream(streamUrl = streamUrl, title = "Canal 1", sessionId = 10L)
        assertEquals(VideoResizeMode.FILL, viewModel.uiState.value.resizeMode)

        // Error de transmisión y reintento sobre el mismo ítem -> mantiene FILL
        viewModel.onPlayerError("Tiempo de espera agotado al cargar el video.")
        assertEquals(VideoResizeMode.FILL, viewModel.uiState.value.resizeMode)

        viewModel.clearError()
        assertNull(viewModel.uiState.value.errorMessage)
        assertEquals(VideoResizeMode.FILL, viewModel.uiState.value.resizeMode)
    }
}
