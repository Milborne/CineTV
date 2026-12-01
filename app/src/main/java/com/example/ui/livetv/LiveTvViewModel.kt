package com.example.ui.livetv

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.iptv.ChannelCategoryNormalizer
import com.example.data.iptv.ChannelFavoriteKey
import com.example.data.local.MediaType
import com.example.data.local.dao.ChannelDao
import com.example.data.local.entity.Channel
import com.example.data.local.entity.ChannelCategory
import com.example.data.local.entity.IptvList
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.M3uRefreshResult
import com.example.data.repository.MediaRepository
import com.example.data.repository.SearchChannelsPage
import com.example.data.settings.AppSettings
import com.example.data.settings.LiveTvSettingsPolicy
import com.example.data.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    val listNamesById: Map<Long, String> = emptyMap(),
    val activeList: IptvList? = null,
    val activeListLastUpdatedMs: Long? = null,
    val categories: List<ChannelCategory> = emptyList(),
    val totalCategoryCount: Int = 0,
    val hiddenCategoryCount: Int = 0,
    val selectedCategory: String? = null,
    val selectedCategoryDisplay: String? = null,
    val groupByFirstCategory: Boolean = true,
    val isSearchOpen: Boolean = false,
    val searchInputText: String = "",
    val activeSearchQuery: String? = null,
    val searchOnlyCurrentCategory: Boolean = false,
    val hasMoreSearchResults: Boolean = false,
    val pendingFocusSearchInput: Boolean = false,
    val channels: List<Channel> = emptyList(),
    val favoriteChannels: List<Channel> = emptyList(),
    val favoriteChannelKeys: Set<String> = emptySet(),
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

    val isSearchActive: Boolean
        get() = !activeSearchQuery.isNullOrBlank()

    val showListNameBadge: Boolean
        get() = isSearchActive && lists.size > 1

    val canScopeToCurrentCategory: Boolean
        get() = selectedCategory != null

    val isFavoritesCategorySelected: Boolean
        get() = !isSearchActive && selectedCategory == LiveTvViewModel.FAVORITES_CATEGORY_KEY

    val displayedCategories: List<ChannelCategory>
        get() = if (hasChannels) {
            listOf(
                ChannelCategory(
                    groupTitle = LiveTvViewModel.FAVORITES_CATEGORY_KEY,
                    channelCount = favoriteChannels.size,
                    categoryKey = LiveTvViewModel.FAVORITES_CATEGORY_KEY,
                ),
            ) + categories
        } else {
            categories
        }

    fun isChannelFavorite(channel: Channel): Boolean =
        ChannelFavoriteKey.buildKey(channel) in favoriteChannelKeys
}

private data class LiveTvRefreshTransient(
    val isRefreshing: Boolean = false,
    val loadedChannelsCount: Int = 0,
    val errorMessage: String? = null,
    val feedbackMessage: String? = null,
    val feedbackTick: Int = 0,
)

private data class LiveTvSearchTransient(
    val isSearchOpen: Boolean = false,
    val searchInputText: String = "",
    val activeSearchQuery: String? = null,
    val searchOnlyCurrentCategory: Boolean = false,
    val searchLimit: Int = ChannelDao.DEFAULT_SEARCH_LIMIT,
    val pendingFocusSearchInput: Boolean = false,
)

private data class FavoriteChannelsSnapshot(
    val channels: List<Channel> = emptyList(),
    val keys: Set<String> = emptySet(),
)

private data class ResolvedCategorySelection(
    val categoryKey: String?,
    val displayTitle: String?,
)

