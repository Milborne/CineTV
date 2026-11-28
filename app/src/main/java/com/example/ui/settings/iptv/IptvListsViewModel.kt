package com.example.ui.settings.iptv

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.IptvList
import com.example.data.repository.SaveIptvOutcome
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
data class IptvListsUiState(
    val nameInput: String = "",
    val urlInput: String = "",
    val editingListId: Long? = null,
    val lists: List<IptvList> = emptyList(),
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
    val successMessage: String? = null,
    val feedbackTick: Int = 0,
    val focusNameTick: Int = 0,
) {
    val isEditing: Boolean get() = editingListId != null
}

private data class IptvFormState(
    val nameInput: String = "",
    val urlInput: String = "",
    val editingListId: Long? = null,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
    val successMessage: String? = null,
    val feedbackTick: Int = 0,
    val focusNameTick: Int = 0,
)

class IptvListsViewModel(
    private val sourcesRepository: SourcesRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val formState = MutableStateFlow(IptvFormState())

    val uiState: StateFlow<IptvListsUiState> = combine(
        sourcesRepository.observeIptvLists(),
        formState,
    ) { lists, form ->
        IptvListsUiState(
            nameInput = form.nameInput,
            urlInput = form.urlInput,
            editingListId = form.editingListId,
            lists = lists,
            isSaving = form.isSaving,
            errorMessage = form.errorMessage,
            successMessage = form.successMessage,
            feedbackTick = form.feedbackTick,
            focusNameTick = form.focusNameTick,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = IptvListsUiState(),
    )

    fun onNameInputChanged(value: String) {
        formState.update { it.copy(nameInput = value, errorMessage = null) }
    }

    fun onUrlInputChanged(value: String) {
        formState.update { it.copy(urlInput = value, errorMessage = null) }
    }

    fun startEditing(item: IptvList) {
        formState.update { state ->
            state.copy(
                nameInput = item.name,
                urlInput = item.url,
                editingListId = item.id,
                errorMessage = null,
                focusNameTick = state.focusNameTick + 1,
            )
        }
    }

    fun cancelEditing() {
        formState.update { state ->
            state.copy(
                nameInput = "",
                urlInput = "",
                editingListId = null,
                errorMessage = null,
                focusNameTick = state.focusNameTick + 1,
            )
        }
    }

    fun submitList() {
        val current = formState.value
        if (current.isSaving) return

        formState.update {
            it.copy(
                isSaving = true,
                errorMessage = null,
                successMessage = null,
            )
        }

        viewModelScope.launch(ioDispatcher) {
            val outcome = sourcesRepository.saveIptvList(
                nameInput = current.nameInput,
                urlInput = current.urlInput,
                editingId = current.editingListId,
            )
            when (outcome) {
                is SaveIptvOutcome.Saved -> {
                    val feedback = if (outcome.wasEdit) {
                        "Lista actualizada: ${outcome.iptvList.name}"
                    } else {
                        "Lista añadida: ${outcome.iptvList.name}"
                    }
                    formState.update { state ->
                        state.copy(
                            nameInput = "",
                            urlInput = "",
                            editingListId = null,
                            isSaving = false,
                            errorMessage = null,
                            successMessage = feedback,
                            feedbackTick = state.feedbackTick + 1,
                            focusNameTick = state.focusNameTick + 1,
                        )
                    }
                }

                is SaveIptvOutcome.Error -> {
                    formState.update { state ->
                        state.copy(
                            isSaving = false,
                            errorMessage = outcome.message,
                        )
                    }
                }
            }
        }
    }

    fun deleteList(item: IptvList) {
        viewModelScope.launch(ioDispatcher) {
            sourcesRepository.deleteIptvList(item)
            formState.update { state ->
                val wasEditingDeleted = state.editingListId == item.id
                state.copy(
                    nameInput = if (wasEditingDeleted) "" else state.nameInput,
                    urlInput = if (wasEditingDeleted) "" else state.urlInput,
                    editingListId = if (wasEditingDeleted) null else state.editingListId,
                    successMessage = "Lista IPTV eliminada",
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
                require(modelClass.isAssignableFrom(IptvListsViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return IptvListsViewModel(sourcesRepository = sourcesRepository) as T
            }
        }
    }
}
