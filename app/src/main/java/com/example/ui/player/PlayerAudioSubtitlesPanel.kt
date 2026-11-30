package com.example.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SubtitlesOff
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.settings.AppSettings
import com.example.data.settings.SubtitleBackground
import com.example.data.settings.SubtitleEdge
import com.example.data.settings.SubtitleSize
import com.example.data.settings.SubtitleTextColor
import com.example.data.settings.SubtitleVerticalPosition
import com.example.data.subtitles.StremioSubtitleItem
import com.example.data.subtitles.SubtitleAddonSearchState
import com.example.data.subtitles.SubtitlesRepository
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.TvDisplayDefaults
import com.example.ui.util.rememberIsTelevisionDevice

enum class TrackPanelTab {
    AUDIO,
    SUBTITLES,
    APPEARANCE,
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PlayerAudioSubtitlesPanel(
    tracksSnapshot: PlayerTracksSnapshot,
    activeTab: TrackPanelTab,
    isLiveChannel: Boolean,
    settings: AppSettings,
    addonSearchExpanded: Boolean,
    addonSearchState: SubtitleAddonSearchState,
    downloadingSubtitleId: String?,
    activeExternalSubtitleId: String?,
    subtitleDownloadError: String?,
    onSelectTab: (TrackPanelTab) -> Unit,
    onSelectAudioTrack: (PlayerAudioTrack) -> Unit,
    onDisableSubtitles: () -> Unit,
    onSelectSubtitleTrack: (PlayerSubtitleTrack) -> Unit,
    onToggleAddonSearch: () -> Unit,
    onRetryAddonSearch: () -> Unit,
    onSelectAddonSubtitle: (StremioSubtitleItem) -> Unit,
    onUpdateSubtitleSize: (SubtitleSize) -> Unit,
    onUpdateSubtitleTextColor: (SubtitleTextColor) -> Unit,
    onUpdateSubtitleBackground: (SubtitleBackground) -> Unit,
    onUpdateSubtitleEdge: (SubtitleEdge) -> Unit,
    onUpdateSubtitleVerticalPosition: (SubtitleVerticalPosition) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val isTelevision = rememberIsTelevisionDevice()

    // En TV en vivo, la pestaña Audio solo aparece si el canal tiene más de una pista de audio.
    val showAudioTab = !isLiveChannel || tracksSnapshot.audioTracks.size > 1
    val visibleTabs = remember(showAudioTab) {
        buildList {
            if (showAudioTab) add(TrackPanelTab.AUDIO)
            add(TrackPanelTab.SUBTITLES)
            add(TrackPanelTab.APPEARANCE)
        }
    }
    val effectiveTab = if (activeTab in visibleTabs) activeTab else visibleTabs.first()

    LaunchedEffect(visibleTabs, activeTab) {
        if (activeTab !in visibleTabs) {
            onSelectTab(visibleTabs.first())
        }
    }

    val tabFocusRequesters = remember {
        TrackPanelTab.entries.associateWith { FocusRequester() }
    }

    LaunchedEffect(Unit) {
        runCatching {
            tabFocusRequesters[effectiveTab]?.requestFocus()
        }
    }

    BackHandler(enabled = true) {
        onDismiss()
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("player_audio_subtitles_panel"),
    ) {
        val useSidePanel = isTelevision || maxWidth >= 600.dp

        // Fondo atenuado: tocar fuera del panel lo cierra limpiamente
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.52f))
                .pointerInput(Unit) {
                    detectTapGestures { onDismiss() }
                },
        )

        val panelShape = if (useSidePanel) {
            RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp)
        } else {
            RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
        }

        val panelModifier = if (useSidePanel) {
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .widthIn(min = 360.dp, max = 440.dp)
                .fillMaxWidth(0.42f)
                .clip(panelShape)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
                .border(1.5.dp, extendedColors.divider, panelShape)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(
                    top = if (isTelevision) TvDisplayDefaults.OverscanVertical else 0.dp,
                    bottom = if (isTelevision) TvDisplayDefaults.OverscanVertical else 0.dp,
                    end = if (isTelevision) TvDisplayDefaults.OverscanHorizontal else 0.dp,
                )
        } else {
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(min = 320.dp, max = maxHeight * 0.76f)
                .clip(panelShape)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
                .border(1.5.dp, extendedColors.divider, panelShape)
                .navigationBarsPadding()
        }

        Column(
            modifier = panelModifier
                .pointerInput(Unit) {
                    // Consumir toques dentro del panel para que no disparen el cierre del fondo
                    detectTapGestures { }
                }
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            // Cabecera
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Subtitles,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = stringResource(R.string.player_tracks_panel_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                PanelCloseButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("player_tracks_close_button"),
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Barra de pestañas (Audio, Subtítulos, Apariencia)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup()
                    .testTag("player_tracks_tab_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                visibleTabs.forEachIndexed { index, tab ->
                    val requester = tabFocusRequesters.getValue(tab)
                    val leftTarget = visibleTabs.getOrNull(index - 1)
                        ?.let { tabFocusRequesters[it] } ?: FocusRequester.Cancel
                    val rightTarget = visibleTabs.getOrNull(index + 1)
                        ?.let { tabFocusRequesters[it] } ?: FocusRequester.Cancel
                    val label = when (tab) {
                        TrackPanelTab.AUDIO -> stringResource(R.string.player_tab_audio)
                        TrackPanelTab.SUBTITLES -> stringResource(R.string.player_tab_subtitles)
                        TrackPanelTab.APPEARANCE -> stringResource(R.string.player_tab_appearance)
                    }
                    val icon = when (tab) {
                        TrackPanelTab.AUDIO -> Icons.Filled.Audiotrack
                        TrackPanelTab.SUBTITLES -> Icons.Filled.Subtitles
                        TrackPanelTab.APPEARANCE -> Icons.Filled.Tune
                    }
                    val tag = when (tab) {
                        TrackPanelTab.AUDIO -> "player_tab_audio"
                        TrackPanelTab.SUBTITLES -> "player_tab_subtitles"
                        TrackPanelTab.APPEARANCE -> "player_tab_appearance"
                    }

                    TrackPanelTabChip(
                        label = label,
                        icon = icon,
                        selected = effectiveTab == tab,
                        focusRequester = requester,
                        leftRequester = leftTarget,
                        rightRequester = rightTarget,
                        onClick = { onSelectTab(tab) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag(tag),
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = extendedColors.divider)
            Spacer(modifier = Modifier.height(12.dp))

            // Contenido de la pestaña activa
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when (effectiveTab) {
                    TrackPanelTab.AUDIO -> AudioTracksTabContent(
                        tracksSnapshot = tracksSnapshot,
                        onSelectAudioTrack = onSelectAudioTrack,
                    )

                    TrackPanelTab.SUBTITLES -> SubtitlesTabContent(
                        tracksSnapshot = tracksSnapshot,
                        isLiveChannel = isLiveChannel,
                        addonSearchExpanded = addonSearchExpanded,
                        addonSearchState = addonSearchState,
                        downloadingSubtitleId = downloadingSubtitleId,
                        activeExternalSubtitleId = activeExternalSubtitleId,
                        subtitleDownloadError = subtitleDownloadError,
                        onDisableSubtitles = onDisableSubtitles,
                        onSelectSubtitleTrack = onSelectSubtitleTrack,
                        onToggleAddonSearch = onToggleAddonSearch,
                        onRetryAddonSearch = onRetryAddonSearch,
                        onSelectAddonSubtitle = onSelectAddonSubtitle,
                    )

                    TrackPanelTab.APPEARANCE -> AppearanceTabContent(
                        settings = settings,
                        onUpdateSubtitleSize = onUpdateSubtitleSize,
                        onUpdateSubtitleTextColor = onUpdateSubtitleTextColor,
                        onUpdateSubtitleBackground = onUpdateSubtitleBackground,
                        onUpdateSubtitleEdge = onUpdateSubtitleEdge,
                        onUpdateSubtitleVerticalPosition = onUpdateSubtitleVerticalPosition,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.player_tracks_panel_dpad_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun AudioTracksTabContent(
    tracksSnapshot: PlayerTracksSnapshot,
    onSelectAudioTrack: (PlayerAudioTrack) -> Unit,
) {
    if (!tracksSnapshot.hasLoadedTracks) {
        TracksLoadingPlaceholder()
        return
    }

    if (tracksSnapshot.audioTracks.isEmpty()) {
        TracksEmptyMessage(text = stringResource(R.string.player_tracks_empty_audio))
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("player_audio_tracks_list"),
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(
            items = tracksSnapshot.audioTracks,
            key = { _, track -> track.id },
        ) { index, track ->
            val secondaryLine = if (!track.isSupported) {
                stringResource(R.string.player_track_incompatible)
            } else {
                null
            }
            TrackSelectableRow(
                title = track.label,
                subtitle = secondaryLine,
                tags = emptyList(),
                isSelected = track.isSelected,
                isSupported = track.isSupported,
                leadingIcon = if (track.isSupported) Icons.Filled.Audiotrack else Icons.Filled.Block,
                onClick = { onSelectAudioTrack(track) },
                modifier = Modifier.testTag("track_audio_row_$index"),
            )
        }
    }
}

@Composable
private fun SubtitlesTabContent(
    tracksSnapshot: PlayerTracksSnapshot,
    isLiveChannel: Boolean,
    addonSearchExpanded: Boolean,
    addonSearchState: SubtitleAddonSearchState,
    downloadingSubtitleId: String?,
    activeExternalSubtitleId: String?,
    subtitleDownloadError: String?,
    onDisableSubtitles: () -> Unit,
    onSelectSubtitleTrack: (PlayerSubtitleTrack) -> Unit,
    onToggleAddonSearch: () -> Unit,
    onRetryAddonSearch: () -> Unit,
    onSelectAddonSubtitle: (StremioSubtitleItem) -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val externalTag = stringResource(R.string.player_subtitle_external_tag)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("player_subtitles_list"),
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!tracksSnapshot.hasLoadedTracks) {
            item(key = "subtitles_loading") {
                TracksLoadingPlaceholder()
            }
        } else {
            // Primera opción siempre: "Desactivados"
            item(key = "subtitle_off") {
                TrackSelectableRow(
                    title = stringResource(R.string.player_subtitles_off),
                    subtitle = stringResource(R.string.player_subtitles_off_subtitle),
                    tags = emptyList(),
                    isSelected = !tracksSnapshot.isSubtitlesEnabled,
                    isSupported = true,
                    leadingIcon = Icons.Filled.SubtitlesOff,
                    onClick = onDisableSubtitles,
                    modifier = Modifier.testTag("track_subtitle_off_row"),
                )
            }

            if (tracksSnapshot.subtitleTracks.isEmpty()) {
                item(key = "subtitles_empty_embedded") {
                    Text(
                        text = stringResource(R.string.player_tracks_empty_subtitles),
                        style = MaterialTheme.typography.bodySmall,
                        color = extendedColors.mutedText,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                }
            } else {
                itemsIndexed(
                    items = tracksSnapshot.subtitleTracks,
                    key = { _, track -> track.id },
                ) { index, track ->
                    val displayTags = remember(track.tags, track.isExternal, externalTag) {
                        if (track.isExternal && externalTag !in track.tags) {
                            track.tags + externalTag
                        } else {
                            track.tags
                        }
                    }
                    val reason = if (!track.isSupported) {
                        stringResource(R.string.player_track_incompatible)
                    } else {
                        null
                    }
                    TrackSelectableRow(
                        title = track.label,
                        subtitle = reason,
                        tags = displayTags,
                        isSelected = track.isSelected,
                        isSupported = track.isSupported,
                        leadingIcon = if (track.isSupported) Icons.Filled.Subtitles else Icons.Filled.Block,
                        onClick = { onSelectSubtitleTrack(track) },
                        modifier = Modifier.testTag("track_subtitle_row_$index"),
                    )
                }
            }
        }

        // Sección "Buscar en addons" (nunca para TV en vivo)
        if (!isLiveChannel) {
            item(key = "addon_search_divider") {
                Spacer(modifier = Modifier.height(6.dp))
                HorizontalDivider(color = extendedColors.divider)
                Spacer(modifier = Modifier.height(6.dp))
            }

            item(key = "addon_search_trigger") {
                AddonSearchHeaderRow(
                    expanded = addonSearchExpanded,
                    isLoading = addonSearchState is SubtitleAddonSearchState.Loading,
                    onClick = onToggleAddonSearch,
                    modifier = Modifier.testTag("subtitle_addon_search_button"),
                )
            }

            if (!subtitleDownloadError.isNullOrBlank()) {
                item(key = "subtitle_download_error") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(extendedColors.liveBadge.copy(alpha = 0.16f))
                            .border(
                                1.dp,
                                extendedColors.liveBadge.copy(alpha = 0.65f),
                                RoundedCornerShape(10.dp),
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("subtitle_download_error"),
                    ) {
                        Text(
                            text = subtitleDownloadError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            if (addonSearchExpanded) {
                when (addonSearchState) {
                    SubtitleAddonSearchState.Idle,
                    SubtitleAddonSearchState.Loading,
                    -> {
                        item(key = "addon_loading") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 14.dp)
                                    .testTag("subtitle_addon_loading"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.primary,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = stringResource(R.string.player_subtitles_searching),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    SubtitleAddonSearchState.UnavailableForStream -> {
                        item(key = "addon_unavailable") {
                            AddonStatusMessage(
                                text = stringResource(R.string.player_subtitles_no_id),
                                modifier = Modifier.testTag("subtitle_addon_unavailable"),
                            )
                        }
                    }

                    SubtitleAddonSearchState.NoEligibleAddons -> {
                        item(key = "addon_no_eligible") {
                            AddonStatusMessage(
                                text = stringResource(R.string.player_subtitles_no_addons),
                                modifier = Modifier.testTag("subtitle_addon_no_addons"),
                            )
                        }
                    }

                    SubtitleAddonSearchState.Empty -> {
                        item(key = "addon_empty") {
                            AddonStatusMessage(
                                text = stringResource(R.string.player_subtitles_empty_results),
                                modifier = Modifier.testTag("subtitle_addon_empty"),
                            )
                        }
                    }

                    SubtitleAddonSearchState.Error -> {
                        item(key = "addon_error") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                AddonStatusMessage(
                                    text = stringResource(R.string.player_subtitles_error),
                                    modifier = Modifier.testTag("subtitle_addon_error"),
                                )
                                AddonRetryButton(
                                    onClick = onRetryAddonSearch,
                                    modifier = Modifier.testTag("subtitle_addon_retry_button"),
                                )
                            }
                        }
                    }

                    is SubtitleAddonSearchState.Success -> {
                        if (addonSearchState.wasTruncatedToCap) {
                            item(key = "addon_cap_note") {
                                Text(
                                    text = stringResource(
                                        R.string.player_subtitles_results_limit_note,
                                        SubtitlesRepository.MAX_TOTAL_SUBTITLES,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extendedColors.mutedText,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }

                        addonSearchState.groups.forEach { group ->
                            item(key = "addon_group_${group.languageKey}") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp, bottom = 2.dp, start = 4.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = group.languageLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (group.isPreferred) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = "(${group.items.size})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = extendedColors.mutedText,
                                    )
                                }
                            }

                            items(
                                items = group.items,
                                key = { item -> "addon_sub_${item.addonId}_${item.id}_${item.url.hashCode()}" },
                            ) { item ->
                                val isDownloading = downloadingSubtitleId == item.id
                                val isActive = activeExternalSubtitleId != null &&
                                    activeExternalSubtitleId == item.id
                                AddonSubtitleItemRow(
                                    item = item,
                                    isDownloading = isDownloading,
                                    isSelected = isActive,
                                    enabled = downloadingSubtitleId == null,
                                    onClick = { onSelectAddonSubtitle(item) },
                                    modifier = Modifier.testTag("addon_subtitle_row_${item.id}"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppearanceTabContent(
    settings: AppSettings,
    onUpdateSubtitleSize: (SubtitleSize) -> Unit,
    onUpdateSubtitleTextColor: (SubtitleTextColor) -> Unit,
    onUpdateSubtitleBackground: (SubtitleBackground) -> Unit,
    onUpdateSubtitleEdge: (SubtitleEdge) -> Unit,
    onUpdateSubtitleVerticalPosition: (SubtitleVerticalPosition) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("player_appearance_list"),
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "appearance_preview") {
            SubtitleLivePreviewBox(
                settings = settings,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("subtitle_appearance_preview"),
            )
        }

        item(key = "appearance_size") {
            AppearanceOptionGroup(
                title = stringResource(R.string.settings_subtitle_size_title),
                options = SubtitleSize.entries,
                selected = settings.subtitleSize,
                labelFor = { stringResource(it.labelRes) },
                tagFor = { "appearance_size_${it.storageValue}" },
                onSelect = onUpdateSubtitleSize,
            )
        }

        item(key = "appearance_color") {
            AppearanceOptionGroup(
                title = stringResource(R.string.settings_subtitle_text_color_title),
                options = SubtitleTextColor.entries,
                selected = settings.subtitleTextColor,
                labelFor = { stringResource(it.labelRes) },
                tagFor = { "appearance_color_${it.storageValue}" },
                onSelect = onUpdateSubtitleTextColor,
            )
        }

        item(key = "appearance_bg") {
            AppearanceOptionGroup(
                title = stringResource(R.string.settings_subtitle_bg_title),
                options = SubtitleBackground.entries,
                selected = settings.subtitleBackground,
                labelFor = { stringResource(it.labelRes) },
                tagFor = { "appearance_bg_${it.storageValue}" },
                onSelect = onUpdateSubtitleBackground,
            )
        }

        item(key = "appearance_edge") {
            AppearanceOptionGroup(
                title = stringResource(R.string.settings_subtitle_edge_title),
                options = SubtitleEdge.entries,
                selected = settings.subtitleEdge,
                labelFor = { stringResource(it.labelRes) },
                tagFor = { "appearance_edge_${it.storageValue}" },
                onSelect = onUpdateSubtitleEdge,
            )
        }

        item(key = "appearance_position") {
            AppearanceOptionGroup(
                title = stringResource(R.string.settings_subtitle_position_title),
                options = SubtitleVerticalPosition.entries,
                selected = settings.subtitleVerticalPosition,
                labelFor = { stringResource(it.labelRes) },
                tagFor = { "appearance_position_${it.storageValue}" },
                onSelect = onUpdateSubtitleVerticalPosition,
            )
        }
    }
}

@Composable
private fun SubtitleLivePreviewBox(
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val previewShape = RoundedCornerShape(14.dp)
    val previewGradient = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF1A2232),
                Color(0xFF0E131D),
                Color(0xFF141B29),
            ),
        )
    }

    val textSize = when (settings.subtitleSize) {
        SubtitleSize.SMALL -> 13.sp
        SubtitleSize.MEDIUM -> 16.sp
        SubtitleSize.LARGE -> 20.sp
    }
    val textColor = Color(settings.subtitleTextColor.argbColor)
    val bgColor = Color(settings.subtitleBackground.argbColor)
    val textShadow = when (settings.subtitleEdge) {
        SubtitleEdge.NONE -> null
        SubtitleEdge.OUTLINE -> Shadow(
            color = Color.Black,
            offset = Offset(0f, 0f),
            blurRadius = 4f,
        )
        SubtitleEdge.SHADOW -> Shadow(
            color = Color.Black.copy(alpha = 0.92f),
            offset = Offset(2f, 2f),
            blurRadius = 3f,
        )
    }
    val alignment = when (settings.subtitleVerticalPosition) {
        SubtitleVerticalPosition.LOW -> Alignment.BottomCenter
        SubtitleVerticalPosition.MEDIUM -> Alignment.Center
        SubtitleVerticalPosition.HIGH -> Alignment.TopCenter
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.player_appearance_preview_label),
            style = MaterialTheme.typography.labelMedium,
            color = extendedColors.mutedText,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
                .clip(previewShape)
                .background(previewGradient)
                .border(1.dp, extendedColors.divider, previewShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = alignment,
        ) {
            Text(
                text = stringResource(R.string.player_appearance_preview_sample),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = textSize,
                    lineHeight = textSize * 1.25f,
                    fontWeight = FontWeight.SemiBold,
                    shadow = textShadow,
                ),
                color = textColor,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(bgColor)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

@Composable
private fun <T> AppearanceOptionGroup(
    title: String,
    options: List<T>,
    selected: T,
    labelFor: @Composable (T) -> String,
    tagFor: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                AppearanceChoiceChip(
                    label = labelFor(option),
                    selected = isSelected,
                    onClick = { onSelect(option) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag(tagFor(option)),
                )
            }
        }
    }
}

@Composable
private fun AppearanceChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()

    val shape = RoundedCornerShape(10.dp)
    val containerColor = when {
        selected && isFocused -> MaterialTheme.colorScheme.primary
        selected -> MaterialTheme.colorScheme.primaryContainer
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    }
    val contentColor = when {
        selected && isFocused -> MaterialTheme.colorScheme.onPrimary
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when {
        isFocused -> extendedColors.focusHalo
        selected -> MaterialTheme.colorScheme.primary
        else -> extendedColors.divider
    }

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(containerColor)
            .border(if (isFocused) 2.5.dp else 1.dp, borderColor, shape)
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TrackPanelTabChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    focusRequester: FocusRequester,
    leftRequester: FocusRequester,
    rightRequester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val shape = RoundedCornerShape(10.dp)
    val containerColor = when {
        isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
        selected && isFocused -> MaterialTheme.colorScheme.primary
        selected -> extendedColors.tabSelectedContainer
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    val contentColor = when {
        selected && isFocused -> MaterialTheme.colorScheme.onPrimary
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when {
        isFocused -> extendedColors.focusHalo
        selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
        else -> extendedColors.divider
    }

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .focusRequester(focusRequester)
            .focusProperties {
                left = leftRequester
                right = rightRequester
            }
            .clip(shape)
            .background(containerColor)
            .border(if (isFocused) 2.5.dp else 1.dp, borderColor, shape)
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TrackSelectableRow(
    title: String,
    subtitle: String?,
    tags: List<String>,
    isSelected: Boolean,
    isSupported: Boolean,
    leadingIcon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()

    val shape = RoundedCornerShape(12.dp)
    val containerColor = when {
        !isSupported -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
        isFocused -> extendedColors.tabFocusedContainer
        isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    val borderColor = when {
        !isSupported -> extendedColors.divider.copy(alpha = 0.5f)
        isFocused -> extendedColors.focusHalo
        isSelected -> MaterialTheme.colorScheme.primary
        else -> extendedColors.divider
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .alpha(if (isSupported) 1f else 0.52f)
            .clip(shape)
            .background(containerColor)
            .border(if (isFocused && isSupported) 2.5.dp else 1.dp, borderColor, shape)
            .hoverable(interactionSource = interactionSource, enabled = isSupported)
            .clickable(
                enabled = isSupported,
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = leadingIcon,
            contentDescription = null,
            tint = when {
                !isSupported -> extendedColors.mutedText
                isSelected -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(20.dp),
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (tags.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    tags.forEach { tag ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                                .border(1.dp, extendedColors.divider, RoundedCornerShape(5.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (!isSupported) extendedColors.liveBadge else extendedColors.mutedText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (isSelected && isSupported) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun AddonSearchHeaderRow(
    expanded: Boolean,
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()

    val shape = RoundedCornerShape(12.dp)
    val containerColor = when {
        isFocused -> extendedColors.tabFocusedContainer
        expanded -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clip(shape)
            .background(containerColor)
            .border(
                width = if (isFocused) 2.5.dp else 1.dp,
                color = if (isFocused) extendedColors.focusHalo else MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                shape = shape,
            )
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.CloudDownload,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.player_subtitles_search_addons),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.player_subtitles_search_addons_subtitle),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isLoading) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp),
            )
        } else {
            Icon(
                imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun AddonSubtitleItemRow(
    item: StremioSubtitleItem,
    isDownloading: Boolean,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()

    val shape = RoundedCornerShape(10.dp)
    val containerColor = when {
        isFocused -> extendedColors.tabFocusedContainer
        isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .alpha(if (enabled || isDownloading) 1f else 0.6f)
            .clip(shape)
            .background(containerColor)
            .border(
                width = if (isFocused) 2.5.dp else 1.dp,
                color = if (isFocused) extendedColors.focusHalo else extendedColors.divider,
                shape = shape,
            )
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.languageLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (isDownloading) {
                    stringResource(R.string.player_subtitles_downloading)
                } else {
                    stringResource(R.string.player_subtitles_addon_source, item.addonName)
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (isDownloading) MaterialTheme.colorScheme.primary else extendedColors.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        when {
            isDownloading -> CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp),
            )
            isSelected -> Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            else -> Icon(
                imageVector = Icons.Filled.CloudDownload,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun AddonRetryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(10.dp)

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(
                if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
            )
            .border(
                if (isFocused) 2.5.dp else 1.dp,
                if (isFocused) extendedColors.focusHalo else MaterialTheme.colorScheme.primary,
                shape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Refresh,
            contentDescription = null,
            tint = if (isFocused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(R.string.player_subtitles_retry),
            style = MaterialTheme.typography.labelLarge,
            color = if (isFocused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun AddonStatusMessage(
    text: String,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = extendedColors.mutedText,
        modifier = modifier.padding(horizontal = 8.dp, vertical = 10.dp),
    )
}

@Composable
private fun TracksLoadingPlaceholder() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 20.dp)
            .testTag("tracks_loading_indicator"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 2.5.dp,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = stringResource(R.string.player_tracks_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TracksEmptyMessage(text: String) {
    val extendedColors = LocalCineTvColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = extendedColors.mutedText,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PanelCloseButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = modifier
            .size(48.dp)
            .clip(shape)
            .background(
                if (isFocused) extendedColors.tabFocusedContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            )
            .border(
                if (isFocused) 2.dp else 1.dp,
                if (isFocused) extendedColors.focusHalo else extendedColors.divider,
                shape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Close,
            contentDescription = stringResource(R.string.cd_player_tracks_close),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}
