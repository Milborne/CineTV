package com.example.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.example.data.local.AppDatabase
import com.example.data.repository.SourcesRepository
import com.example.data.settings.CacheCleaner
import com.example.data.settings.SettingsRepository
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding
import kotlinx.coroutines.delay

private const val CACHE_TOAST_DURATION_MS = 2_600L

enum class SettingsFocusTarget {
    ROOT_MENU,
    PLAY_MAGNET,
    ADDONS,
    IPTV,
    LIVE_TV_HIDDEN_CATEGORIES,
    CRASH_DIAGNOSTICS,
}

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenAddons: () -> Unit = {},
    onOpenIptv: () -> Unit = {},
    onOpenHiddenCategories: () -> Unit = {},
    onOpenCrashDiagnostics: () -> Unit = {},
    onPlayTorrent: ((sourceUri: String, title: String) -> Unit)? = null,
    selectedCategory: SettingsCategory? = null,
    onSelectedCategoryChange: ((SettingsCategory?) -> Unit)? = null,
    initialFocusTarget: SettingsFocusTarget = SettingsFocusTarget.ROOT_MENU,
    onInitialFocusConsumed: () -> Unit = {},
    viewModel: SettingsViewModel = rememberSettingsViewModel(),
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val extendedColors = LocalCineTvColors.current
    val backgroundColor = MaterialTheme.colorScheme.background
    val backgroundBrush = remember(extendedColors.gradientTop, backgroundColor) {
        Brush.verticalGradient(
            colors = listOf(
                extendedColors.gradientTop,
                backgroundColor,
            ),
        )
    }

    var internalSelectedCategory by rememberSaveable { mutableStateOf(selectedCategory) }
    val currentCategory = if (onSelectedCategoryChange != null) {
        selectedCategory
    } else {
        internalSelectedCategory
    }
    val updateCategory: (SettingsCategory?) -> Unit = { category ->
        if (onSelectedCategoryChange != null) {
            onSelectedCategoryChange(category)
        } else {
            internalSelectedCategory = category
        }
    }

    var lastVisitedCategory by rememberSaveable { mutableStateOf<SettingsCategory?>(null) }
    var activeDialog by remember { mutableStateOf<ActiveSelectorDialog?>(null) }
    var pendingRestoreFocusRequester by remember { mutableStateOf<FocusRequester?>(null) }

    val categoryFocusRequesters = remember {
        SettingsCategory.entries.associateWith { FocusRequester() }
    }

    // FocusRequesters de cada opción dentro de las categorías
    val qualityRowFocusRequester = remember { FocusRequester() }
    val playMagnetRowFocusRequester = remember { FocusRequester() }
    val subtitleLangFocusRequester = remember { FocusRequester() }
    val audioLangFocusRequester = remember { FocusRequester() }
    val subtitleSizeFocusRequester = remember { FocusRequester() }
    val subtitleTextColorFocusRequester = remember { FocusRequester() }
    val subtitleBackgroundFocusRequester = remember { FocusRequester() }
    val subtitleEdgeFocusRequester = remember { FocusRequester() }
    val subtitlePositionFocusRequester = remember { FocusRequester() }
    val defaultListRowFocusRequester = remember { FocusRequester() }
    val autoUpdateRowFocusRequester = remember { FocusRequester() }
    val hiddenCategoriesRowFocusRequester = remember { FocusRequester() }
    val epgUrlRowFocusRequester = remember { FocusRequester() }
    val torrentMaxCacheFocusRequester = remember { FocusRequester() }
    val torrentDownloadLimitFocusRequester = remember { FocusRequester() }
    val torrentUploadLimitFocusRequester = remember { FocusRequester() }
    val torrentSelfTestFocusRequester = remember { FocusRequester() }
    val clearCacheFocusRequester = remember { FocusRequester() }
    val bufferSizeFocusRequester = remember { FocusRequester() }
    val aboutVersionFocusRequester = remember { FocusRequester() }
    val crashDiagnosticsFocusRequester = remember { FocusRequester() }

    val rootListState = rememberLazyListState()
    val detailListState = rememberLazyListState()

    // Restaura el foco al entrar a Configuración, al cambiar entre menú principal y categoría,
    // o al regresar desde una subpantalla externa (Addons, IPTV, Categorías ocultas, Diagnóstico).
    LaunchedEffect(currentCategory, initialFocusTarget) {
        withFrameNanos { }
        if (currentCategory == null) {
            val targetCategory = when (initialFocusTarget) {
                SettingsFocusTarget.ADDONS -> SettingsCategory.ADDONS
                SettingsFocusTarget.IPTV -> SettingsCategory.IPTV
                else -> lastVisitedCategory ?: SettingsCategory.PLAYBACK
            }
            runCatching { categoryFocusRequesters[targetCategory]?.requestFocus() }
        } else {
            detailListState.scrollToItem(0)
            withFrameNanos { }
            val targetRequester = when (currentCategory) {
                SettingsCategory.PLAYBACK -> {
                    if (initialFocusTarget == SettingsFocusTarget.PLAY_MAGNET && onPlayTorrent != null) {
                        playMagnetRowFocusRequester
                    } else {
                        qualityRowFocusRequester
                    }
                }

                SettingsCategory.SUBTITLES_AUDIO -> subtitleLangFocusRequester
                SettingsCategory.LIVE_TV -> {
                    if (initialFocusTarget == SettingsFocusTarget.LIVE_TV_HIDDEN_CATEGORIES) {
                        hiddenCategoriesRowFocusRequester
                    } else {
                        defaultListRowFocusRequester
                    }
                }

                SettingsCategory.TORRENTS -> torrentMaxCacheFocusRequester
                SettingsCategory.PERFORMANCE -> clearCacheFocusRequester
                SettingsCategory.ABOUT -> {
                    if (initialFocusTarget == SettingsFocusTarget.CRASH_DIAGNOSTICS) {
                        crashDiagnosticsFocusRequester
                    } else {
                        aboutVersionFocusRequester
                    }
                }

                SettingsCategory.ADDONS,
                SettingsCategory.IPTV -> null
            }
            runCatching { targetRequester?.requestFocus() }
        }
        onInitialFocusConsumed()
    }

    // Al cerrar cualquier diálogo selector (con OK o Atrás), devolver foco exacto a la fila origen
    LaunchedEffect(activeDialog) {
        if (activeDialog == null && pendingRestoreFocusRequester != null) {
            runCatching { pendingRestoreFocusRequester?.requestFocus() }
            pendingRestoreFocusRequester = null
        }
    }

    // Ocultar automáticamente el aviso de limpieza de caché / EPG
    LaunchedEffect(uiState.cacheFeedbackTick) {
        if (uiState.cacheFeedback != null) {
            delay(CACHE_TOAST_DURATION_MS)
            viewModel.dismissCacheFeedback()
        }
    }

    val handleBack: () -> Unit = {
        when {
            activeDialog != null -> activeDialog = null
            currentCategory != null -> {
                lastVisitedCategory = currentCategory
                updateCategory(null)
            }

            else -> onBack()
        }
    }

    BackHandler(onBack = handleBack)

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
                title = stringResource(
                    currentCategory?.titleRes ?: R.string.settings_title,
                ),
                categoryIcon = currentCategory?.icon,
                backContentDescription = stringResource(
                    if (currentCategory != null) {
                        R.string.cd_settings_category_back
                    } else {
                        R.string.cd_settings_back
                    },
                ),
                dpadHint = stringResource(
                    if (currentCategory != null) {
                        R.string.settings_dpad_hint
                    } else {
                        R.string.settings_root_dpad_hint
                    },
                ),
                isWideLayout = isWideLayout,
                onBackClick = handleBack,
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                AnimatedContent(
                    targetState = currentCategory,
                    transitionSpec = {
                        val enteringDetail = targetState != null && initialState == null
                        if (enteringDetail) {
                            (fadeIn(tween(200)) + slideInHorizontally(tween(220)) { it / 6 }) togetherWith
                                (fadeOut(tween(150)) + slideOutHorizontally(tween(200)) { -it / 8 })
                        } else {
                            (fadeIn(tween(200)) + slideInHorizontally(tween(220)) { -it / 6 }) togetherWith
                                (fadeOut(tween(150)) + slideOutHorizontally(tween(200)) { it / 8 })
                        }
                    },
                    label = "settings_level_transition",
                ) { activeCategory ->
                    if (activeCategory == null) {
                        LazyColumn(
                            state = rootListState,
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 760.dp)
                                .testTag("settings_category_menu_list"),
                            contentPadding = PaddingValues(
                                horizontal = if (isWideLayout) 32.dp else 16.dp,
                                vertical = 20.dp,
                            ),
                        ) {
                            item(key = "categories_menu") {
                                SettingsCategoryMenuCard(
                                    testTag = "settings_category_menu_card",
                                ) {
                                    SettingsCategory.entries.forEachIndexed { index, category ->
                                        if (index > 0) {
                                            SettingsRowDivider()
                                        }
                                        SettingsCategoryMenuItem(
                                            title = stringResource(category.titleRes),
                                            icon = category.icon,
                                            testTag = category.testTag,
                                            focusRequester = categoryFocusRequesters[category],
                                            onClick = {
                                                lastVisitedCategory = category
                                                when (category) {
                                                    SettingsCategory.ADDONS -> onOpenAddons()
                                                    SettingsCategory.IPTV -> onOpenIptv()
                                                    else -> updateCategory(category)
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            state = detailListState,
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
                            when (activeCategory) {
                                SettingsCategory.PLAYBACK -> item(key = "playback") {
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
                                        showHeader = false,
                                    )
                                }

                                SettingsCategory.SUBTITLES_AUDIO -> item(key = "subtitles_audio") {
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
                                        showHeader = false,
                                    )
                                }

                                SettingsCategory.LIVE_TV -> item(key = "livetv") {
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
                                        onGroupByFirstCategoryChanged = viewModel::setGroupByFirstCategory,
                                        showHeader = false,
                                    )
                                }

                                SettingsCategory.TORRENTS -> item(key = "torrents") {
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
                                        showHeader = false,
                                    )
                                }

                                SettingsCategory.PERFORMANCE -> item(key = "performance") {
                                    PerformanceSettingsSection(
                                        settings = uiState.settings,
                                        isClearingCache = uiState.isClearingCache,
                                        bufferSizeFocusRequester = bufferSizeFocusRequester,
                                        clearCacheFocusRequester = clearCacheFocusRequester,
                                        onClearCache = viewModel::clearCache,
                                        onOpenBufferSizeSelector = {
                                            pendingRestoreFocusRequester = bufferSizeFocusRequester
                                            activeDialog = ActiveSelectorDialog.BUFFER_SIZE
                                        },
                                        onLowMemoryModeChanged = viewModel::setLowMemoryMode,
                                        showHeader = false,
                                    )
                                }

                                SettingsCategory.ABOUT -> item(key = "about") {
                                    AboutSettingsSection(
                                        appVersion = uiState.appVersion,
                                        versionFocusRequester = aboutVersionFocusRequester,
                                        crashDiagnosticsFocusRequester = crashDiagnosticsFocusRequester,
                                        onOpenCrashDiagnostics = onOpenCrashDiagnostics,
                                        showHeader = false,
                                    )
                                }

                                SettingsCategory.ADDONS,
                                SettingsCategory.IPTV -> Unit
                            }
                        }
                    }
                }

                // Aviso breve flotante tras limpiar caché o guardar EPG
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

    SettingsSelectorDialogsHost(
        activeDialog = activeDialog,
        uiState = uiState,
        viewModel = viewModel,
        onPlayTorrent = onPlayTorrent,
        onDismiss = { activeDialog = null },
    )
}

@Composable
private fun SettingsHeaderBar(
    title: String,
    categoryIcon: ImageVector?,
    backContentDescription: String,
    dpadHint: String,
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
                    contentDescription = backContentDescription,
                    tint = if (isFocused) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.size(22.dp),
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            if (categoryIcon != null) {
                Icon(
                    imageVector = categoryIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
            }

            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .testTag("settings_header_title"),
            )

            if (isWideLayout) {
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = dpadHint,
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
