package com.example.ui.settings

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.local.entity.IptvList
import com.example.ui.theme.LocalCineTvColors

@Composable
fun DefaultIptvListSelectorDialog(
    lists: List<IptvList>,
    selectedListId: Long?,
    onSelect: (IptvList) -> Unit,
    onDismiss: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val itemFocusRequesters = remember(lists) {
        List(lists.size) { FocusRequester() }
    }
    val closeFocusRequester = remember { FocusRequester() }
    val selectedIndex = remember(lists, selectedListId) {
        lists.indexOfFirst { it.id == selectedListId }.coerceAtLeast(0)
    }

    LaunchedEffect(lists, selectedIndex) {
        if (lists.isNotEmpty()) {
            runCatching { itemFocusRequesters.getOrNull(selectedIndex)?.requestFocus() }
        } else {
            runCatching { closeFocusRequester.requestFocus() }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        val dialogShape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp)
                .clip(dialogShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.55f), dialogShape)
                .padding(22.dp)
                .testTag("settings_default_list_dialog"),
        ) {
            Text(
                text = stringResource(R.string.settings_livetv_default_list_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (lists.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_livetv_default_list_empty_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(18.dp))

                TvActionButton(
                    label = stringResource(R.string.livetv_dismiss_error),
                    onClick = onDismiss,
                    testTag = "settings_default_list_empty_close",
                    tone = TvButtonTone.PRIMARY,
                    focusRequester = closeFocusRequester,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(
                        items = lists,
                        key = { _, item -> item.id },
                    ) { index, item ->
                        val isSelected = item.id == selectedListId
                        val interactionSource = remember { MutableInteractionSource() }
                        val isFocused by interactionSource.collectIsFocusedAsState()
                        val isHovered by interactionSource.collectIsHoveredAsState()
                        val itemShape = RoundedCornerShape(10.dp)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("settings_default_list_option_${item.id}")
                                .focusRequester(itemFocusRequesters[index])
                                .clip(itemShape)
                                .background(
                                    when {
                                        isFocused -> extendedColors.tabFocusedContainer
                                        isHovered -> extendedColors.tabHoveredContainer
                                        isSelected -> extendedColors.tabSelectedContainer
                                        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                    },
                                )
                                .border(
                                    width = if (isFocused) 2.5.dp else 1.dp,
                                    color = when {
                                        isFocused -> extendedColors.focusRing
                                        isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                        else -> extendedColors.divider
                                    },
                                    shape = itemShape,
                                )
                                .hoverable(interactionSource = interactionSource)
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = ripple(color = MaterialTheme.colorScheme.primary),
                                    role = Role.RadioButton,
                                    onClick = { onSelect(item) },
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    )
                                    .border(
                                        width = 1.5.dp,
                                        color = if (isSelected || isFocused) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        shape = CircleShape,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(14.dp))

                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (isFocused || isSelected) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                fontWeight = if (isFocused || isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = stringResource(R.string.settings_dialog_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.mutedText,
                )
            }
        }
    }
}

@Composable
fun EpgUrlDialog(
    initialUrl: String,
    onValidateAndSave: (String) -> String?,
    onDismiss: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    var urlInput by remember(initialUrl) { mutableStateOf(initialUrl) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val inputFocusRequester = remember { FocusRequester() }
    val saveButtonFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { inputFocusRequester.requestFocus() }
    }

    fun submitUrl(valueToSave: String) {
        val validationError = onValidateAndSave(valueToSave)
        if (validationError == null) {
            onDismiss()
        } else {
            errorMessage = validationError
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        val dialogShape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .clip(dialogShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.55f), dialogShape)
                .padding(22.dp)
                .testTag("settings_epg_dialog"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_livetv_epg_dialog_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Text(
                text = stringResource(R.string.settings_livetv_epg_dialog_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            TvOutlinedInputField(
                value = urlInput,
                onValueChange = { newValue ->
                    urlInput = newValue
                    if (errorMessage != null) errorMessage = null
                },
                label = stringResource(R.string.settings_livetv_epg_label),
                placeholder = stringResource(R.string.settings_livetv_epg_placeholder),
                testTag = "settings_epg_input",
                focusRequester = inputFocusRequester,
                isError = errorMessage != null,
                keyboardType = KeyboardType.Uri,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
                onImeAction = {
                    runCatching { saveButtonFocusRequester.requestFocus() }
                },
            )

            val currentError = errorMessage
            if (currentError != null) {
                InlineErrorNotice(
                    message = currentError,
                    testTag = "settings_epg_error",
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvActionButton(
                    label = stringResource(R.string.dialog_cancel),
                    onClick = onDismiss,
                    testTag = "settings_epg_cancel_button",
                    tone = TvButtonTone.SECONDARY,
                    modifier = Modifier.weight(1f),
                )

                if (initialUrl.isNotBlank() || urlInput.isNotBlank()) {
                    TvActionButton(
                        label = stringResource(R.string.settings_livetv_epg_clear),
                        onClick = { submitUrl("") },
                        testTag = "settings_epg_clear_button",
                        tone = TvButtonTone.SECONDARY,
                        icon = Icons.Filled.DeleteOutline,
                        modifier = Modifier.weight(1f),
                    )
                }

                TvActionButton(
                    label = stringResource(R.string.settings_livetv_epg_save),
                    onClick = { submitUrl(urlInput) },
                    testTag = "settings_epg_save_button",
                    tone = TvButtonTone.PRIMARY,
                    icon = Icons.Filled.CheckCircle,
                    focusRequester = saveButtonFocusRequester,
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text = stringResource(R.string.settings_livetv_epg_dialog_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
            )
        }
    }
}
