package com.example.ui.streams

import android.content.Context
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FilterListOff
import androidx.compose.material.icons.filled.Tune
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
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.graphics.Brush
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
import com.example.data.streams.StreamRepository
import com.example.data.streams.StreamSource
import com.example.data.streams.StreamSourceKind
import com.example.data.streams.StreamTarget
import com.example.data.torrent.TorrentNativeStatus
import com.example.data.torrent.TorrentNativeSupport
import com.example.data.torrent.TorrentPreflightChecker
import com.example.ui.player.TorrentWifiOnlyDialog
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun StreamSourcesScreen(
    target: StreamTarget,
    onBack: () -> Unit,
    onPlayDirectSource: (StreamSource, StreamSourceKind.DirectUrl) -> Unit,
    onPlayTorrentSource: (StreamSource, StreamSourceKind.Torrent) -> Unit = { _, _ -> },
    onOpenAddonsSettings: () -> Unit,
    returnFocusSourceId: String? = null,
    onReturnFocusConsumed: () -> Unit = {},
    refreshTick: Int = 0,
    torrentNativeStatusOverride: TorrentNativeStatus? = null,
    modifier: Modifier = Modifier,
    viewModel: StreamSourcesViewModel = rememberStreamSourcesViewModel(target),
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val extendedColors = LocalCineTvColors.current
    val isTelevision = rememberIsTelevisionDevice()
    var showWifiOnlyDialog by remember { mutableStateOf(false) }
    var showAddonPickerDialog by remember { mutableStateOf(false) }
    var pendingIncompatibleSource by remember { mutableStateOf<StreamSource?>(null) }

    // Sondea la disponibilidad nativa de libtorrent4j fuera del hilo principal sin bloquear ni crashear.
    val torrentNativeStatus by produceState<TorrentNativeStatus>(
        initialValue = torrentNativeStatusOverride
            ?: TorrentNativeSupport.cachedStatusOrNull()
            ?: TorrentNativeStatus.Available,
        key1 = torrentNativeStatusOverride,
    ) {
        value = torrentNativeStatusOverride ?: TorrentNativeSupport.checkAvailabilityAsync()
    }
    val isTorrentEngineAvailable = torrentNativeStatus is TorrentNativeStatus.Available

    val backFocusRequester = remember { FocusRequester() }
    val searchInFocusRequester = remember { FocusRequester() }
    val retryFocusRequester = remember { FocusRequester() }
    val addonFilterFirstRequester = remember { FocusRequester() }
    val languageFilterFirstRequester = remember { FocusRequester() }
    val emptyActionFocusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    // Mapa estable de FocusRequesters indexado por StreamSource.id para conservar el foco
    // en la misma fuente al cambiar filtros o recibir resultados progresivos.
    val rowFocusRequesters = remember(target.cacheKey()) {
        mutableMapOf<String, FocusRequester>()
    }
    var focusedSourceId by remember(target.cacheKey()) { mutableStateOf<String?>(null) }
    var isSourceListFocused by remember(target.cacheKey()) { mutableStateOf(false) }
    var hasFocusedFirstSource by remember(target.cacheKey()) { mutableStateOf(false) }

    fun launchSource(source: StreamSource) {
        when (val kind = source.kind) {
            is StreamSourceKind.DirectUrl -> {
                focusedSourceId = source.id
                onPlayDirectSource(source, kind)
            }

            is StreamSourceKind.Torrent -> {
                focusedSourceId = source.id
                if (uiState.torrentWifiOnly &&
                    !TorrentPreflightChecker.isWifiOrEthernetAvailable(context)
                ) {
                    showWifiOnlyDialog = true
                } else {
                    onPlayTorrentSource(source, kind)
                }
            }
        }
    }

    // Al regresar desde Gestión de Addons, refrescar fuentes contra los addons actualizados.
    var lastHandledRefreshTick by remember(target.cacheKey()) { mutableStateOf(refreshTick) }
    LaunchedEffect(refreshTick) {
        if (refreshTick != lastHandledRefreshTick) {
            lastHandledRefreshTick = refreshTick
            focusedSourceId = null
            isSourceListFocused = false
            hasFocusedFirstSource = false
            viewModel.refreshAfterAddonsChange()
        }
    }

    val sourceIds = remember(uiState.sources) { uiState.sources.map { it.id } }

    // Restaurar foco en la fuente reproducida o mantener foco estable en la misma fuente al filtrar/reordenar.
    LaunchedEffect(
        sourceIds,
        returnFocusSourceId,
        uiState.isLoading,
        uiState.hasEligibleStreamAddons,
        uiState.allAddonsExcluded,
        showAddonPickerDialog,
        showWifiOnlyDialog,
        pendingIncompatibleSource,
    ) {
        if (showAddonPickerDialog || showWifiOnlyDialog || pendingIncompatibleSource != null) {
            return@LaunchedEffect
        }

        if (returnFocusSourceId != null) {
            val targetIndex = sourceIds.indexOf(returnFocusSourceId)
            if (targetIndex >= 0) {
                runCatching { listState.scrollToItem(targetIndex) }
                withFrameNanos { }
                val requester = rowFocusRequesters.getOrPut(returnFocusSourceId) { FocusRequester() }
                runCatching { requester.requestFocus() }
                focusedSourceId = returnFocusSourceId
                isSourceListFocused = true
                hasFocusedFirstSource = true
                onReturnFocusConsumed()
                return@LaunchedEffect
            } else if (!uiState.isLoading) {
                onReturnFocusConsumed()
            }
        }

        if (sourceIds.isNotEmpty()) {
            val currentFocused = focusedSourceId
            if (isSourceListFocused && currentFocused != null) {
                val nextTargetId = if (currentFocused in sourceIds) currentFocused else sourceIds.first()
                focusedSourceId = nextTargetId
                withFrameNanos { }
                val requester = rowFocusRequesters.getOrPut(nextTargetId) { FocusRequester() }
                runCatching { requester.requestFocus() }
            } else if (!hasFocusedFirstSource) {
                hasFocusedFirstSource = true
                val firstId = sourceIds.first()
                focusedSourceId = firstId
                withFrameNanos { }
                val requester = rowFocusRequesters.getOrPut(firstId) { FocusRequester() }
                runCatching { requester.requestFocus() }
            } else if (currentFocused == null || currentFocused !in sourceIds) {
                focusedSourceId = sourceIds.first()
            }
        } else if (!uiState.isLoading && !uiState.hasActiveFilters) {
            withFrameNanos { }
            runCatching { emptyActionFocusRequester.requestFocus() }
        }
    }

    val hasActiveDialog = showWifiOnlyDialog || showAddonPickerDialog || pendingIncompatibleSource != null
    LaunchedEffect(hasActiveDialog) {
        if (!hasActiveDialog && isSourceListFocused && focusedSourceId != null) {
            withFrameNanos { }
            val requester = rowFocusRequesters[focusedSourceId]
            if (requester != null) {
                runCatching { requester.requestFocus() }
            }
        }
    }

    BackHandler(enabled = !hasActiveDialog, onBack = onBack)

    val showAddonFilterStrip = uiState.addonStatuses.isNotEmpty()
    val showLanguageFilterStrip = uiState.availableLanguages.isNotEmpty()

    val firstSourceRequester = uiState.sources.firstOrNull()?.let { first ->
        rowFocusRequesters.getOrPut(first.id) { FocusRequester() }
    }
    val listEntryRequester = firstSourceRequester
        ?: if (!uiState.isLoading && uiState.sources.isEmpty()) emptyActionFocusRequester else FocusRequester.Default

    val headerDownRequester = when {
        showAddonFilterStrip -> addonFilterFirstRequester
        showLanguageFilterStrip -> languageFilterFirstRequester
        else -> listEntryRequester
    }
    val addonStripDownRequester = if (showLanguageFilterStrip) languageFilterFirstRequester else listEntryRequester
    val listUpRequester = when {
        showLanguageFilterStrip -> languageFilterFirstRequester
        showAddonFilterStrip -> addonFilterFirstRequester
        else -> backFocusRequester
    }

    val focusedSource = remember(uiState.sources, focusedSourceId) {
        uiState.sources.firstOrNull { it.id == focusedSourceId } ?: uiState.sources.firstOrNull()
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("stream_sources_screen")
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        extendedColors.gradientTop,
                        MaterialTheme.colorScheme.background,
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .tvOverscanSafePadding(isTelevision),
    ) {
        val isWideLayout = maxWidth >= 600.dp
        val showTvDetailPanel = (isTelevision || maxWidth >= 840.dp) && uiState.sources.isNotEmpty()
        val hasCustomAddonSelection = uiState.activeAddons.any { it.id in uiState.excludedAddonIds }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    horizontal = if (isWideLayout) 24.dp else 14.dp,
                    vertical = if (isWideLayout) 14.dp else 12.dp,
                ),
        ) {
            SourcesHeaderBar(
                target = target,
                isWideLayout = isWideLayout,
                showSearchInAction = uiState.activeAddons.isNotEmpty(),
                hasCustomAddonSelection = hasCustomAddonSelection,
                backFocusRequester = backFocusRequester,
                searchInFocusRequester = searchInFocusRequester,
                retryFocusRequester = retryFocusRequester,
                downRequester = headerDownRequester,
                onHeaderFocused = { isSourceListFocused = false },
                onBack = onBack,
                onOpenAddonPicker = { showAddonPickerDialog = true },
                onRetry = {
                    focusedSourceId = null
                    isSourceListFocused = false
                    hasFocusedFirstSource = false
                    viewModel.retry()
                },
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Fila interactiva de addons (Todos los addons + 1 chip por addon con contador o motivo de fallo)
            if (showAddonFilterStrip) {
                AddonFilterStrip(
                    statuses = uiState.addonStatuses,
                    selectedAddonId = uiState.selectedAddonId,
                    totalSourcesCount = uiState.totalUnfilteredCount,
                    isLoading = uiState.isLoading,
                    firstChipFocusRequester = addonFilterFirstRequester,
                    upRequester = backFocusRequester,
                    downRequester = addonStripDownRequester,
                    onStripFocused = { isSourceListFocused = false },
                    onSelectAddon = { addonId -> viewModel.selectAddonFilter(addonId) },
                )
                Spacer(modifier = Modifier.height(8.dp))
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
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Fila interactiva de idiomas detectados (Todos + idiomas presentes con contador)
            if (showLanguageFilterStrip) {
                LanguageFilterStrip(
                    languages = uiState.availableLanguages,
                    selectedLanguage = uiState.selectedLanguage,
                    firstChipFocusRequester = languageFilterFirstRequester,
                    upRequester = if (showAddonFilterStrip) addonFilterFirstRequester else backFocusRequester,
                    downRequester = listEntryRequester,
                    onStripFocused = { isSourceListFocused = false },
                    onSelectLanguage = { language -> viewModel.selectLanguageFilter(language) },
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            HorizontalDivider(thickness = 1.dp, color = extendedColors.divider)

            Spacer(modifier = Modifier.height(10.dp))

            // Cuerpo principal: lista progresiva (+ panel de detalle lateral en TV/ancho), carga o estados vacíos
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when {
                    uiState.sources.isNotEmpty() -> {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .weight(if (showTvDetailPanel) 0.62f else 1f)
                                    .fillMaxHeight()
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
                                    val isTorrentDisabled = source.isTorrent && !isTorrentEngineAvailable
                                    StreamSourceRow(
                                        source = source,
                                        isCompact = !isWideLayout,
                                        focusRequester = rowRequester,
                                        upRequester = if (index == 0) listUpRequester else null,
                                        isDisabled = isTorrentDisabled,
                                        disabledReason = if (isTorrentDisabled) {
                                            stringResource(R.string.sources_torrent_unavailable_reason)
                                        } else {
                                            null
                                        },
                                        onFocused = {
                                            focusedSourceId = source.id
                                            isSourceListFocused = true
                                        },
                                        onClick = {
                                            if (isTorrentDisabled) return@StreamSourceRow
                                            focusedSourceId = source.id
                                            if (source.isLikelyIncompatible) {
                                                pendingIncompatibleSource = source
                                            } else {
                                                launchSource(source)
                                            }
                                        },
                                    )
                                }
                            }

                            if (showTvDetailPanel) {
                                FocusedSourceDetailPanel(
                                    source = focusedSource,
                                    isTorrentEngineAvailable = isTorrentEngineAvailable,
                                    modifier = Modifier.weight(0.38f),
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

                    uiState.allAddonsExcluded -> {
                        SourcesEmptyStateCard(
                            icon = Icons.Filled.Tune,
                            title = stringResource(R.string.sources_all_excluded_title),
                            subtitle = stringResource(R.string.sources_all_excluded_subtitle),
                            actionLabel = stringResource(R.string.sources_open_addon_picker_button),
                            actionFocusRequester = emptyActionFocusRequester,
                            upRequester = backFocusRequester,
                            onAction = { showAddonPickerDialog = true },
                            cardTestTag = "sources_all_excluded_state",
                            actionTestTag = "sources_open_addon_picker_button",
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }

                    uiState.hasActiveFilters && uiState.totalUnfilteredCount > 0 -> {
                        SourcesEmptyStateCard(
                            icon = Icons.Filled.FilterListOff,
                            title = stringResource(R.string.sources_filtered_empty_title),
                            subtitle = stringResource(
                                R.string.sources_filtered_empty_subtitle,
                                uiState.totalUnfilteredCount,
                            ),
                            actionLabel = stringResource(R.string.sources_clear_filters_button),
                            actionFocusRequester = emptyActionFocusRequester,
                            upRequester = listUpRequester,
                            onAction = { viewModel.clearFilters() },
                            cardTestTag = "sources_filtered_empty_state",
                            actionTestTag = "sources_clear_filters_button",
                            modifier = Modifier.align(Alignment.Center),
                        )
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
                            upRequester = listUpRequester,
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
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.sources_dpad_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (showAddonPickerDialog) {
            StreamAddonPickerDialog(
                activeAddons = uiState.activeAddons,
                excludedAddonIds = uiState.excludedAddonIds,
                onDismiss = { showAddonPickerDialog = false },
                onApply = { selectedIds ->
                    showAddonPickerDialog = false
                    focusedSourceId = null
                    hasFocusedFirstSource = false
                    viewModel.applyQueriedAddons(selectedIds)
                },
            )
        }

        if (showWifiOnlyDialog) {
            TorrentWifiOnlyDialog(
                onDismiss = { showWifiOnlyDialog = false },
            )
        }

        val incompatibleCandidate = pendingIncompatibleSource
        if (incompatibleCandidate != null) {
            IncompatibleSourceWarningDialog(
                source = incompatibleCandidate,
                onChooseAnotherSource = { pendingIncompatibleSource = null },
                onTryAnyway = {
                    pendingIncompatibleSource = null
                    launchSource(incompatibleCandidate)
                },
            )
        }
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
            .padding(horizontal = 24.dp, vertical = 22.dp)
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
