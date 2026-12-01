package com.example.ui.favorites

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.catalog.CatalogMediaType
import com.example.ui.catalog.CatalogPosterImage
import com.example.ui.livetv.ChannelLogoAvatar
import com.example.ui.theme.LocalCineTvColors

/**
 * Detecta pulsación larga del botón OK/Enter en controles remotos Android TV
 * (`KeyEvent.FLAG_LONG_PRESS` / `repeatCount > 0`) sin interferir con pulsaciones cortas.
 */
internal fun Modifier.onDpadLongPressOk(
    onLongPress: () -> Unit,
): Modifier = this.onPreviewKeyEvent { event ->
    val native = event.nativeKeyEvent
    val isOkKey = native.keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
        native.keyCode == AndroidKeyEvent.KEYCODE_ENTER ||
        native.keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER
    if (isOkKey && event.type == KeyEventType.KeyDown && native.isLongPress) {
        onLongPress()
        true
    } else {
        false
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun FavoritesBackButton(
    focusRequester: FocusRequester,
    downRequester: FocusRequester?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(10.dp)

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag("favorites_back_button")
            .focusRequester(focusRequester)
            .focusProperties {
                up = FocusRequester.Cancel
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
                if (downRequester != null) {
                    down = downRequester
                }
            }
            .clip(shape)
            .background(
                when {
                    isFocused -> extendedColors.tabFocusedContainer
                    isHovered -> extendedColors.tabHoveredContainer
                    else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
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
                role = Role.Button,
                onClickLabel = stringResource(R.string.cd_favorites_back),
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.cd_favorites_back),
            tint = if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = stringResource(R.string.favorites_back_button),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun FavoritesSectionHeader(
    title: String,
    count: Int,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(20.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(extendedColors.tabSelectedContainer)
                .border(1.dp, extendedColors.divider, RoundedCornerShape(999.dp))
                .padding(horizontal = 9.dp, vertical = 2.dp),
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun ContinueWatchingCard(
    item: ContinueWatchingItem,
    cardWidth: Dp,
    focusRequester: FocusRequester,
    upRequester: FocusRequester?,
    onFocused: () -> Unit,
    onResumeClick: () -> Unit,
    onRemoveClick: () -> Unit,
    onMarkWatchedClick: () -> Unit,
    onOpenActionsDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val cardInteraction = remember { MutableInteractionSource() }
    val isCardFocused by cardInteraction.collectIsFocusedAsState()
    val isCardHovered by cardInteraction.collectIsHoveredAsState()

    val removeRequester = remember { FocusRequester() }
    val watchedRequester = remember { FocusRequester() }
    val removeInteraction = remember { MutableInteractionSource() }
    val watchedInteraction = remember { MutableInteractionSource() }
    val isRemoveFocused by removeInteraction.collectIsFocusedAsState()
    val isWatchedFocused by watchedInteraction.collectIsFocusedAsState()
    val showActions = isCardFocused || isRemoveFocused || isWatchedFocused || isCardHovered

    val shape = RoundedCornerShape(14.dp)
    val borderColor = when {
        isCardFocused -> extendedColors.focusRing
        isCardHovered -> extendedColors.focusRing.copy(alpha = 0.6f)
        else -> extendedColors.divider
    }

    Column(
        modifier = modifier.width(cardWidth),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("favorites_cw_card_${item.progress.streamUrl}")
                .focusRequester(focusRequester)
                .focusProperties {
                    if (upRequester != null) {
                        up = upRequester
                    }
                    down = removeRequester
                }
                .onFocusChanged { state ->
                    if (state.isFocused) onFocused()
                }
                .onDpadLongPressOk(onOpenActionsDialog)
                .clip(shape)
                .background(
                    if (isCardFocused) extendedColors.tabFocusedContainer else MaterialTheme.colorScheme.surface,
                )
                .border(if (isCardFocused) 2.5.dp else 1.dp, borderColor, shape)
                .hoverable(interactionSource = cardInteraction)
                .combinedClickable(
                    interactionSource = cardInteraction,
                    indication = ripple(color = MaterialTheme.colorScheme.primary),
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.cd_favorites_resume_item, item.title),
                    onClick = onResumeClick,
                    onLongClick = onOpenActionsDialog,
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f),
            ) {
                CatalogPosterImage(
                    title = item.title,
                    posterUrl = item.posterUrl,
                    mediaType = item.mediaType ?: CatalogMediaType.MOVIE,
                    modifier = Modifier.matchParentSize(),
                )

                val badge = item.episodeBadge
                if (badge != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.78f))
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }

                // Barra fina de progreso pegada al borde inferior del póster
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(5.dp)
                        .background(Color.Black.copy(alpha = 0.72f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(item.progressFraction)
                            .height(5.dp)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (isCardFocused) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = item.episodeTitle?.takeIf { it.isNotBlank() }
                    ?: item.episodeBadge
                    ?: stringResource(
                        R.string.favorites_progress_percent,
                        (item.progressFraction * 100f).toInt().coerceIn(1, 99),
                    )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isCardFocused) MaterialTheme.colorScheme.primary else extendedColors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Acciones secundarias alcanzables con D-Pad Abajo desde la tarjeta
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (showActions) 1f else 0.72f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CompactSecondaryIconButton(
                label = stringResource(R.string.favorites_action_remove_short),
                icon = Icons.Filled.Close,
                contentDescription = stringResource(R.string.favorites_cw_remove),
                focusRequester = removeRequester,
                interactionSource = removeInteraction,
                upRequester = focusRequester,
                rightRequester = watchedRequester,
                onClick = onRemoveClick,
                modifier = Modifier
                    .weight(1f)
                    .testTag("favorites_cw_remove_${item.progress.streamUrl}"),
            )
            CompactSecondaryIconButton(
                label = stringResource(R.string.favorites_action_watched_short),
                icon = Icons.Filled.CheckCircle,
                contentDescription = stringResource(R.string.favorites_cw_mark_watched),
                focusRequester = watchedRequester,
                interactionSource = watchedInteraction,
                upRequester = focusRequester,
                leftRequester = removeRequester,
                onClick = onMarkWatchedClick,
                modifier = Modifier
                    .weight(1f)
                    .testTag("favorites_cw_watched_${item.progress.streamUrl}"),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun FavoritePosterCard(
    item: FavoriteMediaItem,
    mediaType: CatalogMediaType,
    cardWidth: Dp,
    focusRequester: FocusRequester,
    upRequester: FocusRequester?,
    onFocused: () -> Unit,
    onOpenClick: () -> Unit,
    onRemoveClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val cardInteraction = remember { MutableInteractionSource() }
    val isCardFocused by cardInteraction.collectIsFocusedAsState()
    val isCardHovered by cardInteraction.collectIsHoveredAsState()

    val removeRequester = remember { FocusRequester() }
    val removeInteraction = remember { MutableInteractionSource() }
    val isRemoveFocused by removeInteraction.collectIsFocusedAsState()
    val showRemove = isCardFocused || isRemoveFocused || isCardHovered

    val shape = RoundedCornerShape(14.dp)
    val borderColor = when {
        isCardFocused -> extendedColors.focusRing
        isCardHovered -> extendedColors.focusRing.copy(alpha = 0.6f)
        else -> extendedColors.divider
    }

    Column(
        modifier = modifier.width(cardWidth),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("favorites_media_card_${item.favorite.streamUrl}")
                .focusRequester(focusRequester)
                .focusProperties {
                    if (upRequester != null) {
                        up = upRequester
                    }
                    down = removeRequester
                }
                .onFocusChanged { state ->
                    if (state.isFocused) onFocused()
                }
                .onDpadLongPressOk(onRemoveClick)
                .clip(shape)
                .background(
                    if (isCardFocused) extendedColors.tabFocusedContainer else MaterialTheme.colorScheme.surface,
                )
                .border(if (isCardFocused) 2.5.dp else 1.dp, borderColor, shape)
                .hoverable(interactionSource = cardInteraction)
                .combinedClickable(
                    interactionSource = cardInteraction,
                    indication = ripple(color = MaterialTheme.colorScheme.primary),
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.cd_favorites_open_detail, item.title),
                    onClick = onOpenClick,
                    onLongClick = onRemoveClick,
                ),
        ) {
            CatalogPosterImage(
                title = item.title,
                posterUrl = item.posterUrl,
                mediaType = mediaType,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f),
            )
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = if (isCardFocused) FontWeight.Bold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }

        CompactSecondaryIconButton(
            label = stringResource(R.string.favorites_action_remove_short),
            icon = Icons.Filled.DeleteOutline,
            contentDescription = stringResource(R.string.cd_favorites_remove_item, item.title),
            focusRequester = removeRequester,
            interactionSource = removeInteraction,
            upRequester = focusRequester,
            onClick = onRemoveClick,
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (showRemove) 1f else 0.72f)
                .testTag("favorites_remove_${item.favorite.streamUrl}"),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun FavoriteChannelRow(
    item: FavoriteChannelItem,
    focusRequester: FocusRequester,
    upRequester: FocusRequester?,
    onFocused: () -> Unit,
    onPlayClick: () -> Unit,
    onRemoveClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val rowInteraction = remember { MutableInteractionSource() }
    val isRowFocused by rowInteraction.collectIsFocusedAsState()
    val isRowHovered by rowInteraction.collectIsHoveredAsState()

    val removeRequester = remember { FocusRequester() }
    val removeInteraction = remember { MutableInteractionSource() }
    val isRemoveFocused by removeInteraction.collectIsFocusedAsState()

    val shape = RoundedCornerShape(12.dp)
    val contentAlpha = if (item.isAvailable) 1f else 0.55f

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 64.dp)
                .testTag("favorites_channel_row_${item.favorite.streamUrl}")
                .focusRequester(focusRequester)
                .focusProperties {
                    if (upRequester != null) {
                        up = upRequester
                    }
                    right = removeRequester
                }
                .onFocusChanged { state ->
                    if (state.isFocused) onFocused()
                }
                .onDpadLongPressOk(onRemoveClick)
                .clip(shape)
                .background(
                    when {
                        isRowFocused -> extendedColors.tabFocusedContainer
                        isRowHovered -> extendedColors.tabHoveredContainer
                        else -> MaterialTheme.colorScheme.surface
                    },
                )
                .border(
                    width = if (isRowFocused) 2.5.dp else 1.dp,
                    color = if (isRowFocused) extendedColors.focusRing else extendedColors.divider,
                    shape = shape,
                )
                .hoverable(interactionSource = rowInteraction)
                .combinedClickable(
                    interactionSource = rowInteraction,
                    indication = ripple(color = MaterialTheme.colorScheme.primary),
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.cd_favorites_play_channel, item.name),
                    onClick = onPlayClick,
                    onLongClick = onRemoveClick,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(modifier = Modifier.alpha(contentAlpha)) {
                ChannelLogoAvatar(
                    channelName = item.name,
                    logoUrl = item.logoUrl,
                    isFocused = isRowFocused,
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .alpha(contentAlpha),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (isRowFocused) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!item.isAvailable) {
                    Text(
                        text = stringResource(R.string.favorites_channel_unavailable_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = extendedColors.liveBadge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("favorites_channel_unavailable_${item.favorite.streamUrl}"),
                    )
                }
            }

            if (item.isAvailable && (isRowFocused || isRowHovered)) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Botón secundario visible de quitar favorito alcanzable con D-Pad Derecha
        Box(
            modifier = Modifier
                .size(48.dp)
                .testTag("favorites_remove_${item.favorite.streamUrl}")
                .focusRequester(removeRequester)
                .focusProperties {
                    left = focusRequester
                    if (upRequester != null) {
                        up = upRequester
                    }
                }
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (isRemoveFocused) extendedColors.liveBadge.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surface,
                )
                .border(
                    width = if (isRemoveFocused) 2.5.dp else 1.dp,
                    color = if (isRemoveFocused) extendedColors.focusRing else extendedColors.divider,
                    shape = RoundedCornerShape(10.dp),
                )
                .clickable(
                    interactionSource = removeInteraction,
                    indication = ripple(color = MaterialTheme.colorScheme.primary),
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.cd_favorites_remove_item, item.name),
                    onClick = onRemoveClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.DeleteOutline,
                contentDescription = stringResource(R.string.cd_favorites_remove_item, item.name),
                tint = if (isRemoveFocused) extendedColors.liveBadge else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CompactSecondaryIconButton(
    label: String,
    icon: ImageVector,
    contentDescription: String,
    focusRequester: FocusRequester,
    interactionSource: MutableInteractionSource,
    upRequester: FocusRequester,
    leftRequester: FocusRequester? = null,
    rightRequester: FocusRequester? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(8.dp)

    Row(
        modifier = modifier
            .heightIn(min = 40.dp)
            .focusRequester(focusRequester)
            .focusProperties {
                up = upRequester
                if (leftRequester != null) left = leftRequester
                if (rightRequester != null) right = rightRequester
            }
            .clip(shape)
            .background(
                if (isFocused) extendedColors.tabFocusedContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
            )
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) extendedColors.focusRing else extendedColors.divider,
                shape = shape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (isFocused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (isFocused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun FavoritesEmptyState(
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val cardShape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp)
            .testTag("favorites_empty_state"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .clip(cardShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, extendedColors.divider, cardShape)
                .padding(horizontal = 32.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(extendedColors.tabSelectedContainer)
                    .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.FavoriteBorder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp),
                )
            }

            Text(
                text = stringResource(R.string.favorites_empty_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )

            Text(
                text = stringResource(R.string.favorites_empty_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun ContinueWatchingActionsDialog(
    item: ContinueWatchingItem,
    onRemove: () -> Unit,
    onMarkWatched: () -> Unit,
    onDismiss: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val removeRequester = remember { FocusRequester() }
    val watchedRequester = remember { FocusRequester() }

    LaunchedEffect(item.itemKey) {
        runCatching { removeRequester.requestFocus() }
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
                .widthIn(max = 440.dp)
                .clip(dialogShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.7f), dialogShape)
                .padding(22.dp)
                .testTag("favorites_cw_actions_dialog"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            DialogActionRow(
                label = stringResource(R.string.favorites_cw_remove),
                icon = Icons.Filled.Close,
                focusRequester = removeRequester,
                onClick = onRemove,
                testTag = "favorites_dialog_cw_remove",
            )

            DialogActionRow(
                label = stringResource(R.string.favorites_cw_mark_watched),
                icon = Icons.Filled.CheckCircle,
                focusRequester = watchedRequester,
                onClick = onMarkWatched,
                testTag = "favorites_dialog_cw_watched",
            )

            Text(
                text = stringResource(R.string.favorites_dialog_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
            )
        }
    }
}

@Composable
private fun DialogActionRow(
    label: String,
    icon: ImageVector,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    testTag: String,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(10.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .testTag(testTag)
            .focusRequester(focusRequester)
            .clip(shape)
            .background(
                if (isFocused) extendedColors.tabFocusedContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            )
            .border(
                width = if (isFocused) 2.5.dp else 1.dp,
                color = if (isFocused) extendedColors.focusRing else extendedColors.divider,
                shape = shape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = if (isFocused) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
