package com.example.ui.settings.addons

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.Addon
import com.example.data.repository.AddAddonOutcome
import com.example.data.repository.SourcesRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class AddonsUiState(
    val urlInput: String = "",
    val addons: List<Addon> = emptyList(),
    val isValidating: Boolean = false,
    val errorMessage: String? = null,
    val successMessage: String? = null,
    val feedbackTick: Int = 0,
    val focusInputTick: Int = 0,
)

private data class AddonsFormState(
    val urlInput: String = "",
    val isValidating: Boolean = false,
    val errorMessage: String? = null,
    val successMessage: String? = null,
    val feedbackTick: Int = 0,
    val focusInputTick: Int = 0,
)

class AddonsViewModel(
    private val sourcesRepository: SourcesRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val formState = MutableStateFlow(AddonsFormState())

    val uiState: StateFlow<AddonsUiState> = combine(
        sourcesRepository.observeAddons(),
        formState,
    ) { addons, form ->
        AddonsUiState(
            urlInput = form.urlInput,
            addons = addons,
            isValidating = form.isValidating,
            errorMessage = form.errorMessage,
            successMessage = form.successMessage,
            feedbackTick = form.feedbackTick,
            focusInputTick = form.focusInputTick,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AddonsUiState(),
    )

    fun onUrlInputChanged(value: String) {
        formState.update { state ->
            state.copy(
                urlInput = value,
                errorMessage = null,
            )
        }
    }

    fun submitAddon() {
        val current = formState.value
        if (current.isValidating) return

        val rawUrl = current.urlInput
        formState.update { state ->
            state.copy(
                isValidating = true,
                errorMessage = null,
                successMessage = null,
            )
        }

        viewModelScope.launch(ioDispatcher) {
            when (val outcome = sourcesRepository.addAddonFromUrl(rawUrl)) {
                is AddAddonOutcome.Added -> {
                    formState.update { state ->
                        state.copy(
                            urlInput = "",
                            isValidating = false,
                            errorMessage = null,
                            successMessage = "Addon añadido: ${outcome.addon.name}",
                            feedbackTick = state.feedbackTick + 1,
                            focusInputTick = state.focusInputTick + 1,
                        )
                    }
                }

                is AddAddonOutcome.Error -> {
                    formState.update { state ->
                        state.copy(
                            isValidating = false,
                            errorMessage = outcome.message,
                        )
                    }
                }
            }
        }
    }

    fun setAddonEnabled(addonId: Long, enabled: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            sourcesRepository.setAddonEnabled(addonId = addonId, enabled = enabled)
        }
    }

    fun deleteAddon(addon: Addon) {
        viewModelScope.launch(ioDispatcher) {
            sourcesRepository.deleteAddon(addon)
            formState.update { state ->
                state.copy(
                    successMessage = "Addon eliminado",
                    feedbackTick = state.feedbackTick + 1,
                )
            }
        }
    }

    fun dismissSuccessMessage() {
        formState.update { it.copy(successMessage = null) }
    }

    companion object {
        fun provideFactory(
            sourcesRepository: SourcesRepository,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(AddonsViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return AddonsViewModel(sourcesRepository = sourcesRepository) as T
            }
        }
    }
}
