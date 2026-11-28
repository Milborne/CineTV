package com.example.ui.settings.addons

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.example.data.local.entity.Addon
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

private const val FEEDBACK_TOAST_DURATION_MS = 2_600L

@Composable
fun AddonsManagementScreen(
    onBack: () -> Unit,
    viewModel: AddonsViewModel = rememberAddonsViewModel(),
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val extendedColors = LocalCineTvColors.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val backgroundColor = MaterialTheme.colorScheme.background
    val backgroundBrush = remember(extendedColors.gradientTop, backgroundColor) {
        Brush.verticalGradient(
            colors = listOf(
                extendedColors.gradientTop,
                backgroundColor,
            ),
        )
    }

    val urlFieldFocusRequester = remember { FocusRequester() }
    val addButtonFocusRequester = remember { FocusRequester() }
    var pendingDeleteAddon by remember { mutableStateOf<Addon?>(null) }
    var restoreFocusAfterDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        urlFieldFocusRequester.requestFocus()
    }

    // Tras añadir un addon, ocultar teclado y devolver foco a un punto predecible (campo de URL).
    LaunchedEffect(uiState.focusInputTick) {
        if (uiState.focusInputTick > 0) {
            keyboardController?.hide()
            urlFieldFocusRequester.requestFocus()
        }
    }

    // Al cerrar el diálogo de confirmación, devolver foco de forma segura.
    LaunchedEffect(pendingDeleteAddon) {
        if (pendingDeleteAddon == null && restoreFocusAfterDialog) {
            restoreFocusAfterDialog = false
            urlFieldFocusRequester.requestFocus()
        }
    }

    LaunchedEffect(uiState.feedbackTick) {
        if (uiState.successMessage != null) {
            delay(FEEDBACK_TOAST_DURATION_MS)
            viewModel.dismissSuccessMessage()
        }
    }

    BackHandler {
        if (pendingDeleteAddon != null) {
            pendingDeleteAddon = null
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
            .testTag("addons_management_screen"),
    ) {
        val isWideLayout = maxWidth >= 600.dp

        Column(modifier = Modifier.fillMaxSize()) {
            SettingsSubScreenHeaderBar(
                title = stringResource(R.string.addons_screen_title),
                dpadHint = stringResource(R.string.addons_dpad_hint),
                isWideLayout = isWideLayout,
                onBackClick = {
                    keyboardController?.hide()
                    onBack()
                },
                backButtonTestTag = "addons_back_button",
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 820.dp)
                        .testTag("addons_list"),
                    contentPadding = PaddingValues(
                        horizontal = if (isWideLayout) 32.dp else 16.dp,
                        vertical = 20.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item(key = "addon_form") {
                        AddonInputCard(
                            urlInput = uiState.urlInput,
                            isValidating = uiState.isValidating,
                            errorMessage = uiState.errorMessage,
                            isWideLayout = isWideLayout,
                            urlFieldFocusRequester = urlFieldFocusRequester,
                            addButtonFocusRequester = addButtonFocusRequester,
                            onUrlInputChanged = viewModel::onUrlInputChanged,
                            onSubmit = {
                                keyboardController?.hide()
                                viewModel.submitAddon()
                            },
                        )
                    }

                    item(key = "addons_list_title") {
                        Row(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Extension,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(R.string.addons_list_header, uiState.addons.size),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    if (uiState.addons.isEmpty()) {
                        item(key = "addons_empty") {
                            SubScreenEmptyState(
                                icon = Icons.Filled.Extension,
                                title = stringResource(R.string.addons_empty_title),
                                subtitle = stringResource(R.string.addons_empty_subtitle),
                                testTag = "addons_empty_state",
                            )
                        }
                    } else {
                        items(
                            items = uiState.addons,
                            key = { addon -> addon.id },
                        ) { addon ->
                            AddonItemCard(
                                addon = addon,
                                isWideLayout = isWideLayout,
                                onToggleEnabled = { enabled ->
                                    viewModel.setAddonEnabled(addon.id, enabled)
                                },
                                onRequestDelete = {
                                    restoreFocusAfterDialog = true
                                    pendingDeleteAddon = addon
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
                            testTag = "addons_feedback_banner",
                        )
                    }
                }
            }
        }
    }

    val addonToDelete = pendingDeleteAddon
    if (addonToDelete != null) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.addons_delete_dialog_title),
            message = stringResource(R.string.addons_delete_dialog_message, addonToDelete.name),
            onConfirm = {
                viewModel.deleteAddon(addonToDelete)
                pendingDeleteAddon = null
            },
            onDismiss = {
                pendingDeleteAddon = null
            },
            dialogTestTag = "addons_delete_dialog",
        )
    }
}

