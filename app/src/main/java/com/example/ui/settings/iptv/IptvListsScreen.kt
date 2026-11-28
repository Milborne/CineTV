package com.example.ui.settings.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.CineTvApplication
import com.example.R
import com.example.data.addons.StremioAddonValidator
import com.example.data.local.AppDatabase
import com.example.data.local.entity.IptvList
import com.example.data.repository.SourcesRepository
import com.example.ui.settings.ConfirmDeleteDialog
import com.example.ui.settings.InlineErrorNotice
import com.example.ui.settings.SettingsSubScreenHeaderBar
import com.example.ui.settings.SubScreenEmptyState
import com.example.ui.settings.SubScreenFeedbackBanner
import com.example.ui.settings.TvActionButton
import com.example.ui.settings.TvButtonTone
import com.example.ui.settings.TvOutlinedInputField
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding
import kotlinx.coroutines.delay

private const val IPTV_FEEDBACK_DURATION_MS = 2_600L

@Composable
fun IptvListsScreen(
    onBack: () -> Unit,
    viewModel: IptvListsViewModel = rememberIptvListsViewModel(),
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val extendedColors = LocalCineTvColors.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    val backgroundColor = MaterialTheme.colorScheme.background
    val backgroundBrush = remember(extendedColors.gradientTop, backgroundColor) {
        Brush.verticalGradient(
            colors = listOf(
                extendedColors.gradientTop,
                backgroundColor,
            ),
        )
    }

    val nameFieldFocusRequester = remember { FocusRequester() }
    val urlFieldFocusRequester = remember { FocusRequester() }
    val submitButtonFocusRequester = remember { FocusRequester() }
    var pendingDeleteList by remember { mutableStateOf<IptvList?>(null) }
    var restoreFocusAfterDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        nameFieldFocusRequester.requestFocus()
    }

    // Tras añadir, guardar o pulsar Editar, desplazar arriba y mover foco al campo Nombre.
    LaunchedEffect(uiState.focusNameTick) {
        if (uiState.focusNameTick > 0) {
            keyboardController?.hide()
            listState.animateScrollToItem(0)
            nameFieldFocusRequester.requestFocus()
        }
    }

    LaunchedEffect(pendingDeleteList) {
        if (pendingDeleteList == null && restoreFocusAfterDialog) {
            restoreFocusAfterDialog = false
            nameFieldFocusRequester.requestFocus()
        }
    }

    LaunchedEffect(uiState.feedbackTick) {
        if (uiState.successMessage != null) {
            delay(IPTV_FEEDBACK_DURATION_MS)
            viewModel.dismissSuccessMessage()
        }
    }

    BackHandler {
        if (pendingDeleteList != null) {
            pendingDeleteList = null
        } else {
            keyboardController?.hide()
            onBack()
        }
    }

    val isTelevision = rememberIsTelevisionDevice()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(brush = backgroundBrush)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .tvOverscanSafePadding(isTelevision)
            .testTag("iptv_lists_screen"),
    ) {
        val isWideLayout = maxWidth >= 600.dp

        Column(modifier = Modifier.fillMaxSize()) {
            SettingsSubScreenHeaderBar(
                title = stringResource(R.string.iptv_screen_title),
                dpadHint = stringResource(R.string.iptv_dpad_hint),
                isWideLayout = isWideLayout,
                onBackClick = {
                    keyboardController?.hide()
                    onBack()
                },
                backButtonTestTag = "iptv_back_button",
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 820.dp)
                        .testTag("iptv_list"),
                    contentPadding = PaddingValues(
                        horizontal = if (isWideLayout) 32.dp else 16.dp,
                        vertical = 20.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item(key = "iptv_form") {
                        IptvInputCard(
                            nameInput = uiState.nameInput,
                            urlInput = uiState.urlInput,
                            isEditing = uiState.isEditing,
                            isSaving = uiState.isSaving,
                            errorMessage = uiState.errorMessage,
                            isWideLayout = isWideLayout,
                            nameFieldFocusRequester = nameFieldFocusRequester,
                            urlFieldFocusRequester = urlFieldFocusRequester,
                            submitButtonFocusRequester = submitButtonFocusRequester,
                            onNameInputChanged = viewModel::onNameInputChanged,
                            onUrlInputChanged = viewModel::onUrlInputChanged,
                            onSubmit = {
                                keyboardController?.hide()
                                viewModel.submitList()
                            },
                            onCancelEdit = {
                                keyboardController?.hide()
                                viewModel.cancelEditing()
                            },
                        )
                    }

                    item(key = "iptv_list_title") {
                        Row(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.LiveTv,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(R.string.iptv_list_header, uiState.lists.size),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    if (uiState.lists.isEmpty()) {
                        item(key = "iptv_empty") {
                            SubScreenEmptyState(
                                icon = Icons.Filled.LiveTv,
                                title = stringResource(R.string.iptv_empty_title),
                                subtitle = stringResource(R.string.iptv_empty_subtitle),
                                testTag = "iptv_empty_state",
                            )
                        }
                    } else {
                        items(
                            items = uiState.lists,
                            key = { item -> item.id },
                        ) { item ->
                            IptvListItemCard(
                                item = item,
                                isBeingEdited = uiState.editingListId == item.id,
                                isWideLayout = isWideLayout,
                                onEdit = { viewModel.startEditing(item) },
                                onRequestDelete = {
                                    restoreFocusAfterDialog = true
                                    pendingDeleteList = item
                                },
                            )
                        }
                    }

                    item(key = "bottom_spacer") {
                        Spacer(modifier = Modifier.height(44.dp))
                    }
                }

                val feedback = uiState.successMessage
                androidx.compose.animation.AnimatedVisibility(
                    visible = feedback != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp, start = 20.dp, end = 20.dp),
                ) {
                    if (feedback != null) {
                        SubScreenFeedbackBanner(
                            message = feedback,
                            testTag = "iptv_feedback_banner",
                        )
                    }
                }
            }
        }
    }

    val listToDelete = pendingDeleteList
    if (listToDelete != null) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.iptv_delete_dialog_title),
            message = stringResource(R.string.iptv_delete_dialog_message, listToDelete.name),
            onConfirm = {
                viewModel.deleteList(listToDelete)
                pendingDeleteList = null
            },
            onDismiss = {
                pendingDeleteList = null
            },
            dialogTestTag = "iptv_delete_dialog",
        )
    }
}

