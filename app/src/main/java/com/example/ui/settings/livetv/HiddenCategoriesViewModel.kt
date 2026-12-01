package com.example.ui.settings.livetv

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.IptvList
import com.example.data.repository.LiveTvRepository
import com.example.data.settings.AppSettings
import com.example.data.settings.LiveTvSettingsPolicy
import com.example.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class HiddenCategoryItem(
    val groupTitle: String,
    val channelCount: Int,
    val isVisible: Boolean,
    val categoryKey: String = groupTitle,
)

@Immutable
data class HiddenCategoriesUiState(
    val hasLoaded: Boolean = false,
    val defaultList: IptvList? = null,
    val categories: List<HiddenCategoryItem> = emptyList(),
) {
    val totalCount: Int
        get() = categories.size

    val visibleCount: Int
        get() = categories.count { it.isVisible }

    val hiddenCount: Int
        get() = categories.count { !it.isVisible }
}

@OptIn(ExperimentalCoroutinesApi::class)
class HiddenCategoriesViewModel(
    private val liveTvRepository: LiveTvRepository,
    private val settingsRepository: SettingsRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val listsFlow: StateFlow<List<IptvList>?> = liveTvRepository
        .observeIptvLists()
        .map<List<IptvList>, List<IptvList>?> { it }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = null,
        )

    private val settingsFlow: StateFlow<AppSettings> = settingsRepository
        .settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = AppSettings(),
        )

    private val defaultListFlow = combine(
        listsFlow,
        settingsFlow.map { it.defaultIptvListId }.distinctUntilChanged(),
    ) { lists, defaultListId ->
        LiveTvSettingsPolicy.resolveDefaultIptvList(
            lists = lists.orEmpty(),
            defaultListId = defaultListId,
        )
    }.distinctUntilChanged()

    // Consulta únicamente nombres de categorías y conteo de canales (nunca todos los canales).
    private val categoriesFlow = combine(
        defaultListFlow.map { it?.id }.distinctUntilChanged(),
        settingsFlow.map { it.groupByFirstCategory }.distinctUntilChanged(),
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

    val uiState: StateFlow<HiddenCategoriesUiState> = combine(
        listsFlow,
        defaultListFlow,
        categoriesFlow,
        settingsFlow,
    ) { rawLists, defaultList, rawCategories, settings ->
        val hiddenSet = if (defaultList != null) {
            settings.hiddenCategoriesFor(defaultList.id)
        } else {
            emptySet()
        }
        val items = rawCategories.map { cat ->
            HiddenCategoryItem(
                groupTitle = cat.groupTitle,
                channelCount = cat.channelCount,
                isVisible = !LiveTvSettingsPolicy.isCategoryHidden(
                    category = cat,
                    hiddenCategories = hiddenSet,
                    groupByFirstCategory = settings.groupByFirstCategory,
                ),
                categoryKey = cat.categoryKey,
            )
        }
        HiddenCategoriesUiState(
            hasLoaded = rawLists != null,
            defaultList = defaultList,
            categories = items,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HiddenCategoriesUiState(),
    )

    fun setCategoryVisible(groupTitle: String, visible: Boolean) {
        val listId = uiState.value.defaultList?.id ?: return
        val groupByFirst = settingsFlow.value.groupByFirstCategory
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.setCategoryHidden(
                listId = listId,
                categoryName = groupTitle,
                hidden = !visible,
                groupByFirstCategory = groupByFirst,
            )
        }
    }

    fun showAllCategories() {
        val listId = uiState.value.defaultList?.id ?: return
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.showAllCategories(listId)
        }
    }

    companion object {
        fun provideFactory(
            liveTvRepository: LiveTvRepository,
            settingsRepository: SettingsRepository,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(HiddenCategoriesViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return HiddenCategoriesViewModel(
                    liveTvRepository = liveTvRepository,
                    settingsRepository = settingsRepository,
                ) as T
            }
        }
    }
}
