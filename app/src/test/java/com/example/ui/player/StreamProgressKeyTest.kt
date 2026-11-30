package com.example.ui.player

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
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
class StreamProgressKeyTest {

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
    fun `saves and resumes progress under stable movie content key across different direct stream URLs`() = runTest(testDispatcher) {
        val contentKey = "cinemeta:movie:tt0133093"
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)

        val vmFirstSource = PlayerViewModel(
            initialStreamUrl = "https://cdn-a.example.com/token1/matrix.mp4",
            initialTitle = "The Matrix",
            mediaRepository = mediaRepository,
            initialProgressKey = contentKey,
            persistenceScope = scope,
            ioDispatcher = testDispatcher,
        )
        vmFirstSource.uiState.first { !it.isCheckingSavedProgress }
        vmFirstSource.saveProgress(positionMs = 420_000L, durationMs = 7_200_000L, force = true)

        val stored = mediaRepository.getPlaybackProgress(contentKey)
        assertNotNull(stored)
        assertEquals(420_000L, stored?.positionMs)

        // Abrir otra URL directa diferente para la misma película: debe ofrecer reanudar en 420_000 ms
        val vmSecondSource = PlayerViewModel(
            initialStreamUrl = "https://cdn-b.example.com/token2/matrix_1080p.mkv",
            initialTitle = "The Matrix",
            mediaRepository = mediaRepository,
            initialProgressKey = contentKey,
            persistenceScope = scope,
            ioDispatcher = testDispatcher,
        )
        val secondState = vmSecondSource.uiState.first { !it.isCheckingSavedProgress }
        assertEquals(420_000L, secondState.resumePromptPositionMs)
        scope.cancel()
    }

    @Test
    fun `isolates progress per series episode and resets aspect ratio to FIT on new item`() = runTest(testDispatcher) {
        val ep1Key = "cinemeta:series:tt0903747:1:1"
        val ep2Key = "cinemeta:series:tt0903747:1:2"
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)

        val vm = PlayerViewModel(
            initialStreamUrl = "https://cdn.example.com/s1e1.mp4",
            initialTitle = "Breaking Bad - S1E1 - Pilot",
            mediaRepository = mediaRepository,
            initialProgressKey = ep1Key,
            persistenceScope = scope,
            ioDispatcher = testDispatcher,
        )
        vm.uiState.first { !it.isCheckingSavedProgress }
        vm.cycleResizeMode()
        assertEquals(VideoResizeMode.FILL, vm.uiState.value.resizeMode)
        vm.saveProgress(positionMs = 300_000L, durationMs = 3_000_000L, force = true)

        // Abrir episodio 2 debe restablecer relación de aspecto a FIT y no mezclar progreso de E1
        vm.openStream(
            streamUrl = "https://cdn.example.com/s1e2.mp4",
            title = "Breaking Bad - S1E2 - Cat's in the Bag...",
            sessionId = 2L,
            progressKey = ep2Key,
        )
        val ep2State = vm.uiState.first { !it.isCheckingSavedProgress }
        assertEquals(VideoResizeMode.FIT, ep2State.resizeMode)
        assertNull(ep2State.resumePromptPositionMs)
        assertTrue(ep2State.shouldStartPlayback)
        scope.cancel()
    }

    @Test
    fun `honors resumePlayback disabled setting for stable content key`() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        val dsFile = File(context.cacheDir, "prefs_${UUID.randomUUID()}.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { dsFile })
        val settingsRepo = SettingsRepository(dataStore)
        settingsRepo.setResumePlayback(false)

        val contentKey = "cinemeta:movie:tt0133093"
        val vmSave = PlayerViewModel(
            initialStreamUrl = "https://cdn.example.com/m1.mp4",
            initialTitle = "The Matrix",
            mediaRepository = mediaRepository,
            settingsRepository = settingsRepo,
            initialProgressKey = contentKey,
            persistenceScope = scope,
            ioDispatcher = testDispatcher,
        )
        vmSave.uiState.first { !it.isCheckingSavedProgress }
        vmSave.saveProgress(positionMs = 600_000L, durationMs = 7_200_000L, force = true)

        val vmReopen = PlayerViewModel(
            initialStreamUrl = "https://cdn.example.com/m2.mp4",
            initialTitle = "The Matrix",
            mediaRepository = mediaRepository,
            settingsRepository = settingsRepo,
            initialProgressKey = contentKey,
            persistenceScope = scope,
            ioDispatcher = testDispatcher,
        )
        val state = vmReopen.uiState.first { !it.isCheckingSavedProgress }
        assertNull(state.resumePromptPositionMs)
        assertTrue(state.shouldStartPlayback)

        scope.cancel()
        dsFile.delete()
    }
}