@OptIn(ExperimentalCoroutinesApi::class)
class LiveTvViewModel(
    private val liveTvRepository: LiveTvRepository,
    private val settingsRepository: SettingsRepository? = null,
    private val mediaRepository: MediaRepository? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val searchDebounceMs: Long = DEFAULT_SEARCH_DEBOUNCE_MS,
) : ViewModel() {

    private val sessionSelectedListId = MutableStateFlow<Long?>(null)
    private val preferredCategory = MutableStateFlow<String?>(null)
    private val searchState = MutableStateFlow(LiveTvSearchTransient())
    private val refreshState = MutableStateFlow(LiveTvRefreshTransient())
    private var refreshJob: Job? = null
    private var searchDebounceJob: Job? = null
    private val attemptedAutoRefreshIds = mutableSetOf<Long>()

    private val settingsFlow: StateFlow<AppSettings> = (
        settingsRepository?.settingsFlow ?: flowOf(AppSettings())
        ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AppSettings(),
    )

    private val groupByFirstCategoryFlow = settingsFlow
        .map { it.groupByFirstCategory }
        .distinctUntilChanged()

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

    private val rawCategoriesFlow = combine(
        activeListFlow.map { it?.id }.distinctUntilChanged(),
        groupByFirstCategoryFlow,
    ) { listId, groupByFirst ->
        listId to groupByFirst
    }
        .distinctUntilChanged()
        .flatMapLatest { (listId, groupByFirst) ->
            if (listId == null) {
                flowOf(emptyList())
            } else {
                liveTvRepository.observeCategories(
                    listId = listId,
                    groupByFirstCategory = groupByFirst,
                )
            }
        }

    private val categoryFilterFlow = combine(
        activeListFlow.map { it?.id }.distinctUntilChanged(),
        rawCategoriesFlow,
        settingsFlow.map { it.hiddenCategoriesByList }.distinctUntilChanged(),
        groupByFirstCategoryFlow,
    ) { listId, rawCategories, hiddenMap, groupByFirst ->
        val hiddenForList = if (listId != null) hiddenMap[listId].orEmpty() else emptySet()
        val visible = LiveTvSettingsPolicy.filterVisibleCategories(
            categories = rawCategories,
            hiddenCategories = hiddenForList,
            groupByFirstCategory = groupByFirst,
        )
        FilteredCategoriesSnapshot(
            visibleCategories = visible,
            totalCategoryCount = rawCategories.size,
            hiddenCategoryCount = (rawCategories.size - visible.size).coerceAtLeast(0),
        )
    }.distinctUntilChanged()

    // Claves favoritas de todos los canales (para reflejar el corazón también en búsquedas multi-lista).
    private val allFavoriteKeysFlow = (
        mediaRepository?.observeFavoritesByType(MediaType.LIVE_TV)
            ?.map { favs -> favs.map { it.streamUrl }.toSet() }
            ?: flowOf(emptySet())
        ).distinctUntilChanged()

    // Resuelve únicamente los canales favoritos de la lista activa usando consultas acotadas (sin cargar toda la lista).
    private val favoriteChannelsFlow = combine(
        activeListFlow.map { it?.id }.distinctUntilChanged().flatMapLatest { listId ->
            val repo = mediaRepository
            if (listId == null || repo == null) {
                flowOf(emptyList())
            } else {
                repo.observeChannelFavoritesByList(listId).flatMapLatest { favorites ->
                    if (favorites.isEmpty()) {
                        flowOf(emptyList())
                    } else {
                        val exactNames = favorites
                            .mapNotNull { it.title.trim().takeIf(String::isNotEmpty) }
                            .distinct()
                        val lowerNames = favorites
                            .mapNotNull { fav ->
                                (fav.channelNormalizedName ?: ChannelFavoriteKey.normalizeLookupName(fav.title))
                                    .takeIf(String::isNotEmpty)
                            }
                            .distinct()
                        liveTvRepository.observeMatchingChannelsForList(
                            listId = listId,
                            exactNames = exactNames,
                            lowerNames = lowerNames,
                        ).map { candidates ->
                            val byKey = candidates.associateBy { ChannelFavoriteKey.buildKey(it) }
                            favorites.mapNotNull { fav -> byKey[fav.streamUrl] }
                        }
                    }
                }
            }
        },
        allFavoriteKeysFlow,
    ) { activeListFavoriteChannels, allKeys ->
        FavoriteChannelsSnapshot(
            channels = activeListFavoriteChannels,
            keys = allKeys,
        )
    }.distinctUntilChanged()

    private val resolvedCategoryFlow = combine(
        categoryFilterFlow,
        preferredCategory,
    ) { filtered, selected ->
        val categories = filtered.visibleCategories
        when {
            filtered.totalCategoryCount == 0 -> ResolvedCategorySelection(null, null)
            selected == FAVORITES_CATEGORY_KEY -> ResolvedCategorySelection(
                categoryKey = FAVORITES_CATEGORY_KEY,
                displayTitle = null,
            )

            categories.isEmpty() -> ResolvedCategorySelection(null, null)
            else -> {
                val matched = if (selected != null) {
                    categories.firstOrNull { it.categoryKey == selected || it.groupTitle == selected }
                } else {
                    null
                } ?: categories.first()
                ResolvedCategorySelection(
                    categoryKey = matched.categoryKey,
                    displayTitle = matched.groupTitle,
                )
            }
        }
    }.distinctUntilChanged()

    private val searchQueryParamsFlow = combine(
        listsFlow.map { lists -> lists.orEmpty().map { it.id } }.distinctUntilChanged(),
        activeListFlow.map { it?.id }.distinctUntilChanged(),
        resolvedCategoryFlow,
        searchState.map {
            SearchQuerySpec(
                query = it.activeSearchQuery,
                onlyCurrentCategory = it.searchOnlyCurrentCategory,
                limit = it.searchLimit,
            )
        }.distinctUntilChanged(),
        settingsFlow.map { it.groupByFirstCategory to it.hiddenCategoriesByList }.distinctUntilChanged(),
    ) { allListIds, activeListId, resolvedCategory, spec, (groupByFirst, hiddenMap) ->
        LiveTvChannelQueryKey(
            allListIds = allListIds,
            activeListId = activeListId,
            categoryKey = resolvedCategory.categoryKey,
            searchQuery = spec.query,
            searchOnlyCurrentCategory = spec.onlyCurrentCategory,
            searchLimit = spec.limit,
            groupByFirstCategory = groupByFirst,
            hiddenByList = hiddenMap,
        )
    }.distinctUntilChanged()

    // Carga SIEMPRE canales por categoría seleccionada o por búsqueda indexada acotada (nunca todos los canales).
    private val channelsPageFlow = combine(
        searchQueryParamsFlow,
        favoriteChannelsFlow,
    ) { queryKey, favSnapshot ->
        queryKey to favSnapshot
    }
        .distinctUntilChanged()
        .flatMapLatest { (key, favSnapshot) ->
            val query = key.searchQuery
            when {
                !query.isNullOrBlank() -> {
                    val onlyCategory = key.searchOnlyCurrentCategory && key.categoryKey != null
                    if (onlyCategory && key.categoryKey == FAVORITES_CATEGORY_KEY) {
                        val tokens = ChannelCategoryNormalizer.tokenizeSearchQuery(query)
                        val hiddenForActive = key.activeListId?.let { key.hiddenByList[it].orEmpty() }.orEmpty()
                        val mappedHidden = if (key.groupByFirstCategory) {
                            LiveTvSettingsPolicy.mapHiddenCategoriesToPrimaryKeys(hiddenForActive)
                        } else {
                            hiddenForActive
                        }
                        val filtered = favSnapshot.channels.filter { ch ->
                            val isHidden = if (key.groupByFirstCategory) {
                                ch.primaryCategoryKey in mappedHidden
                            } else {
                                ch.groupTitle in mappedHidden
                            }
                            if (isHidden) {
                                false
                            } else {
                                val categoryText = if (key.groupByFirstCategory) {
                                    ch.primaryCategoryKey
                                } else {
                                    ch.normalizedGroupTitle
                                }
                                ChannelCategoryNormalizer.matchesChannelTokens(
                                    normalizedName = ch.normalizedName,
                                    normalizedCategory = categoryText,
                                    tokens = tokens,
                                )
                            }
                        }
                        val hasMore = filtered.size > key.searchLimit
                        flowOf(
                            SearchChannelsPage(
                                channels = if (hasMore) filtered.take(key.searchLimit) else filtered,
                                hasMore = hasMore,
                            ),
                        )
                    } else {
                        val targetListIds = if (onlyCategory && key.activeListId != null) {
                            listOf(key.activeListId)
                        } else {
                            key.allListIds
                        }
                        liveTvRepository.observeSearchChannelsPage(
                            listIds = targetListIds,
                            query = query,
                            groupByFirstCategory = key.groupByFirstCategory,
                            categoryKeyFilter = if (onlyCategory) key.categoryKey else null,
                            hiddenCategoriesByList = key.hiddenByList,
                            limit = key.searchLimit,
                        )
                    }
                }

                key.activeListId == null || key.categoryKey == null ->
                    flowOf(SearchChannelsPage(channels = emptyList(), hasMore = false))

                key.categoryKey == FAVORITES_CATEGORY_KEY ->
                    flowOf(SearchChannelsPage(channels = favSnapshot.channels, hasMore = false))

                else -> liveTvRepository.observeChannelsByCategory(
                    listId = key.activeListId,
                    groupTitle = key.categoryKey,
                    groupByFirstCategory = key.groupByFirstCategory,
                ).map { list ->
                    SearchChannelsPage(channels = list, hasMore = false)
                }
            }
        }

    private val baseDataFlow = combine(
        listsFlow,
        activeListFlow,
        categoryFilterFlow,
        resolvedCategoryFlow,
        channelsPageFlow,
    ) { rawLists, activeList, filteredCategories, selectedCategory, channelsPage ->
        val safeLists = rawLists.orEmpty()
        LiveTvBaseData(
            hasLoadedLists = rawLists != null,
            lists = safeLists,
            listNamesById = safeLists.associate { it.id to it.name },
            activeList = activeList,
            categories = filteredCategories.visibleCategories,
            totalCategoryCount = filteredCategories.totalCategoryCount,
            hiddenCategoryCount = filteredCategories.hiddenCategoryCount,
            selectedCategory = selectedCategory.categoryKey,
            selectedCategoryDisplay = selectedCategory.displayTitle,
            channels = channelsPage.channels,
            hasMoreSearchResults = channelsPage.hasMore,
        )
    }

    val uiState: StateFlow<LiveTvUiState> = combine(
        baseDataFlow,
        favoriteChannelsFlow,
        settingsFlow,
        refreshState,
        searchState,
    ) { base, favorites, settings, transient, search ->
        LiveTvUiState(
            lists = base.lists,
            listNamesById = base.listNamesById,
            activeList = base.activeList,
            activeListLastUpdatedMs = base.activeList?.let { settings.lastUpdatedFor(it.id) },
            categories = base.categories,
            totalCategoryCount = base.totalCategoryCount,
            hiddenCategoryCount = base.hiddenCategoryCount,
            selectedCategory = base.selectedCategory,
            selectedCategoryDisplay = base.selectedCategoryDisplay,
            groupByFirstCategory = settings.groupByFirstCategory,
            isSearchOpen = search.isSearchOpen,
            searchInputText = search.searchInputText,
            activeSearchQuery = search.activeSearchQuery,
            searchOnlyCurrentCategory = search.searchOnlyCurrentCategory,
            hasMoreSearchResults = base.hasMoreSearchResults,
            pendingFocusSearchInput = search.pendingFocusSearchInput,
            channels = base.channels,
            favoriteChannels = favorites.channels,
            favoriteChannelKeys = favorites.keys,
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
        clearSearchInternal(closeBar = true)
        refreshState.update { it.copy(errorMessage = null) }
    }

    fun selectCategory(categoryKeyOrTitle: String) {
        if (searchState.value.isSearchOpen || searchState.value.activeSearchQuery != null) {
            clearSearchInternal(closeBar = true)
        }
        if (preferredCategory.value == categoryKeyOrTitle) return
        preferredCategory.value = categoryKeyOrTitle
    }

    fun openSearch() {
        searchState.update { state ->
            state.copy(
                isSearchOpen = true,
                pendingFocusSearchInput = true,
            )
        }
    }

    fun consumeSearchInputFocusRequest() {
        if (!searchState.value.pendingFocusSearchInput) return
        searchState.update { it.copy(pendingFocusSearchInput = false) }
    }

    /**
     * Actualiza el texto del buscador en vivo con debounce (~300 ms) y cancelación automática
     * de la consulta anterior cada vez que llega una nueva letra.
     */
    fun onSearchInputChanged(rawText: String) {
        searchDebounceJob?.cancel()
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            searchState.update { state ->
                state.copy(
                    isSearchOpen = true,
                    searchInputText = rawText,
                    activeSearchQuery = null,
                    searchLimit = SEARCH_PAGE_SIZE,
                )
            }
            return
        }
        searchState.update { state ->
            state.copy(
                isSearchOpen = true,
                searchInputText = rawText,
                searchLimit = SEARCH_PAGE_SIZE,
            )
        }
        searchDebounceJob = viewModelScope.launch {
            if (searchDebounceMs > 0L) {
                delay(searchDebounceMs)
            }
            searchState.update { state ->
                state.copy(
                    activeSearchQuery = trimmed,
                    searchLimit = SEARCH_PAGE_SIZE,
                )
            }
        }
    }

    fun submitSearch(query: String) {
        searchDebounceJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            clearSearch()
            return
        }
        searchState.update { state ->
            state.copy(
                isSearchOpen = true,
                searchInputText = trimmed,
                activeSearchQuery = trimmed,
                searchLimit = SEARCH_PAGE_SIZE,
                pendingFocusSearchInput = false,
            )
        }
    }

    /**
     * Borra únicamente el texto y los resultados manteniendo el buscador abierto
     * (paso 2 de Atrás o botón de borrar dentro del campo).
     */
    fun clearSearchQuery(requestInputFocus: Boolean = false) {
        searchDebounceJob?.cancel()
        searchState.update { state ->
            state.copy(
                searchInputText = "",
                activeSearchQuery = null,
                searchLimit = SEARCH_PAGE_SIZE,
                pendingFocusSearchInput = requestInputFocus,
            )
        }
    }

    /**
     * Cierra el buscador en línea y limpia texto, consulta y límite (paso 3 de Atrás).
     */
    fun closeSearch() {
        clearSearchInternal(closeBar = true)
    }

    fun clearSearch() {
        clearSearchInternal(closeBar = true)
    }

    fun toggleSearchOnlyCurrentCategory() {
        searchState.update { state ->
            state.copy(
                searchOnlyCurrentCategory = !state.searchOnlyCurrentCategory,
                searchLimit = SEARCH_PAGE_SIZE,
            )
        }
    }

    fun setSearchOnlyCurrentCategory(enabled: Boolean) {
        if (searchState.value.searchOnlyCurrentCategory == enabled) return
        searchState.update { state ->
            state.copy(
                searchOnlyCurrentCategory = enabled,
                searchLimit = SEARCH_PAGE_SIZE,
            )
        }
    }

    fun loadMoreSearchResults() {
        if (!uiState.value.hasMoreSearchResults) return
        searchState.update { state ->
            state.copy(searchLimit = state.searchLimit + SEARCH_PAGE_SIZE)
        }
    }

    private fun clearSearchInternal(closeBar: Boolean) {
        searchDebounceJob?.cancel()
        searchState.update { state ->
            state.copy(
                isSearchOpen = if (closeBar) false else state.isSearchOpen,
                searchInputText = "",
                activeSearchQuery = null,
                searchLimit = SEARCH_PAGE_SIZE,
                pendingFocusSearchInput = false,
            )
        }
    }

    fun toggleChannelFavorite(channel: Channel) {
        val repo = mediaRepository ?: return
        viewModelScope.launch {
            val added = runCatching {
                repo.toggleChannelFavorite(channel)
            }.getOrNull() ?: return@launch
            refreshState.update { state ->
                state.copy(
                    feedbackMessage = if (added) {
                        "Canal añadido a favoritos"
                    } else {
                        "Canal eliminado de favoritos"
                    },
                    feedbackTick = state.feedbackTick + 1,
                )
            }
        }
    }

    fun ensureChannelVisible(channelId: Long) {
        viewModelScope.launch {
            val stayInSearch = searchState.value.activeSearchQuery != null &&
                uiState.value.channels.any { it.id == channelId }
            if (stayInSearch) {
                // Conservar búsqueda, resultados y foco sobre el canal al volver del reproductor.
                searchState.update { it.copy(pendingFocusSearchInput = false) }
                return@launch
            }
            val groupByFirst = settingsFlow.value.groupByFirstCategory
            val context = runCatching {
                liveTvRepository.getChannelContext(
                    channelId = channelId,
                    groupByFirstCategory = groupByFirst,
                )
            }.getOrNull() ?: return@launch
            val hidden = settingsFlow.value.hiddenCategoriesFor(context.channel.listId)
            sessionSelectedListId.value = context.channel.listId
            clearSearchInternal(closeBar = true)
            val stayInFavorites = preferredCategory.value == FAVORITES_CATEGORY_KEY &&
                uiState.value.isChannelFavorite(context.channel)
            val channelCategoryKey = context.channel.effectiveCategoryKey(groupByFirst)
            val isHidden = if (groupByFirst) {
                channelCategoryKey in LiveTvSettingsPolicy.mapHiddenCategoriesToPrimaryKeys(hidden)
            } else {
                context.channel.groupTitle in hidden
            }
            if (!stayInFavorites && !isHidden) {
                preferredCategory.value = channelCategoryKey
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
        searchDebounceJob?.cancel()
        super.onCleared()
    }

    companion object {
        const val FAVORITES_CATEGORY_KEY = "__cinetv_favorites__"
        const val DEFAULT_SEARCH_DEBOUNCE_MS = 300L
        const val SEARCH_PAGE_SIZE = ChannelDao.DEFAULT_SEARCH_LIMIT

        fun provideFactory(
            liveTvRepository: LiveTvRepository,
            settingsRepository: SettingsRepository? = null,
            mediaRepository: MediaRepository? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(LiveTvViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return LiveTvViewModel(
                    liveTvRepository = liveTvRepository,
                    settingsRepository = settingsRepository,
                    mediaRepository = mediaRepository,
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

private data class SearchQuerySpec(
    val query: String?,
    val onlyCurrentCategory: Boolean,
    val limit: Int,
)

private data class LiveTvBaseData(
    val hasLoadedLists: Boolean,
    val lists: List<IptvList>,
    val listNamesById: Map<Long, String>,
    val activeList: IptvList?,
    val categories: List<ChannelCategory>,
    val totalCategoryCount: Int,
    val hiddenCategoryCount: Int,
    val selectedCategory: String?,
    val selectedCategoryDisplay: String?,
    val channels: List<Channel>,
    val hasMoreSearchResults: Boolean,
)

private data class LiveTvChannelQueryKey(
    val allListIds: List<Long>,
    val activeListId: Long?,
    val categoryKey: String?,
    val searchQuery: String?,
    val searchOnlyCurrentCategory: Boolean,
    val searchLimit: Int,
    val groupByFirstCategory: Boolean,
    val hiddenByList: Map<Long, Set<String>>,
)
