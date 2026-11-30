package com.example.ui.streams

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.player.DeviceVideoCapabilitiesProvider
import com.example.data.player.DeviceVideoCapabilityProfile
import com.example.data.player.SourceCompatibilityEvaluator
import com.example.data.settings.PreferredQuality
import com.example.data.settings.SettingsRepository
import com.example.data.streams.AddonQueryStatus
import com.example.data.streams.StreamLanguage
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class ActiveAddonOption(
    val id: Long,
    val name: String,
)

@Immutable
data class LanguageFilterOption(
    val language: StreamLanguage,
    val count: Int,
)

@Immutable
data class StreamSourcesUiState(
    val target: StreamTarget,
    val preferredQuality: PreferredQuality = PreferredQuality.AUTO,
    val torrentWifiOnly: Boolean = true,
    val hasEnabledAddons: Boolean = true,
    val hasEligibleStreamAddons: Boolean = true,
    val allAddonsExcluded: Boolean = false,
    val activeAddons: List<ActiveAddonOption> = emptyList(),
    val excludedAddonIds: Set<Long> = emptySet(),
    val addonStatuses: List<AddonQueryStatus> = emptyList(),
    val selectedAddonId: Long? = null,
    val selectedLanguage: StreamLanguage? = null,
    val availableLanguages: List<LanguageFilterOption> = emptyList(),
    val sources: List<StreamSource> = emptyList(),
    val totalUnfilteredCount: Int = 0,
    val isLoading: Boolean = true,
) {
    val hasActiveFilters: Boolean
        get() = selectedAddonId != null || selectedLanguage != null
}

private data class SourcesFilterSelection(
    val selectedAddonId: Long? = null,
    val selectedLanguage: StreamLanguage? = null,
)

private data class SortedResolutionSnapshot(
    val resolution: StreamResolutionState,
    val preferredQuality: PreferredQuality,
    val torrentWifiOnly: Boolean,
    val excludedAddonIds: Set<Long>,
    val sortedSources: List<StreamSource>,
)

