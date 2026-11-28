package com.example.ui.streams

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.CineTvApplication
import com.example.R
import com.example.data.local.AppDatabase
import com.example.data.settings.SettingsRepository
import com.example.data.streams.AddonManifestCache
import com.example.data.streams.AddonQueryState
import com.example.data.streams.AddonQueryStatus
import com.example.data.streams.StreamQuality
import com.example.data.streams.StreamRepository
import com.example.data.streams.StreamSource
import com.example.data.streams.StreamSourceKind
import com.example.data.streams.StreamSourceParser
import com.example.data.streams.StreamTarget
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding
import kotlinx.coroutines.delay

private const val SOURCES_BANNER_DURATION_MS = 2_600L

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun StreamSourcesScreen(
    target: StreamTarget,
    onBack: () -> Unit,
    onPlayDirectSource: (StreamSource, StreamSourceKind.DirectUrl) -> Unit,
    onOpenAddonsSettings: () -> Unit,
    returnFocusSourceId: String? = null,
    onReturnFocusConsumed: () -> Unit = {},
    refreshTick: Int = 0,
    modifier: Modifier = Modifier,
    viewModel: StreamSourcesViewModel = rememberStreamSourcesViewModel(target),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val extendedColors = LocalCineTvColors.current
    val isTelevision = rememberIsTelevisionDevice()

    val backFocusRequester = remember { FocusRequester() }
    val retryFocusRequester = remember { FocusRequester() }
    val emptyActionFocusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    // Mapa estable de FocusRequesters indexado por StreamSource.id para que la reordenación
    // progresiva nunca haga saltar el foco D-Pad hacia otra fuente.
    val rowFocusRequesters = remember(target.cacheKey()) {
        mutableMapOf<String, FocusRequester>()
    }
    var focusedSourceId by remember(target.cacheKey()) { mutableStateOf<String?>(null) }
    var hasFocusedFirstSource by remember(target.cacheKey()) { mutableStateOf(false) }

    // Al regresar desde Gestión de Addons, refrescar fuentes contra los addons actualizados.
    var lastHandledRefreshTick by remember(target.cacheKey()) { mutableStateOf(refreshTick) }
    LaunchedEffect(refreshTick) {
        if (refreshTick != lastHandledRefreshTick) {
            lastHandledRefreshTick = refreshTick
            focusedSourceId = null
            hasFocusedFirstSource = false
            viewModel.refreshAfterAddonsChange()
        }
    }

    // Restaurar foco en la fuente reproducida al volver del reproductor, o enfocar la fila 1 al llegar datos.
    val sourceIds = remember(uiState.sources) { uiState.sources.map { it.id } }
    LaunchedEffect(sourceIds, returnFocusSourceId, uiState.isLoading, uiState.hasEligibleStreamAddons) {
        if (returnFocusSourceId != null) {
            val targetIndex = sourceIds.indexOf(returnFocusSourceId)
            if (targetIndex >= 0) {
                runCatching { listState.scrollToItem(targetIndex) }
                withFrameNanos { }
                val requester = rowFocusRequesters.getOrPut(returnFocusSourceId) { FocusRequester() }
                runCatching { requester.requestFocus() }
                focusedSourceId = returnFocusSourceId
                hasFocusedFirstSource = true
                onReturnFocusConsumed()
                return@LaunchedEffect
            } else if (!uiState.isLoading) {
                onReturnFocusConsumed()
            }
        }

        if (sourceIds.isNotEmpty()) {
            val currentFocused = focusedSourceId
            if (currentFocused != null && currentFocused in sourceIds) {
                // Conservar el foco sobre la misma fuente tras reordenación progresiva.
                withFrameNanos { }
                val requester = rowFocusRequesters.getOrPut(currentFocused) { FocusRequester() }
                runCatching { requester.requestFocus() }
            } else if (!hasFocusedFirstSource) {
                hasFocusedFirstSource = true
                val firstId = sourceIds.first()
                withFrameNanos { }
                val requester = rowFocusRequesters.getOrPut(firstId) { FocusRequester() }
                runCatching { requester.requestFocus() }
            }
        } else if (!uiState.isLoading) {
            withFrameNanos { }
            runCatching { emptyActionFocusRequester.requestFocus() }
        }
    }

    // Auto-ocultar banner flotante ("Los torrents se habilitan en el siguiente paso")
    LaunchedEffect(uiState.bannerTick) {
        if (uiState.bannerMessageRes != null) {
            delay(SOURCES_BANNER_DURATION_MS)
            viewModel.dismissBanner()
        }
    }

    BackHandler(onBack = onBack)

    val firstSourceRequester = uiState.sources.firstOrNull()?.let { first ->
        rowFocusRequesters.getOrPut(first.id) { FocusRequester() }
    }
    val headerDownRequester = firstSourceRequester
        ?: if (!uiState.isLoading && uiState.sources.isEmpty()) emptyActionFocusRequester else FocusRequester.Default

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        extendedColors.gradientTop,
                        MaterialTheme.colorScheme.background,
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .tvOverscanSafePadding(isTelevision)
            .testTag("stream_sources_screen"),
    ) {
        val isWideLayout = maxWidth >= 600.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    horizontal = if (isWideLayout) 28.dp else 16.dp,
                    vertical = 16.dp,
                ),
        ) {
            // Cabecera: Volver + Título (+ SxEy) + Reintentar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SourcesHeaderButton(
                    label = stringResource(R.string.sources_back_button),
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_sources_back),
                    focusRequester = backFocusRequester,
                    leftRequester = FocusRequester.Cancel,
                    rightRequester = retryFocusRequester,
                    downRequester = headerDownRequester,
                    onClick = onBack,
                    testTag = "sources_back_button",
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = target.title,
                        style = if (isWideLayout) {
                            MaterialTheme.typography.headlineMedium
                        } else {
                            MaterialTheme.typography.titleLarge
                        },
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("sources_header_title"),
                    )
                    val episodeSubtitle = target.episodeHeaderSubtitle()
                    if (!episodeSubtitle.isNullOrBlank()) {
                        Text(
                            text = episodeSubtitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("sources_header_episode"),
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.sources_screen_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                SourcesHeaderButton(
                    label = stringResource(R.string.sources_retry_button),
                    icon = Icons.Filled.Refresh,
                    contentDescription = stringResource(R.string.cd_sources_retry),
                    focusRequester = retryFocusRequester,
                    leftRequester = backFocusRequester,
                    rightRequester = FocusRequester.Cancel,
                    downRequester = headerDownRequester,
                    onClick = {
                        focusedSourceId = null
                        hasFocusedFirstSource = false
                        viewModel.retry()
                    },
                    testTag = "sources_retry_button",
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Línea compacta de estado por addon (cargando… / N fuentes / sin resultados / error)
            if (uiState.addonStatuses.isNotEmpty()) {
                AddonStatusesStrip(
                    statuses = uiState.addonStatuses,
                    isLoading = uiState.isLoading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sources_addon_statuses"),
                )
                Spacer(modifier = Modifier.height(10.dp))
            } else if (uiState.isLoading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .testTag("sources_initial_loading_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.sources_searching_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            HorizontalDivider(thickness = 1.dp, color = extendedColors.divider)

            Spacer(modifier = Modifier.height(12.dp))

            // Cuerpo principal: lista progresiva, carga inicial o estado vacío
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when {
                    uiState.sources.isNotEmpty() -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("sources_list"),
                            contentPadding = PaddingValues(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            itemsIndexed(
                                items = uiState.sources,
                                key = { _, source -> source.id },
                            ) { index, source ->
                                val rowRequester = rowFocusRequesters.getOrPut(source.id) {
                                    FocusRequester()
                                }
                                StreamSourceRow(
                                    source = source,
                                    focusRequester = rowRequester,
                                    upRequester = if (index == 0) backFocusRequester else null,
                                    onFocused = { focusedSourceId = source.id },
                                    onClick = {
                                        when (val kind = source.kind) {
                                            is StreamSourceKind.DirectUrl -> {
                                                focusedSourceId = source.id
                                                onPlayDirectSource(source, kind)
                                            }

                                            is StreamSourceKind.Torrent -> {
                                                viewModel.onTorrentSourceSelected()
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }

                    uiState.isLoading -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .testTag("sources_loading_center"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = extendedColors.divider,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(40.dp),
                            )
                            Text(
                                text = stringResource(R.string.sources_searching_label),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    !uiState.hasEligibleStreamAddons -> {
                        SourcesEmptyStateCard(
                            icon = Icons.Filled.Extension,
                            title = stringResource(R.string.sources_no_addons_title),
                            subtitle = stringResource(R.string.sources_no_addons_subtitle),
                            actionLabel = stringResource(R.string.sources_open_addons_button),
                            actionFocusRequester = emptyActionFocusRequester,
                            upRequester = backFocusRequester,
                            onAction = onOpenAddonsSettings,
                            cardTestTag = "sources_no_addons_state",
                            actionTestTag = "sources_open_addons_button",
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }

                    else -> {
                        SourcesEmptyStateCard(
                            icon = Icons.Filled.CloudOff,
                            title = stringResource(R.string.sources_empty_results_title),
                            subtitle = stringResource(R.string.sources_empty_results_subtitle),
                            actionLabel = stringResource(R.string.sources_retry_button),
                            actionFocusRequester = emptyActionFocusRequester,
                            upRequester = backFocusRequester,
                            onAction = {
                                focusedSourceId = null
                                hasFocusedFirstSource = false
                                viewModel.retry()
                            },
                            cardTestTag = "sources_empty_results_state",
                            actionTestTag = "sources_empty_retry_button",
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                }
            }

            if (isWideLayout && uiState.sources.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.sources_dpad_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Banner flotante para fuentes Torrent ("Los torrents se habilitan en el siguiente paso")
        val bannerMessageRes = uiState.bannerMessageRes
        AnimatedVisibility(
            visible = bannerMessageRes != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp),
        ) {
            if (bannerMessageRes != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
                        .border(1.5.dp, extendedColors.focusRing, RoundedCornerShape(999.dp))
                        .padding(horizontal = 22.dp, vertical = 12.dp)
                        .testTag("sources_feedback_banner"),
                ) {
                    Text(
                        text = stringResource(bannerMessageRes),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun AddonStatusesStrip(
    statuses: List<AddonQueryStatus>,
    isLoading: Boolean,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isLoading) {
            item(key = "status_spinner") {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 2.dp,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(16.dp),
                )
            }
        }
        items(
            items = statuses,
            key = { it.addonId },
        ) { status ->
            val stateLabel = when (val st = status.state) {
                AddonQueryState.Loading -> stringResource(R.string.sources_addon_loading)
                is AddonQueryState.Success -> if (st.count == 1) {
                    stringResource(R.string.sources_addon_count_one)
                } else {
                    stringResource(R.string.sources_addon_count_other, st.count)
                }

                AddonQueryState.Empty -> stringResource(R.string.sources_addon_empty)
                AddonQueryState.Error -> stringResource(R.string.sources_addon_error)
            }
            val accentColor = when (status.state) {
                AddonQueryState.Loading -> MaterialTheme.colorScheme.primary
                is AddonQueryState.Success -> MaterialTheme.colorScheme.primary
                AddonQueryState.Empty -> MaterialTheme.colorScheme.onSurfaceVariant
                AddonQueryState.Error -> extendedColors.liveBadge
            }
            val chipShape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .clip(chipShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                    .border(1.dp, extendedColors.divider, chipShape)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("sources_addon_status_${status.addonId}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "${status.addonName}:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stateLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun StreamSourceRow(
    source: StreamSource,
    focusRequester: FocusRequester,
    upRequester: FocusRequester?,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()

    val rowShape = RoundedCornerShape(12.dp)
    val containerColor = when {
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)
    }
    val borderColor = when {
        isFocused -> extendedColors.focusHalo
        isHovered -> extendedColors.focusRing.copy(alpha = 0.7f)
        else -> extendedColors.divider
    }
    val borderWidth = if (isFocused) 2.5.dp else 1.dp

    val qualityColors = qualityBadgeColors(source.quality)
    val formattedSize = remember(source.sizeBytes) {
        StreamSourceParser.formatFileSize(source.sizeBytes)
    }
    val seedersText = source.seeders?.let { stringResource(R.string.sources_seeders_label, it) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .focusRequester(focusRequester)
            .focusProperties {
                if (upRequester != null) {
                    up = upRequester
                }
            }
            .onFocusChanged { focusState ->
                if (focusState.isFocused) {
                    onFocused()
                }
            }
            .testTag("stream_source_row_${source.id}")
            .clip(rowShape)
            .background(containerColor)
            .border(borderWidth, borderColor, rowShape)
            .hoverable(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Insignia de calidad (4K / 1080p / 720p / 480p / Otros)
        Box(
            modifier = Modifier
                .widthIn(min = 68.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(qualityColors.first)
                .border(1.dp, qualityColors.second.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (source.quality == StreamQuality.OTHER) {
                    stringResource(R.string.sources_quality_other)
                } else {
                    source.quality.badgeLabel
                },
                style = MaterialTheme.typography.labelLarge,
                color = qualityColors.second,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }

        // Título / archivo + metadatos compactos (tamaño • seeders • addon)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = source.title.ifBlank { stringResource(R.string.sources_untitled_fallback) },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = if (isFocused) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            val metadataParts = remember(formattedSize, seedersText, source.addonName) {
                listOfNotNull(formattedSize, seedersText, source.addonName)
                    .filter { it.isNotBlank() }
                    .joinToString(separator = "  •  ")
            }
            Text(
                text = metadataParts,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Etiqueta Directo / Torrent
        val tagShape = RoundedCornerShape(8.dp)
        val isDirect = source.isDirect
        val tagBg = if (isDirect) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        }
        val tagBorder = if (isDirect) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
        } else {
            extendedColors.divider
        }
        val tagColor = if (isDirect) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }

        Row(
            modifier = Modifier
                .clip(tagShape)
                .background(tagBg)
                .border(1.dp, tagBorder, tagShape)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag(if (isDirect) "source_tag_direct" else "source_tag_torrent"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (isDirect) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = tagColor,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = stringResource(
                    if (isDirect) R.string.sources_tag_direct else R.string.sources_tag_torrent,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = tagColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun qualityBadgeColors(quality: StreamQuality): Pair<Color, Color> {
    val extendedColors = LocalCineTvColors.current
    return when (quality) {
        StreamQuality.UHD_4K -> Color(0xFF33260D) to Color(0xFFFFCA62)
        StreamQuality.FHD_1080P -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.primary
        StreamQuality.HD_720P -> Color(0xFF152836) to Color(0xFF8CCFFF)
        StreamQuality.SD_480P -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        StreamQuality.OTHER -> extendedColors.tabSelectedContainer to extendedColors.mutedText
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SourcesHeaderButton(
    label: String,
    icon: ImageVector,
    contentDescription: String,
    focusRequester: FocusRequester,
    leftRequester: FocusRequester,
    rightRequester: FocusRequester,
    downRequester: FocusRequester,
    onClick: () -> Unit,
    testTag: String,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(10.dp)

    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .focusRequester(focusRequester)
            .focusProperties {
                left = leftRequester
                right = rightRequester
                up = FocusRequester.Cancel
                down = downRequester
            }
            .testTag(testTag)
            .clip(shape)
            .background(
                when {
                    isFocused -> extendedColors.tabFocusedContainer
                    isHovered -> extendedColors.tabHoveredContainer
                    else -> MaterialTheme.colorScheme.surface
                },
            )
            .border(
                width = if (isFocused) 2.5.dp else 1.dp,
                color = if (isFocused) extendedColors.focusHalo else extendedColors.divider,
                shape = shape,
            )
            .hoverable(interactionSource)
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
            tint = if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SourcesEmptyStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String,
    actionFocusRequester: FocusRequester,
    upRequester: FocusRequester,
    onAction: () -> Unit,
    cardTestTag: String,
    actionTestTag: String,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()

    val cardShape = RoundedCornerShape(16.dp)
    val buttonShape = RoundedCornerShape(12.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
            .clip(cardShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.5.dp, extendedColors.divider, cardShape)
            .padding(horizontal = 28.dp, vertical = 26.dp)
            .testTag(cardTestTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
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

        Spacer(modifier = Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .heightIn(min = 50.dp)
                .focusRequester(actionFocusRequester)
                .focusProperties {
                    up = upRequester
                    down = FocusRequester.Cancel
                }
                .testTag(actionTestTag)
                .clip(buttonShape)
                .background(
                    when {
                        isFocused -> MaterialTheme.colorScheme.primary
                        isHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
                        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                    },
                )
                .border(
                    width = if (isFocused) 2.5.dp else 1.dp,
                    color = if (isFocused) extendedColors.focusHalo else MaterialTheme.colorScheme.primary,
                    shape = buttonShape,
                )
                .hoverable(interactionSource)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(color = MaterialTheme.colorScheme.onPrimary),
                    role = Role.Button,
                    onClick = onAction,
                )
                .padding(horizontal = 24.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimary,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun rememberStreamSourcesViewModel(target: StreamTarget): StreamSourcesViewModel {
    val appContext = LocalContext.current.applicationContext
    val factory = remember(appContext, target.cacheKey()) {
        val streamRepository = resolveStreamRepository(appContext)
        val settingsRepository = resolveSettingsRepository(appContext)
        StreamSourcesViewModel.provideFactory(
            target = target,
            streamRepository = streamRepository,
            settingsRepository = settingsRepository,
        )
    }
    return viewModel(
        key = "stream_sources_${target.cacheKey()}",
        factory = factory,
    )
}

private fun resolveStreamRepository(appContext: Context): StreamRepository {
    val cineTvApp = appContext as? CineTvApplication
    if (cineTvApp != null) {
        return cineTvApp.streamRepository
    }
    val database = AppDatabase.getInstance(appContext)
    return StreamRepository(
        addonDao = database.addonDao(),
        manifestCache = AddonManifestCache(cacheRootDir = appContext.cacheDir),
    )
}

private fun resolveSettingsRepository(appContext: Context): SettingsRepository {
    val cineTvApp = appContext as? CineTvApplication
    return cineTvApp?.settingsRepository ?: SettingsRepository.create(appContext)
}
