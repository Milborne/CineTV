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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.streams.StreamSource
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding

/**
 * Diálogo de confirmación D-Pad mostrado antes de descargar/reproducir una fuente marcada como
 * posiblemente incompatible (p. ej. 4K HEVC 10-bit en dispositivos sin decodificación por hardware).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun IncompatibleSourceWarningDialog(
    source: StreamSource,
    onChooseAnotherSource: () -> Unit,
    onTryAnyway: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val isTelevision = rememberIsTelevisionDevice()
    val chooseOtherFocusRequester = remember { FocusRequester() }
    val tryAnywayFocusRequester = remember { FocusRequester() }

    val chooseOtherInteraction = remember { MutableInteractionSource() }
    val isChooseFocused by chooseOtherInteraction.collectIsFocusedAsState()
    val isChooseHovered by chooseOtherInteraction.collectIsHoveredAsState()

    val tryAnywayInteraction = remember { MutableInteractionSource() }
    val isTryFocused by tryAnywayInteraction.collectIsFocusedAsState()
    val isTryHovered by tryAnywayInteraction.collectIsHoveredAsState()

    LaunchedEffect(source.id) {
        withFrameNanos { }
        runCatching { chooseOtherFocusRequester.requestFocus() }
    }

    BackHandler(onBack = onChooseAnotherSource)

    val warningColor = Color(0xFFFFB74D)
    val cardShape = RoundedCornerShape(18.dp)
    val buttonShape = RoundedCornerShape(12.dp)
    val reasonText = source.incompatibilityReason?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.sources_device_incompatible_detail_fallback)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.78f))
            .tvOverscanSafePadding(isTelevision)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onChooseAnotherSource,
            )
            .padding(24.dp)
            .testTag("incompatible_source_warning_dialog"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 540.dp)
                .clip(cardShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, warningColor.copy(alpha = 0.7f), cardShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(warningColor.copy(alpha = 0.16f))
                    .border(1.5.dp, warningColor.copy(alpha = 0.8f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.WarningAmber,
                    contentDescription = stringResource(R.string.cd_sources_incompatible_warning),
                    tint = warningColor,
                    modifier = Modifier.size(30.dp),
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.sources_incompatible_dialog_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = reasonText,
                style = MaterialTheme.typography.bodyMedium,
                color = warningColor,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = stringResource(R.string.sources_incompatible_dialog_recommendation),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 50.dp)
                        .focusRequester(chooseOtherFocusRequester)
                        .focusProperties {
                            left = FocusRequester.Cancel
                            right = tryAnywayFocusRequester
                            up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                        }
                        .testTag("incompatible_source_cancel_button")
                        .clip(buttonShape)
                        .background(
                            when {
                                isChooseFocused -> MaterialTheme.colorScheme.primary
                                isChooseHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.90f)
                                else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.84f)
                            },
                        )
                        .border(
                            width = if (isChooseFocused) 2.5.dp else 1.dp,
                            color = if (isChooseFocused) extendedColors.focusHalo else MaterialTheme.colorScheme.primary,
                            shape = buttonShape,
                        )
                        .hoverable(chooseOtherInteraction)
                        .clickable(
                            interactionSource = chooseOtherInteraction,
                            indication = ripple(color = MaterialTheme.colorScheme.onPrimary),
                            role = Role.Button,
                            onClick = onChooseAnotherSource,
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.sources_incompatible_dialog_choose_other),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 50.dp)
                        .focusRequester(tryAnywayFocusRequester)
                        .focusProperties {
                            left = chooseOtherFocusRequester
                            right = FocusRequester.Cancel
                            up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                        }
                        .testTag("incompatible_source_proceed_button")
                        .clip(buttonShape)
                        .background(
                            when {
                                isTryFocused -> extendedColors.tabFocusedContainer
                                isTryHovered -> extendedColors.tabHoveredContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                        )
                        .border(
                            width = if (isTryFocused) 2.5.dp else 1.dp,
                            color = if (isTryFocused) extendedColors.focusRing else extendedColors.divider,
                            shape = buttonShape,
                        )
                        .hoverable(tryAnywayInteraction)
                        .clickable(
                            interactionSource = tryAnywayInteraction,
                            indication = ripple(color = MaterialTheme.colorScheme.primary),
                            role = Role.Button,
                            onClick = onTryAnyway,
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.sources_incompatible_dialog_try_anyway),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
