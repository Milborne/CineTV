package com.example.ui.livetv

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.Channel
import com.example.data.local.entity.ChannelCategory
import com.example.data.local.entity.IptvList
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.M3uRefreshResult
import com.example.data.settings.AppSettings
import com.example.data.settings.LiveTvSettingsPolicy
import com.example.data.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class LiveTvUiState(
    val lists: List<IptvList> = emptyList(),
    val activeList: IptvList? = null,
    val activeListLastUpdatedMs: Long? = null,
    val categories: List<ChannelCategory> = emptyList(),
    val totalCategoryCount: Int = 0,
    val hiddenCategoryCount: Int = 0,
    val selectedCategory: String? = null,
    val channels: List<Channel> = emptyList(),
    val isRefreshing: Boolean = false,
    val loadedChannelsCount: Int = 0,
    val errorMessage: String? = null,
    val feedbackMessage: String? = null,
    val feedbackTick: Int = 0,
    val hasLoadedLists: Boolean = false,
) {
    val hasLists: Boolean
        get() = lists.isNotEmpty()

    val hasChannels: Boolean
        get() = totalCategoryCount > 0

    val allCategoriesHidden: Boolean
        get() = totalCategoryCount > 0 && categories.isEmpty()
}

private data class LiveTvRefreshTransient(
    val isRefreshing: Boolean = false,
    val loadedChannelsCount: Int = 0,
    val errorMessage: String? = null,
    val feedbackMessage: String? = null,
    val feedbackTick: Int = 0,
)

