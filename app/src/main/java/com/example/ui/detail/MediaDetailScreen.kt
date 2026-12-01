package com.example.ui.detail

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.CineTvApplication
import com.example.R
import com.example.data.catalog.CatalogImageCache
import com.example.data.catalog.CatalogItem
import com.example.data.catalog.CatalogMediaType
import com.example.data.local.AppDatabase
import com.example.data.repository.MediaRepository
import com.example.data.streams.StreamTarget
import com.example.ui.catalog.CatalogPosterImage
import com.example.ui.catalog.resolveCatalogRepository
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding
import kotlinx.coroutines.delay

private const val DETAIL_FEEDBACK_DURATION_MS = 2_600L

sealed interface DetailReturnFocus {
    data object PlayButton : DetailReturnFocus
    data class Episode(val episodeId: String) : DetailReturnFocus
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MediaDetailScreen(
    item: CatalogItem,
    onBack: () -> Unit,
    onOpenSources: (StreamTarget, DetailReturnFocus) -> Unit = { _, _ -> },
    returnFocusTarget: DetailReturnFocus? = null,
    onReturnFocusConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: MediaDetailViewModel = rememberMediaDetailViewModel(item),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val extendedColors = LocalCineTvColors.current
    val backgroundColor = MaterialTheme.colorScheme.background
    val isTelevision = rememberIsTelevisionDevice()

    val backFocusRequester = remember { FocusRequester() }
    val playFocusRequester = remember { FocusRequester() }
    val favoriteFocusRequester = remember { FocusRequester() }

    val seasonRequesters = remember(uiState.seasons) {
        uiState.seasons.associate { it.seasonNumber to FocusRequester() }
    }
    val activeEpisodes = uiState.activeSeason?.episodes.orEmpty()
    val episodeRequesters = remember(activeEpisodes) {
        activeEpisodes.associate { it.id to FocusRequester() }
    }
    val detailListState = rememberLazyListState()
    val seasonsRowState = rememberLazyListState()

    // Backdrop: mantener como máximo un único bitmap en memoria y liberarlo al salir de la pantalla.
    var backdropBitmap by remember(uiState.displayBackdropUrl) {
        mutableStateOf<Bitmap?>(CatalogImageCache.getActiveBackdrop(uiState.displayBackdropUrl))
    }

    LaunchedEffect(uiState.displayBackdropUrl) {
        val url = uiState.displayBackdropUrl
        if (url.isNullOrBlank()) {
            backdropBitmap = null
        } else {
            backdropBitmap = CatalogImageCache.loadBackdrop(url)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            backdropBitmap = null
            CatalogImageCache.releaseBackdrop()
        }
    }

    // Orden de foco inicial o restauración exacta al volver desde el selector de fuentes.
    LaunchedEffect(item.id, returnFocusTarget, activeEpisodes.size) {
        when (val target = returnFocusTarget) {
            null -> {
                withFrameNanos { }
                runCatching { playFocusRequester.requestFocus() }
            }

            DetailReturnFocus.PlayButton -> {
                withFrameNanos { }
                runCatching { playFocusRequester.requestFocus() }
                onReturnFocusConsumed()
            }

            is DetailReturnFocus.Episode -> {
                val epIndex = activeEpisodes.indexOfFirst { it.id == target.episodeId }
                if (epIndex >= 0) {
                    // Desplazar si el episodio quedó fuera del área visible y enfocar esa fila exacta.
                    val approximateListIndex = (epIndex + 5).coerceAtLeast(0)
                    runCatching { detailListState.scrollToItem(approximateListIndex) }
                    withFrameNanos { }
                    val requester = episodeRequesters[target.episodeId]
                    if (requester != null) {
                        runCatching { requester.requestFocus() }
                    }
                    onReturnFocusConsumed()
                } else if (!uiState.isLoading) {
                    withFrameNanos { }
                    runCatching { playFocusRequester.requestFocus() }
                    onReturnFocusConsumed()
                }
            }
        }
    }

    // Auto-ocultar banner flotante de feedback (Favoritos / sin episodios)
    LaunchedEffect(uiState.feedbackTick) {
        if (uiState.feedbackKind != null) {
            delay(DETAIL_FEEDBACK_DURATION_MS)
            viewModel.dismissFeedback()
        }
    }

    BackHandler(onBack = onBack)

    val handleHeroPlayClick = {
        if (uiState.summary.type == CatalogMediaType.MOVIE) {
            onOpenSources(
                StreamTarget(
                    mediaType = CatalogMediaType.MOVIE,
                    imdbId = uiState.summary.id,
                    title = uiState.displayTitle,
                    posterUrl = uiState.displayPosterUrl,
                ),
                DetailReturnFocus.PlayButton,
            )
        } else {
            val firstEpisode = uiState.activeSeason?.episodes?.firstOrNull()
                ?: uiState.seasons.firstOrNull()?.episodes?.firstOrNull()
            if (firstEpisode != null) {
                onOpenSources(
                    StreamTarget(
                        mediaType = CatalogMediaType.SERIES,
                        imdbId = uiState.summary.id,
                        title = uiState.displayTitle,
                        season = firstEpisode.season,
                        episode = firstEpisode.episode,
                        episodeTitle = firstEpisode.title,
                        episodeId = firstEpisode.id,
                        posterUrl = uiState.displayPosterUrl,
                    ),
                    DetailReturnFocus.PlayButton,
                )
            } else {
                viewModel.onNoEpisodesToPlay()
            }
        }
    }

    val activeSeasonRequester = uiState.activeSeason?.seasonNumber?.let { seasonRequesters[it] }
        ?: uiState.seasons.firstOrNull()?.let { seasonRequesters[it.seasonNumber] }
    val firstEpisodeRequester = activeEpisodes.firstOrNull()?.let { episodeRequesters[it.id] }
    val actionsDownRequester = activeSeasonRequester ?: firstEpisodeRequester ?: FocusRequester.Default

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
            .testTag("media_detail_screen"),
    ) {
        val isWideLayout = maxWidth >= 600.dp

        // Backdrop opcional submuestreado con degradado cinematográfico hacia CinemaVoid
        val loadedBackdrop = backdropBitmap
        if (loadedBackdrop != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isWideLayout) 360.dp else 240.dp),
            ) {
                Image(
                    bitmap = loadedBackdrop.asImageBitmap(),
                    contentDescription = stringResource(R.string.cd_detail_backdrop, uiState.displayTitle),
                    contentScale = ContentScale.Crop,
                    alpha = 0.36f,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    backgroundColor.copy(alpha = 0.35f),
                                    backgroundColor.copy(alpha = 0.78f),
                                    backgroundColor,
                                ),
                            ),
                        ),
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(extendedColors.gradientTop, backgroundColor),
                        ),
                    ),
            )
        }

        LazyColumn(
            state = detailListState,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .tvOverscanSafePadding(isTelevision)
                .testTag("media_detail_content"),
            contentPadding = PaddingValues(
                horizontal = if (isWideLayout) 28.dp else 16.dp,
                vertical = 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Barra superior: botón Volver + guía D-Pad en pantallas anchas
            item(key = "header_bar") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    DetailBackButton(
                        focusRequester = backFocusRequester,
                        downRequester = playFocusRequester,
                        onClick = onBack,
                    )

                    if (isWideLayout) {
                        Text(
                            text = stringResource(R.string.detail_dpad_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = extendedColors.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                }
            }

            // Bloque principal: Póster (reutiliza caché de la grilla) + Metadatos + Botones + Sinopsis
            item(key = "hero_section") {
                if (isWideLayout) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        CatalogPosterImage(
                            title = uiState.displayTitle,
                            posterUrl = uiState.displayPosterUrl,
                            mediaType = uiState.summary.type,
                            modifier = Modifier
                                .width(200.dp)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.5.dp, extendedColors.divider, RoundedCornerShape(14.dp))
                                .testTag("detail_poster_image"),
                        )

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            DetailHeroInfo(
                                uiState = uiState,
                                isWideLayout = true,
                                backFocusRequester = backFocusRequester,
                                playFocusRequester = playFocusRequester,
                                favoriteFocusRequester = favoriteFocusRequester,
                                downFocusRequester = actionsDownRequester,
                                onPlayClick = handleHeroPlayClick,
                                onToggleFavorite = viewModel::onToggleFavorite,
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            CatalogPosterImage(
                                title = uiState.displayTitle,
                                posterUrl = uiState.displayPosterUrl,
                                mediaType = uiState.summary.type,
                                modifier = Modifier
                                    .width(120.dp)
                                    .aspectRatio(2f / 3f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(1.dp, extendedColors.divider, RoundedCornerShape(12.dp))
                                    .testTag("detail_poster_image"),
                            )

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = uiState.displayTitle,
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.testTag("detail_title"),
                                )
                                DetailMetadataRow(
                                    mediaType = uiState.summary.type,
                                    year = uiState.displayYear,
                                    imdbRating = uiState.displayRating,
                                    runtime = uiState.displayRuntime,
                                    genres = uiState.displayGenres,
                                )
                            }
                        }

                        DetailActionButtonsRow(
                            title = uiState.displayTitle,
                            isFavorite = uiState.isFavorite,
                            backFocusRequester = backFocusRequester,
                            playFocusRequester = playFocusRequester,
                            favoriteFocusRequester = favoriteFocusRequester,
                            downFocusRequester = actionsDownRequester,
                            onPlayClick = handleHeroPlayClick,
                            onToggleFavorite = viewModel::onToggleFavorite,
                        )

                        DetailSynopsisBlock(description = uiState.displayDescription)
                    }
                }
            }

            // Indicador discreto mientras carga meta completo o error recuperable con Reintentar
            if (uiState.isLoading) {
                item(key = "loading_meta") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                            .testTag("detail_loading_indicator"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.detail_loading_meta),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (uiState.errorMessage != null) {
                item(key = "error_meta") {
                    DetailErrorBanner(
                        message = uiState.errorMessage!!,
                        onRetry = viewModel::loadDetail,
                    )
                }
            }

            // Sección de Series: chips horizontales de temporada + lista de episodios
            if (uiState.summary.type == CatalogMediaType.SERIES && !uiState.isLoading) {
                item(key = "seasons_divider") {
                    HorizontalDivider(thickness = 1.dp, color = extendedColors.divider)
                }

                item(key = "seasons_header") {
                    Text(
                        text = stringResource(R.string.detail_seasons_header),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("detail_seasons_header"),
                    )
                }

                if (uiState.seasons.isEmpty()) {
                    item(key = "no_seasons") {
                        Text(
                            text = stringResource(R.string.detail_no_seasons),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("detail_no_seasons"),
                        )
                    }
                } else {
                    item(key = "seasons_chips_row") {
                        LazyRow(
                            state = seasonsRowState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("detail_seasons_row"),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            itemsIndexed(
                                items = uiState.seasons,
                                key = { _, season -> season.seasonNumber },
                            ) { _, season ->
                                val chipRequester = seasonRequesters.getValue(season.seasonNumber)
                                SeasonChipItem(
                                    season = season,
                                    isSelected = season.seasonNumber == uiState.activeSeason?.seasonNumber,
                                    focusRequester = chipRequester,
                                    upRequester = playFocusRequester,
                                    downRequester = firstEpisodeRequester,
                                    onClick = { viewModel.selectSeason(season.seasonNumber) },
                                )
                            }
                        }
                    }

                    if (activeEpisodes.isEmpty()) {
                        item(key = "episodes_empty") {
                            Text(
                                text = stringResource(R.string.detail_episodes_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = activeEpisodes,
                            key = { _, episode -> episode.id },
                        ) { index, episode ->
                            val epRequester = episodeRequesters.getValue(episode.id)
                            EpisodeRowCard(
                                episode = episode,
                                focusRequester = epRequester,
                                upRequester = if (index == 0) activeSeasonRequester else null,
                                onClick = {
                                    onOpenSources(
                                        StreamTarget(
                                            mediaType = CatalogMediaType.SERIES,
                                            imdbId = uiState.summary.id,
                                            title = uiState.displayTitle,
                                            season = episode.season,
                                            episode = episode.episode,
                                            episodeTitle = episode.title,
                                            episodeId = episode.id,
                                            posterUrl = uiState.displayPosterUrl,
                                        ),
                                        DetailReturnFocus.Episode(episode.id),
                                    )
                                },
                            )
                        }
                    }
                }
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }

        // Banner flotante breve (Favoritos / aviso sin episodios)
        val feedbackKind = uiState.feedbackKind
        AnimatedVisibility(
            visible = feedbackKind != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .tvOverscanSafePadding(isTelevision)
                .padding(bottom = 20.dp),
        ) {
            if (feedbackKind != null) {
                val feedbackText = when (feedbackKind) {
                    DetailFeedbackKind.NO_EPISODES_TO_PLAY -> stringResource(R.string.detail_no_episodes_to_play)
                    DetailFeedbackKind.FAVORITE_ADDED -> stringResource(R.string.detail_favorite_added_feedback)
                    DetailFeedbackKind.FAVORITE_REMOVED -> stringResource(R.string.detail_favorite_removed_feedback)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
                        .border(1.5.dp, extendedColors.focusRing, RoundedCornerShape(999.dp))
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                        .testTag("detail_feedback_banner"),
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
}

@Composable
private fun DetailHeroInfo(
    uiState: MediaDetailUiState,
    isWideLayout: Boolean,
    backFocusRequester: FocusRequester,
    playFocusRequester: FocusRequester,
    favoriteFocusRequester: FocusRequester,
    downFocusRequester: FocusRequester,
    onPlayClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    Text(
        text = uiState.displayTitle,
        style = if (isWideLayout) {
            MaterialTheme.typography.displayMedium
        } else {
            MaterialTheme.typography.headlineMedium
        },
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("detail_title"),
    )

    DetailMetadataRow(
        mediaType = uiState.summary.type,
        year = uiState.displayYear,
        imdbRating = uiState.displayRating,
        runtime = uiState.displayRuntime,
        genres = uiState.displayGenres,
    )

    DetailActionButtonsRow(
        title = uiState.displayTitle,
        isFavorite = uiState.isFavorite,
        backFocusRequester = backFocusRequester,
        playFocusRequester = playFocusRequester,
        favoriteFocusRequester = favoriteFocusRequester,
        downFocusRequester = downFocusRequester,
        onPlayClick = onPlayClick,
        onToggleFavorite = onToggleFavorite,
    )

    DetailSynopsisBlock(description = uiState.displayDescription)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DetailActionButtonsRow(
    title: String,
    isFavorite: Boolean,
    backFocusRequester: FocusRequester,
    playFocusRequester: FocusRequester,
    favoriteFocusRequester: FocusRequester,
    downFocusRequester: FocusRequester,
    onPlayClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DetailActionButton(
            label = stringResource(R.string.detail_play_button),
            icon = Icons.Filled.PlayArrow,
            contentDescription = stringResource(R.string.cd_detail_play, title),
            primary = true,
            focusRequester = playFocusRequester,
            leftRequester = FocusRequester.Cancel,
            rightRequester = favoriteFocusRequester,
            upRequester = backFocusRequester,
            downRequester = downFocusRequester,
            onClick = onPlayClick,
            testTag = "detail_play_button",
        )

        DetailActionButton(
            label = stringResource(
                if (isFavorite) R.string.detail_favorite_remove else R.string.detail_favorite_add,
            ),
            icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            contentDescription = stringResource(R.string.cd_detail_favorite, title),
            primary = false,
            activeAccent = isFavorite,
            focusRequester = favoriteFocusRequester,
            leftRequester = playFocusRequester,
            rightRequester = FocusRequester.Cancel,
            upRequester = backFocusRequester,
            downRequester = downFocusRequester,
            onClick = onToggleFavorite,
            testTag = "detail_favorite_button",
        )
    }
}

@Composable
private fun DetailSynopsisBlock(
    description: String?,
) {
    val extendedColors = LocalCineTvColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
            .border(1.dp, extendedColors.divider, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.detail_synopsis_header),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = description?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.detail_synopsis_missing),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("detail_synopsis"),
        )
    }
}

@Composable
private fun DetailErrorBanner(
    message: String,
    onRetry: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val bannerShape = RoundedCornerShape(12.dp)
    val buttonShape = RoundedCornerShape(8.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(bannerShape)
            .background(extendedColors.liveBadge.copy(alpha = 0.14f))
            .border(1.dp, extendedColors.liveBadge.copy(alpha = 0.6f), bannerShape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("detail_error_banner"),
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
        Box(
            modifier = Modifier
                .heightIn(min = 42.dp)
                .clip(buttonShape)
                .background(
                    if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                )
                .border(
                    width = if (isFocused) 2.dp else 1.dp,
                    color = if (isFocused) extendedColors.focusHalo else extendedColors.divider,
                    shape = buttonShape,
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(color = MaterialTheme.colorScheme.primary),
                    role = Role.Button,
                    onClick = onRetry,
                )
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .testTag("detail_retry_button"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.catalog_retry_button),
                style = MaterialTheme.typography.labelMedium,
                color = if (isFocused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun rememberMediaDetailViewModel(item: CatalogItem): MediaDetailViewModel {
    val appContext = LocalContext.current.applicationContext
    val factory = remember(appContext, item.id, item.type) {
        val catalogRepository = resolveCatalogRepository(appContext)
        val mediaRepository = resolveMediaRepository(appContext)
        MediaDetailViewModel.provideFactory(
            initialItem = item,
            catalogRepository = catalogRepository,
            mediaRepository = mediaRepository,
        )
    }
    return viewModel(
        key = "detail_${item.type.apiValue}_${item.id}",
        factory = factory,
    )
}

private fun resolveMediaRepository(appContext: Context): MediaRepository {
    val cineTvApp = appContext as? CineTvApplication
    if (cineTvApp != null) {
        return cineTvApp.mediaRepository
    }
    val database = AppDatabase.getInstance(appContext)
    return MediaRepository(
        favoriteDao = database.favoriteDao(),
        playbackProgressDao = database.playbackProgressDao(),
    )
}