@Composable
private fun IptvInputCard(
    nameInput: String,
    urlInput: String,
    isEditing: Boolean,
    isSaving: Boolean,
    errorMessage: String?,
    isWideLayout: Boolean,
    nameFieldFocusRequester: FocusRequester,
    urlFieldFocusRequester: FocusRequester,
    submitButtonFocusRequester: FocusRequester,
    onNameInputChanged: (String) -> Unit,
    onUrlInputChanged: (String) -> Unit,
    onSubmit: () -> Unit,
    onCancelEdit: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val cardShape = RoundedCornerShape(14.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(
                width = if (isEditing) 1.5.dp else 1.dp,
                color = if (isEditing) extendedColors.focusRing.copy(alpha = 0.6f) else extendedColors.divider,
                shape = cardShape,
            )
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(
                    if (isEditing) R.string.iptv_form_title_edit else R.string.iptv_form_title_add,
                ),
                style = MaterialTheme.typography.titleMedium,
                color = if (isEditing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.iptv_form_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (isWideLayout) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TvOutlinedInputField(
                    value = nameInput,
                    onValueChange = onNameInputChanged,
                    label = stringResource(R.string.iptv_name_label),
                    placeholder = stringResource(R.string.iptv_name_placeholder),
                    testTag = "iptv_name_input",
                    focusRequester = nameFieldFocusRequester,
                    enabled = !isSaving,
                    isError = errorMessage != null && nameInput.isBlank(),
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                    onImeAction = { urlFieldFocusRequester.requestFocus() },
                    modifier = Modifier.weight(0.42f),
                )

                TvOutlinedInputField(
                    value = urlInput,
                    onValueChange = onUrlInputChanged,
                    label = stringResource(R.string.iptv_url_label),
                    placeholder = stringResource(R.string.iptv_url_placeholder),
                    testTag = "iptv_url_input",
                    focusRequester = urlFieldFocusRequester,
                    enabled = !isSaving,
                    isError = errorMessage != null && nameInput.isNotBlank(),
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                    onImeAction = { submitButtonFocusRequester.requestFocus() },
                    modifier = Modifier.weight(0.58f),
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TvOutlinedInputField(
                    value = nameInput,
                    onValueChange = onNameInputChanged,
                    label = stringResource(R.string.iptv_name_label),
                    placeholder = stringResource(R.string.iptv_name_placeholder),
                    testTag = "iptv_name_input",
                    focusRequester = nameFieldFocusRequester,
                    enabled = !isSaving,
                    isError = errorMessage != null && nameInput.isBlank(),
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                    onImeAction = { urlFieldFocusRequester.requestFocus() },
                )

                TvOutlinedInputField(
                    value = urlInput,
                    onValueChange = onUrlInputChanged,
                    label = stringResource(R.string.iptv_url_label),
                    placeholder = stringResource(R.string.iptv_url_placeholder),
                    testTag = "iptv_url_input",
                    focusRequester = urlFieldFocusRequester,
                    enabled = !isSaving,
                    isError = errorMessage != null && nameInput.isNotBlank(),
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                    onImeAction = { submitButtonFocusRequester.requestFocus() },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isEditing) {
                TvActionButton(
                    label = stringResource(R.string.iptv_cancel_edit_button),
                    onClick = onCancelEdit,
                    testTag = "iptv_cancel_edit_button",
                    tone = TvButtonTone.SECONDARY,
                    icon = Icons.Filled.Close,
                    enabled = !isSaving,
                )
            }

            TvActionButton(
                label = stringResource(
                    if (isEditing) R.string.iptv_save_button else R.string.iptv_add_button,
                ),
                onClick = onSubmit,
                testTag = "iptv_submit_button",
                tone = TvButtonTone.PRIMARY,
                icon = if (isEditing) Icons.Filled.Save else Icons.Filled.Add,
                enabled = !isSaving,
                isLoading = isSaving,
                focusRequester = submitButtonFocusRequester,
            )
        }

        if (errorMessage != null) {
            InlineErrorNotice(
                message = errorMessage,
                testTag = "iptv_error_notice",
            )
        }
    }
}

@Composable
private fun IptvListItemCard(
    item: IptvList,
    isBeingEdited: Boolean,
    isWideLayout: Boolean,
    onEdit: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val cardShape = RoundedCornerShape(14.dp)
    val shortenedUrl = remember(item.url) {
        StremioAddonValidator.shortenUrlForDisplay(item.url)
    }

    val infoContent: @Composable (Modifier) -> Unit = { infoModifier ->
        Column(
            modifier = infoModifier,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.titleMedium,
                color = if (isBeingEdited) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = shortenedUrl,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    val actionsContent: @Composable () -> Unit = {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TvActionButton(
                label = stringResource(R.string.iptv_edit_button),
                onClick = onEdit,
                testTag = "iptv_edit_${item.id}",
                tone = TvButtonTone.SECONDARY,
                icon = Icons.Filled.Edit,
                contentDescription = stringResource(R.string.cd_iptv_edit, item.name),
            )

            TvActionButton(
                label = stringResource(R.string.iptv_delete_button),
                onClick = onRequestDelete,
                testTag = "iptv_delete_${item.id}",
                tone = TvButtonTone.DANGER,
                icon = Icons.Filled.DeleteOutline,
                contentDescription = stringResource(R.string.cd_iptv_delete, item.name),
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("iptv_item_${item.id}")
            .clip(cardShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(
                width = if (isBeingEdited) 1.5.dp else 1.dp,
                color = if (isBeingEdited) extendedColors.focusRing.copy(alpha = 0.65f) else extendedColors.divider,
                shape = cardShape,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        if (isWideLayout) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                infoContent(Modifier.weight(1f))
                actionsContent()
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                infoContent(Modifier.fillMaxWidth())
                actionsContent()
            }
        }
    }
}

@Composable
private fun rememberIptvListsViewModel(): IptvListsViewModel {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val factory = remember(appContext) {
        val repository = (appContext as? CineTvApplication)?.sourcesRepository
            ?: AppDatabase.getInstance(appContext).let { db ->
                SourcesRepository(
                    addonDao = db.addonDao(),
                    iptvListDao = db.iptvListDao(),
                    settingsRepository = com.example.data.settings.SettingsRepository.create(appContext),
                )
            }
        IptvListsViewModel.provideFactory(sourcesRepository = repository)
    }
    return viewModel(factory = factory)
}
