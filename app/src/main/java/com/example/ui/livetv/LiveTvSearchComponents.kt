package com.example.ui.livetv

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.ui.settings.InlineErrorNotice
import com.example.ui.settings.TvActionButton
import com.example.ui.settings.TvButtonTone
import com.example.ui.settings.TvOutlinedInputField
import com.example.ui.theme.LocalCineTvColors

/**
 * Entrada de búsqueda en la parte superior del panel de categorías (pantallas anchas / TV).
 * Al pulsar OK abre el campo de búsqueda en línea con teclado en pantalla.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveTvCategoriesSearchEntry(
    isSearchOpen: Boolean,
    activeQuery: String?,
    focusRequester: FocusRequester,
    upRequester: FocusRequester?,
    downRequester: FocusRequester?,
    rightRequester: FocusRequester?,
    onClick: () -> Unit,
    onFocusStateChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(10.dp)
    val hasActiveQuery = !activeQuery.isNullOrBlank()

    val containerColor = when {
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        isSearchOpen || hasActiveQuery -> extendedColors.tabSelectedContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
    }
    val borderColor = when {
        isFocused -> extendedColors.focusRing
        isSearchOpen || hasActiveQuery -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
        else -> extendedColors.divider
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("livetv_search_button")
            .focusRequester(focusRequester)
            .focusProperties {
                left = FocusRequester.Cancel
                if (upRequester != null) up = upRequester
                if (downRequester != null) down = downRequester
                if (rightRequester != null) right = rightRequester
            }
            .onFocusChanged { state ->
                if (state.isFocused) onFocusStateChanged(true)
            }
            .clip(shape)
            .background(containerColor)
            .border(if (isFocused) 2.5.dp else 1.dp, borderColor, shape)
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = stringResource(R.string.cd_livetv_search),
            tint = if (isFocused || isSearchOpen || hasActiveQuery) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = if (hasActiveQuery) {
                activeQuery.orEmpty()
            } else {
                stringResource(R.string.livetv_search_entry_label)
            },
            style = MaterialTheme.typography.labelLarge,
            color = if (isFocused || isSearchOpen || hasActiveQuery) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Campo de búsqueda en línea para TV en Vivo:
 * - Nunca atrapa el foco D-Pad: Abajo pasa el foco directamente a los resultados (o botón borrar).
 * - Derecha permite ir al botón de limpiar y al chip "Solo esta categoría".
 * - Atrás se coordina desde [LiveTvPane] en 3 pasos: cierra teclado -> borra texto -> sale.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun LiveTvInlineSearchBar(
    queryText: String,
    onQueryTextChanged: (String) -> Unit,
    onSubmitQuery: () -> Unit,
    onClearText: () -> Unit,
    onCloseSearch: () -> Unit,
    onRequestShowKeyboard: () -> Unit,
    onMoveFocusDownToResults: () -> Unit,
    canScopeToCurrentCategory: Boolean,
    onlyCurrentCategory: Boolean,
    currentCategoryDisplayName: String?,
    onToggleOnlyCurrentCategory: () -> Unit,
    inputFocusRequester: FocusRequester,
    upFocusRequester: FocusRequester?,
    leftFocusRequester: FocusRequester?,
    downFocusRequester: FocusRequester?,
    onFocusStateChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val clearButtonFocusRequester = remember { FocusRequester() }
    val scopeChipFocusRequester = remember { FocusRequester() }
    val closeButtonFocusRequester = remember { FocusRequester() }
    val inputInteractionSource = remember { MutableInteractionSource() }
    val isInputFocused by inputInteractionSource.collectIsFocusedAsState()
    val containerShape = RoundedCornerShape(12.dp)
    val fieldShape = RoundedCornerShape(10.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(containerShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(
                width = if (isInputFocused) 2.dp else 1.dp,
                color = if (isInputFocused) extendedColors.focusRing else extendedColors.divider,
                shape = containerShape,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("livetv_inline_search_bar"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(fieldShape)
                    .background(
                        if (isInputFocused) {
                            extendedColors.tabFocusedContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                        },
                    )
                    .border(
                        width = if (isInputFocused) 2.dp else 1.dp,
                        color = if (isInputFocused) extendedColors.focusRing else extendedColors.divider,
                        shape = fieldShape,
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (queryText.isEmpty()) {
                        Text(
                            text = stringResource(R.string.livetv_search_entry_placeholder),
                            style = MaterialTheme.typography.bodyMedium,
                            color = extendedColors.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = queryText,
                        onValueChange = onQueryTextChanged,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        interactionSource = inputInteractionSource,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Search,
                        ),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                onSubmitQuery()
                                onMoveFocusDownToResults()
                            },
                            onDone = {
                                onSubmitQuery()
                                onMoveFocusDownToResults()
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("livetv_search_input")
                            .focusRequester(inputFocusRequester)
                            .focusProperties {
                                if (upFocusRequester != null) up = upFocusRequester
                                if (leftFocusRequester != null) left = leftFocusRequester
                                if (downFocusRequester != null) down = downFocusRequester
                                right = when {
                                    queryText.isNotEmpty() -> clearButtonFocusRequester
                                    canScopeToCurrentCategory -> scopeChipFocusRequester
                                    else -> closeButtonFocusRequester
                                }
                            }
                            .onFocusChanged { state ->
                                if (state.isFocused) onFocusStateChanged(true)
                            }
                            .onPreviewKeyEvent { keyEvent ->
                                if (keyEvent.type != KeyEventType.KeyDown) {
                                    return@onPreviewKeyEvent false
                                }
                                when (keyEvent.nativeKeyEvent.keyCode) {
                                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                                        onMoveFocusDownToResults()
                                        true
                                    }

                                    AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                                    AndroidKeyEvent.KEYCODE_ENTER,
                                    -> {
                                        onRequestShowKeyboard()
                                        false
                                    }

                                    else -> false
                                }
                            },
                    )
                }
            }

            if (queryText.isNotEmpty()) {
                InlineSearchActionButton(
                    label = stringResource(R.string.livetv_search_clear_button),
                    icon = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.cd_livetv_clear_search),
                    isSelected = false,
                    focusRequester = clearButtonFocusRequester,
                    leftRequester = inputFocusRequester,
                    rightRequester = if (canScopeToCurrentCategory) scopeChipFocusRequester else closeButtonFocusRequester,
                    upRequester = upFocusRequester,
                    downRequester = downFocusRequester,
                    onClick = onClearText,
                    onFocusStateChanged = onFocusStateChanged,
                    modifier = Modifier.testTag("livetv_clear_search_button"),
                )
            }

            InlineSearchActionButton(
                label = null,
                icon = Icons.Filled.Close,
                contentDescription = stringResource(R.string.cd_livetv_search_close),
                isSelected = false,
                focusRequester = closeButtonFocusRequester,
                leftRequester = when {
                    canScopeToCurrentCategory -> scopeChipFocusRequester
                    queryText.isNotEmpty() -> clearButtonFocusRequester
                    else -> inputFocusRequester
                },
                rightRequester = FocusRequester.Cancel,
                upRequester = upFocusRequester,
                downRequester = downFocusRequester,
                onClick = onCloseSearch,
                onFocusStateChanged = onFocusStateChanged,
                modifier = Modifier.testTag("livetv_close_search_button"),
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (canScopeToCurrentCategory) {
                val chipLabel = if (!currentCategoryDisplayName.isNullOrBlank()) {
                    "${stringResource(R.string.livetv_search_only_category_chip)}: $currentCategoryDisplayName"
                } else {
                    stringResource(R.string.livetv_search_only_category_chip)
                }
                InlineSearchActionButton(
                    label = chipLabel,
                    icon = if (onlyCurrentCategory) Icons.Filled.Check else Icons.Filled.FilterList,
                    contentDescription = stringResource(R.string.cd_livetv_search_only_category),
                    isSelected = onlyCurrentCategory,
                    focusRequester = scopeChipFocusRequester,
                    leftRequester = if (queryText.isNotEmpty()) clearButtonFocusRequester else inputFocusRequester,
                    rightRequester = closeButtonFocusRequester,
                    upRequester = inputFocusRequester,
                    downRequester = downFocusRequester,
                    onClick = onToggleOnlyCurrentCategory,
                    onFocusStateChanged = onFocusStateChanged,
                    modifier = Modifier
                        .semantics { selected = onlyCurrentCategory }
                        .testTag("livetv_search_only_category_chip"),
                )
            }

            Text(
                text = stringResource(R.string.livetv_search_dpad_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun InlineSearchActionButton(
    label: String?,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String?,
    isSelected: Boolean,
    focusRequester: FocusRequester,
    leftRequester: FocusRequester?,
    rightRequester: FocusRequester?,
    upRequester: FocusRequester?,
    downRequester: FocusRequester?,
    onClick: () -> Unit,
    onFocusStateChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(999.dp)

    val containerColor = when {
        isFocused -> MaterialTheme.colorScheme.primary
        isHovered -> extendedColors.tabHoveredContainer
        isSelected -> extendedColors.tabSelectedContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
    }
    val contentColor = when {
        isFocused -> MaterialTheme.colorScheme.onPrimary
        isSelected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = when {
        isFocused -> extendedColors.focusHalo
        isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        else -> extendedColors.divider
    }

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .focusRequester(focusRequester)
            .focusProperties {
                if (leftRequester != null) left = leftRequester
                if (rightRequester != null) right = rightRequester
                if (upRequester != null) up = upRequester
                if (downRequester != null) down = downRequester
            }
            .onFocusChanged { state ->
                if (state.isFocused) onFocusStateChanged(true)
            }
            .clip(shape)
            .background(containerColor)
            .border(if (isFocused) 2.5.dp else 1.dp, borderColor, shape)
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = if (label != null) 12.dp else 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(16.dp),
        )
        if (label != null) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveTvLoadMoreResultsButton(
    onClick: () -> Unit,
    leftRequester: FocusRequester?,
    onFocusStateChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(10.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("livetv_search_load_more_button")
            .focusProperties {
                if (leftRequester != null) left = leftRequester
                right = FocusRequester.Cancel
            }
            .onFocusChanged { state ->
                if (state.isFocused) onFocusStateChanged(true)
            }
            .clip(shape)
            .background(
                when {
                    isFocused -> MaterialTheme.colorScheme.primary
                    isHovered -> extendedColors.tabHoveredContainer
                    else -> extendedColors.tabSelectedContainer
                },
            )
            .border(
                width = if (isFocused) 2.5.dp else 1.dp,
                color = if (isFocused) extendedColors.focusHalo else MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                shape = shape,
            )
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.ExpandMore,
            contentDescription = null,
            tint = if (isFocused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.size(8.dp))
        Text(
            text = stringResource(R.string.livetv_search_load_more_button),
            style = MaterialTheme.typography.labelLarge,
            color = if (isFocused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * Diálogo modal de búsqueda de canales para TV en Vivo (conservado para compatibilidad).
 */
