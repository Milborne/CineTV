package com.example.ui.catalog

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.catalog.CatalogImageCache
import com.example.data.catalog.CatalogItem
import com.example.data.catalog.CatalogMediaType
import com.example.ui.theme.LocalCineTvColors

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CatalogToolbar(
    categoryDisplayName: String,
    activeSearchQuery: String?,
    itemsCount: Int,
    isWideLayout: Boolean,
    categoryFocusRequester: FocusRequester,
    searchFocusRequester: FocusRequester,
    clearSearchFocusRequester: FocusRequester,
    activeTabFocusRequester: FocusRequester,
    downFocusRequester: FocusRequester,
    onCategoryClick: () -> Unit,
    onSearchClick: () -> Unit,
    onClearSearchClick: () -> Unit,
    onFocusStateChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(12.dp)
    val hasSearch = !activeSearchQuery.isNullOrBlank()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, extendedColors.divider, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("catalog_toolbar"),
    ) {
        if (isWideLayout) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CatalogToolbarButton(
                    label = stringResource(R.string.catalog_category_button_label, categoryDisplayName),
                    leadingIcon = Icons.Filled.Category,
                    trailingIcon = Icons.Filled.KeyboardArrowDown,
                    primary = !hasSearch,
                    contentDescription = stringResource(R.string.cd_catalog_category_selector),
                    focusRequester = categoryFocusRequester,
                    leftRequester = FocusRequester.Cancel,
                    rightRequester = searchFocusRequester,
                    upRequester = activeTabFocusRequester,
                    downRequester = downFocusRequester,
                    onClick = onCategoryClick,
                    onFocusChanged = onFocusStateChanged,
                    modifier = Modifier.testTag("catalog_category_button"),
                )

                CatalogToolbarButton(
                    label = stringResource(R.string.catalog_search_button),
                    leadingIcon = Icons.Filled.Search,
                    trailingIcon = null,
                    primary = hasSearch,
                    contentDescription = stringResource(R.string.cd_catalog_search),
                    focusRequester = searchFocusRequester,
                    leftRequester = categoryFocusRequester,
                    rightRequester = if (hasSearch) clearSearchFocusRequester else FocusRequester.Cancel,
                    upRequester = activeTabFocusRequester,
                    downRequester = downFocusRequester,
                    onClick = onSearchClick,
                    onFocusChanged = onFocusStateChanged,
                    modifier = Modifier.testTag("catalog_search_button"),
                )

                if (hasSearch && activeSearchQuery != null) {
                    CatalogToolbarButton(
                        label = stringResource(R.string.catalog_search_clear_button),
                        leadingIcon = Icons.Filled.Close,
                        trailingIcon = null,
                        primary = false,
                        contentDescription = stringResource(R.string.cd_catalog_clear_search),
                        focusRequester = clearSearchFocusRequester,
                        leftRequester = searchFocusRequester,
                        rightRequester = FocusRequester.Cancel,
                        upRequester = activeTabFocusRequester,
                        downRequester = downFocusRequester,
                        onClick = onClearSearchClick,
                        onFocusChanged = onFocusStateChanged,
                        modifier = Modifier.testTag("catalog_clear_search_button"),
                    )

                    Text(
                        text = stringResource(R.string.catalog_search_results_label, activeSearchQuery),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 6.dp)
                            .testTag("catalog_active_search_label"),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                if (itemsCount > 0) {
                    Text(
                        text = if (itemsCount == 1) {
                            stringResource(R.string.catalog_items_count_one)
                        } else {
                            stringResource(R.string.catalog_items_count_other, itemsCount)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = extendedColors.mutedText,
                        maxLines = 1,
                        modifier = Modifier.testTag("catalog_items_count"),
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CatalogToolbarButton(
                        label = categoryDisplayName,
                        leadingIcon = Icons.Filled.Category,
                        trailingIcon = Icons.Filled.KeyboardArrowDown,
                        primary = !hasSearch,
                        contentDescription = stringResource(R.string.cd_catalog_category_selector),
                        focusRequester = categoryFocusRequester,
                        leftRequester = FocusRequester.Cancel,
                        rightRequester = searchFocusRequester,
                        upRequester = activeTabFocusRequester,
                        downRequester = downFocusRequester,
                        onClick = onCategoryClick,
                        onFocusChanged = onFocusStateChanged,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("catalog_category_button"),
                    )

                    CatalogToolbarButton(
                        label = stringResource(R.string.catalog_search_button),
                        leadingIcon = Icons.Filled.Search,
                        trailingIcon = null,
                        primary = hasSearch,
                        contentDescription = stringResource(R.string.cd_catalog_search),
                        focusRequester = searchFocusRequester,
                        leftRequester = categoryFocusRequester,
                        rightRequester = if (hasSearch) clearSearchFocusRequester else FocusRequester.Cancel,
                        upRequester = activeTabFocusRequester,
                        downRequester = downFocusRequester,
                        onClick = onSearchClick,
                        onFocusChanged = onFocusStateChanged,
                        modifier = Modifier.testTag("catalog_search_button"),
                    )
                }

                if (hasSearch && activeSearchQuery != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.catalog_search_results_label, activeSearchQuery),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("catalog_active_search_label"),
                        )
                        CatalogToolbarButton(
                            label = stringResource(R.string.catalog_search_clear_button),
                            leadingIcon = Icons.Filled.Close,
                            trailingIcon = null,
                            primary = false,
                            contentDescription = stringResource(R.string.cd_catalog_clear_search),
                            focusRequester = clearSearchFocusRequester,
                            leftRequester = searchFocusRequester,
                            rightRequester = FocusRequester.Cancel,
                            upRequester = searchFocusRequester,
                            downRequester = downFocusRequester,
                            onClick = onClearSearchClick,
                            onFocusChanged = onFocusStateChanged,
                            modifier = Modifier.testTag("catalog_clear_search_button"),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CatalogToolbarButton(
    label: String,
    leadingIcon: ImageVector,
    trailingIcon: ImageVector?,
    primary: Boolean,
    contentDescription: String,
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
        primary -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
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
                onClickLabel = contentDescription,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = leadingIcon,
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
            overflow = TextOverflow.Ellipsis,
        )
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * Carga perezosa de póster usando [CatalogImageCache] (caché LRU máx. 6 MB, submuestreo,
 * cancelación automática al salir de pantalla). Reutilizado en grilla y pantalla de detalle.
 */
@Composable
fun CatalogPosterImage(
    title: String,
    posterUrl: String?,
    mediaType: CatalogMediaType,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val surfaceColor = MaterialTheme.colorScheme.surface
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val placeholderBrush = remember(surfaceColor, surfaceVariant) {
        Brush.verticalGradient(
            colors = listOf(surfaceVariant, surfaceColor),
        )
    }

    var bitmap by remember(posterUrl) {
        mutableStateOf<Bitmap?>(CatalogImageCache.getCachedPoster(posterUrl))
    }

    LaunchedEffect(posterUrl) {
        if (bitmap == null && !posterUrl.isNullOrBlank()) {
            bitmap = CatalogImageCache.loadPoster(posterUrl)
        }
    }

    Box(
        modifier = modifier
            .background(brush = placeholderBrush),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = stringResource(R.string.cd_catalog_poster, title),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(12.dp),
            ) {
                Icon(
                    imageVector = if (mediaType == CatalogMediaType.MOVIE) {
                        Icons.Filled.Movie
                    } else {
                        Icons.Filled.Tv
                    },
                    contentDescription = stringResource(R.string.cd_catalog_poster, title),
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                    modifier = Modifier.size(34.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.mutedText,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CatalogPosterCard(
    item: CatalogItem,
    focusRequester: FocusRequester,
    upRequester: FocusRequester?,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val cardShape = RoundedCornerShape(12.dp)
    val containerColor = when {
        isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val borderColor = when {
        isFocused -> extendedColors.focusRing
        isHovered -> extendedColors.focusRing.copy(alpha = 0.6f)
        else -> extendedColors.divider
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("catalog_poster_card_${item.id}")
            .focusRequester(focusRequester)
            .focusProperties {
                if (upRequester != null) {
                    up = upRequester
                }
            }
            .onFocusChanged { state ->
                if (state.isFocused) onFocused()
            }
            .clip(cardShape)
            .background(containerColor)
            .border(if (isFocused) 2.5.dp else 1.dp, borderColor, cardShape)
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
        ) {
            CatalogPosterImage(
                title = item.name,
                posterUrl = item.posterUrl,
                mediaType = item.type,
                modifier = Modifier.fillMaxSize(),
            )

            if (!item.imdbRating.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.84f))
                        .border(1.dp, extendedColors.divider, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "★ ${item.imdbRating}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.labelLarge,
                color = if (isFocused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                fontWeight = if (isFocused) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Text(
                text = item.year ?: " ",
                style = MaterialTheme.typography.labelSmall,
                color = if (isFocused) MaterialTheme.colorScheme.primary else extendedColors.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CatalogStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String,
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
                .widthIn(max = 520.dp)
                .testTag(testTag)
                .clip(cardShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, extendedColors.divider, cardShape)
                .padding(horizontal = 28.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(1.dp, extendedColors.divider, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp),
                )
            }

            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )

            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(4.dp))

            val interactionSource = remember { MutableInteractionSource() }
            val isFocused by interactionSource.collectIsFocusedAsState()
            val isHovered by interactionSource.collectIsHoveredAsState()
            val buttonShape = RoundedCornerShape(12.dp)

            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(actionTestTag)
                    .focusRequester(actionFocusRequester)
                    .focusProperties {
                        up = upFocusRequester
                        down = FocusRequester.Cancel
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    }
                    .onFocusChanged { state ->
                        if (state.isFocused) onFocusStateChanged(true)
                    }
                    .clip(buttonShape)
                    .background(
                        when {
                            isFocused -> MaterialTheme.colorScheme.primary
                            isHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = null,
                    tint = if (isFocused || isHovered) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(18.dp),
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
fun CatalogInitialLoadingState(
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("catalog_loading_state"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 3.dp,
                modifier = Modifier.size(38.dp),
            )
            Text(
                text = stringResource(R.string.catalog_loading_initial),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
