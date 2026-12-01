package com.example.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Settings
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.TvDisplayDefaults

@Composable
fun TopNavigationBar(
    selectedTab: CatalogTab,
    isWideLayout: Boolean,
    isContentFocused: Boolean,
    tabFocusRequesters: Map<CatalogTab, FocusRequester>,
    settingsFocusRequester: FocusRequester,
    contentFocusRequester: FocusRequester,
    onTabSelected: (CatalogTab) -> Unit,
    onTabFocused: (CatalogTab) -> Unit,
    onSettingsClick: () -> Unit,
    onSettingsFocused: () -> Unit,
    favoritesFocusRequester: FocusRequester = remember { FocusRequester() },
    onFavoritesClick: () -> Unit = {},
    onFavoritesFocused: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val tabs = CatalogTab.entries
    val lastTabRequester = tabFocusRequesters.getValue(tabs.last())
    var lastFocusedTab by remember { mutableStateOf<CatalogTab?>(null) }
    var wasSettingsFocused by remember { mutableStateOf(false) }
    var wasFavoritesFocused by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .testTag("top_navigation_bar"),
    ) {
        val barWidth = maxWidth
        // Basado estrictamente en el ancho real disponible en dp (nunca en suposiciones fijas):
        // En pantallas >= 520 dp (cualquier TV con overscan y teléfonos en horizontal) se usa una sola fila.
        val showSingleRow = barWidth >= 520.dp
        val showRemoteLegend = barWidth >= 1120.dp
        val showBrandBadge = barWidth >= 960.dp
        val compactLogo = barWidth < 800.dp
        val compactTabs = barWidth < 820.dp
        val horizontalPadding = when {
            barWidth >= 1040.dp -> 24.dp
            barWidth >= 680.dp -> 14.dp
            else -> 10.dp
        }
        val rowGap = if (barWidth >= 900.dp) 14.dp else 8.dp

        var previousShowSingleRow by remember { mutableStateOf(showSingleRow) }
        LaunchedEffect(showSingleRow) {
            if (previousShowSingleRow != showSingleRow) {
                previousShowSingleRow = showSingleRow
                if (!isContentFocused) {
                    when {
                        wasSettingsFocused -> settingsFocusRequester.requestFocus()
                        wasFavoritesFocused -> favoritesFocusRequester.requestFocus()
                        else -> tabFocusRequesters[lastFocusedTab ?: selectedTab]?.requestFocus()
                    }
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            if (showSingleRow) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = horizontalPadding,
                            vertical = if (barWidth >= 900.dp) 12.dp else 10.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(rowGap),
                ) {
                    CineTvBrandLogo(
                        compact = compactLogo,
                        showSubtitleBadge = showBrandBadge,
                    )

                    // El grupo central ocupa únicamente el espacio restante entre el logo y el engranaje;
                    // cada pestaña tiene tope máximo (<= 220 dp) y nunca se estira para desplazar a las demás.
                    BoxWithConstraints(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        val tabsAreaWidth = maxWidth
                        val tabSpacing = if (tabsAreaWidth < 400.dp) 6.dp else 10.dp
                        val maxPerTab = ((tabsAreaWidth - tabSpacing * (tabs.size - 1)) / tabs.size)
                            .coerceAtMost(TvDisplayDefaults.MaxTopTabWidth)
                            .coerceAtLeast(48.dp)
                        val useCompactTabStyle = compactTabs || maxPerTab < 156.dp

                        Row(
                            modifier = Modifier
                                .focusGroup()
                                .testTag("nav_tabs_group"),
                            horizontalArrangement = Arrangement.spacedBy(tabSpacing, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            tabs.forEachIndexed { index, tab ->
                                val requester = tabFocusRequesters.getValue(tab)
                                val prevRequester = tabs.getOrNull(index - 1)?.let { tabFocusRequesters[it] }
                                val nextRequester = tabs.getOrNull(index + 1)?.let { tabFocusRequesters[it] }
                                    ?: favoritesFocusRequester

                                TvNavigationTab(
                                    tab = tab,
                                    isSelected = tab == selectedTab,
                                    compact = useCompactTabStyle,
                                    maxTabWidth = maxPerTab,
                                    focusRequester = requester,
                                    previousFocusRequester = prevRequester,
                                    nextFocusRequester = nextRequester,
                                    contentFocusRequester = contentFocusRequester,
                                    onSelect = { onTabSelected(tab) },
                                    onFocused = {
                                        lastFocusedTab = tab
                                        wasSettingsFocused = false
                                        wasFavoritesFocused = false
                                        onTabFocused(tab)
                                    },
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (showRemoteLegend) {
                            RemoteKeyLegend()
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        TvFavoritesHeartButton(
                            focusRequester = favoritesFocusRequester,
                            previousFocusRequester = lastTabRequester,
                            nextFocusRequester = settingsFocusRequester,
                            contentFocusRequester = contentFocusRequester,
                            onClick = onFavoritesClick,
                            onFocused = {
                                wasFavoritesFocused = true
                                wasSettingsFocused = false
                                onFavoritesFocused()
                            },
                        )
                        TvSettingsGearButton(
                            focusRequester = settingsFocusRequester,
                            previousFocusRequester = favoritesFocusRequester,
                            contentFocusRequester = contentFocusRequester,
                            onClick = onSettingsClick,
                            onFocused = {
                                wasSettingsFocused = true
                                wasFavoritesFocused = false
                                onSettingsFocused()
                            },
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        CineTvBrandLogo(
                            compact = true,
                            showSubtitleBadge = false,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (barWidth >= 380.dp) {
                                RemoteKeyBadge(
                                    keyLabel = "OK",
                                    actionLabel = stringResource(R.string.hint_dpad_select),
                                )
                            }
                            TvFavoritesHeartButton(
                                focusRequester = favoritesFocusRequester,
                                previousFocusRequester = lastTabRequester,
                                nextFocusRequester = settingsFocusRequester,
                                contentFocusRequester = contentFocusRequester,
                                onClick = onFavoritesClick,
                                onFocused = {
                                    wasFavoritesFocused = true
                                    wasSettingsFocused = false
                                    onFavoritesFocused()
                                },
                            )
                            TvSettingsGearButton(
                                focusRequester = settingsFocusRequester,
                                previousFocusRequester = favoritesFocusRequester,
                                contentFocusRequester = contentFocusRequester,
                                onClick = onSettingsClick,
                                onFocused = {
                                    wasSettingsFocused = true
                                    wasFavoritesFocused = false
                                    onSettingsFocused()
                                },
                            )
                        }
                    }

                    BoxWithConstraints(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        val tabSpacing = 6.dp
                        val maxPerTab = ((maxWidth - tabSpacing * (tabs.size - 1)) / tabs.size)
                            .coerceAtMost(TvDisplayDefaults.MaxTopTabWidth)
                            .coerceAtLeast(48.dp)

                        Row(
                            modifier = Modifier
                                .focusGroup()
                                .testTag("nav_tabs_group"),
                            horizontalArrangement = Arrangement.spacedBy(tabSpacing, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            tabs.forEachIndexed { index, tab ->
                                val requester = tabFocusRequesters.getValue(tab)
                                val prevRequester = tabs.getOrNull(index - 1)?.let { tabFocusRequesters[it] }
                                val nextRequester = tabs.getOrNull(index + 1)?.let { tabFocusRequesters[it] }
                                    ?: favoritesFocusRequester

                                TvNavigationTab(
                                    tab = tab,
                                    isSelected = tab == selectedTab,
                                    compact = true,
                                    maxTabWidth = maxPerTab,
                                    focusRequester = requester,
                                    previousFocusRequester = prevRequester,
                                    nextFocusRequester = nextRequester,
                                    contentFocusRequester = contentFocusRequester,
                                    onSelect = { onTabSelected(tab) },
                                    onFocused = {
                                        lastFocusedTab = tab
                                        wasSettingsFocused = false
                                        wasFavoritesFocused = false
                                        onTabFocused(tab)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = extendedColors.divider,
            )
        }
    }
}

@Composable
private fun CineTvBrandLogo(
    compact: Boolean = false,
    showSubtitleBadge: Boolean = !compact,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    Row(
        modifier = modifier.testTag("cinetv_brand_logo"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(if (compact) 28.dp else 34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = stringResource(R.string.cd_brand_logo),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(if (compact) 18.dp else 22.dp),
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.app_name),
                style = if (compact) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.titleLarge
                },
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
            )
            if (showSubtitleBadge) {
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(extendedColors.tabSelectedContainer)
                        .border(1.dp, extendedColors.divider, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.brand_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvNavigationTab(
    tab: CatalogTab,
    isSelected: Boolean,
    compact: Boolean,
    maxTabWidth: Dp,
    focusRequester: FocusRequester,
    previousFocusRequester: FocusRequester?,
    nextFocusRequester: FocusRequester?,
    contentFocusRequester: FocusRequester,
    onSelect: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val tabShape = RoundedCornerShape(10.dp)

    // Distinct 3-state visual system (Focused/Hovered vs Selected vs Default)
    // Zero shadows or heavy animations to keep frame times flat on 1 GB RAM TV hardware.
    val containerColor = when {
        isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        isSelected -> extendedColors.tabSelectedContainer
        else -> Color.Transparent
    }

    val borderColor = when {
        isFocused -> extendedColors.focusRing
        isHovered -> extendedColors.focusRing.copy(alpha = 0.65f)
        isSelected -> extendedColors.divider
        else -> Color.Transparent
    }

    val borderWidth = when {
        isFocused -> 2.5.dp
        isHovered -> 1.5.dp
        isSelected -> 1.dp
        else -> 0.dp
    }

    val contentColor = when {
        isFocused || isHovered -> MaterialTheme.colorScheme.onSurface
        isSelected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val indicatorColor = when {
        isSelected -> MaterialTheme.colorScheme.primary
        isFocused -> extendedColors.focusHalo.copy(alpha = 0.55f)
        else -> Color.Transparent
    }

    val icon = if (isSelected || isFocused) tab.selectedIcon else tab.unselectedIcon
    val cappedMinWidth = if (maxTabWidth >= 104.dp) 96.dp else 48.dp

    // Indicador inferior dibujado con drawBehind (nunca participa en medición) para evitar
    // que una pestaña seleccionada se expanda al ancho total de la fila.
    Box(
        modifier = modifier
            .widthIn(min = cappedMinWidth, max = maxTabWidth)
            .heightIn(min = 48.dp)
            .testTag(tab.testTag)
            .semantics { selected = isSelected }
            .focusRequester(focusRequester)
            .focusProperties {
                left = previousFocusRequester ?: FocusRequester.Cancel
                right = nextFocusRequester ?: FocusRequester.Cancel
                up = FocusRequester.Cancel
                down = contentFocusRequester
            }
            .onFocusChanged { state ->
                if (state.isFocused) {
                    onFocused()
                }
            }
            .clip(tabShape)
            .background(containerColor)
            .drawBehind {
                if (indicatorColor != Color.Transparent) {
                    val horizontalInset = 14.dp.toPx().coerceAtMost(size.width * 0.2f)
                    val barHeight = 3.dp.toPx()
                    val barWidth = (size.width - horizontalInset * 2f).coerceAtLeast(0f)
                    drawRoundRect(
                        color = indicatorColor,
                        topLeft = Offset(horizontalInset, size.height - barHeight),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                    )
                }
            }
            .then(
                if (borderWidth > 0.dp) {
                    Modifier.border(borderWidth, borderColor, tabShape)
                } else {
                    Modifier
                },
            )
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Tab,
                onClick = {
                    focusRequester.requestFocus()
                    onSelect()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 10.dp else 18.dp,
                vertical = 12.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = stringResource(tab.iconContentDescriptionRes),
                tint = contentColor,
                modifier = Modifier.size(if (compact) 18.dp else 20.dp),
            )
            Spacer(modifier = Modifier.width(if (compact) 6.dp else 8.dp))
            Text(
                text = stringResource(tab.labelRes),
                style = MaterialTheme.typography.labelLarge,
                color = contentColor,
                fontWeight = if (isFocused || isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (tab.isLive && !compact) {
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(extendedColors.liveBadge),
                )
            }
        }
    }
}

@Composable
private fun RemoteKeyLegend(
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RemoteKeyBadge(
            keyLabel = "◀ ▶",
            actionLabel = stringResource(R.string.hint_dpad_navigate),
        )
        RemoteKeyBadge(
            keyLabel = "OK",
            actionLabel = stringResource(R.string.hint_dpad_select),
        )
    }
}

@Composable
private fun RemoteKeyBadge(
    keyLabel: String,
    actionLabel: String,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, extendedColors.divider, RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(
                text = keyLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            text = actionLabel,
            style = MaterialTheme.typography.labelSmall,
            color = extendedColors.mutedText,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvSettingsGearButton(
    focusRequester: FocusRequester,
    previousFocusRequester: FocusRequester,
    contentFocusRequester: FocusRequester,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val buttonShape = RoundedCornerShape(10.dp)
    val containerColor = when {
        isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    }
    val borderColor = when {
        isFocused -> extendedColors.focusRing
        isHovered -> extendedColors.focusRing.copy(alpha = 0.65f)
        else -> extendedColors.divider
    }
    val borderWidth = if (isFocused) 2.5.dp else 1.dp
    val iconTint = if (isFocused || isHovered) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = modifier
            .size(48.dp)
            .testTag("nav_settings_button")
            .focusRequester(focusRequester)
            .focusProperties {
                left = previousFocusRequester
                right = FocusRequester.Cancel
                up = FocusRequester.Cancel
                down = contentFocusRequester
            }
            .onFocusChanged { state ->
                if (state.isFocused) {
                    onFocused()
                }
            }
            .clip(buttonShape)
            .background(containerColor)
            .border(borderWidth, borderColor, buttonShape)
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = {
                    focusRequester.requestFocus()
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isFocused) Icons.Filled.Settings else Icons.Outlined.Settings,
            contentDescription = stringResource(R.string.cd_nav_settings),
            tint = iconTint,
            modifier = Modifier.size(22.dp),
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvFavoritesHeartButton(
    focusRequester: FocusRequester,
    previousFocusRequester: FocusRequester,
    nextFocusRequester: FocusRequester,
    contentFocusRequester: FocusRequester,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val buttonShape = RoundedCornerShape(10.dp)
    val containerColor = when {
        isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    }
    val borderColor = when {
        isFocused -> extendedColors.focusRing
        isHovered -> extendedColors.focusRing.copy(alpha = 0.65f)
        else -> extendedColors.divider
    }
    val borderWidth = if (isFocused) 2.5.dp else 1.dp
    val iconTint = if (isFocused || isHovered) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = modifier
            .size(48.dp)
            .testTag("nav_favorites_button")
            .focusRequester(focusRequester)
            .focusProperties {
                left = previousFocusRequester
                right = nextFocusRequester
                up = FocusRequester.Cancel
                down = contentFocusRequester
            }
            .onFocusChanged { state ->
                if (state.isFocused) {
                    onFocused()
                }
            }
            .clip(buttonShape)
            .background(containerColor)
            .border(borderWidth, borderColor, buttonShape)
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = {
                    focusRequester.requestFocus()
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isFocused) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = stringResource(R.string.cd_nav_favorites),
            tint = iconTint,
            modifier = Modifier.size(22.dp),
        )
    }
}