@Composable
fun LiveTvChannelSearchDialog(
    initialQuery: String,
    onSearch: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val inputFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { inputFocusRequester.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        LiveTvChannelSearchCard(
            initialQuery = initialQuery,
            onSearch = onSearch,
            onDismiss = onDismiss,
            inputFocusRequester = inputFocusRequester,
        )
    }
}

@Composable
internal fun LiveTvChannelSearchCard(
    initialQuery: String,
    onSearch: (String) -> Unit,
    onDismiss: () -> Unit,
    inputFocusRequester: FocusRequester = remember { FocusRequester() },
) {
    val extendedColors = LocalCineTvColors.current
    val emptyErrorText = stringResource(R.string.livetv_search_empty_error)
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val searchButtonFocusRequester = remember { FocusRequester() }

    fun submitQuery() {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            errorMessage = emptyErrorText
            return
        }
        onSearch(trimmed)
    }

    val dialogShape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 520.dp)
            .clip(dialogShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.6f), dialogShape)
            .padding(22.dp)
            .testTag("livetv_search_dialog"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.livetv_search_dialog_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Text(
            text = stringResource(R.string.livetv_search_dialog_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        TvOutlinedInputField(
            value = query,
            onValueChange = { updated ->
                query = updated
                if (errorMessage != null) errorMessage = null
            },
            label = stringResource(R.string.livetv_search_input_label),
            placeholder = stringResource(R.string.livetv_search_input_placeholder),
            testTag = "livetv_search_input",
            focusRequester = inputFocusRequester,
            isError = errorMessage != null,
            keyboardType = KeyboardType.Text,
            autoCorrectEnabled = true,
            imeAction = ImeAction.Done,
            onImeAction = {
                if (query.trim().isNotEmpty()) {
                    submitQuery()
                } else {
                    runCatching { searchButtonFocusRequester.requestFocus() }
                }
            },
        )

        val currentError = errorMessage
        if (currentError != null) {
            InlineErrorNotice(
                message = currentError,
                testTag = "livetv_search_error",
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TvActionButton(
                label = stringResource(R.string.dialog_cancel),
                onClick = onDismiss,
                testTag = "livetv_search_cancel_button",
                tone = TvButtonTone.SECONDARY,
                modifier = Modifier.weight(1f),
            )

            TvActionButton(
                label = stringResource(R.string.livetv_search_button),
                onClick = ::submitQuery,
                testTag = "livetv_search_confirm_button",
                tone = TvButtonTone.PRIMARY,
                icon = Icons.Filled.Search,
                focusRequester = searchButtonFocusRequester,
                modifier = Modifier.weight(1f),
            )
        }

        Text(
            text = stringResource(R.string.catalog_search_dialog_hint),
            style = MaterialTheme.typography.labelSmall,
            color = extendedColors.mutedText,
        )
    }
}

/**
 * Estado vacío cuando una búsqueda de canales no encuentra resultados.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveTvSearchEmptyPane(
    query: String,
    actionFocusRequester: FocusRequester,
    upFocusRequester: FocusRequester?,
    leftFocusRequester: FocusRequester?,
    onClearSearch: () -> Unit,
    onFocusStateChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
            .testTag("livetv_search_empty_pane"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, extendedColors.divider, shape)
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.SearchOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(34.dp),
            )
            Text(
                text = stringResource(R.string.livetv_search_empty_for_query, query),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.livetv_search_empty_subtitle, query),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(4.dp))

            val interactionSource = remember { MutableInteractionSource() }
            val isFocused by interactionSource.collectIsFocusedAsState()
            val isHovered by interactionSource.collectIsHoveredAsState()
            val btnShape = RoundedCornerShape(10.dp)

            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .focusRequester(actionFocusRequester)
                    .focusProperties {
                        if (upFocusRequester != null) up = upFocusRequester
                        if (leftFocusRequester != null) left = leftFocusRequester
                        right = FocusRequester.Cancel
                    }
                    .onFocusChanged { state ->
                        if (state.isFocused) onFocusStateChanged(true)
                    }
                    .clip(btnShape)
                    .background(
                        when {
                            isFocused -> MaterialTheme.colorScheme.primary
                            isHovered -> extendedColors.tabHoveredContainer
                            else -> extendedColors.tabSelectedContainer
                        },
                    )
                    .border(
                        width = if (isFocused) 2.5.dp else 1.dp,
                        color = if (isFocused) extendedColors.focusHalo else MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                        shape = btnShape,
                    )
                    .hoverable(interactionSource = interactionSource)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = ripple(color = MaterialTheme.colorScheme.primary),
                        role = Role.Button,
                        onClick = onClearSearch,
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag("livetv_search_empty_clear_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    tint = if (isFocused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.livetv_search_clear_search_action),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isFocused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
