package com.example.ui.catalog

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.catalog.CatalogGenre
import com.example.data.catalog.CatalogItem
import com.example.data.catalog.CatalogMediaType
import com.example.data.catalog.CatalogRepository
import com.example.data.catalog.CatalogResult
import com.example.data.catalog.CinemetaParser
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class CatalogTabUiState(
    val mediaType: CatalogMediaType,
    val items: List<CatalogItem> = emptyList(),
    val receivedCount: Int = 0,
    val selectedGenre: CatalogGenre? = null,
    val availableGenres: List<CatalogGenre> = CinemetaParser.fallbackGenres(mediaType),
    val hasLoadedManifestGenres: Boolean = false,
    val activeSearchQuery: String? = null,
    val isLoadingInitial: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val hasMore: Boolean = true,
    val reachedItemCap: Boolean = false,
    val errorMessage: String? = null,
    val paginationErrorMessage: String? = null,
)

@Immutable
data class CatalogUiState(
    val movies: CatalogTabUiState = CatalogTabUiState(mediaType = CatalogMediaType.MOVIE),
    val series: CatalogTabUiState = CatalogTabUiState(mediaType = CatalogMediaType.SERIES),
) {
    fun stateFor(type: CatalogMediaType): CatalogTabUiState = when (type) {
        CatalogMediaType.MOVIE -> movies
        CatalogMediaType.SERIES -> series
    }
}