@Composable
private fun AddonInputCard(
    urlInput: String,
    isValidating: Boolean,
    errorMessage: String?,
    isWideLayout: Boolean,
    urlFieldFocusRequester: FocusRequester,
    addButtonFocusRequester: FocusRequester,
    onUrlInputChanged: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val cardShape = RoundedCornerShape(14.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, extendedColors.divider, cardShape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.addons_form_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.addons_form_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val addButtonLabel = if (isValidating) {
            stringResource(R.string.addons_validating_button)
        } else {
            stringResource(R.string.addons_add_button)
        }

        if (isWideLayout) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TvOutlinedInputField(
                    value = urlInput,
                    onValueChange = onUrlInputChanged,
                    label = stringResource(R.string.addons_url_label),
                    placeholder = stringResource(R.string.addons_url_placeholder),
                    testTag = "addons_url_input",
                    focusRequester = urlFieldFocusRequester,
                    enabled = !isValidating,
                    isError = errorMessage != null,
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                    onImeAction = { addButtonFocusRequester.requestFocus() },
                    modifier = Modifier.weight(1f),
                )

                TvActionButton(
                    label = addButtonLabel,
                    onClick = onSubmit,
                    testTag = "addons_add_button",
                    tone = TvButtonTone.PRIMARY,
                    icon = Icons.Filled.Add,
                    enabled = !isValidating,
                    isLoading = isValidating,
                    focusRequester = addButtonFocusRequester,
                    modifier = Modifier.heightIn(min = 58.dp),
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TvOutlinedInputField(
                    value = urlInput,
                    onValueChange = onUrlInputChanged,
                    label = stringResource(R.string.addons_url_label),
                    placeholder = stringResource(R.string.addons_url_placeholder),
                    testTag = "addons_url_input",
                    focusRequester = urlFieldFocusRequester,
                    enabled = !isValidating,
                    isError = errorMessage != null,
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                    onImeAction = { addButtonFocusRequester.requestFocus() },
                )

                TvActionButton(
                    label = addButtonLabel,
                    onClick = onSubmit,
                    testTag = "addons_add_button",
                    tone = TvButtonTone.PRIMARY,
                    icon = Icons.Filled.Add,
                    enabled = !isValidating,
                    isLoading = isValidating,
                    focusRequester = addButtonFocusRequester,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (errorMessage != null) {
            InlineErrorNotice(
                message = errorMessage,
                testTag = "addons_error_notice",
            )
        }
    }
}

@Composable
private fun AddonItemCard(
    addon: Addon,
    isWideLayout: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onRequestDelete: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val cardShape = RoundedCornerShape(14.dp)
    val shortenedUrl = remember(addon.url) {
        StremioAddonValidator.shortenUrlForDisplay(addon.url)
    }

    val controlsContent: @Composable () -> Unit = {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AddonEnableSwitchControl(
                addon = addon,
                onToggleEnabled = onToggleEnabled,
            )

            TvActionButton(
                label = stringResource(R.string.addons_delete_button),
                onClick = onRequestDelete,
                testTag = "addon_delete_${addon.id}",
                tone = TvButtonTone.DANGER,
                icon = Icons.Filled.DeleteOutline,
                contentDescription = stringResource(R.string.cd_addon_delete, addon.name),
            )
        }
    }

    val infoContent: @Composable (Modifier) -> Unit = { infoModifier ->
        Column(
            modifier = infoModifier,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = addon.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (addon.enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(extendedColors.tabSelectedContainer)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                            shape = RoundedCornerShape(6.dp),
                        )
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "v${addon.version}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
            }

            Text(
                text = shortenedUrl,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("addon_item_${addon.id}")
            .clip(cardShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, extendedColors.divider, cardShape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        if (isWideLayout) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                infoContent(Modifier.weight(1f))
                controlsContent()
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                infoContent(Modifier.fillMaxWidth())
                controlsContent()
            }
        }
    }
}

@Composable
private fun AddonEnableSwitchControl(
    addon: Addon,
    onToggleEnabled: (Boolean) -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)
    val toggleDescription = stringResource(R.string.cd_addon_toggle, addon.name)

    Row(
        modifier = Modifier
            .heightIn(min = 50.dp)
            .testTag("addon_toggle_${addon.id}")
            .semantics { contentDescription = toggleDescription }
            .clip(shape)
            .background(
                when {
                    isFocused -> extendedColors.tabFocusedContainer
                    isHovered -> extendedColors.tabHoveredContainer
                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                },
            )
            .border(
                width = if (isFocused) 2.5.dp else 1.dp,
                color = if (isFocused) extendedColors.focusRing else extendedColors.divider,
                shape = shape,
            )
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Switch,
                onClick = { onToggleEnabled(!addon.enabled) },
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(
                if (addon.enabled) R.string.addons_status_enabled else R.string.addons_status_disabled,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = if (addon.enabled) {
                MaterialTheme.colorScheme.primary
            } else {
                extendedColors.mutedText
            },
            fontWeight = FontWeight.SemiBold,
        )

        Switch(
            checked = addon.enabled,
            onCheckedChange = null,
            modifier = Modifier.focusProperties { canFocus = false },
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                checkedBorderColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surface,
                uncheckedBorderColor = extendedColors.divider,
            ),
        )
    }
}

@Composable
private fun rememberAddonsViewModel(): AddonsViewModel {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val factory = remember(appContext) {
        val repository = (appContext as? CineTvApplication)?.sourcesRepository
            ?: AppDatabase.getInstance(appContext).let { db ->
                SourcesRepository(
                    addonDao = db.addonDao(),
                    iptvListDao = db.iptvListDao(),
                )
            }
        AddonsViewModel.provideFactory(sourcesRepository = repository)
    }
    return viewModel(factory = factory)
}
