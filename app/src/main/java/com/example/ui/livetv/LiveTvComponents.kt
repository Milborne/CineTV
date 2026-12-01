package com.example.ui.livetv

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.iptv.ChannelLogoCache
import com.example.data.local.entity.Channel
import com.example.data.local.entity.ChannelCategory
import com.example.data.local.entity.IptvList
import com.example.ui.favorites.onDpadLongPressOk
import com.example.ui.theme.LocalCineTvColors

@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun LiveTvToolbar(
    activeListName: String,
    lastUpdatedText: String,
    isWideLayout: Boolean,
    isRefreshing: Boolean,
    switchListFocusRequester: FocusRequester,
    refreshFocusRequester: FocusRequester,
    activeTabFocusRequester: FocusRequester,
    downFocusRequester: FocusRequester,
    onSwitchListClick: () -> Unit,
    onRefreshClick: () -> Unit,
    onCancelRefreshClick: () -> Unit,
    onFocusStateChanged: (Boolean) -> Unit,
    canSearch: Boolean = false,
    activeSearchQuery: String? = null,
    searchFocusRequester: FocusRequester = remember { FocusRequester() },
    clearSearchFocusRequester: FocusRequester = remember { FocusRequester() },
    onSearchClick: () -> Unit = {},
    onClearSearchClick: () -> Unit = {},
    isSingleRowToolbar: Boolean = isWideLayout,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(12.dp)
    val hasSearch = canSearch && !activeSearchQuery.isNullOrBlank()

    val listBadge: @Composable (Modifier) -> Unit = { badgeModifier ->
        Row(
            modifier = badgeModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.LiveTv,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f, fill = false)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.livetv_active_list_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = extendedColors.mutedText,
                        maxLines = 1,
                    )
                    Text(
                        text = "•",
                        style = MaterialTheme.typography.labelSmall,
                        color = extendedColors.mutedText,
                    )
                    Text(
                        text = lastUpdatedText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("livetv_last_updated"),
                    )
                }
                Text(
                    text = activeListName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("livetv_active_list_name"),
                )
            }
        }
    }

    val actionButtons: @Composable () -> Unit = {
        if (canSearch) {
            LiveTvToolbarButton(
                label = stringResource(R.string.livetv_search_button),
                icon = Icons.Filled.Search,
                primary = hasSearch,
                contentDescription = stringResource(R.string.cd_livetv_search),
                focusRequester = searchFocusRequester,
                leftRequester = FocusRequester.Cancel,
                rightRequester = if (hasSearch) clearSearchFocusRequester else switchListFocusRequester,
                upRequester = activeTabFocusRequester,
                downRequester = downFocusRequester,
                onClick = onSearchClick,
                onFocusChanged = onFocusStateChanged,
                modifier = Modifier.testTag("livetv_search_button"),
            )

            if (hasSearch) {
                LiveTvToolbarButton(
                    label = stringResource(R.string.livetv_search_clear_button),
                    icon = Icons.Filled.Close,
                    primary = false,
                    contentDescription = stringResource(R.string.cd_livetv_clear_search),
                    focusRequester = clearSearchFocusRequester,
                    leftRequester = searchFocusRequester,
                    rightRequester = switchListFocusRequester,
                    upRequester = activeTabFocusRequester,
                    downRequester = downFocusRequester,
                    onClick = onClearSearchClick,
                    onFocusChanged = onFocusStateChanged,
                    modifier = Modifier.testTag("livetv_clear_search_button"),
                )
            }
        }

        LiveTvToolbarButton(
            label = stringResource(R.string.livetv_switch_list_button),
            icon = Icons.Filled.SwapHoriz,
            primary = false,
            contentDescription = stringResource(R.string.cd_livetv_switch_list),
            focusRequester = switchListFocusRequester,
            leftRequester = when {
                hasSearch -> clearSearchFocusRequester
                canSearch -> searchFocusRequester
                else -> FocusRequester.Cancel
            },
            rightRequester = refreshFocusRequester,
            upRequester = activeTabFocusRequester,
            downRequester = downFocusRequester,
            onClick = onSwitchListClick,
            onFocusChanged = onFocusStateChanged,
            modifier = Modifier.testTag("livetv_switch_list_button"),
        )

        LiveTvToolbarButton(
            label = stringResource(
                if (isRefreshing) R.string.livetv_cancel_button else R.string.livetv_refresh_button,
            ),
            icon = if (isRefreshing) Icons.Filled.Close else Icons.Filled.Refresh,
            primary = !isRefreshing && !hasSearch,
            contentDescription = stringResource(R.string.cd_livetv_refresh),
            focusRequester = refreshFocusRequester,
            leftRequester = switchListFocusRequester,
            rightRequester = FocusRequester.Cancel,
            upRequester = activeTabFocusRequester,
            downRequester = downFocusRequester,
            onClick = if (isRefreshing) onCancelRefreshClick else onRefreshClick,
            onFocusChanged = onFocusStateChanged,
            modifier = Modifier.testTag(
                if (isRefreshing) "livetv_cancel_refresh_button" else "livetv_refresh_button",
            ),
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, extendedColors.divider, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("livetv_toolbar"),
    ) {
        if (isSingleRowToolbar) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                listBadge(Modifier.weight(1f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    actionButtons()
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                listBadge(Modifier.fillMaxWidth())
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    actionButtons()
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveTvToolbarButton(
    label: String,
    icon: ImageVector,
    primary: Boolean,
    contentDescription: String?,
    focusRequester: FocusRequester,
    leftRequester: FocusRequester,
    rightRequester: FocusRequester,
    upRequester: FocusRequester,
    downRequester: FocusRequester,
    onClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val shape = RoundedCornerShape(10.dp)
    val containerColor = when {
        primary && isPressed -> MaterialTheme.colorScheme.secondary
        primary && isFocused -> MaterialTheme.colorScheme.primary
        primary -> extendedColors.tabSelectedContainer
        isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
    }
    val contentColor = when {
        primary && isFocused -> MaterialTheme.colorScheme.onPrimary
        primary -> MaterialTheme.colorScheme.primary
        isFocused || isHovered -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = when {
        isFocused -> extendedColors.focusRing
        isHovered -> extendedColors.focusRing.copy(alpha = 0.6f)
        primary -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
        else -> extendedColors.divider
    }

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .focusRequester(focusRequester)
            .focusProperties {
                left = leftRequester
                right = rightRequester
                up = upRequester
                down = downRequester
            }
            .onFocusChanged { state ->
                if (state.isFocused) onFocusChanged(true)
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
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(18.dp),
        )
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
fun LiveTvProgressBanner(
    loadedCount: Int,
    onCancelClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(extendedColors.tabSelectedContainer)
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f), shape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("livetv_progress_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            trackColor = extendedColors.divider,
            strokeWidth = 2.5.dp,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = if (loadedCount > 0) {
                stringResource(R.string.livetv_loading_progress, loadedCount)
            } else {
                stringResource(R.string.livetv_loading_starting)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        val interactionSource = remember { MutableInteractionSource() }
        val isFocused by interactionSource.collectIsFocusedAsState()
        Box(
            modifier = Modifier
                .heightIn(min = 38.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (isFocused) extendedColors.liveBadge else MaterialTheme.colorScheme.surfaceVariant,
                )
                .border(
                    width = if (isFocused) 2.dp else 1.dp,
                    color = if (isFocused) extendedColors.focusHalo else extendedColors.divider,
                    shape = RoundedCornerShape(8.dp),
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(color = MaterialTheme.colorScheme.primary),
                    role = Role.Button,
                    onClick = onCancelClick,
                )
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("livetv_banner_cancel_button"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.livetv_cancel_button),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
fun LiveTvErrorBanner(
    message: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(extendedColors.liveBadge.copy(alpha = 0.14f))
            .border(1.dp, extendedColors.liveBadge.copy(alpha = 0.65f), shape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("livetv_error_banner"),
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
            modifier = Modifier.weight(1f),
        )
        CompactPillButton(
            label = stringResource(R.string.livetv_retry_button),
            onClick = onRetry,
            testTag = "livetv_error_retry_button",
        )
        CompactPillButton(
            label = stringResource(R.string.livetv_dismiss_error),
            onClick = onDismiss,
            testTag = "livetv_error_dismiss_button",
        )
    }
}

@Composable
private fun CompactPillButton(
    label: String,
    onClick: () -> Unit,
    testTag: String,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .testTag(testTag)
            .clip(shape)
            .background(
                if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
            )
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) extendedColors.focusHalo else extendedColors.divider,
                shape = shape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (isFocused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * Logo de canal con carga perezosa (solo mientras el ítem está visible en pantalla),
 * submuestreo en memoria (caché LRU máx. 4 MB) y fallback limpio con las iniciales del canal.
 */
@Composable
fun ChannelLogoAvatar(
    channelName: String,
    logoUrl: String?,
    isFocused: Boolean,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val initials = remember(channelName) {
        ChannelLogoCache.extractChannelInitials(channelName)
    }
    var bitmap by remember(logoUrl) {
        mutableStateOf<Bitmap?>(ChannelLogoCache.getCached(logoUrl))
    }

    LaunchedEffect(logoUrl) {
        if (bitmap == null && !logoUrl.isNullOrBlank()) {
            bitmap = ChannelLogoCache.loadLogo(logoUrl)
        }
    }

    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(shape)
            .background(
                if (bitmap != null) {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f)
                } else {
                    extendedColors.tabSelectedContainer
                },
            )
            .border(
                width = 1.dp,
                color = if (isFocused) extendedColors.focusRing.copy(alpha = 0.7f) else extendedColors.divider,
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val loadedBitmap = bitmap
        if (loadedBitmap != null) {
            Image(
                bitmap = loadedBitmap.asImageBitmap(),
                contentDescription = stringResource(R.string.cd_livetv_channel_logo, channelName),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            )
        } else {
            Text(
                text = initials,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CategoryRowItem(
    category: ChannelCategory,
    isSelected: Boolean,
    focusRequester: FocusRequester,
    upRequester: FocusRequester?,
    rightRequester: FocusRequester?,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    isFavoritesCategory: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(10.dp)
    val displayTitle = if (isFavoritesCategory) {
        stringResource(R.string.livetv_category_favorites)
    } else {
        category.groupTitle
    }

    val backgroundColor = when {
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        isSelected -> extendedColors.tabSelectedContainer
        else -> Color.Transparent
    }
    val borderColor = when {
        isFocused -> extendedColors.focusRing
        isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
        else -> Color.Transparent
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .semantics { selected = isSelected }
            .focusRequester(focusRequester)
            .focusProperties {
                left = FocusRequester.Cancel
                if (rightRequester != null) {
                    right = rightRequester
                }
                if (upRequester != null) {
                    up = upRequester
                }
            }
            .onFocusChanged { state ->
                if (state.isFocused) onFocused()
            }
            .clip(shape)
            .background(backgroundColor)
            .then(
                if (borderColor != Color.Transparent) {
                    Modifier.border(if (isFocused) 2.5.dp else 1.dp, borderColor, shape)
                } else {
                    Modifier
                },
            )
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (isSelected || isFocused) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(22.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.primary),
            )
        }

        if (isFavoritesCategory) {
            Icon(
                imageVector = Icons.Filled.Favorite,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }

        Text(
            text = displayTitle,
            style = MaterialTheme.typography.bodyMedium,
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

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(
                    if (isFocused) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                )
                .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text(
                text = category.channelCount.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = if (isFocused || isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    extendedColors.mutedText
                },
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
fun CategoryChipItem(
    category: ChannelCategory,
    isSelected: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    isFavoritesCategory: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(999.dp)
    val displayTitle = if (isFavoritesCategory) {
        stringResource(R.string.livetv_category_favorites)
    } else {
        category.groupTitle
    }

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .semantics { selected = isSelected }
            .focusRequester(focusRequester)
            .onFocusChanged { state ->
                if (state.isFocused) onFocused()
            }
            .clip(shape)
            .background(
                when {
                    isFocused -> extendedColors.tabFocusedContainer
                    isSelected -> extendedColors.tabSelectedContainer
                    else -> MaterialTheme.colorScheme.surface
                },
            )
            .border(
                width = if (isFocused) 2.5.dp else 1.dp,
                color = when {
                    isFocused -> extendedColors.focusRing
                    isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                    else -> extendedColors.divider
                },
                shape = shape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (isFavoritesCategory) {
            Icon(
                imageVector = Icons.Filled.Favorite,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = displayTitle,
            style = MaterialTheme.typography.labelLarge,
            color = if (isFocused || isSelected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            fontWeight = if (isFocused || isSelected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
        Text(
            text = category.channelCount.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun ChannelRowItem(
    channel: Channel,
    numberInCategory: Int,
    focusRequester: FocusRequester,
    leftRequester: FocusRequester?,
    upRequester: FocusRequester?,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    isFavorite: Boolean = false,
    showCategorySubtitle: Boolean = false,
    categoryBadgeText: String? = null,
    listNameBadge: String? = null,
    rightRequester: FocusRequester? = null,
    onToggleFavorite: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val shape = RoundedCornerShape(12.dp)

    val containerColor = when {
        isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val borderColor = when {
        isFocused -> extendedColors.focusRing
        isHovered -> extendedColors.focusRing.copy(alpha = 0.55f)
        else -> extendedColors.divider
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag("livetv_channel_${channel.id}")
            .focusRequester(focusRequester)
            .focusProperties {
                if (leftRequester != null) {
                    left = leftRequester
                }
                right = rightRequester ?: FocusRequester.Cancel
                if (upRequester != null) {
                    up = upRequester
                }
            }
            .onFocusChanged { state ->
                if (state.isFocused) onFocused()
            }
            .onDpadLongPressOk(onLongPress = onToggleFavorite)
            .clip(shape)
            .background(containerColor)
            .border(if (isFocused) 2.5.dp else 1.dp, borderColor, shape)
            .hoverable(interactionSource = interactionSource)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
                onLongClick = onToggleFavorite,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = numberInCategory.toString().padStart(2, '0'),
            style = MaterialTheme.typography.labelLarge,
            color = if (isFocused) MaterialTheme.colorScheme.primary else extendedColors.mutedText,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.widthIn(min = 28.dp),
            textAlign = TextAlign.End,
        )

        ChannelLogoAvatar(
            channelName = channel.name,
            logoUrl = channel.logoUrl,
            isFocused = isFocused,
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = channel.name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val resolvedCategoryChip = (categoryBadgeText ?: channel.groupTitle).takeIf {
                showCategorySubtitle && it.isNotBlank()
            }
            val resolvedListChip = listNameBadge?.takeIf { it.isNotBlank() }
            if (resolvedCategoryChip != null || resolvedListChip != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (resolvedCategoryChip != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (isFocused) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isFocused) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                    } else {
                                        extendedColors.divider
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                )
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                .testTag("livetv_channel_category_chip_${channel.id}"),
                        ) {
                            Text(
                                text = resolvedCategoryChip,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isFocused) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (resolvedListChip != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(extendedColors.tabSelectedContainer)
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                    shape = RoundedCornerShape(999.dp),
                                )
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                .testTag("livetv_channel_list_chip_${channel.id}"),
                        ) {
                            Text(
                                text = resolvedListChip,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (isFavorite) {
            Icon(
                imageVector = Icons.Filled.Favorite,
                contentDescription = stringResource(R.string.livetv_favorite_remove),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(18.dp)
                    .testTag("livetv_channel_fav_badge_${channel.id}"),
            )
        }

        if (isFocused || isHovered) {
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
}

/**
 * Barra compacta de vista previa / información del canal enfocado con botón visible de corazón
 * accesible con D-Pad (▶ desde la lista de canales) o toque para añadir/quitar de Favoritos.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveTvFocusedChannelBar(
    channel: Channel,
    isFavorite: Boolean,
    favoriteButtonFocusRequester: FocusRequester,
    leftRequester: FocusRequester?,
    downRequester: FocusRequester?,
    upRequester: FocusRequester?,
    onToggleFavorite: () -> Unit,
    onFocusStateChanged: (Boolean) -> Unit,
    categoryDisplay: String = channel.groupTitle,
    listNameBadge: String? = null,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val barShape = RoundedCornerShape(12.dp)
    val btnShape = RoundedCornerShape(10.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(barShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, extendedColors.divider, barShape)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("livetv_focused_channel_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ChannelLogoAvatar(
            channelName = channel.name,
            logoUrl = channel.logoUrl,
            isFocused = isFocused,
            modifier = Modifier.size(38.dp),
        )

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = channel.name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitleText = if (!listNameBadge.isNullOrBlank()) {
                "$categoryDisplay • $listNameBadge"
            } else {
                categoryDisplay
            }
            Text(
                text = subtitleText,
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        val btnContainer = when {
            isFocused -> MaterialTheme.colorScheme.primary
            isHovered -> extendedColors.tabHoveredContainer
            isFavorite -> extendedColors.tabSelectedContainer
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
        }
        val btnContent = when {
            isFocused -> MaterialTheme.colorScheme.onPrimary
            isFavorite -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurface
        }
        val btnBorder = when {
            isFocused -> extendedColors.focusHalo
            isFavorite -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
            else -> extendedColors.divider
        }

        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .focusRequester(favoriteButtonFocusRequester)
                .focusProperties {
                    if (leftRequester != null) left = leftRequester
                    right = FocusRequester.Cancel
                    if (upRequester != null) up = upRequester
                    if (downRequester != null) down = downRequester
                }
                .onFocusChanged { state ->
                    if (state.isFocused) onFocusStateChanged(true)
                }
                .clip(btnShape)
                .background(btnContainer)
                .border(if (isFocused) 2.5.dp else 1.dp, btnBorder, btnShape)
                .hoverable(interactionSource = interactionSource)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(color = MaterialTheme.colorScheme.primary),
                    role = Role.Button,
                    onClick = onToggleFavorite,
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .testTag("livetv_focused_favorite_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = stringResource(R.string.cd_livetv_toggle_favorite, channel.name),
                tint = btnContent,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(
                    if (isFavorite) R.string.livetv_favorite_remove else R.string.livetv_favorite_add,
                ),
                style = MaterialTheme.typography.labelLarge,
                color = btnContent,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun LiveTvFavoritesEmptyPane(
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
            .testTag("livetv_favorites_empty"),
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
                imageVector = Icons.Outlined.FavoriteBorder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(34.dp),
            )
            Text(
                text = stringResource(R.string.livetv_favorites_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.livetv_favorites_empty_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveTvEmptyStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String,
    actionIcon: ImageVector,
    actionFocusRequester: FocusRequester,
    upFocusRequester: FocusRequester,
    onActionClick: () -> Unit,
    onFocusStateChanged: (Boolean) -> Unit,
    testTag: String,
    actionTestTag: String,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val cardShape = RoundedCornerShape(16.dp)

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .testTag(testTag)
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
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(1.5.dp, extendedColors.divider, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp),
                )
            }

            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )

            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(6.dp))

            val interactionSource = remember { MutableInteractionSource() }
            val isFocused by interactionSource.collectIsFocusedAsState()
            val isHovered by interactionSource.collectIsHoveredAsState()
            val buttonShape = RoundedCornerShape(12.dp)

            Row(
                modifier = Modifier
                    .heightIn(min = 50.dp)
                    .testTag(actionTestTag)
                    .focusRequester(actionFocusRequester)
                    .focusProperties {
                        up = upFocusRequester
                        down = FocusRequester.Cancel
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    }
                    .onFocusChanged { state ->
                        onFocusStateChanged(state.isFocused)
                    }
                    .clip(buttonShape)
                    .background(
                        when {
                            isFocused -> MaterialTheme.colorScheme.primary
                            isHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
                            else -> extendedColors.tabSelectedContainer
                        },
                    )
                    .border(
                        width = if (isFocused) 2.5.dp else 1.5.dp,
                        color = if (isFocused) extendedColors.focusHalo else MaterialTheme.colorScheme.primary,
                        shape = buttonShape,
                    )
                    .hoverable(interactionSource = interactionSource)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = ripple(color = MaterialTheme.colorScheme.onPrimary),
                        role = Role.Button,
                        onClick = onActionClick,
                    )
                    .padding(horizontal = 22.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = actionIcon,
                    contentDescription = null,
                    tint = if (isFocused || isHovered) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isFocused || isHovered) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
fun SwitchIptvListDialog(
    lists: List<IptvList>,
    activeListId: Long?,
    onSelect: (IptvList) -> Unit,
    onDismiss: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val itemRequesters = remember(lists) {
        List(lists.size) { FocusRequester() }
    }
    val selectedIndex = remember(lists, activeListId) {
        lists.indexOfFirst { it.id == activeListId }.coerceAtLeast(0)
    }

    LaunchedEffect(selectedIndex, lists) {
        itemRequesters.getOrNull(selectedIndex)?.requestFocus()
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
                .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.6f), dialogShape)
                .padding(22.dp)
                .testTag("livetv_switch_list_dialog"),
        ) {
            Text(
                text = stringResource(R.string.livetv_switch_dialog_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Spacer(modifier = Modifier.height(14.dp))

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
                    val isSelected = item.id == activeListId
                    val interactionSource = remember { MutableInteractionSource() }
                    val isFocused by interactionSource.collectIsFocusedAsState()
                    val itemShape = RoundedCornerShape(10.dp)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .testTag("livetv_dialog_list_${item.id}")
                            .focusRequester(itemRequesters[index])
                            .clip(itemShape)
                            .background(
                                when {
                                    isFocused -> extendedColors.tabFocusedContainer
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
                            .clickable(
                                interactionSource = interactionSource,
                                indication = ripple(color = MaterialTheme.colorScheme.primary),
                                role = Role.RadioButton,
                                onClick = { onSelect(item) },
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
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

                        Spacer(modifier = Modifier.width(12.dp))

                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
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
                text = stringResource(R.string.livetv_switch_dialog_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
            )
        }
    }
}
