package com.example.ui.home

import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.MediaType
import com.example.data.local.entity.Favorite
import com.example.data.local.entity.PlaybackProgress
import com.example.data.repository.MediaRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class HomeUiState(
    val selectedTab: CatalogTab = CatalogTab.MOVIES,
)

data class PersistenceVerificationResult(
    val favorites: List<Favorite>,
    val playbackProgress: PlaybackProgress?,
)

class HomeViewModel(
    private val mediaRepository: MediaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    runStartupVerification: Boolean = false,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    val favorites: StateFlow<List<Favorite>> = mediaRepository
        .observeFavorites(DEFAULT_USER_ID)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList(),
        )

    init {
        if (runStartupVerification) {
            runTemporaryPersistenceVerification()
        }
    }

    fun selectTab(tab: CatalogTab) {
        if (_uiState.value.selectedTab == tab) return
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun resetToDefaultTab() {
        selectTab(CatalogTab.MOVIES)
    }

    /**
     * Método temporal de verificación del Paso 2: inserta sin duplicar un favorito y un
     * progreso de prueba al iniciar la app y los imprime en Logcat sin alterar la UI.
     */
    fun runTemporaryPersistenceVerification(currentUserId: String = DEFAULT_USER_ID) {
        viewModelScope.launch {
            runCatching {
                seedAndLogSamplePersistenceData(currentUserId)
            }.onFailure { error ->
                Log.e(LOG_TAG, "Error durante la verificación temporal de Room", error)
            }
        }
    }

    internal suspend fun seedAndLogSamplePersistenceData(
        currentUserId: String = DEFAULT_USER_ID,
    ): PersistenceVerificationResult = withContext(ioDispatcher) {
        val sampleFavorite = Favorite(
            title = SAMPLE_FAVORITE_TITLE,
            streamUrl = SAMPLE_STREAM_URL,
            mediaType = MediaType.MOVIE,
            userId = currentUserId,
        )
        val sampleProgress = PlaybackProgress(
            streamUrl = SAMPLE_STREAM_URL,
            positionMs = SAMPLE_POSITION_MS,
            durationMs = SAMPLE_DURATION_MS,
            lastUpdated = System.currentTimeMillis(),
            userId = currentUserId,
        )

        mediaRepository.saveFavorite(sampleFavorite)
        mediaRepository.savePlaybackProgress(sampleProgress)

        val storedFavorites = mediaRepository.getFavorites(currentUserId)
        val storedProgress = mediaRepository.getPlaybackProgress(SAMPLE_STREAM_URL)

        Log.d(
            LOG_TAG,
            "Room verificación OK — Favoritos ($currentUserId): ${storedFavorites.size} -> $storedFavorites",
        )
        Log.d(
            LOG_TAG,
            "Room verificación OK — Progreso ($SAMPLE_STREAM_URL): $storedProgress",
        )

        PersistenceVerificationResult(
            favorites = storedFavorites,
            playbackProgress = storedProgress,
        )
    }

    companion object {
        private const val LOG_TAG = "CineTV_Room"
        internal const val SAMPLE_FAVORITE_TITLE = "Big Buck Bunny"
        internal const val SAMPLE_STREAM_URL =
            "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4"
        internal const val SAMPLE_POSITION_MS = 750_000L
        internal const val SAMPLE_DURATION_MS = 5_400_000L

        fun provideFactory(
            mediaRepository: MediaRepository,
            runStartupVerification: Boolean = false,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(HomeViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return HomeViewModel(
                    mediaRepository = mediaRepository,
                    runStartupVerification = runStartupVerification,
                ) as T
            }
        }
    }
}
