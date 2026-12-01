package com.example.ui.settings

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.local.entity.IptvList
import com.example.data.repository.SourcesRepository
import com.example.data.settings.AppSettings
import com.example.data.settings.BufferSize
import com.example.data.settings.CacheClearResult
import com.example.data.settings.CacheCleaner
import com.example.data.settings.EpgUrlValidationResult
import com.example.data.settings.IptvAutoUpdateInterval
import com.example.data.settings.LiveTvSettingsPolicy
import com.example.data.settings.MediaLanguage
import com.example.data.settings.PreferredQuality
import com.example.data.settings.SettingsRepository
import com.example.data.settings.SubtitleBackground
import com.example.data.settings.SubtitleEdge
import com.example.data.settings.SubtitleSize
import com.example.data.settings.SubtitleTextColor
import com.example.data.settings.SubtitleVerticalPosition
import com.example.data.settings.TorrentDownloadLimit
import com.example.data.settings.TorrentMaxCacheSize
import com.example.data.settings.TorrentUploadLimit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
sealed interface CacheClearFeedback {
    data object AlreadyClean : CacheClearFeedback
    data class Cleared(val freedBytes: Long) : CacheClearFeedback
    data object EpgSaved : CacheClearFeedback
    data object EpgCleared : CacheClearFeedback
}

@Immutable
data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val appVersion: String = BuildConfig.VERSION_NAME,
    val addonCount: Int = 0,
    val iptvLists: List<IptvList> = emptyList(),
    val iptvListCount: Int = 0,
    val resolvedDefaultIptvList: IptvList? = null,
    val hiddenCategoryCountForDefaultList: Int = 0,
    val isClearingCache: Boolean = false,
    val cacheFeedback: CacheClearFeedback? = null,
    val cacheFeedbackTick: Int = 0,
)