class CatalogViewModel(
    private val catalogRepository: CatalogRepository,
    private val maxInMemoryItems: Int = MAX_IN_MEMORY_ITEMS,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CatalogUiState())
    val uiState: StateFlow<CatalogUiState> = _uiState.asStateFlow()

    private val activeLoadJobs = mutableMapOf<CatalogMediaType, Job>()
    private val activeGenreJobs = mutableMapOf<CatalogMediaType, Job>()

    fun ensureLoaded(type: CatalogMediaType) {
        val current = _uiState.value.stateFor(type)
        if (!current.hasLoadedManifestGenres && activeGenreJobs[type]?.isActive != true) {
            loadGenresFor(type)
        }
        if (!current.hasLoadedOnce && !current.isLoadingInitial) {
            loadFirstPage(
                type = type,
                genre = current.selectedGenre,
                searchQuery = current.activeSearchQuery,
            )
        }
    }

    fun refreshGenresIfNeeded(type: CatalogMediaType) {
        val current = _uiState.value.stateFor(type)
        if (!current.hasLoadedManifestGenres && activeGenreJobs[type]?.isActive != true) {
            loadGenresFor(type)
        }
    }

    fun selectGenre(type: CatalogMediaType, genre: CatalogGenre?) {
        val current = _uiState.value.stateFor(type)
        if (current.selectedGenre == genre && current.activeSearchQuery == null && current.hasLoadedOnce && current.errorMessage == null) {
            return
        }
        loadFirstPage(
            type = type,
            genre = genre,
            searchQuery = null,
        )
    }

    fun submitSearch(type: CatalogMediaType, rawQuery: String) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return
        loadFirstPage(
            type = type,
            genre = _uiState.value.stateFor(type).selectedGenre,
            searchQuery = trimmed,
        )
    }

    fun clearSearch(type: CatalogMediaType) {
        val current = _uiState.value.stateFor(type)
        if (current.activeSearchQuery == null) return
        loadFirstPage(
            type = type,
            genre = current.selectedGenre,
            searchQuery = null,
        )
    }

    fun retry(type: CatalogMediaType) {
        val current = _uiState.value.stateFor(type)
        if (current.items.isEmpty()) {
            loadFirstPage(
                type = type,
                genre = current.selectedGenre,
                searchQuery = current.activeSearchQuery,
            )
        } else {
            loadNextPage(type)
        }
    }

    fun onItemApproachingEnd(type: CatalogMediaType, itemIndex: Int) {
        val current = _uiState.value.stateFor(type)
        if (current.isLoadingInitial || current.isLoadingMore) return
        if (!current.hasMore || current.reachedItemCap) return
        if (current.items.isEmpty()) return
        if (current.paginationErrorMessage != null) return

        val triggerIndex = (current.items.size - PREFETCH_THRESHOLD_ITEMS).coerceAtLeast(0)
        if (itemIndex >= triggerIndex) {
            loadNextPage(type)
        }
    }

    private fun loadGenresFor(type: CatalogMediaType) {
        activeGenreJobs[type]?.cancel()
        activeGenreJobs[type] = viewModelScope.launch {
            val fetched = runCatching {
                catalogRepository.getGenres(type)
            }.getOrElse {
                CinemetaParser.fallbackGenres(type)
            }
            if (fetched.isNotEmpty()) {
                updateTab(type) { state ->
                    state.copy(
                        availableGenres = fetched,
                        hasLoadedManifestGenres = true,
                    )
                }
            }
        }
    }

    private fun loadFirstPage(
        type: CatalogMediaType,
        genre: CatalogGenre?,
        searchQuery: String?,
    ) {
        activeLoadJobs[type]?.cancel()
        updateTab(type) { state ->
            state.copy(
                selectedGenre = genre,
                activeSearchQuery = searchQuery,
                items = emptyList(),
                receivedCount = 0,
                isLoadingInitial = true,
                isLoadingMore = false,
                hasMore = true,
                reachedItemCap = false,
                errorMessage = null,
                paginationErrorMessage = null,
            )
        }

        activeLoadJobs[type] = viewModelScope.launch {
            val result = catalogRepository.getCatalog(
                type = type,
                genre = if (searchQuery == null) genre?.slug else null,
                searchQuery = searchQuery,
                skip = 0,
            )
            when (result) {
                is CatalogResult.Success -> {
                    val page = result.data
                    val cappedItems = if (page.items.size > maxInMemoryItems) {
                        page.items.take(maxInMemoryItems)
                    } else {
                        page.items
                    }
                    val reachedCap = cappedItems.size >= maxInMemoryItems
                    val canLoadMore = page.hasMore && page.items.isNotEmpty() && !reachedCap
                    updateTab(type) { state ->
                        state.copy(
                            items = cappedItems,
                            receivedCount = page.receivedCount,
                            isLoadingInitial = false,
                            hasLoadedOnce = true,
                            hasMore = canLoadMore,
                            reachedItemCap = reachedCap,
                            errorMessage = null,
                            paginationErrorMessage = null,
                        )
                    }
                }

                is CatalogResult.Error -> {
                    updateTab(type) { state ->
                        state.copy(
                            isLoadingInitial = false,
                            hasLoadedOnce = true,
                            hasMore = false,
                            errorMessage = result.message,
                        )
                    }
                }
            }
        }
    }

    fun loadNextPage(type: CatalogMediaType) {
        val current = _uiState.value.stateFor(type)
        if (current.isLoadingInitial || current.isLoadingMore) return
        if (!current.hasMore || current.reachedItemCap) return

        // skip = total de ítems ya recibidos del servidor (sin asumir tamaño de página fijo)
        val skipOffset = current.receivedCount.coerceAtLeast(current.items.size)
        updateTab(type) { state ->
            state.copy(
                isLoadingMore = true,
                paginationErrorMessage = null,
            )
        }

        activeLoadJobs[type] = viewModelScope.launch {
            val result = catalogRepository.getCatalog(
                type = type,
                genre = if (current.activeSearchQuery == null) current.selectedGenre?.slug else null,
                searchQuery = current.activeSearchQuery,
                skip = skipOffset,
            )
            when (result) {
                is CatalogResult.Success -> {
                    val page = result.data
                    if (page.items.isEmpty()) {
                        updateTab(type) { state ->
                            state.copy(
                                isLoadingMore = false,
                                hasMore = false,
                                paginationErrorMessage = null,
                            )
                        }
                        return@launch
                    }

                    updateTab(type) { state ->
                        val existingIds = state.items.asSequence().map { it.id }.toHashSet()
                        val remainingSlots = (maxInMemoryItems - state.items.size).coerceAtLeast(0)
                        val newUniqueItems = page.items
                            .filter { existingIds.add(it.id) }
                            .take(remainingSlots)

                        // Nunca eliminamos ítems del inicio para preservar foco y scroll del D-Pad.
                        val combined = if (newUniqueItems.isEmpty()) {
                            state.items
                        } else {
                            state.items + newUniqueItems
                        }
                        val reachedCap = combined.size >= maxInMemoryItems
                        val hasMoreNext = page.hasMore && newUniqueItems.isNotEmpty() && !reachedCap

                        state.copy(
                            items = combined,
                            receivedCount = state.receivedCount + page.receivedCount,
                            isLoadingMore = false,
                            hasMore = hasMoreNext,
                            reachedItemCap = reachedCap,
                            paginationErrorMessage = null,
                        )
                    }
                }

                is CatalogResult.Error -> {
                    updateTab(type) { state ->
                        state.copy(
                            isLoadingMore = false,
                            paginationErrorMessage = result.message,
                        )
                    }
                }
            }
        }
    }

    private fun updateTab(
        type: CatalogMediaType,
        transform: (CatalogTabUiState) -> CatalogTabUiState,
    ) {
        _uiState.update { current ->
            when (type) {
                CatalogMediaType.MOVIE -> current.copy(movies = transform(current.movies))
                CatalogMediaType.SERIES -> current.copy(series = transform(current.series))
            }
        }
    }

    companion object {
        const val MAX_IN_MEMORY_ITEMS = 400
        private const val PREFETCH_THRESHOLD_ITEMS = 8

        fun provideFactory(
            catalogRepository: CatalogRepository,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(CatalogViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return CatalogViewModel(catalogRepository = catalogRepository) as T
            }
        }
    }
}
