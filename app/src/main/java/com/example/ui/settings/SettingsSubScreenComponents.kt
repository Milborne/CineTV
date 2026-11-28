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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.ui.theme.LocalCineTvColors

@Composable
fun SettingsSubScreenHeaderBar(
    title: String,
    dpadHint: String,
    isWideLayout: Boolean,
    onBackClick: () -> Unit,
    backButtonTestTag: String,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val buttonShape = RoundedCornerShape(10.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (isWideLayout) 32.dp else 16.dp,
                    vertical = 12.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .testTag(backButtonTestTag)
                    .clip(buttonShape)
                    .background(
                        when {
                            isFocused -> extendedColors.tabFocusedContainer
                            isHovered -> extendedColors.tabHoveredContainer
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        },
                    )
                    .border(
                        width = if (isFocused) 2.5.dp else 1.dp,
                        color = if (isFocused) extendedColors.focusRing else extendedColors.divider,
                        shape = buttonShape,
                    )
                    .hoverable(interactionSource = interactionSource)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = ripple(color = MaterialTheme.colorScheme.primary),
                        role = Role.Button,
                        onClick = onBackClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_subscreen_back),
                    tint = if (isFocused) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.size(22.dp),
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            if (isWideLayout) {
                Text(
                    text = dpadHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.mutedText,
                )
            }
        }

        HorizontalDivider(
            thickness = 1.dp,
            color = extendedColors.divider,
        )
    }
}

@Composable
fun TvOutlinedInputField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    testTag: String,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isError: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    autoCorrectEnabled: Boolean = true,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: () -> Unit = {},
) {
    val extendedColors = LocalCineTvColors.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        maxLines = 1,
        isError = isError,
        interactionSource = interactionSource,
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface,
        ),
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        placeholder = {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyMedium,
                color = extendedColors.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            autoCorrectEnabled = autoCorrectEnabled,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(
            onDone = {
                keyboardController?.hide()
                onImeAction()
            },
            onNext = {
                onImeAction()
            },
        ),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = extendedColors.focusRing,
            unfocusedBorderColor = if (isFocused) extendedColors.focusRing else extendedColors.divider,
            errorBorderColor = extendedColors.liveBadge,
            focusedContainerColor = extendedColors.tabFocusedContainer.copy(alpha = 0.55f),
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            focusedLabelColor = MaterialTheme.colorScheme.primary,
            unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            cursorColor = MaterialTheme.colorScheme.primary,
        ),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .testTag(testTag)
            .focusRequester(focusRequester)
            // Evita que el teclado virtual o el campo de texto atrapen el foco del D-Pad en TV.
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (keyEvent.key) {
                    Key.DirectionDown -> {
                        keyboardController?.hide()
                        focusManager.moveFocus(FocusDirection.Down)
                        true
                    }

                    Key.DirectionUp -> {
                        keyboardController?.hide()
                        focusManager.moveFocus(FocusDirection.Up)
                        true
                    }

                    else -> false
                }
            },
    )
}

enum class TvButtonTone {
    PRIMARY,
    SECONDARY,
    DANGER,
}

@Composable
fun TvActionButton(
    label: String,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    tone: TvButtonTone = TvButtonTone.PRIMARY,
    icon: ImageVector? = null,
    contentDescription: String? = null,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    focusRequester: FocusRequester? = null,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)

    val containerColor = when (tone) {
        TvButtonTone.PRIMARY -> when {
            !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            isFocused -> MaterialTheme.colorScheme.primary
            isHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
            else -> extendedColors.tabSelectedContainer
        }

        TvButtonTone.SECONDARY -> when {
            !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
            isFocused -> extendedColors.tabFocusedContainer
            isHovered -> extendedColors.tabHoveredContainer
            else -> MaterialTheme.colorScheme.surfaceVariant
        }

        TvButtonTone.DANGER -> when {
            !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
            isFocused -> extendedColors.liveBadge
            isHovered -> extendedColors.liveBadge.copy(alpha = 0.3f)
            else -> extendedColors.liveBadge.copy(alpha = 0.14f)
        }
    }

    val contentColor = when (tone) {
        TvButtonTone.PRIMARY -> when {
            !enabled -> extendedColors.mutedText
            isFocused || isHovered -> MaterialTheme.colorScheme.onPrimary
            else -> MaterialTheme.colorScheme.primary
        }

        TvButtonTone.SECONDARY -> when {
            !enabled -> extendedColors.mutedText
            isFocused -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }

        TvButtonTone.DANGER -> when {
            !enabled -> extendedColors.mutedText
            isFocused -> Color.White
            else -> extendedColors.liveBadge
        }
    }

    val borderColor = when {
        isFocused && tone == TvButtonTone.DANGER -> Color.White
        isFocused -> extendedColors.focusHalo
        tone == TvButtonTone.PRIMARY -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        tone == TvButtonTone.DANGER -> extendedColors.liveBadge.copy(alpha = 0.45f)
        else -> extendedColors.divider
    }

    Row(
        modifier = modifier
            .heightIn(min = 50.dp)
            .testTag(testTag)
            .then(
                if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier,
            )
            .clip(shape)
            .background(containerColor)
            .border(
                width = if (isFocused) 2.5.dp else 1.dp,
                color = borderColor,
                shape = shape,
            )
            .hoverable(interactionSource = interactionSource)
            .clickable(
                enabled = enabled && !isLoading,
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClickLabel = contentDescription ?: label,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = contentColor,
            )
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
fun InlineErrorNotice(
    message: String,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clip(shape)
            .background(extendedColors.liveBadge.copy(alpha = 0.14f))
            .border(1.dp, extendedColors.liveBadge.copy(alpha = 0.55f), shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = extendedColors.liveBadge,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun SubScreenFeedbackBanner(
    message: String,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .testTag(testTag)
            .clip(shape)
            .background(extendedColors.tabFocusedContainer)
            .border(1.5.dp, extendedColors.focusRing, shape)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = message,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun SubScreenEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, extendedColors.divider, shape)
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
            modifier = Modifier.size(36.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun ConfirmDeleteDialog(
    title: String,
    message: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dialogTestTag: String,
) {
    val extendedColors = LocalCineTvColors.current
    val cancelFocusRequester = remember { FocusRequester() }

    // Foco inicial siempre en la opción más segura (Cancelar).
    LaunchedEffect(Unit) {
        cancelFocusRequester.requestFocus()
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
                .testTag(dialogTestTag),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.WarningAmber,
                    contentDescription = null,
                    tint = extendedColors.liveBadge,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            ) {
                TvActionButton(
                    label = stringResource(R.string.dialog_cancel),
                    onClick = onDismiss,
                    testTag = "${dialogTestTag}_cancel",
                    tone = TvButtonTone.SECONDARY,
                    focusRequester = cancelFocusRequester,
                    modifier = Modifier.weight(1f),
                )
                TvActionButton(
                    label = stringResource(R.string.dialog_confirm_delete),
                    onClick = onConfirm,
                    testTag = "${dialogTestTag}_confirm",
                    tone = TvButtonTone.DANGER,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.dialog_confirm_dpad_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
            )
        }
    }
}
