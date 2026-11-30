package com.example.ui.settings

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.CineTvApplication
import com.example.R
import com.example.data.local.AppDatabase
import com.example.data.repository.SourcesRepository
import com.example.data.settings.BufferSize
import com.example.data.settings.CacheCleaner
import com.example.data.settings.IptvAutoUpdateInterval
import com.example.data.settings.MediaLanguage
import com.example.data.settings.PreferredQuality
import com.example.data.settings.SettingsRepository
import com.example.data.settings.SubtitleBackground
import com.example.data.settings.SubtitleEdge
import com.example.data.settings.SubtitleSize
import com.example.data.settings.SubtitleTextColor
import com.example.data.settings.SubtitleVerticalPosition
import com.example.data.settings.TorrentDownloadLimit
import com.example.data.settings.TorrentMaxCacheSize
import com.example.data.settings.TorrentUploadLimit
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding
import kotlinx.coroutines.delay

private const val CACHE_TOAST_DURATION_MS = 2_600L

enum class SettingsFocusTarget {
    QUALITY,
    PLAY_MAGNET,
    ADDONS,
    IPTV,
    LIVE_TV_HIDDEN_CATEGORIES,
    CRASH_DIAGNOSTICS,
}

private enum class ActiveSelectorDialog {
    QUALITY,
    PLAY_MAGNET,
    SUBTITLE_LANGUAGE,
    AUDIO_LANGUAGE,
    SUBTITLE_SIZE,
    SUBTITLE_TEXT_COLOR,
    SUBTITLE_BACKGROUND,
    SUBTITLE_EDGE,
    SUBTITLE_POSITION,
    DEFAULT_IPTV_LIST,
    IPTV_AUTO_UPDATE,
    EPG_URL,
    TORRENT_MAX_CACHE,
    TORRENT_DOWNLOAD_LIMIT,
    TORRENT_UPLOAD_LIMIT,
    TORRENT_SELF_TEST,
    BUFFER_SIZE,
}

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenAddons: () -> Unit = {},
    onOpenIptv: () -> Unit = {},
    onOpenHiddenCategories: () -> Unit = {},
    onOpenCrashDiagnostics: () -> Unit = {},
    onPlayTorrent: ((sourceUri: String, title: String) -> Unit)? = null,
    initialFocusTarget: SettingsFocusTarget = SettingsFocusTarget.QUALITY,
    onInitialFocusConsumed: () -> Unit = {},
    viewModel: SettingsViewModel = rememberSettingsViewModel(),
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val extendedColors = LocalCineTvColors.current
    val listState = rememberLazyListState()
    val backgroundColor = MaterialTheme.colorScheme.background
    val backgroundBrush = remember(extendedColors.gradientTop, backgroundColor) {
        Brush.verticalGradient(
            colors = listOf(
                extendedColors.gradientTop,
                backgroundColor,
            ),
        )
    }

    val qualityRowFocusRequester = remember { FocusRequester() }
    val playMagnetRowFocusRequester = remember { FocusRequester() }
    val subtitleLangFocusRequester = remember { FocusRequester() }
    val audioLangFocusRequester = remember { FocusRequester() }
    val subtitleSizeFocusRequester = remember { FocusRequester() }
    val subtitleTextColorFocusRequester = remember { FocusRequester() }
    val subtitleBackgroundFocusRequester = remember { FocusRequester() }
    val subtitleEdgeFocusRequester = remember { FocusRequester() }
    val subtitlePositionFocusRequester = remember { FocusRequester() }
    val addonsRowFocusRequester = remember { FocusRequester() }
    val iptvRowFocusRequester = remember { FocusRequester() }
    val defaultListRowFocusRequester = remember { FocusRequester() }
    val autoUpdateRowFocusRequester = remember { FocusRequester() }
    val hiddenCategoriesRowFocusRequester = remember { FocusRequester() }
    val epgUrlRowFocusRequester = remember { FocusRequester() }
    val torrentMaxCacheFocusRequester = remember { FocusRequester() }
    val torrentDownloadLimitFocusRequester = remember { FocusRequester() }
    val torrentUploadLimitFocusRequester = remember { FocusRequester() }
    val torrentSelfTestFocusRequester = remember { FocusRequester() }
    val bufferSizeFocusRequester = remember { FocusRequester() }
    val crashDiagnosticsFocusRequester = remember { FocusRequester() }

    var activeDialog by remember { mutableStateOf<ActiveSelectorDialog?>(null) }
    var pendingRestoreFocusRequester by remember { mutableStateOf<FocusRequester?>(null) }

    // Foco inicial: "Calidad preferida" al entrar desde Inicio, o la fila que abrió la subpantalla al volver.
    LaunchedEffect(initialFocusTarget) {
        val (targetIndex, targetRequester) = when (initialFocusTarget) {
            SettingsFocusTarget.QUALITY -> 0 to qualityRowFocusRequester
            SettingsFocusTarget.PLAY_MAGNET -> 0 to playMagnetRowFocusRequester
            SettingsFocusTarget.ADDONS -> 2 to addonsRowFocusRequester
            SettingsFocusTarget.IPTV -> 3 to iptvRowFocusRequester
            SettingsFocusTarget.LIVE_TV_HIDDEN_CATEGORIES -> 4 to hiddenCategoriesRowFocusRequester
            SettingsFocusTarget.CRASH_DIAGNOSTICS -> 7 to crashDiagnosticsFocusRequester
        }
        if (targetIndex > 0) {
            listState.scrollToItem(targetIndex)
            withFrameNanos { }
        }
        runCatching { targetRequester.requestFocus() }
        onInitialFocusConsumed()
    }

    // Al cerrar cualquier diálogo selector (con OK o Atrás), devolver foco exacto a la fila origen
    LaunchedEffect(activeDialog) {
        if (activeDialog == null && pendingRestoreFocusRequester != null) {
            pendingRestoreFocusRequester?.requestFocus()
            pendingRestoreFocusRequester = null
        }
    }

    // Ocultar automáticamente el aviso de limpieza de caché
    LaunchedEffect(uiState.cacheFeedbackTick) {
        if (uiState.cacheFeedback != null) {
            delay(CACHE_TOAST_DURATION_MS)
            viewModel.dismissCacheFeedback()
        }
    }

    // Botón Atrás: cierra el diálogo si está abierto, o regresa al Home devolviendo foco al engranaje
    BackHandler {
        if (activeDialog != null) {
            activeDialog = null
        } else {
            onBack()
        }
    }

    val isTelevision = rememberIsTelevisionDevice()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(brush = backgroundBrush)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .tvOverscanSafePadding(isTelevision)
            .testTag("settings_screen"),
    ) {
        val isWideLayout = maxWidth >= 600.dp

        Column(modifier = Modifier.fillMaxSize()) {
            SettingsHeaderBar(
                isWideLayout = isWideLayout,
                onBackClick = onBack,
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 760.dp)
                        .testTag("settings_list"),
                    contentPadding = PaddingValues(
                        horizontal = if (isWideLayout) 32.dp else 16.dp,
                        vertical = 20.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    item(key = "playback") {
                        PlaybackSettingsSection(
                            settings = uiState.settings,
                            qualityRowFocusRequester = qualityRowFocusRequester,
                            playMagnetRowFocusRequester = playMagnetRowFocusRequester,
                            onOpenQualitySelector = {
                                pendingRestoreFocusRequester = qualityRowFocusRequester
                                activeDialog = ActiveSelectorDialog.QUALITY
                            },
                            onAutoPlayNextChanged = viewModel::setAutoPlayNextEpisode,
                            onResumePlaybackChanged = viewModel::setResumePlayback,
                            onOpenPlayMagnet = if (onPlayTorrent != null) {
                                {
                                    pendingRestoreFocusRequester = playMagnetRowFocusRequester
                                    activeDialog = ActiveSelectorDialog.PLAY_MAGNET
                                }
                            } else {
                                null
                            },
                        )
                    }

                    item(key = "subtitles_audio") {
                        SubtitlesAudioSettingsSection(
                            settings = uiState.settings,
                            subtitleLangFocusRequester = subtitleLangFocusRequester,
                            audioLangFocusRequester = audioLangFocusRequester,
                            subtitleSizeFocusRequester = subtitleSizeFocusRequester,
                            subtitleTextColorFocusRequester = subtitleTextColorFocusRequester,
                            subtitleBackgroundFocusRequester = subtitleBackgroundFocusRequester,
                            subtitleEdgeFocusRequester = subtitleEdgeFocusRequester,
                            subtitlePositionFocusRequester = subtitlePositionFocusRequester,
                            onOpenSubtitleLanguageSelector = {
                                pendingRestoreFocusRequester = subtitleLangFocusRequester
                                activeDialog = ActiveSelectorDialog.SUBTITLE_LANGUAGE
                            },
                            onOpenAudioLanguageSelector = {
                                pendingRestoreFocusRequester = audioLangFocusRequester
                                activeDialog = ActiveSelectorDialog.AUDIO_LANGUAGE
                            },
                            onOpenSubtitleSizeSelector = {
                                pendingRestoreFocusRequester = subtitleSizeFocusRequester
                                activeDialog = ActiveSelectorDialog.SUBTITLE_SIZE
                            },
                            onOpenSubtitleTextColorSelector = {
                                pendingRestoreFocusRequester = subtitleTextColorFocusRequester
                                activeDialog = ActiveSelectorDialog.SUBTITLE_TEXT_COLOR
                            },
                            onOpenSubtitleBackgroundSelector = {
                                pendingRestoreFocusRequester = subtitleBackgroundFocusRequester
                                activeDialog = ActiveSelectorDialog.SUBTITLE_BACKGROUND
                            },
                            onOpenSubtitleEdgeSelector = {
                                pendingRestoreFocusRequester = subtitleEdgeFocusRequester
                                activeDialog = ActiveSelectorDialog.SUBTITLE_EDGE
                            },
                            onOpenSubtitlePositionSelector = {
                                pendingRestoreFocusRequester = subtitlePositionFocusRequester
                                activeDialog = ActiveSelectorDialog.SUBTITLE_POSITION
                            },
                            onAutoEnableSubtitlesChanged = viewModel::setAutoEnableSubtitles,
                        )
                    }

                    item(key = "addons") {
                        AddonsSettingsSection(
                            addonCount = uiState.addonCount,
                            addonsRowFocusRequester = addonsRowFocusRequester,
                            onOpenAddons = onOpenAddons,
                        )
                    }

                    item(key = "iptv") {
                        IptvSettingsSection(
                            iptvListCount = uiState.iptvListCount,
                            iptvRowFocusRequester = iptvRowFocusRequester,
                            onOpenIptv = onOpenIptv,
                        )
                    }

                    item(key = "livetv") {
                        LiveTvSettingsSection(
                            settings = uiState.settings,
                            resolvedDefaultList = uiState.resolvedDefaultIptvList,
                            hiddenCategoryCount = uiState.hiddenCategoryCountForDefaultList,
                            defaultListRowFocusRequester = defaultListRowFocusRequester,
                            autoUpdateRowFocusRequester = autoUpdateRowFocusRequester,
                            hiddenCategoriesRowFocusRequester = hiddenCategoriesRowFocusRequester,
                            epgUrlRowFocusRequester = epgUrlRowFocusRequester,
                            onOpenDefaultListSelector = {
                                pendingRestoreFocusRequester = defaultListRowFocusRequester
                                activeDialog = ActiveSelectorDialog.DEFAULT_IPTV_LIST
                            },
                            onOpenAutoUpdateSelector = {
                                pendingRestoreFocusRequester = autoUpdateRowFocusRequester
                                activeDialog = ActiveSelectorDialog.IPTV_AUTO_UPDATE
                            },
                            onOpenHiddenCategories = onOpenHiddenCategories,
                            onOpenEpgDialog = {
                                pendingRestoreFocusRequester = epgUrlRowFocusRequester
                                activeDialog = ActiveSelectorDialog.EPG_URL
                            },
                        )
                    }

                    item(key = "torrents") {
                        TorrentSettingsSection(
                            settings = uiState.settings,
                            maxCacheFocusRequester = torrentMaxCacheFocusRequester,
                            downloadLimitFocusRequester = torrentDownloadLimitFocusRequester,
                            uploadLimitFocusRequester = torrentUploadLimitFocusRequester,
                            selfTestFocusRequester = torrentSelfTestFocusRequester,
                            onOpenMaxCacheSelector = {
                                pendingRestoreFocusRequester = torrentMaxCacheFocusRequester
                                activeDialog = ActiveSelectorDialog.TORRENT_MAX_CACHE
                            },
                            onOpenDownloadLimitSelector = {
                                pendingRestoreFocusRequester = torrentDownloadLimitFocusRequester
                                activeDialog = ActiveSelectorDialog.TORRENT_DOWNLOAD_LIMIT
                            },
                            onOpenUploadLimitSelector = {
                                pendingRestoreFocusRequester = torrentUploadLimitFocusRequester
                                activeDialog = ActiveSelectorDialog.TORRENT_UPLOAD_LIMIT
                            },
                            onWifiOnlyChanged = viewModel::setTorrentWifiOnly,
                            onDeleteOnExitChanged = viewModel::setTorrentDeleteOnExit,
                            onRunSelfTest = {
                                pendingRestoreFocusRequester = torrentSelfTestFocusRequester
                                activeDialog = ActiveSelectorDialog.TORRENT_SELF_TEST
                            },
                        )
                    }

                    item(key = "performance") {
                        PerformanceSettingsSection(
                            settings = uiState.settings,
                            isClearingCache = uiState.isClearingCache,
                            bufferSizeFocusRequester = bufferSizeFocusRequester,
                            onClearCache = viewModel::clearCache,
                            onOpenBufferSizeSelector = {
                                pendingRestoreFocusRequester = bufferSizeFocusRequester
                                activeDialog = ActiveSelectorDialog.BUFFER_SIZE
                            },
                            onLowMemoryModeChanged = viewModel::setLowMemoryMode,
                        )
                    }

                    item(key = "about") {
                        AboutSettingsSection(
                            appVersion = uiState.appVersion,
                            crashDiagnosticsFocusRequester = crashDiagnosticsFocusRequester,
                            onOpenCrashDiagnostics = onOpenCrashDiagnostics,
                        )
                    }
                }

                // Aviso breve flotante tras limpiar caché
                val feedback = uiState.cacheFeedback
                androidx.compose.animation.AnimatedVisibility(
                    visible = feedback != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp, start = 20.dp, end = 20.dp),
                ) {
                    if (feedback != null) {
                        val messageText = when (feedback) {
                            CacheClearFeedback.AlreadyClean ->
                                stringResource(R.string.settings_clear_cache_empty)
                            is CacheClearFeedback.Cleared ->
                                if (feedback.freedBytes > 0L) {
                                    stringResource(
                                        R.string.settings_clear_cache_done_with_size,
                                        CacheCleaner.formatBytes(feedback.freedBytes),
                                    )
                                } else {
                                    stringResource(R.string.settings_clear_cache_done)
                                }
                            CacheClearFeedback.EpgSaved ->
                                stringResource(R.string.settings_livetv_epg_saved_feedback)
                            CacheClearFeedback.EpgCleared ->
                                stringResource(R.string.settings_livetv_epg_cleared_feedback)
                        }
                        CacheFeedbackBanner(message = messageText)
                    }
                }
            }
        }
    }

    // Diálogos selectores
    when (activeDialog) {
        ActiveSelectorDialog.QUALITY -> {
            val options = remember {
                PreferredQuality.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_quality_title),
                options = options,
                selectedValue = uiState.settings.preferredQuality,
                onSelect = { selected ->
                    viewModel.setPreferredQuality(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.PLAY_MAGNET -> {
            PlayMagnetDialog(
                onPlayTorrent = { sourceUri, title ->
                    activeDialog = null
                    onPlayTorrent?.invoke(sourceUri, title)
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.SUBTITLE_LANGUAGE -> {
            val options = remember {
                MediaLanguage.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_subtitle_language_title),
                options = options,
                selectedValue = uiState.settings.subtitleLanguage,
                onSelect = { selected ->
                    viewModel.setSubtitleLanguage(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.AUDIO_LANGUAGE -> {
            val options = remember {
                MediaLanguage.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_audio_language_title),
                options = options,
                selectedValue = uiState.settings.audioLanguage,
                onSelect = { selected ->
                    viewModel.setAudioLanguage(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.SUBTITLE_SIZE -> {
            val options = remember {
                SubtitleSize.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_subtitle_size_title),
                options = options,
                selectedValue = uiState.settings.subtitleSize,
                onSelect = { selected ->
                    viewModel.setSubtitleSize(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.SUBTITLE_TEXT_COLOR -> {
            val options = remember {
                SubtitleTextColor.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_subtitle_text_color_title),
                options = options,
                selectedValue = uiState.settings.subtitleTextColor,
                onSelect = { selected ->
                    viewModel.setSubtitleTextColor(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.SUBTITLE_BACKGROUND -> {
            val options = remember {
                SubtitleBackground.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_subtitle_bg_title),
                options = options,
                selectedValue = uiState.settings.subtitleBackground,
                onSelect = { selected ->
                    viewModel.setSubtitleBackground(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.SUBTITLE_EDGE -> {
            val options = remember {
                SubtitleEdge.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_subtitle_edge_title),
                options = options,
                selectedValue = uiState.settings.subtitleEdge,
                onSelect = { selected ->
                    viewModel.setSubtitleEdge(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.SUBTITLE_POSITION -> {
            val options = remember {
                SubtitleVerticalPosition.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_subtitle_position_title),
                options = options,
                selectedValue = uiState.settings.subtitleVerticalPosition,
                onSelect = { selected ->
                    viewModel.setSubtitleVerticalPosition(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.DEFAULT_IPTV_LIST -> {
            DefaultIptvListSelectorDialog(
                lists = uiState.iptvLists,
                selectedListId = uiState.resolvedDefaultIptvList?.id,
                onSelect = { selected ->
                    viewModel.setDefaultIptvListId(selected.id)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.IPTV_AUTO_UPDATE -> {
            val options = remember {
                IptvAutoUpdateInterval.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_livetv_autoupdate_title),
                options = options,
                selectedValue = uiState.settings.iptvAutoUpdateInterval,
                onSelect = { selected ->
                    viewModel.setIptvAutoUpdateInterval(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.EPG_URL -> {
            EpgUrlDialog(
                initialUrl = uiState.settings.epgUrl,
                onValidateAndSave = { rawUrl ->
                    viewModel.validateAndSaveEpgUrl(rawUrl)
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.TORRENT_MAX_CACHE -> {
            val options = remember {
                TorrentMaxCacheSize.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_torrent_max_cache_title),
                options = options,
                selectedValue = uiState.settings.torrentMaxCacheSize,
                onSelect = { selected ->
                    viewModel.setTorrentMaxCacheSize(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.TORRENT_DOWNLOAD_LIMIT -> {
            val options = remember {
                TorrentDownloadLimit.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_torrent_down_limit_title),
                options = options,
                selectedValue = uiState.settings.torrentDownloadLimit,
                onSelect = { selected ->
                    viewModel.setTorrentDownloadLimit(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.TORRENT_UPLOAD_LIMIT -> {
            val options = remember {
                TorrentUploadLimit.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_torrent_up_limit_title),
                options = options,
                selectedValue = uiState.settings.torrentUploadLimit,
                onSelect = { selected ->
                    viewModel.setTorrentUploadLimit(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.TORRENT_SELF_TEST -> {
            TorrentSelfTestDialog(
                settings = uiState.settings,
                onDismiss = { activeDialog = null },
            )
        }

        ActiveSelectorDialog.BUFFER_SIZE -> {
            val options = remember {
                BufferSize.entries.map { SelectorOption(it, it.labelRes) }
            }
            SettingsSelectorDialog(
                title = stringResource(R.string.settings_buffer_size_title),
                options = options,
                selectedValue = uiState.settings.bufferSize,
                onSelect = { selected ->
                    viewModel.setBufferSize(selected)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null },
            )
        }

        null -> Unit
    }
}

@Composable
private fun SettingsHeaderBar(
    isWideLayout: Boolean,
    onBackClick: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val buttonShape = RoundedCornerShape(10.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (isWideLayout) 32.dp else 16.dp,
                    vertical = 12.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .testTag("settings_back_button")
                    .clip(buttonShape)
                    .background(
                        when {
                            isFocused -> extendedColors.tabFocusedContainer
                            isHovered -> extendedColors.tabHoveredContainer
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        },
                    )
                    .border(
                        width = if (isFocused) 2.5.dp else 1.dp,
                        color = if (isFocused) extendedColors.focusRing else extendedColors.divider,
                        shape = buttonShape,
                    )
                    .hoverable(interactionSource = interactionSource)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = ripple(color = MaterialTheme.colorScheme.primary),
                        role = Role.Button,
                        onClick = onBackClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_settings_back),
                    tint = if (isFocused) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.size(22.dp),
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )

            if (isWideLayout) {
                Text(
                    text = stringResource(R.string.settings_dpad_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.mutedText,
                )
            }
        }

        HorizontalDivider(
            thickness = 1.dp,
            color = extendedColors.divider,
        )
    }
}

@Composable
private fun CacheFeedbackBanner(
    message: String,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .testTag("settings_cache_feedback_banner")
            .clip(shape)
            .background(extendedColors.tabFocusedContainer)
            .border(1.5.dp, extendedColors.focusRing, shape)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = message,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun rememberSettingsViewModel(): SettingsViewModel {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val factory = remember(appContext) {
        val app = appContext as? CineTvApplication
        val settingsRepo = app?.settingsRepository ?: SettingsRepository.create(appContext)
        val sourcesRepo = app?.sourcesRepository ?: AppDatabase.getInstance(appContext).let { db ->
            SourcesRepository(
                addonDao = db.addonDao(),
                iptvListDao = db.iptvListDao(),
                settingsRepository = settingsRepo,
            )
        }
        SettingsViewModel.provideFactory(
            context = appContext,
            settingsRepository = settingsRepo,
            sourcesRepository = sourcesRepo,
        )
    }
    return viewModel(factory = factory)
}