class StreamSourcesViewModel(
    private val target: StreamTarget,
    private val streamRepository: StreamRepository,
    private val settingsRepository: SettingsRepository,
    videoCapabilityProfileProvider: () -> DeviceVideoCapabilityProfile = {
        DeviceVideoCapabilitiesProvider.getProfile()
    },
) : ViewModel() {

    // Calculado una sola vez (cacheado globalmente) y nunca por fila.
    private val deviceVideoProfile: DeviceVideoCapabilityProfile by lazy(LazyThreadSafetyMode.NONE) {
        videoCapabilityProfileProvider()
    }

    private val resolutionState = MutableStateFlow(StreamResolutionState(isLoading = true))
    private val filterSelection = MutableStateFlow(SourcesFilterSelection())
    private var resolveJob: Job? = null

    private val activeAddonsFlow = streamRepository.observeEnabledAddons()
        .map { addons -> addons.map { ActiveAddonOption(id = it.id, name = it.name) } }
        .distinctUntilChanged()

    /**
     * Ordena las fuentes únicamente cuando cambian los resultados resueltos o la calidad preferida,
     * evitando reordenar ni duplicar la lista completa al cambiar filtros de addon/idioma.
     */
    private val sortedResolutionFlow = combine(
        resolutionState,
        settingsRepository.settingsFlow,
        DeviceVideoCapabilitiesProvider.runtimeFailureRevision,
    ) { resolution, settings, _ ->
        val annotated = SourceCompatibilityEvaluator.applyToSources(
            sources = resolution.sources,
            profile = deviceVideoProfile,
        )
        SortedResolutionSnapshot(
            resolution = resolution,
            preferredQuality = settings.preferredQuality,
            torrentWifiOnly = settings.torrentWifiOnly,
            excludedAddonIds = settings.excludedStreamAddonIds,
            sortedSources = StreamSourceParser.sortSources(
                sources = annotated,
                preferredQuality = settings.preferredQuality,
            ),
        )
    }

    val uiState: StateFlow<StreamSourcesUiState> = combine(
        sortedResolutionFlow,
        activeAddonsFlow,
        filterSelection,
    ) { snapshot, activeAddons, filters ->
        val allSorted = snapshot.sortedSources
        val validAddonFilter = filters.selectedAddonId?.takeIf { selectedId ->
            snapshot.resolution.addonStatuses.any { it.addonId == selectedId }
        }

        // Vista por addon sin clonar si no hay filtro de addon activo.
        val addonScoped = if (validAddonFilter == null) {
            allSorted
        } else {
            allSorted.filter { it.addonId == validAddonFilter }
        }

        // Recuento de idiomas en una sola pasada con arreglo primitivo (sin cajas ni mapas).
        val languageCounts = computeLanguageCounts(addonScoped)
        val validLanguageFilter = filters.selectedLanguage?.takeIf { lang ->
            languageCounts.any { it.language == lang }
        }

        val visibleSources = if (validLanguageFilter == null) {
            addonScoped
        } else {
            addonScoped.filter { validLanguageFilter in it.languages }
        }

        StreamSourcesUiState(
            target = target,
            preferredQuality = snapshot.preferredQuality,
            torrentWifiOnly = snapshot.torrentWifiOnly,
            hasEnabledAddons = snapshot.resolution.hasEnabledAddons,
            hasEligibleStreamAddons = snapshot.resolution.hasEligibleStreamAddons,
            allAddonsExcluded = snapshot.resolution.allAddonsExcluded,
            activeAddons = activeAddons,
            excludedAddonIds = snapshot.excludedAddonIds,
            addonStatuses = snapshot.resolution.addonStatuses,
            selectedAddonId = validAddonFilter,
            selectedLanguage = validLanguageFilter,
            availableLanguages = languageCounts,
            sources = visibleSources,
            totalUnfilteredCount = allSorted.size,
            isLoading = snapshot.resolution.isLoading,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = StreamSourcesUiState(target = target),
    )

    init {
        viewModelScope.launch {
            val initialExcluded = settingsRepository.getCurrentSettings().excludedStreamAddonIds
            loadSources(forceRefresh = false, excludedAddonIds = initialExcluded)
        }
    }

    fun selectAddonFilter(addonId: Long?) {
        val current = filterSelection.value
        val nextAddonId = if (addonId != null && current.selectedAddonId == addonId) null else addonId
        filterSelection.value = current.copy(selectedAddonId = nextAddonId)
    }

    fun selectLanguageFilter(language: StreamLanguage?) {
        val current = filterSelection.value
        val nextLang = if (language != null && current.selectedLanguage == language) null else language
        filterSelection.value = current.copy(selectedLanguage = nextLang)
    }

    fun clearFilters() {
        filterSelection.value = SourcesFilterSelection()
    }

    /**
     * Guarda en DataStore los addons desmarcados del diálogo "Buscar en…" y vuelve a consultar
     * únicamente los addons seleccionados.
     */
    fun applyQueriedAddons(selectedAddonIds: Set<Long>) {
        viewModelScope.launch {
            val currentActiveIds = uiState.value.activeAddons.map { it.id }.toSet()
            val excludedIds = currentActiveIds - selectedAddonIds
            settingsRepository.setExcludedStreamAddonIds(excludedIds)
            val currentFilter = filterSelection.value
            if (currentFilter.selectedAddonId != null && currentFilter.selectedAddonId in excludedIds) {
                filterSelection.value = currentFilter.copy(selectedAddonId = null)
            }
            loadSources(forceRefresh = true, excludedAddonIds = excludedIds)
        }
    }

    fun retry() {
        viewModelScope.launch {
            val excluded = settingsRepository.getCurrentSettings().excludedStreamAddonIds
            loadSources(forceRefresh = true, excludedAddonIds = excluded)
        }
    }

    fun refreshAfterAddonsChange() {
        viewModelScope.launch {
            val excluded = settingsRepository.getCurrentSettings().excludedStreamAddonIds
            loadSources(forceRefresh = true, excludedAddonIds = excluded)
        }
    }

    private fun loadSources(
        forceRefresh: Boolean,
        excludedAddonIds: Set<Long>,
    ) {
        resolveJob?.cancel()
        resolutionState.value = StreamResolutionState(
            hasEnabledAddons = true,
            hasEligibleStreamAddons = true,
            allAddonsExcluded = false,
            addonStatuses = emptyList(),
            sources = emptyList(),
            isLoading = true,
        )
        resolveJob = viewModelScope.launch {
            streamRepository.resolveStreams(
                target = target,
                forceRefresh = forceRefresh,
                excludedAddonIds = excludedAddonIds,
            ).collect { nextState ->
                resolutionState.value = nextState
            }
        }
    }

    companion object {
        internal fun computeLanguageCounts(sources: List<StreamSource>): List<LanguageFilterOption> {
            if (sources.isEmpty()) return emptyList()
            val entries = StreamLanguage.entries
            val counts = IntArray(entries.size)
            for (source in sources) {
                for (lang in source.languages) {
                    counts[lang.ordinal]++
                }
            }
            val result = ArrayList<LanguageFilterOption>(entries.size)
            for (lang in entries) {
                val count = counts[lang.ordinal]
                if (count > 0) {
                    result.add(LanguageFilterOption(language = lang, count = count))
                }
            }
            return result
        }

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
