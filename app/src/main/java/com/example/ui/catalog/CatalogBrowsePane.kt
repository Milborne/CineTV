package com.example.ui.catalog

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.CineTvApplication
import com.example.R
import com.example.data.catalog.CatalogCache
import com.example.data.catalog.CatalogItem
import com.example.data.catalog.CatalogMediaType
import com.example.data.catalog.CatalogRepository
import com.example.data.catalog.CinemetaCatalogProvider
import com.example.ui.theme.LocalCineTvColors

@Composable
fun CatalogBrowsePane(
    mediaType: CatalogMediaType,
    contentFocusRequester: FocusRequester,
    activeTabFocusRequester: FocusRequester,
    onFocusStateChanged: (Boolean) -> Unit,
    onOpenDetail: (CatalogItem) -> Unit,
    returnFocusToItemId: String? = null,
    onItemFocusRestored: () -> Unit = {},
    viewModel: CatalogViewModel = rememberCatalogViewModel(),
    modifier: Modifier = Modifier,
) {
    val allState by viewModel.uiState.collectAsStateWithLifecycle()
    val tabState = allState.stateFor(mediaType)
    val extendedColors = LocalCineTvColors.current

    val searchFocusRequester = remember { FocusRequester() }
    val clearSearchFocusRequester = remember { FocusRequester() }
    val stateActionFocusRequester = remember { FocusRequester() }
    val gridState = rememberLazyGridState()

    val posterFocusRequesters = remember(tabState.items) {
        tabState.items.associate { it.id to FocusRequester() }
    }

    var isGenreDialogOpen by remember(mediaType) { mutableStateOf(false) }
    var isSearchDialogOpen by remember(mediaType) { mutableStateOf(false) }
    var restoreFocusAfterDialog by remember(mediaType) { mutableStateOf<FocusRequester?>(null) }
    var lastFocusedItemId by remember(mediaType, tabState.selectedGenre, tabState.activeSearchQuery) {
        mutableStateOf<String?>(null)
    }

    // Cargar catálogo inicial y géneros del manifiesto al entrar a la pestaña.
    LaunchedEffect(mediaType) {
        viewModel.ensureLoaded(mediaType)
    }

    // Restaurar foco en la barra superior del catálogo al cerrar el diálogo de géneros o búsqueda.
    LaunchedEffect(isGenreDialogOpen, isSearchDialogOpen) {
        if (!isGenreDialogOpen && !isSearchDialogOpen) {
            val target = restoreFocusAfterDialog
            if (target != null) {
                restoreFocusAfterDialog = null
                withFrameNanos { }
                runCatching { target.requestFocus() }
            }
        }
    }

    // Restaurar foco exactamente en el ítem que se abrió al volver desde la pantalla de detalle.
    LaunchedEffect(returnFocusToItemId, tabState.items) {
        val targetId = returnFocusToItemId ?: return@LaunchedEffect
        val targetIndex = tabState.items.indexOfFirst { it.id == targetId }
        if (targetIndex >= 0) {
            lastFocusedItemId = targetId
            gridState.scrollToItem(targetIndex)
            withFrameNanos { }
            withFrameNanos { }
            runCatching {
                posterFocusRequesters[targetId]?.requestFocus()
            }
            onFocusStateChanged(true)
            onItemFocusRestored()
        } else if (tabState.hasLoadedOnce && !tabState.isLoadingInitial) {
            // Si el ítem ya no está presente, devolver foco al selector de categoría limpiamente.
            runCatching { contentFocusRequester.requestFocus() }
            onItemFocusRestored()
        }
    }

    // Scroll infinito también para navegación táctil/mouse (además del disparador por foco D-Pad).
    val lastVisibleIndex by remember(gridState) {
        derivedStateOf {
            gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        }
    }
    LaunchedEffect(lastVisibleIndex, tabState.items.size, tabState.hasMore, tabState.isLoadingMore) {
        if (lastVisibleIndex >= 0 && tabState.items.isNotEmpty()) {
            viewModel.onItemApproachingEnd(mediaType, lastVisibleIndex)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("catalog_browse_pane_${mediaType.apiValue}"),
    ) {
        val isWideLayout = maxWidth >= 560.dp
        val columns = remember(maxWidth) {
            val horizontalGaps = 12.dp
            val targetCardWidth = 172.dp
            val computed = ((maxWidth + horizontalGaps) / (targetCardWidth + horizontalGaps)).toInt()
            computed.coerceIn(2, 6)
        }

        val categoryLabel = tabState.selectedGenre?.displayName
            ?: stringResource(R.string.catalog_category_popular)

        val preferredGridRequester = remember(tabState.items, lastFocusedItemId, posterFocusRequesters) {
            lastFocusedItemId?.let { posterFocusRequesters[it] }
                ?: tabState.items.firstOrNull()?.let { posterFocusRequesters[it.id] }
        }
        val toolbarDownRequester = when {
            preferredGridRequester != null -> preferredGridRequester
            tabState.errorMessage != null || (tabState.hasLoadedOnce && tabState.items.isEmpty()) -> stateActionFocusRequester
            else -> FocusRequester.Default
        }

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CatalogToolbar(
                categoryDisplayName = categoryLabel,
                activeSearchQuery = tabState.activeSearchQuery,
                itemsCount = tabState.items.size,
                isWideLayout = isWideLayout,
                categoryFocusRequester = contentFocusRequester,
                searchFocusRequester = searchFocusRequester,
                clearSearchFocusRequester = clearSearchFocusRequester,
                activeTabFocusRequester = activeTabFocusRequester,
                downFocusRequester = toolbarDownRequester,
                onCategoryClick = {
                    viewModel.refreshGenresIfNeeded(mediaType)
                    restoreFocusAfterDialog = contentFocusRequester
                    isGenreDialogOpen = true
                },
                onSearchClick = {
                    restoreFocusAfterDialog = searchFocusRequester
                    isSearchDialogOpen = true
                },
                onClearSearchClick = {
                    viewModel.clearSearch(mediaType)
                },
                onFocusStateChanged = onFocusStateChanged,
            )

            when {
                tabState.isLoadingInitial && tabState.items.isEmpty() -> {
                    CatalogInitialLoadingState(modifier = Modifier.weight(1f))
                }

                tabState.errorMessage != null && tabState.items.isEmpty() -> {
                    CatalogStateCard(
                        icon = Icons.Filled.CloudOff,
                        title = stringResource(R.string.catalog_error_title),
                        subtitle = tabState.errorMessage,
                        actionLabel = stringResource(R.string.catalog_retry_button),
                        actionFocusRequester = stateActionFocusRequester,
                        upFocusRequester = contentFocusRequester,
                        onActionClick = { viewModel.retry(mediaType) },
                        onFocusStateChanged = onFocusStateChanged,
                        testTag = "catalog_error_state",
                        actionTestTag = "catalog_retry_button",
                        modifier = Modifier.weight(1f),
                    )
                }

                tabState.hasLoadedOnce && tabState.items.isEmpty() -> {
                    val activeQuery = tabState.activeSearchQuery
                    CatalogStateCard(
                        icon = Icons.Filled.SearchOff,
                        title = stringResource(R.string.catalog_empty_title),
                        subtitle = if (activeQuery != null) {
                            stringResource(R.string.catalog_empty_search_subtitle, activeQuery)
                        } else {
                            stringResource(R.string.catalog_empty_subtitle)
                        },
                        actionLabel = if (activeQuery != null) {
                            stringResource(R.string.catalog_back_to_popular_button)
                        } else {
                            stringResource(R.string.catalog_retry_button)
                        },
                        actionFocusRequester = stateActionFocusRequester,
                        upFocusRequester = contentFocusRequester,
                        onActionClick = {
                            if (activeQuery != null) {
                                viewModel.clearSearch(mediaType)
                            } else {
                                viewModel.retry(mediaType)
                            }
                        },
                        onFocusStateChanged = onFocusStateChanged,
                        testTag = "catalog_empty_state",
                        actionTestTag = "catalog_empty_action_button",
                        modifier = Modifier.weight(1f),
                    )
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        state = gridState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("catalog_poster_grid"),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(bottom = 20.dp),
                    ) {
                        itemsIndexed(
                            items = tabState.items,
                            key = { _, item -> item.id },
                        ) { index, item ->
                            val requester = posterFocusRequesters.getValue(item.id)
                            CatalogPosterCard(
                                item = item,
                                focusRequester = requester,
                                upRequester = if (index < columns) contentFocusRequester else null,
                                onFocused = {
                                    onFocusStateChanged(true)
                                    lastFocusedItemId = item.id
                                    viewModel.onItemApproachingEnd(mediaType, index)
                                },
                                onClick = {
                                    lastFocusedItemId = item.id
                                    onOpenDetail(item)
                                },
                            )
                        }

                        // Pie de grilla: cargando más, error de paginación o aviso sutil de tope/fin
                        if (tabState.isLoadingMore) {
                            item(
                                key = "__loading_more__",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 14.dp)
                                        .testTag("catalog_loading_more"),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(
                                        color = MaterialTheme.colorScheme.primary,
                                        strokeWidth = 2.5.dp,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.catalog_loading_more),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else if (tabState.paginationErrorMessage != null) {
                            item(
                                key = "__pagination_error__",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                PaginationRetryFooter(
                                    message = tabState.paginationErrorMessage,
                                    onRetry = { viewModel.loadNextPage(mediaType) },
                                )
                            }
                        } else if (tabState.reachedItemCap) {
                            item(
                                key = "__cap_notice__",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.catalog_cap_reached_notice,
                                        CatalogViewModel.MAX_IN_MEMORY_ITEMS,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extendedColors.mutedText,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                        .testTag("catalog_cap_notice"),
                                )
                            }
                        } else if (!tabState.hasMore && tabState.items.isNotEmpty()) {
                            item(
                                key = "__end_notice__",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                Text(
                                    text = stringResource(R.string.catalog_end_of_list_notice),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extendedColors.mutedText,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp)
                                        .testTag("catalog_end_notice"),
                                )
                            }
                        }
                    }

                    if (isWideLayout) {
                        Text(
                            text = stringResource(R.string.catalog_dpad_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = extendedColors.mutedText,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }

    if (isGenreDialogOpen) {
        GenrePickerDialog(
            genres = tabState.availableGenres,
            selectedGenre = tabState.selectedGenre,
            onSelect = { selected ->
                viewModel.selectGenre(mediaType, selected)
                isGenreDialogOpen = false
            },
            onDismiss = {
                isGenreDialogOpen = false
            },
        )
    }

    if (isSearchDialogOpen) {
        CatalogSearchDialog(
            mediaType = mediaType,
            initialQuery = tabState.activeSearchQuery.orEmpty(),
            onSearch = { query ->
                viewModel.submitSearch(mediaType, query)
                isSearchDialogOpen = false
            },
            onDismiss = {
                isSearchDialogOpen = false
            },
        )
    }
}

@Composable
private fun PaginationRetryFooter(
    message: String,
    onRetry: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val pillShape = RoundedCornerShape(10.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
            .testTag("catalog_pagination_error_footer"),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = Modifier
                .heightIn(min = 42.dp)
                .clip(pillShape)
                .background(
                    if (isFocused) MaterialTheme.colorScheme.primary else extendedColors.tabSelectedContainer,
                )
                .border(
                    width = if (isFocused) 2.dp else 1.dp,
                    color = if (isFocused) extendedColors.focusHalo else MaterialTheme.colorScheme.primary,
                    shape = pillShape,
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(color = MaterialTheme.colorScheme.primary),
                    role = Role.Button,
                    onClick = onRetry,
                )
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .testTag("catalog_pagination_retry_button"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.catalog_retry_button),
                style = MaterialTheme.typography.labelMedium,
                color = if (isFocused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun rememberCatalogViewModel(): CatalogViewModel {
    val appContext = LocalContext.current.applicationContext
    val factory = remember(appContext) {
        val repository = resolveCatalogRepository(appContext)
        CatalogViewModel.provideFactory(repository)
    }
    return viewModel(factory = factory)
}

internal fun resolveCatalogRepository(appContext: Context): CatalogRepository {
    val cineTvApp = appContext as? CineTvApplication
    if (cineTvApp != null) {
        return cineTvApp.catalogRepository
    }
    val cache = CatalogCache(cacheRootDir = appContext.cacheDir)
    return CatalogRepository(
        provider = CinemetaCatalogProvider(cache = cache),
    )
}
