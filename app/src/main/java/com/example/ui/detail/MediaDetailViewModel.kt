package com.example.ui.detail

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.catalog.CatalogFavoriteKey
import com.example.data.catalog.CatalogItem
import com.example.data.catalog.CatalogRepository
import com.example.data.catalog.CatalogResult
import com.example.data.catalog.MediaDetail
import com.example.data.catalog.SeasonGroup
import com.example.data.repository.MediaRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
enum class DetailFeedbackKind {
    NO_EPISODES_TO_PLAY,
    FAVORITE_ADDED,
    FAVORITE_REMOVED,
}

@Immutable
data class MediaDetailUiState(
    val summary: CatalogItem,
    val detail: MediaDetail? = null,
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val isFavorite: Boolean = false,
    val selectedSeasonNumber: Int? = null,
    val feedbackKind: DetailFeedbackKind? = null,
    val feedbackTick: Int = 0,
) {
    val displayTitle: String get() = detail?.name ?: summary.name
    val displayPosterUrl: String? get() = detail?.posterUrl ?: summary.posterUrl
    val displayBackdropUrl: String? get() = detail?.backgroundUrl ?: summary.backgroundUrl
    val displayYear: String? get() = detail?.year ?: summary.year
    val displayRating: String? get() = detail?.imdbRating ?: summary.imdbRating
    val displayRuntime: String? get() = detail?.runtime ?: summary.runtime
    val displayDescription: String? get() = detail?.description ?: summary.description
    val displayGenres: List<String> get() = detail?.genres?.takeIf { it.isNotEmpty() } ?: summary.genres
    val seasons: List<SeasonGroup> get() = detail?.seasons.orEmpty()
    val activeSeason: SeasonGroup?
        get() = seasons.firstOrNull { it.seasonNumber == selectedSeasonNumber } ?: seasons.firstOrNull()
}

private data class DetailLocalState(
    val detail: MediaDetail? = null,
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val selectedSeasonNumber: Int? = null,
    val feedbackKind: DetailFeedbackKind? = null,
    val feedbackTick: Int = 0,
)

class MediaDetailViewModel(
    private val initialItem: CatalogItem,
    private val catalogRepository: CatalogRepository,
    private val mediaRepository: MediaRepository,
) : ViewModel() {

    private val favoriteKey: String = CatalogFavoriteKey.buildKey(initialItem.type, initialItem.id)
    private val localState = MutableStateFlow(DetailLocalState())
    private var loadJob: Job? = null

    val uiState: StateFlow<MediaDetailUiState> = combine(
        localState,
        mediaRepository.observeIsFavorite(favoriteKey),
    ) { local, isFav ->
        MediaDetailUiState(
            summary = initialItem,
            detail = local.detail,
            isLoading = local.isLoading,
            errorMessage = local.errorMessage,
            isFavorite = isFav,
            selectedSeasonNumber = local.selectedSeasonNumber,
            feedbackKind = local.feedbackKind,
            feedbackTick = local.feedbackTick,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = MediaDetailUiState(summary = initialItem),
    )

    init {
        loadDetail()
    }

    fun loadDetail() {
        loadJob?.cancel()
        localState.update { it.copy(isLoading = true, errorMessage = null) }
        loadJob = viewModelScope.launch {
            when (val result = catalogRepository.getMeta(initialItem.type, initialItem.id)) {
                is CatalogResult.Success -> {
                    val fetched = result.data
                    localState.update { current ->
                        val resolvedSeason = current.selectedSeasonNumber
                            ?.takeIf { chosen -> fetched.seasons.any { it.seasonNumber == chosen } }
                            ?: fetched.seasons.firstOrNull()?.seasonNumber
                        current.copy(
                            detail = fetched,
                            isLoading = false,
                            errorMessage = null,
                            selectedSeasonNumber = resolvedSeason,
                        )
                    }
                }

                is CatalogResult.Error -> {
                    localState.update { current ->
                        current.copy(
                            isLoading = false,
                            errorMessage = result.message,
                        )
                    }
                }
            }
        }
    }

    fun selectSeason(seasonNumber: Int) {
        localState.update { current ->
            if (current.selectedSeasonNumber == seasonNumber) {
                current
            } else {
                current.copy(selectedSeasonNumber = seasonNumber)
            }
        }
    }

    fun onNoEpisodesToPlay() {
        emitFeedback(DetailFeedbackKind.NO_EPISODES_TO_PLAY)
    }

    fun onToggleFavorite() {
        viewModelScope.launch {
            val title = localState.value.detail?.name ?: initialItem.name
            val posterUrl = localState.value.detail?.posterUrl ?: initialItem.posterUrl
            val added = mediaRepository.toggleCatalogFavorite(
                favoriteKey = favoriteKey,
                title = title,
                mediaType = initialItem.type.roomMediaType,
                posterUrl = posterUrl,
            )
            emitFeedback(
                if (added) DetailFeedbackKind.FAVORITE_ADDED else DetailFeedbackKind.FAVORITE_REMOVED,
            )
        }
    }

    fun dismissFeedback() {
        localState.update { it.copy(feedbackKind = null) }
    }

    private fun emitFeedback(kind: DetailFeedbackKind) {
        localState.update { current ->
            current.copy(
                feedbackKind = kind,
                feedbackTick = current.feedbackTick + 1,
            )
        }
    }

    companion object {
        fun provideFactory(
            initialItem: CatalogItem,
            catalogRepository: CatalogRepository,
            mediaRepository: MediaRepository,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(MediaDetailViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return MediaDetailViewModel(
                    initialItem = initialItem,
                    catalogRepository = catalogRepository,
                    mediaRepository = mediaRepository,
                ) as T
            }
        }
    }
}
