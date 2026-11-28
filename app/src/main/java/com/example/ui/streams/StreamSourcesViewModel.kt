package com.example.ui.streams

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.settings.PreferredQuality
import com.example.data.settings.SettingsRepository
import com.example.data.streams.AddonQueryStatus
import com.example.data.streams.StreamRepository
import com.example.data.streams.StreamResolutionState
import com.example.data.streams.StreamSource
import com.example.data.streams.StreamSourceParser
import com.example.data.streams.StreamTarget
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class StreamSourcesUiState(
    val target: StreamTarget,
    val preferredQuality: PreferredQuality = PreferredQuality.AUTO,
    val hasEnabledAddons: Boolean = true,
    val hasEligibleStreamAddons: Boolean = true,
    val addonStatuses: List<AddonQueryStatus> = emptyList(),
    val sources: List<StreamSource> = emptyList(),
    val isLoading: Boolean = true,
    @StringRes val bannerMessageRes: Int? = null,
    val bannerTick: Int = 0,
)

private data class SourcesBannerState(
    @StringRes val messageRes: Int? = null,
    val tick: Int = 0,
)

class StreamSourcesViewModel(
    private val target: StreamTarget,
    private val streamRepository: StreamRepository,
    settingsRepository: SettingsRepository,
) : ViewModel() {

    private val resolutionState = MutableStateFlow(StreamResolutionState(isLoading = true))
    private val bannerState = MutableStateFlow(SourcesBannerState())
    private var resolveJob: Job? = null

    val uiState: StateFlow<StreamSourcesUiState> = combine(
        resolutionState,
        settingsRepository.settingsFlow.map { it.preferredQuality },
        bannerState,
    ) { resolution, preferredQuality, banner ->
        StreamSourcesUiState(
            target = target,
            preferredQuality = preferredQuality,
            hasEnabledAddons = resolution.hasEnabledAddons,
            hasEligibleStreamAddons = resolution.hasEligibleStreamAddons,
            addonStatuses = resolution.addonStatuses,
            sources = StreamSourceParser.sortSources(
                sources = resolution.sources,
                preferredQuality = preferredQuality,
            ),
            isLoading = resolution.isLoading,
            bannerMessageRes = banner.messageRes,
            bannerTick = banner.tick,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = StreamSourcesUiState(target = target),
    )

    init {
        loadSources(forceRefresh = false)
    }

    fun retry() {
        loadSources(forceRefresh = true)
    }

    fun refreshAfterAddonsChange() {
        loadSources(forceRefresh = true)
    }

    fun onTorrentSourceSelected() {
        bannerState.update { current ->
            current.copy(
                messageRes = R.string.sources_torrent_next_step_banner,
                tick = current.tick + 1,
            )
        }
    }

    fun dismissBanner() {
        bannerState.update { it.copy(messageRes = null) }
    }

    private fun loadSources(forceRefresh: Boolean) {
        resolveJob?.cancel()
        resolutionState.value = StreamResolutionState(
            hasEnabledAddons = true,
            hasEligibleStreamAddons = true,
            addonStatuses = emptyList(),
            sources = emptyList(),
            isLoading = true,
        )
        resolveJob = viewModelScope.launch {
            streamRepository.resolveStreams(
                target = target,
                forceRefresh = forceRefresh,
            ).collect { nextState ->
                resolutionState.value = nextState
            }
        }
    }

    companion object {
        fun provideFactory(
            target: StreamTarget,
            streamRepository: StreamRepository,
            settingsRepository: SettingsRepository,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(StreamSourcesViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return StreamSourcesViewModel(
                    target = target,
                    streamRepository = streamRepository,
                    settingsRepository = settingsRepository,
                ) as T
            }
        }
    }
}
