package com.example.ui.favorites

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.CineTvApplication
import com.example.R
import com.example.data.catalog.CatalogItem
import com.example.data.catalog.CatalogMediaType
import com.example.data.local.AppDatabase
import com.example.data.local.entity.Channel
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.MediaRepository
import com.example.data.settings.SettingsRepository
import com.example.ui.catalog.resolveCatalogRepository
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding
import kotlinx.coroutines.delay

private const val FAVORITES_FEEDBACK_DURATION_MS = 2_600L

@Composable
fun FavoritesScreen(
    onBack: () -> Unit,
    onOpenCatalogDetail: (CatalogItem, String) -> Unit,
    onOpenLiveChannel: (Channel, String) -> Unit,
    onResumeContinueWatching: (ContinueWatchingItem) -> Unit,
    returnFocusItemKey: String? = null,
    onReturnFocusConsumed: () -> Unit = {},
    viewModel: FavoritesViewModel = rememberFavoritesViewModel(),
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val extendedColors = LocalCineTvColors.current
    val backgroundColor = MaterialTheme.colorScheme.background
    val isTelevision = rememberIsTelevisionDevice()

    val backgroundBrush = remember(extendedColors.gradientTop, backgroundColor) {
        Brush.verticalGradient(
            colors = listOf(extendedColors.gradientTop, backgroundColor),
        )
    }

    val backFocusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val cwRowState = rememberLazyListState()
    val moviesRowState = rememberLazyListState()
    val seriesRowState = rememberLazyListState()

    val itemRequesters = remember { mutableMapOf<String, FocusRequester>() }
    fun requesterFor(key: String): FocusRequester = itemRequesters.getOrPut(key) { FocusRequester() }

    var hasAppliedInitialFocus by remember { mutableStateOf(false) }
    var pendingRemovalPair by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var activeCwDialogItem by remember { mutableStateOf<ContinueWatchingItem?>(null) }

    val orderedSections = remember(
        uiState.continueWatching,
        uiState.movies,
        uiState.series,
        uiState.channels,
    ) {
        uiState.orderedSectionKeys()
    }

    val isTwoColumnChannelsRef = remember { booleanArrayOf(true) }

    suspend fun scrollToItemKey(targetKey: String) {
        var colIndex = 0
        val cwIdx = uiState.continueWatching.indexOfFirst { it.itemKey == targetKey }
        if (cwIdx >= 0) {
            listState.scrollToItem(colIndex)
            cwRowState.scrollToItem(cwIdx)
            return
        }
        if (uiState.continueWatching.isNotEmpty()) colIndex += 2

        val movieIdx = uiState.movies.indexOfFirst { it.itemKey == targetKey }
        if (movieIdx >= 0) {
            listState.scrollToItem(colIndex)
            moviesRowState.scrollToItem(movieIdx)
            return
        }
        if (uiState.movies.isNotEmpty()) colIndex += 2

        val seriesIdx = uiState.series.indexOfFirst { it.itemKey == targetKey }
        if (seriesIdx >= 0) {
            listState.scrollToItem(colIndex)
            seriesRowState.scrollToItem(seriesIdx)
            return
        }
        if (uiState.series.isNotEmpty()) colIndex += 2

        val channelIdx = uiState.channels.indexOfFirst { it.itemKey == targetKey }
        if (channelIdx >= 0) {
            val rowOffset = if (isTwoColumnChannelsRef[0]) channelIdx / 2 else channelIdx
            listState.scrollToItem(colIndex + 1 + rowOffset)
        }
    }

    // Restauración de foco tras volver de Detalle/Reproductor, tras eliminar un elemento o al abrir
    LaunchedEffect(uiState.hasLoaded, returnFocusItemKey, pendingRemovalPair, orderedSections) {
        if (!uiState.hasLoaded) return@LaunchedEffect

        val removal = pendingRemovalPair
        if (removal != null) {
            val (removedKey, nextTargetKey) = removal
            val stillPresent = orderedSections.any { removedKey in it }
            if (!stillPresent) {
                val resolvedTarget = if (nextTargetKey != null && orderedSections.any { nextTargetKey in it }) {
                    nextTargetKey
                } else {
                    FavoritesFocusResolver.resolveInitialFocus(orderedSections, null)
                }
                if (resolvedTarget != null) {
                    scrollToItemKey(resolvedTarget)
                    withFrameNanos { }
                    runCatching { requesterFor(resolvedTarget).requestFocus() }
                } else {
                    withFrameNanos { }
                    runCatching { backFocusRequester.requestFocus() }
                }
                pendingRemovalPair = null
                hasAppliedInitialFocus = true
            }
            return@LaunchedEffect
        }

        if (returnFocusItemKey != null) {
            val resolved = FavoritesFocusResolver.resolveInitialFocus(orderedSections, returnFocusItemKey)
            if (resolved != null) {
                scrollToItemKey(resolved)
                withFrameNanos { }
                runCatching { requesterFor(resolved).requestFocus() }
            } else {
                withFrameNanos { }
                runCatching { backFocusRequester.requestFocus() }
            }
            onReturnFocusConsumed()
            hasAppliedInitialFocus = true
            return@LaunchedEffect
        }

        if (!hasAppliedInitialFocus) {
            val firstKey = FavoritesFocusResolver.resolveInitialFocus(orderedSections, null)
            withFrameNanos { }
            if (firstKey != null) {
                runCatching { requesterFor(firstKey).requestFocus() }
            } else {
                runCatching { backFocusRequester.requestFocus() }
            }
            hasAppliedInitialFocus = true
        }
    }

    // Auto-ocultar snackbar breve de confirmación
    LaunchedEffect(uiState.feedbackTick) {
        if (uiState.feedbackKind != null) {
            delay(FAVORITES_FEEDBACK_DURATION_MS)
            viewModel.dismissFeedback()
        }
    }

    BackHandler(onBack = onBack)

    fun scheduleFocusAfterRemoval(removedKey: String) {
        val nextKey = FavoritesFocusResolver.resolveNextFocusAfterRemoval(
            sections = orderedSections,
            removedKey = removedKey,
        )
        pendingRemovalPair = removedKey to nextKey
    }

    val firstContentRequester = remember(orderedSections) {
        orderedSections.firstOrNull()?.firstOrNull()?.let { requesterFor(it) }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(brush = backgroundBrush)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .tvOverscanSafePadding(isTelevision)
            .testTag("favorites_screen"),
    ) {
        val availableWidth = maxWidth
        val isWideLayout = availableWidth >= 600.dp
        val isTwoColumnChannels = availableWidth >= 760.dp
        isTwoColumnChannelsRef[0] = isTwoColumnChannels
        val horizontalPadding = if (isWideLayout) 24.dp else 14.dp
        val posterCardWidth = when {
            availableWidth >= 1080.dp -> 164.dp
            availableWidth >= 760.dp -> 150.dp
            availableWidth >= 520.dp -> 140.dp
            else -> 132.dp
        }
        val cwCardWidth = when {
            availableWidth >= 1080.dp -> 178.dp
            availableWidth >= 760.dp -> 164.dp
            else -> 148.dp
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Barra superior: botón Volver + Título + guía D-Pad
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                FavoritesBackButton(
                    focusRequester = backFocusRequester,
                    downRequester = firstContentRequester,
                    onClick = onBack,
                )

                Text(
                    text = stringResource(R.string.favorites_screen_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("favorites_screen_title"),
                )

                if (isWideLayout) {
                    Text(
                        text = stringResource(R.string.favorites_dpad_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = extendedColors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (!uiState.hasLoaded) {
                Box(modifier = Modifier.fillMaxSize())
            } else if (uiState.isCompletelyEmpty) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = horizontalPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    FavoritesEmptyState()
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("favorites_content_list"),
                    contentPadding = PaddingValues(
                        start = horizontalPadding,
                        end = horizontalPadding,
                        top = 6.dp,
                        bottom = 28.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    val firstSectionId = when {
                        uiState.continueWatching.isNotEmpty() -> SECTION_CW
                        uiState.movies.isNotEmpty() -> SECTION_MOVIES
                        uiState.series.isNotEmpty() -> SECTION_SERIES
                        else -> SECTION_CHANNELS
                    }

                    // 1. Continuar viendo (oculta si vacía)
                    if (uiState.continueWatching.isNotEmpty()) {
                        item(key = "section_header_cw") {
                            FavoritesSectionHeader(
                                title = stringResource(R.string.favorites_section_continue_watching),
                                count = uiState.continueWatching.size,
                                testTag = "favorites_section_continue_watching",
                            )
                        }
                        item(key = "section_row_cw") {
                            LazyRow(
                                state = cwRowState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("favorites_cw_row"),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsIndexed(
                                    items = uiState.continueWatching,
                                    key = { _, item -> item.itemKey },
                                ) { _, item ->
                                    ContinueWatchingCard(
                                        item = item,
                                        cardWidth = cwCardWidth,
                                        focusRequester = requesterFor(item.itemKey),
                                        upRequester = if (firstSectionId == SECTION_CW) backFocusRequester else null,
                                        onFocused = {},
                                        onResumeClick = { onResumeContinueWatching(item) },
                                        onRemoveClick = {
                                            scheduleFocusAfterRemoval(item.itemKey)
                                            viewModel.removeFromContinueWatching(item)
                                        },
                                        onMarkWatchedClick = {
                                            scheduleFocusAfterRemoval(item.itemKey)
                                            viewModel.markAsWatched(item)
                                        },
                                        onOpenActionsDialog = { activeCwDialogItem = item },
                                    )
                                }
                            }
                        }
                    }

                    // 2. Películas (oculta si vacía)
                    if (uiState.movies.isNotEmpty()) {
                        item(key = "section_header_movies") {
                            FavoritesSectionHeader(
                                title = stringResource(R.string.favorites_section_movies),
                                count = uiState.movies.size,
                                testTag = "favorites_section_movies",
                            )
                        }
                        item(key = "section_row_movies") {
                            LazyRow(
                                state = moviesRowState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("favorites_movies_row"),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsIndexed(
                                    items = uiState.movies,
                                    key = { _, item -> item.itemKey },
                                ) { _, item ->
                                    FavoritePosterCard(
                                        item = item,
                                        mediaType = CatalogMediaType.MOVIE,
                                        cardWidth = posterCardWidth,
                                        focusRequester = requesterFor(item.itemKey),
                                        upRequester = if (firstSectionId == SECTION_MOVIES) backFocusRequester else null,
                                        onFocused = {},
                                        onOpenClick = {
                                            val catalogItem = item.catalogItem ?: return@FavoritePosterCard
                                            onOpenCatalogDetail(catalogItem, item.itemKey)
                                        },
                                        onRemoveClick = {
                                            scheduleFocusAfterRemoval(item.itemKey)
                                            viewModel.removeFavorite(item.favorite.streamUrl)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // 3. Series (oculta si vacía)
                    if (uiState.series.isNotEmpty()) {
                        item(key = "section_header_series") {
                            FavoritesSectionHeader(
                                title = stringResource(R.string.favorites_section_series),
                                count = uiState.series.size,
                                testTag = "favorites_section_series",
                            )
                        }
                        item(key = "section_row_series") {
                            LazyRow(
                                state = seriesRowState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("favorites_series_row"),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsIndexed(
                                    items = uiState.series,
                                    key = { _, item -> item.itemKey },
                                ) { _, item ->
                                    FavoritePosterCard(
                                        item = item,
                                        mediaType = CatalogMediaType.SERIES,
                                        cardWidth = posterCardWidth,
                                        focusRequester = requesterFor(item.itemKey),
                                        upRequester = if (firstSectionId == SECTION_SERIES) backFocusRequester else null,
                                        onFocused = {},
                                        onOpenClick = {
                                            val catalogItem = item.catalogItem ?: return@FavoritePosterCard
                                            onOpenCatalogDetail(catalogItem, item.itemKey)
                                        },
                                        onRemoveClick = {
                                            scheduleFocusAfterRemoval(item.itemKey)
                                            viewModel.removeFavorite(item.favorite.streamUrl)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // 4. Canales (oculta si vacía)
                    if (uiState.channels.isNotEmpty()) {
                        item(key = "section_header_channels") {
                            FavoritesSectionHeader(
                                title = stringResource(R.string.favorites_section_channels),
                                count = uiState.channels.size,
                                testTag = "favorites_section_channels",
                            )
                        }

                        if (isTwoColumnChannels) {
                            val pairs = uiState.channels.chunked(2)
                            itemsIndexed(
                                items = pairs,
                                key = { _, pair -> pair.joinToString("|") { it.itemKey } },
                            ) { rowIndex, pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    pair.forEach { channelItem ->
                                        FavoriteChannelRow(
                                            item = channelItem,
                                            focusRequester = requesterFor(channelItem.itemKey),
                                            upRequester = if (rowIndex == 0 && firstSectionId == SECTION_CHANNELS) {
                                                backFocusRequester
                                            } else {
                                                null
                                            },
                                            onFocused = {},
                                            onPlayClick = {
                                                val channel = channelItem.resolvedChannel
                                                if (channel != null) {
                                                    onOpenLiveChannel(channel, channelItem.itemKey)
                                                } else {
                                                    viewModel.onUnavailableChannelClicked()
                                                }
                                            },
                                            onRemoveClick = {
                                                scheduleFocusAfterRemoval(channelItem.itemKey)
                                                viewModel.removeFavorite(channelItem.favorite.streamUrl)
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (pair.size == 1) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        } else {
                            itemsIndexed(
                                items = uiState.channels,
                                key = { _, item -> item.itemKey },
                            ) { index, channelItem ->
                                FavoriteChannelRow(
                                    item = channelItem,
                                    focusRequester = requesterFor(channelItem.itemKey),
                                    upRequester = if (index == 0 && firstSectionId == SECTION_CHANNELS) {
                                        backFocusRequester
                                    } else {
                                        null
                                    },
                                    onFocused = {},
                                    onPlayClick = {
                                        val channel = channelItem.resolvedChannel
                                        if (channel != null) {
                                            onOpenLiveChannel(channel, channelItem.itemKey)
                                        } else {
                                            viewModel.onUnavailableChannelClicked()
                                        }
                                    },
                                    onRemoveClick = {
                                        scheduleFocusAfterRemoval(channelItem.itemKey)
                                        viewModel.removeFavorite(channelItem.favorite.streamUrl)
                                    },
                                )
                            }
                        }
                    }

                    item(key = "favorites_bottom_spacer") {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }

        // Snackbar flotante breve de confirmación
        val feedback = uiState.feedbackKind
        AnimatedVisibility(
            visible = feedback != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp),
        ) {
            if (feedback != null) {
                val feedbackText = when (feedback) {
                    FavoritesFeedbackKind.FAVORITE_REMOVED ->
                        stringResource(R.string.favorites_removed_feedback)
                    FavoritesFeedbackKind.CONTINUE_WATCHING_REMOVED ->
                        stringResource(R.string.favorites_cw_removed_feedback)
                    FavoritesFeedbackKind.MARKED_AS_WATCHED ->
                        stringResource(R.string.favorites_cw_watched_feedback)
                    FavoritesFeedbackKind.CHANNEL_UNAVAILABLE ->
                        stringResource(R.string.favorites_channel_unavailable_feedback)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
                        .border(1.5.dp, extendedColors.focusRing, RoundedCornerShape(999.dp))
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                        .testTag("favorites_feedback_snackbar"),
                ) {
                    Text(
                        text = feedbackText,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }

    val dialogItem = activeCwDialogItem
    if (dialogItem != null) {
        ContinueWatchingActionsDialog(
            item = dialogItem,
            onRemove = {
                activeCwDialogItem = null
                scheduleFocusAfterRemoval(dialogItem.itemKey)
                viewModel.removeFromContinueWatching(dialogItem)
            },
            onMarkWatched = {
                activeCwDialogItem = null
                scheduleFocusAfterRemoval(dialogItem.itemKey)
                viewModel.markAsWatched(dialogItem)
            },
            onDismiss = { activeCwDialogItem = null },
        )
    }
}

private const val SECTION_CW = 0
private const val SECTION_MOVIES = 1
private const val SECTION_SERIES = 2
private const val SECTION_CHANNELS = 3

@Composable
private fun rememberFavoritesViewModel(): FavoritesViewModel {
    val appContext = LocalContext.current.applicationContext
    val factory = remember(appContext) {
        val cineTvApp = appContext as? CineTvApplication
        val database = cineTvApp?.database ?: AppDatabase.getInstance(appContext)
        val mediaRepository = cineTvApp?.mediaRepository ?: MediaRepository(
            favoriteDao = database.favoriteDao(),
            playbackProgressDao = database.playbackProgressDao(),
        )
        val settingsRepository = cineTvApp?.settingsRepository ?: SettingsRepository.create(appContext)
        val liveTvRepository = cineTvApp?.liveTvRepository ?: LiveTvRepository(
            database = database,
            iptvListDao = database.iptvListDao(),
            channelDao = database.channelDao(),
            settingsRepository = settingsRepository,
        )
        val catalogRepository = resolveCatalogRepository(appContext)
        FavoritesViewModel.provideFactory(
            mediaRepository = mediaRepository,
            liveTvRepository = liveTvRepository,
            catalogRepository = catalogRepository,
            settingsRepository = settingsRepository,
        )
    }
    return viewModel(factory = factory)
}