@OptIn(ExperimentalCoroutinesApi::class)
class LiveTvViewModel(
    private val liveTvRepository: LiveTvRepository,
    private val settingsRepository: SettingsRepository? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val sessionSelectedListId = MutableStateFlow<Long?>(null)
    private val preferredCategory = MutableStateFlow<String?>(null)
    private val refreshState = MutableStateFlow(LiveTvRefreshTransient())
    private var refreshJob: Job? = null
    private val attemptedAutoRefreshIds = mutableSetOf<Long>()

    private val settingsFlow: StateFlow<AppSettings> = (
        settingsRepository?.settingsFlow ?: flowOf(AppSettings())
        ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AppSettings(),
    )

    private val listsFlow: StateFlow<List<IptvList>?> = liveTvRepository
        .observeIptvLists()
        .map<List<IptvList>, List<IptvList>?> { it }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = null,
        )

    // Resuelve la lista activa usando la selección de sesión o, por defecto, la lista configurada
    // en Ajustes ("Lista por defecto") con fallback seguro a la primera lista guardada.
    private val activeListFlow = combine(
        listsFlow,
        sessionSelectedListId,
        settingsFlow.map { it.defaultIptvListId }.distinctUntilChanged(),
    ) { lists, sessionId, defaultListId ->
        val safeLists = lists.orEmpty()
        if (sessionId != null) {
            safeLists.firstOrNull { it.id == sessionId }
                ?: LiveTvSettingsPolicy.resolveDefaultIptvList(safeLists, defaultListId)
        } else {
            LiveTvSettingsPolicy.resolveDefaultIptvList(safeLists, defaultListId)
        }
    }.distinctUntilChanged()

    private val rawCategoriesFlow = activeListFlow
        .map { it?.id }
        .distinctUntilChanged()
        .flatMapLatest { listId ->
            if (listId == null) {
                flowOf(emptyList())
            } else {
                liveTvRepository.observeCategories(listId)
            }
        }

    private val categoryFilterFlow = combine(
        activeListFlow.map { it?.id }.distinctUntilChanged(),
        rawCategoriesFlow,
        settingsFlow.map { it.hiddenCategoriesByList }.distinctUntilChanged(),
    ) { listId, rawCategories, hiddenMap ->
        val hiddenForList = if (listId != null) hiddenMap[listId].orEmpty() else emptySet()
        val visible = LiveTvSettingsPolicy.filterVisibleCategories(rawCategories, hiddenForList)
        FilteredCategoriesSnapshot(
            visibleCategories = visible,
            totalCategoryCount = rawCategories.size,
            hiddenCategoryCount = (rawCategories.size - visible.size).coerceAtLeast(0),
        )
    }.distinctUntilChanged()

    private val resolvedCategoryFlow = combine(
        categoryFilterFlow.map { it.visibleCategories }.distinctUntilChanged(),
        preferredCategory,
    ) { categories, selected ->
        when {
            categories.isEmpty() -> null
            selected != null && categories.any { it.groupTitle == selected } -> selected
            else -> categories.first().groupTitle
        }
    }.distinctUntilChanged()

    // Carga SIEMPRE canales por categoría seleccionada (nunca todos los canales de la lista).
    private val channelsFlow = combine(
        activeListFlow.map { it?.id }.distinctUntilChanged(),
        resolvedCategoryFlow,
    ) { listId, category ->
        listId to category
    }
        .distinctUntilChanged()
        .flatMapLatest { (listId, category) ->
            if (listId == null || category == null) {
                flowOf(emptyList())
            } else {
                liveTvRepository.observeChannelsByCategory(listId = listId, groupTitle = category)
            }
        }

    private val baseDataFlow = combine(
        listsFlow,
        activeListFlow,
        categoryFilterFlow,
        resolvedCategoryFlow,
        channelsFlow,
    ) { rawLists, activeList, filteredCategories, selectedCategory, channels ->
        LiveTvBaseData(
            hasLoadedLists = rawLists != null,
            lists = rawLists.orEmpty(),
            activeList = activeList,
            categories = filteredCategories.visibleCategories,
            totalCategoryCount = filteredCategories.totalCategoryCount,
            hiddenCategoryCount = filteredCategories.hiddenCategoryCount,
            selectedCategory = selectedCategory,
            channels = channels,
        )
    }

    val uiState: StateFlow<LiveTvUiState> = combine(
        baseDataFlow,
        settingsFlow,
        refreshState,
    ) { base, settings, transient ->
        LiveTvUiState(
            lists = base.lists,
            activeList = base.activeList,
            activeListLastUpdatedMs = base.activeList?.let { settings.lastUpdatedFor(it.id) },
            categories = base.categories,
            totalCategoryCount = base.totalCategoryCount,
            hiddenCategoryCount = base.hiddenCategoryCount,
            selectedCategory = base.selectedCategory,
            channels = base.channels,
            isRefreshing = transient.isRefreshing,
            loadedChannelsCount = transient.loadedChannelsCount,
            errorMessage = transient.errorMessage,
            feedbackMessage = transient.feedbackMessage,
            feedbackTick = transient.feedbackTick,
            hasLoadedLists = base.hasLoadedLists,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = LiveTvUiState(),
    )

    fun selectList(listId: Long) {
        if (uiState.value.activeList?.id == listId) return
        cancelRefreshInternal(showCancelledFeedback = false)
        sessionSelectedListId.value = listId
        preferredCategory.value = null
        refreshState.update { it.copy(errorMessage = null) }
    }

    fun selectCategory(groupTitle: String) {
        if (preferredCategory.value == groupTitle) return
        preferredCategory.value = groupTitle
    }

    fun ensureChannelVisible(channelId: Long) {
        viewModelScope.launch {
            val context = runCatching {
                liveTvRepository.getChannelContext(channelId)
            }.getOrNull() ?: return@launch
            val hidden = settingsFlow.value.hiddenCategoriesFor(context.channel.listId)
            sessionSelectedListId.value = context.channel.listId
            if (context.channel.groupTitle !in hidden) {
                preferredCategory.value = context.channel.groupTitle
            }
        }
    }

    fun showAllCategoriesForActiveList() {
        val listId = uiState.value.activeList?.id ?: return
        val repo = settingsRepository ?: return
        viewModelScope.launch {
            repo.showAllCategories(listId)
        }
    }

    /**
     * Comprueba si la lista activa superó el intervalo de actualización automática configurado
     * y la refresca de forma atómica si no hay video reproduciéndose.
     */
    fun checkAndTriggerAutoRefresh(isVideoPlaying: Boolean) {
        if (isVideoPlaying || refreshState.value.isRefreshing) return
        val targetList = uiState.value.activeList ?: return
        val settingsRepo = settingsRepository ?: return
        if (targetList.id in attemptedAutoRefreshIds) return

        viewModelScope.launch {
            val currentSettings = runCatching {
                settingsRepo.getCurrentSettings()
            }.getOrNull() ?: return@launch

            val shouldRefresh = LiveTvSettingsPolicy.shouldAutoUpdateList(
                interval = currentSettings.iptvAutoUpdateInterval,
                lastUpdatedMs = currentSettings.lastUpdatedFor(targetList.id),
                nowMs = clock(),
                isVideoPlaying = isVideoPlaying,
            )
            if (!shouldRefresh) return@launch

            attemptedAutoRefreshIds.add(targetList.id)
            startRefreshInternal(targetList = targetList, isAutomatic = true)
        }
    }

    fun refreshActiveList() {
        val targetList = uiState.value.activeList ?: return
        startRefreshInternal(targetList = targetList, isAutomatic = false)
    }

    private fun startRefreshInternal(
        targetList: IptvList,
        isAutomatic: Boolean,
    ) {
        if (refreshState.value.isRefreshing) return

        refreshJob?.cancel()
        refreshState.update {
            it.copy(
                isRefreshing = true,
                loadedChannelsCount = 0,
                errorMessage = null,
                feedbackMessage = null,
            )
        }

        refreshJob = viewModelScope.launch {
            try {
                val result = liveTvRepository.refreshList(
                    iptvList = targetList,
                    onProgress = { count ->
                        refreshState.update { state ->
                            if (state.isRefreshing) {
                                state.copy(loadedChannelsCount = count)
                            } else {
                                state
                            }
                        }
                    },
                )

                when (result) {
                    is M3uRefreshResult.Success -> {
                        refreshState.update { state ->
                            state.copy(
                                isRefreshing = false,
                                loadedChannelsCount = result.loadedChannels,
                                errorMessage = null,
                                feedbackMessage = "Lista actualizada (${result.loadedChannels} canales)",
                                feedbackTick = state.feedbackTick + 1,
                            )
                        }
                    }

                    is M3uRefreshResult.Error -> {
                        refreshState.update { state ->
                            // En actualización automática, conservar silenciosamente los canales existentes
                            // si la lista ya tenía canales cargados; mostrar error si estaba vacía o fue manual.
                            val shouldShowError = !isAutomatic || !uiState.value.hasChannels
                            state.copy(
                                isRefreshing = false,
                                errorMessage = if (shouldShowError) result.message else null,
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                refreshState.update { state ->
                    state.copy(isRefreshing = false)
                }
            }
        }
    }

    fun cancelRefresh() {
        cancelRefreshInternal(showCancelledFeedback = true)
    }

    private fun cancelRefreshInternal(showCancelledFeedback: Boolean) {
        val wasRunning = refreshJob?.isActive == true || refreshState.value.isRefreshing
        refreshJob?.cancel()
        refreshJob = null
        refreshState.update { state ->
            state.copy(
                isRefreshing = false,
                feedbackMessage = if (wasRunning && showCancelledFeedback) {
                    "Carga cancelada"
                } else {
                    state.feedbackMessage
                },
                feedbackTick = if (wasRunning && showCancelledFeedback) {
                    state.feedbackTick + 1
                } else {
                    state.feedbackTick
                },
            )
        }
    }

    fun dismissError() {
        refreshState.update { it.copy(errorMessage = null) }
    }

    fun dismissFeedback() {
        refreshState.update { it.copy(feedbackMessage = null) }
    }

    override fun onCleared() {
        refreshJob?.cancel()
        super.onCleared()
    }

    companion object {
        fun provideFactory(
            liveTvRepository: LiveTvRepository,
            settingsRepository: SettingsRepository? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(LiveTvViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return LiveTvViewModel(
                    liveTvRepository = liveTvRepository,
                    settingsRepository = settingsRepository,
                ) as T
            }
        }
    }
}

private data class FilteredCategoriesSnapshot(
    val visibleCategories: List<ChannelCategory>,
    val totalCategoryCount: Int,
    val hiddenCategoryCount: Int,
)

private data class LiveTvBaseData(
    val hasLoadedLists: Boolean,
    val lists: List<IptvList>,
    val activeList: IptvList?,
    val categories: List<ChannelCategory>,
    val totalCategoryCount: Int,
    val hiddenCategoryCount: Int,
    val selectedCategory: String?,
    val channels: List<Channel>,
)
