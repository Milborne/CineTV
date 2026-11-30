package com.example.ui.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.entity.PlaybackProgress
import com.example.data.repository.MediaRepository
import com.example.ui.theme.CineTvTheme
import java.io.IOException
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AudioAndTorrentPlayerTest {

    @get:org.junit.Rule
    val composeRule = createComposeRule()

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var database: AppDatabase
    private lateinit var mediaRepository: MediaRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        mediaRepository = MediaRepository(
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
    fun `ffmpeg audio decoder artifact is present and CineTvRenderersFactory initializes cleanly`() {
        val ffmpegClass = Class.forName("androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer")
        assertNotNull(ffmpegClass)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val factory = CineTvRenderersFactory(context)
        assertNotNull(factory)
    }

    @Test
    fun `AudioDiagnosticsListener flags unsupported audio clears on zap and never logs urls or magnets`() {
        val logs = mutableListOf<String>()
        var incompatibleState = false
        var currentLabel = "https://secret.example.com/live/channel1?token=abc"

        val listener = AudioDiagnosticsListener(
            channelLabelProvider = { currentLabel },
            onAudioCompatibilityChanged = { incompatibleState = it },
            logger = { _, _, msg -> logs.add(msg) },
        )

        val eventTime = AnalyticsListener.EventTime(
            0L,
            androidx.media3.common.Timeline.EMPTY,
            0,
            null,
            0L,
            androidx.media3.common.Timeline.EMPTY,
            0,
            null,
            0L,
            0L,
        )

        // Simular pista MP2 no soportada por ningún decodificador
        val mp2Format = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_MPEG_L2)
            .setChannelCount(2)
            .setSampleRate(48_000)
            .build()
        val unsupportedTracks = Tracks(
            listOf(
                Tracks.Group(
                    TrackGroup("audio-mp2", mp2Format),
                    /* adaptiveSupported = */ false,
                    intArrayOf(C.FORMAT_UNSUPPORTED_TYPE),
                    booleanArrayOf(false),
                ),
            ),
        )

        listener.onTracksChanged(eventTime, unsupportedTracks)
        assertTrue(incompatibleState)
        assertTrue(logs.any { it.contains(MimeTypes.AUDIO_MPEG_L2) })

        // Simular error de codec que contiene un magnet en el mensaje de excepción
        listener.onAudioCodecError(
            eventTime,
            IOException("Decoder failed on magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"),
        )
        assertTrue(incompatibleState)

        // Zapping rápido limpia el estado incompatible
        currentLabel = "Canal Noticias HD"
        listener.resetForNewStream()
        assertFalse(incompatibleState)

        // Decodificador FFmpeg inicializado registra el nombre del decodificador
        listener.onAudioInputFormatChanged(eventTime, mp2Format, null)
        listener.onAudioDecoderInitialized(eventTime, "FfmpegAudioRenderer", 10L, 4L)
        assertFalse(incompatibleState)
        assertTrue(logs.any { it.contains("FfmpegAudioRenderer") })

        // Ningún log puede contener URLs, tokens, magnets ni infohashes
        for (entry in logs) {
            assertFalse("Log leaked URL: $entry", entry.contains("https://"))
            assertFalse("Log leaked token: $entry", entry.contains("token=abc"))
            assertFalse("Log leaked magnet: $entry", entry.contains("magnet:?"))
            assertFalse("Log leaked infohash: $entry", entry.contains("0123456789abcdef"))
        }
    }

    @Test
    fun `PlayerViewModel preserves cinemeta progressKey and title when torrent source becomes ready`() = runTest(testDispatcher) {
        val cinemetaKey = "cinemeta:movie:tt0133093"
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        mediaRepository.savePlaybackProgress(
            PlaybackProgress(
                streamUrl = cinemetaKey,
                positionMs = 120_000L,
                durationMs = 7_200_000L,
                lastUpdated = 1_000L,
                userId = DEFAULT_USER_ID,
            ),
        )

        val viewModel = PlayerViewModel(
            initialStreamUrl = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            initialTitle = "The Matrix",
            mediaRepository = mediaRepository,
            initialProgressKey = cinemetaKey,
            persistenceScope = scope,
            ioDispatcher = testDispatcher,
        )

        viewModel.onTorrentReadyToPlay(
            fileName = "The.Matrix.1999.1080p.BluRay.mkv",
            canonicalProgressKey = "torrent://0123456789abcdef0123456789abcdef01234567/0",
        )
        val readyState = viewModel.uiState.first { !it.isCheckingSavedProgress }

        // Conserva título limpio del catálogo y reanuda el progreso guardado bajo cinemeta:...
        assertEquals("The Matrix", readyState.title)
        assertEquals(120_000L, readyState.resumePromptPositionMs)

        // Confirmar reanudación y guardar nueva posición bajo la misma clave cinemeta:...
        viewModel.confirmResume()
        viewModel.saveProgress(positionMs = 300_000L, durationMs = 7_200_000L, force = true)

        val saved = mediaRepository.getPlaybackProgress(cinemetaKey)
        assertNotNull(saved)
        assertEquals(300_000L, saved!!.positionMs)
        scope.cancel()
    }

    @Test
    fun `PlayerViewModel falls back to canonical torrent progressKey for manual magnets`() = runTest(testDispatcher) {
        val canonicalKey = "torrent://0123456789abcdef0123456789abcdef01234567/2"
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        val viewModel = PlayerViewModel(
            initialStreamUrl = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            initialTitle = "Torrent",
            mediaRepository = mediaRepository,
            initialProgressKey = null,
            persistenceScope = scope,
            ioDispatcher = testDispatcher,
        )

        viewModel.onTorrentReadyToPlay(
            fileName = "Episode.02.mkv",
            canonicalProgressKey = canonicalKey,
        )
        val readyState = viewModel.uiState.first { !it.isCheckingSavedProgress }

        assertEquals("Episode.02.mkv", readyState.title)
        viewModel.saveProgress(positionMs = 95_000L, durationMs = 2_400_000L, force = true)

        val saved = mediaRepository.getPlaybackProgress(canonicalKey)
        assertNotNull(saved)
        assertEquals(95_000L, saved!!.positionMs)
        scope.cancel()
    }

    @Test
    fun `TorrentSeekingOverlay renders compact horizontal pill with spinner, short label, peers and speed`() {
        composeRule.setContent {
            CineTvTheme {
                TorrentSeekingOverlay(
                    peers = 5,
                    downloadRateBytesPerSec = 849L * 1024L,
                )
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule.onNodeWithTag("torrent_seeking_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("torrent_seeking_spinner").assertIsDisplayed()
        composeRule.onNodeWithText("Descargando…").assertIsDisplayed()
        composeRule.onNodeWithText("5 pares", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("849 KB/s", substring = true).assertIsDisplayed()
        assertTrue("La píldora compacta debe medir <= 48dp de alto", (bounds.bottom - bounds.top) <= 48.dp)
    }
}
