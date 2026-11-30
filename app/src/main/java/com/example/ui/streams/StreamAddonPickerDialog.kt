package com.example.ui.streams

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.LocalCineTvColors

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun StreamAddonPickerDialog(
    activeAddons: List<ActiveAddonOption>,
    excludedAddonIds: Set<Long>,
    onDismiss: () -> Unit,
    onApply: (Set<Long>) -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    var checkedIds by remember(activeAddons, excludedAddonIds) {
        mutableStateOf(
            activeAddons
                .map { it.id }
                .filterNot { it in excludedAddonIds }
                .toSet(),
        )
    }

    val firstRowRequester = remember { FocusRequester() }
    val selectAllRequester = remember { FocusRequester() }
    val cancelRequester = remember { FocusRequester() }
    val applyRequester = remember { FocusRequester() }

    LaunchedEffect(activeAddons) {
        withFrameNanos { }
        if (activeAddons.isNotEmpty()) {
            runCatching { firstRowRequester.requestFocus() }
        } else {
            runCatching { cancelRequester.requestFocus() }
        }
    }

    BackHandler(onBack = onDismiss)

    val canApply = checkedIds.isNotEmpty()
    val cardShape = RoundedCornerShape(16.dp)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.76f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .padding(20.dp)
            .testTag("sources_addon_picker_dialog"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .clip(cardShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.divider, cardShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.sources_addon_picker_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )

            Text(
                text = stringResource(R.string.sources_addon_picker_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(thickness = 1.dp, color = extendedColors.divider)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .testTag("addon_picker_list"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = activeAddons,
                    key = { _, addon -> addon.id },
                ) { index, addon ->
                    val isChecked = addon.id in checkedIds
                    AddonCheckboxRow(
                        addonName = addon.name,
                        checked = isChecked,
                        focusRequester = if (index == 0) firstRowRequester else null,
                        downRequester = if (index == activeAddons.lastIndex) applyRequester else null,
                        onToggle = {
                            checkedIds = if (isChecked) {
                                checkedIds - addon.id
                            } else {
                                checkedIds + addon.id
                            }
                        },
                        testTag = "addon_picker_row_${addon.id}",
                    )
                }
            }

            if (!canApply) {
                Text(
                    text = stringResource(R.string.sources_addon_picker_min_one),
                    style = MaterialTheme.typography.labelMedium,
                    color = extendedColors.liveBadge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("addon_picker_min_one_warning"),
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PickerDialogButton(
                    label = stringResource(R.string.sources_addon_picker_select_all),
                    isPrimary = false,
                    enabled = activeAddons.isNotEmpty(),
                    focusRequester = selectAllRequester,
                    leftRequester = FocusRequester.Cancel,
                    rightRequester = cancelRequester,
                    onClick = { checkedIds = activeAddons.map { it.id }.toSet() },
                    testTag = "addon_picker_select_all_button",
                )

                PickerDialogButton(
                    label = stringResource(R.string.dialog_cancel),
                    isPrimary = false,
                    enabled = true,
                    focusRequester = cancelRequester,
                    leftRequester = selectAllRequester,
                    rightRequester = applyRequester,
                    onClick = onDismiss,
                    testTag = "addon_picker_cancel_button",
                )

                PickerDialogButton(
                    label = stringResource(R.string.sources_addon_picker_apply),
                    isPrimary = true,
                    enabled = canApply,
                    focusRequester = applyRequester,
                    leftRequester = cancelRequester,
                    rightRequester = FocusRequester.Cancel,
                    onClick = {
                        if (canApply) {
                            onApply(checkedIds)
                        }
                    },
                    testTag = "addon_picker_apply_button",
                )
            }

            Text(
                text = stringResource(R.string.sources_addon_picker_dpad_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun AddonCheckboxRow(
    addonName: String,
    checked: Boolean,
    focusRequester: FocusRequester?,
    downRequester: FocusRequester?,
    onToggle: () -> Unit,
    testTag: String,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(10.dp)

    var modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .focusProperties {
            if (downRequester != null) down = downRequester
        }
        .testTag(testTag)
        .clip(shape)
        .background(
            when {
                isFocused -> extendedColors.tabFocusedContainer
                isHovered -> extendedColors.tabHoveredContainer
                checked -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            },
        )
        .border(
            width = if (isFocused) 2.5.dp else 1.dp,
            color = when {
                isFocused -> extendedColors.focusHalo
                checked -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                else -> extendedColors.divider
            },
            shape = shape,
        )
        .hoverable(interactionSource)
        .clickable(
            interactionSource = interactionSource,
            indication = ripple(color = MaterialTheme.colorScheme.primary),
            role = Role.Checkbox,
            onClick = onToggle,
        )
        .padding(horizontal = 12.dp, vertical = 10.dp)

    if (focusRequester != null) {
        modifier = Modifier
            .focusRequester(focusRequester)
            .then(modifier)
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = if (checked) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
            contentDescription = null,
            tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = addonName,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = if (checked || isFocused) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PickerDialogButton(
    label: String,
    isPrimary: Boolean,
    enabled: Boolean,
    focusRequester: FocusRequester,
    leftRequester: FocusRequester,
    rightRequester: FocusRequester,
    onClick: () -> Unit,
    testTag: String,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(10.dp)

    val bg = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        isPrimary && isFocused -> MaterialTheme.colorScheme.primary
        isPrimary -> MaterialTheme.colorScheme.primary.copy(alpha = 0.88f)
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val border = when {
        !enabled -> extendedColors.divider.copy(alpha = 0.4f)
        isFocused -> extendedColors.focusHalo
        isPrimary -> MaterialTheme.colorScheme.primary
        else -> extendedColors.divider
    }
    val textColor = when {
        !enabled -> extendedColors.mutedText
        isPrimary -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }

    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .focusRequester(focusRequester)
            .focusProperties {
                left = leftRequester
                right = rightRequester
            }
            .testTag(testTag)
            .clip(shape)
            .background(bg)
            .border(
                width = if (isFocused && enabled) 2.5.dp else 1.dp,
                color = border,
                shape = shape,
            )
            .hoverable(interactionSource, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = textColor,
            fontWeight = if (isPrimary || isFocused) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}