private data class SettingsTransientState(
    val isClearingCache: Boolean = false,
    val cacheFeedback: CacheClearFeedback? = null,
    val cacheFeedbackTick: Int = 0,
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val clearCacheAction: suspend () -> CacheClearResult,
    appVersion: String,
    addonCountFlow: Flow<Int> = flowOf(0),
    iptvListsFlow: Flow<List<IptvList>> = flowOf(emptyList()),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val transientState = MutableStateFlow(SettingsTransientState())

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settingsFlow,
        addonCountFlow,
        iptvListsFlow,
        transientState,
    ) { settings, addonCount, iptvLists, transient ->
        val defaultList = LiveTvSettingsPolicy.resolveDefaultIptvList(
            lists = iptvLists,
            defaultListId = settings.defaultIptvListId,
        )
        val hiddenCount = defaultList?.let { list ->
            val rawHidden = settings.hiddenCategoriesFor(list.id)
            if (settings.groupByFirstCategory) {
                LiveTvSettingsPolicy.mapHiddenCategoriesToPrimaryKeys(rawHidden).size
            } else {
                rawHidden.size
            }
        } ?: 0
        SettingsUiState(
            settings = settings,
            appVersion = appVersion,
            addonCount = addonCount,
            iptvLists = iptvLists,
            iptvListCount = iptvLists.size,
            resolvedDefaultIptvList = defaultList,
            hiddenCategoryCountForDefaultList = hiddenCount,
            isClearingCache = transient.isClearingCache,
            cacheFeedback = transient.cacheFeedback,
            cacheFeedbackTick = transient.cacheFeedbackTick,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState(appVersion = appVersion),
    )

    // TODO: Aplicar preferredQuality al reproductor cuando existan múltiples calidades/fuentes.
    fun setPreferredQuality(quality: PreferredQuality) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setPreferredQuality(quality)
        }
    }

    // TODO: Aplicar autoPlayNextEpisode cuando exista navegación automática de episodios.
    fun setAutoPlayNextEpisode(enabled: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setAutoPlayNextEpisode(enabled)
        }
    }

    fun setResumePlayback(enabled: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setResumePlayback(enabled)
        }
    }

    fun setSubtitleLanguage(language: MediaLanguage) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setSubtitleLanguage(language)
        }
    }

    fun setAudioLanguage(language: MediaLanguage) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setAudioLanguage(language)
        }
    }

    fun setSubtitleSize(size: SubtitleSize) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setSubtitleSize(size)
        }
    }

    fun setSubtitleTextColor(color: SubtitleTextColor) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setSubtitleTextColor(color)
        }
    }

    fun setSubtitleBackground(background: SubtitleBackground) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setSubtitleBackground(background)
        }
    }

    fun setSubtitleEdge(edge: SubtitleEdge) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setSubtitleEdge(edge)
        }
    }

    fun setSubtitleVerticalPosition(position: SubtitleVerticalPosition) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setSubtitleVerticalPosition(position)
        }
    }

    fun setAutoEnableSubtitles(enabled: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setAutoEnableSubtitles(enabled)
        }
    }

    fun setBufferSize(size: BufferSize) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setBufferSize(size)
        }
    }

    fun setLowMemoryMode(enabled: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setLowMemoryMode(enabled)
        }
    }

    fun setTorrentMaxCacheSize(size: TorrentMaxCacheSize) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setTorrentMaxCacheSize(size)
        }
    }

    fun setTorrentDownloadLimit(limit: TorrentDownloadLimit) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setTorrentDownloadLimit(limit)
        }
    }

    fun setTorrentUploadLimit(limit: TorrentUploadLimit) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setTorrentUploadLimit(limit)
        }
    }

    fun setTorrentWifiOnly(enabled: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setTorrentWifiOnly(enabled)
        }
    }

    fun setTorrentDeleteOnExit(enabled: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setTorrentDeleteOnExit(enabled)
        }
    }

    fun setDefaultIptvListId(listId: Long?) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setDefaultIptvListId(listId)
        }
    }

    fun setIptvAutoUpdateInterval(interval: IptvAutoUpdateInterval) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setIptvAutoUpdateInterval(interval)
        }
    }

    fun setGroupByFirstCategory(enabled: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setGroupByFirstCategory(enabled)
        }
    }

    fun validateAndSaveEpgUrl(rawUrl: String): String? {
        return when (val result = LiveTvSettingsPolicy.validateEpgUrl(rawUrl)) {
            is EpgUrlValidationResult.Invalid -> result.errorMessage
            is EpgUrlValidationResult.Valid -> {
                val normalized = result.normalizedUrl
                viewModelScope.launch(ioDispatcher) {
                    settingsRepository.setEpgUrl(normalized)
                }
                transientState.update { state ->
                    state.copy(
                        cacheFeedback = if (normalized.isEmpty()) {
                            CacheClearFeedback.EpgCleared
                        } else {
                            CacheClearFeedback.EpgSaved
                        },
                        cacheFeedbackTick = state.cacheFeedbackTick + 1,
                    )
                }
                null
            }
        }
    }

    fun clearCache() {
        if (transientState.value.isClearingCache) return
        transientState.update { it.copy(isClearingCache = true) }
        viewModelScope.launch {
            val result = runCatching {
                clearCacheAction()
            }.getOrElse {
                CacheClearResult(deletedFiles = 0, freedBytes = 0L)
            }
            val feedback = if (result.deletedFiles > 0 || result.freedBytes > 0L) {
                CacheClearFeedback.Cleared(result.freedBytes)
            } else {
                CacheClearFeedback.AlreadyClean
            }
            transientState.update { state ->
                state.copy(
                    isClearingCache = false,
                    cacheFeedback = feedback,
                    cacheFeedbackTick = state.cacheFeedbackTick + 1,
                )
            }
        }
    }

    fun dismissCacheFeedback() {
        transientState.update { it.copy(cacheFeedback = null) }
    }

    companion object {
        fun resolveAppVersion(context: Context): String {
            val packageVersion = runCatching {
                val pm = context.packageManager
                val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        context.packageName,
                        PackageManager.PackageInfoFlags.of(0L),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(context.packageName, 0)
                }
                info.versionName?.takeIf { it.isNotBlank() }
            }.getOrNull()
            return packageVersion ?: BuildConfig.VERSION_NAME
        }

        fun provideFactory(
            context: Context,
            settingsRepository: SettingsRepository,
            sourcesRepository: SourcesRepository,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                val appContext = context.applicationContext
                return SettingsViewModel(
                    settingsRepository = settingsRepository,
                    clearCacheAction = { CacheCleaner.clearAppCache(appContext) },
                    appVersion = resolveAppVersion(appContext),
                    addonCountFlow = sourcesRepository.observeAddonCount(),
                    iptvListsFlow = sourcesRepository.observeIptvLists(),
                ) as T
            }
        }
    }
}
