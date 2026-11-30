package com.example.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.example.CineTvApplication
import com.example.R
import com.example.data.catalog.CatalogFavoriteKey
import com.example.data.catalog.CatalogItem
import com.example.data.catalog.CatalogMediaType
import com.example.data.diagnostics.BreadcrumbLogger
import com.example.data.diagnostics.BreadcrumbStore
import com.example.data.diagnostics.CrashDiagnosticsReporter
import com.example.data.diagnostics.PendingCrashIncident
import com.example.data.streams.StreamTarget
import com.example.ui.detail.DetailReturnFocus
import com.example.ui.detail.MediaDetailScreen
import com.example.ui.home.CineTvHomeScreen
import com.example.ui.player.PlayerScreen
import com.example.ui.settings.CrashDetectedStartupDialog
import com.example.ui.settings.CrashDiagnosticsScreen
import com.example.ui.settings.SettingsFocusTarget
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.addons.AddonsManagementScreen
import com.example.ui.settings.iptv.IptvListsScreen
import com.example.ui.settings.livetv.HiddenCategoriesScreen
import com.example.ui.streams.StreamSourcesScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class SettingsSubScreen {
    ADDONS,
    IPTV,
    LIVE_TV_HIDDEN_CATEGORIES,
    CRASH_DIAGNOSTICS,
}

private val CatalogItemSaver = listSaver<CatalogItem?, String>(
    save = { item ->
        if (item == null) {
            emptyList()
        } else {
            listOf(
                item.id,
                item.type.apiValue,
                item.name,
                item.posterUrl.orEmpty(),
                item.backgroundUrl.orEmpty(),
                item.year.orEmpty(),
                item.description.orEmpty(),
                item.imdbRating.orEmpty(),
                item.runtime.orEmpty(),
            )
        }
    },
    restore = { saved ->
        if (saved.size < 3) {
            null
        } else {
            val type = CatalogMediaType.fromApiValue(saved[1]) ?: CatalogMediaType.MOVIE
            CatalogItem(
                id = saved[0],
                type = type,
                name = saved[2],
                posterUrl = saved.getOrNull(3)?.takeIf { it.isNotEmpty() },
                backgroundUrl = saved.getOrNull(4)?.takeIf { it.isNotEmpty() },
                year = saved.getOrNull(5)?.takeIf { it.isNotEmpty() },
                description = saved.getOrNull(6)?.takeIf { it.isNotEmpty() },
                imdbRating = saved.getOrNull(7)?.takeIf { it.isNotEmpty() },
                runtime = saved.getOrNull(8)?.takeIf { it.isNotEmpty() },
            )
        }
    },
)

private val StreamTargetSaver = listSaver<StreamTarget?, String>(
    save = { target ->
        if (target == null) {
            emptyList()
        } else {
            listOf(
                target.mediaType.apiValue,
                target.imdbId,
                target.title,
                target.season?.toString().orEmpty(),
                target.episode?.toString().orEmpty(),
                target.episodeTitle.orEmpty(),
                target.episodeId.orEmpty(),
            )
        }
    },
    restore = { saved ->
        if (saved.size < 3) {
            null
        } else {
            val type = CatalogMediaType.fromApiValue(saved[0]) ?: CatalogMediaType.MOVIE
            StreamTarget(
                mediaType = type,
                imdbId = saved[1],
                title = saved[2],
                season = saved.getOrNull(3)?.toIntOrNull(),
                episode = saved.getOrNull(4)?.toIntOrNull(),
                episodeTitle = saved.getOrNull(5)?.takeIf { it.isNotEmpty() },
                episodeId = saved.getOrNull(6)?.takeIf { it.isNotEmpty() },
            )
        }
    },
)

@Composable
fun CineTvApp(
    modifier: Modifier = Modifier,
) {
    val appContext = LocalContext.current.applicationContext
    val defaultPlayerTitle = stringResource(R.string.player_default_title)
    var activeStreamUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var activeStreamTitle by rememberSaveable { mutableStateOf(defaultPlayerTitle) }
    var activeStreamSubtitle by rememberSaveable { mutableStateOf<String?>(null) }
    var activeStreamRequestHeaders by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var activeProgressKey by rememberSaveable { mutableStateOf<String?>(null) }
    var activeContentMediaType by rememberSaveable { mutableStateOf<CatalogMediaType?>(null) }
    var activeStremioContentId by rememberSaveable { mutableStateOf<String?>(null) }
    var activeTorrentFileIdx by rememberSaveable { mutableStateOf<Int?>(null) }
    var activeLiveChannelId by rememberSaveable { mutableStateOf<Long?>(null) }
    var lastPlayedLiveChannelId by rememberSaveable { mutableStateOf<Long?>(null) }
    var returnFocusToChannelId by rememberSaveable { mutableStateOf<Long?>(null) }

    var activeDetailItem by rememberSaveable(stateSaver = CatalogItemSaver) {
        mutableStateOf<CatalogItem?>(null)
    }
    var returnFocusToCatalogItemId by rememberSaveable { mutableStateOf<String?>(null) }

    var activeStreamTarget by rememberSaveable(stateSaver = StreamTargetSaver) {
        mutableStateOf<StreamTarget?>(null)
    }
    var pendingDetailReturnFocus by remember { mutableStateOf<DetailReturnFocus?>(null) }
    var activeDetailReturnFocus by remember { mutableStateOf<DetailReturnFocus?>(null) }
    var lastPlayedSourceId by rememberSaveable { mutableStateOf<String?>(null) }
    var returnFocusSourceId by rememberSaveable { mutableStateOf<String?>(null) }
    var openedPlayerFromSourcePicker by rememberSaveable { mutableStateOf(false) }
    var openedAddonsFromSources by rememberSaveable { mutableStateOf(false) }
    var sourcesRefreshTick by rememberSaveable { mutableIntStateOf(0) }

    var playbackSessionId by rememberSaveable { mutableLongStateOf(0L) }
    var isSettingsOpen by rememberSaveable { mutableStateOf(false) }
    var activeSettingsSubScreen by rememberSaveable { mutableStateOf<SettingsSubScreen?>(null) }
    var openedIptvFromLiveTv by rememberSaveable { mutableStateOf(false) }
    var settingsFocusTarget by rememberSaveable { mutableStateOf(SettingsFocusTarget.QUALITY) }
    var returnFocusToSettings by rememberSaveable { mutableStateOf(false) }
    var pendingCrashIncident by remember { mutableStateOf<PendingCrashIncident?>(null) }

    // Al iniciar, comprobar una sola vez si hubo un crash nuevo, salida nativa o intento torrent inconcluso.
    LaunchedEffect(appContext) {
        val incident = withContext(Dispatchers.IO) {
            CrashDiagnosticsReporter.detectUnacknowledgedIncident(appContext)
        }
        if (incident != null) {
            pendingCrashIncident = incident
        }
    }

    // Al abrir la app (sin servicios en segundo plano ni WorkManager), verifica si la lista
    // IPTV por defecto venció según el intervalo elegido y la refresca atómicamente si no hay
    // ningún video reproduciéndose.
    LaunchedEffect(appContext) {
        val cineTvApp = appContext as? CineTvApplication ?: return@LaunchedEffect
        runCatching {
            cineTvApp.liveTvRepository.autoRefreshDefaultListIfDue(
                isVideoPlaying = activeStreamUrl != null,
            )
        }
    }

    val currentUrl = activeStreamUrl?.takeUnless { CatalogFavoriteKey.isCatalogKey(it) }
    val currentDetail = activeDetailItem
    val currentStreamTarget = activeStreamTarget

    when {
        currentUrl != null -> {
            val exitPlayer: () -> Unit = {
                val channelToRefocus = if (activeLiveChannelId != null) {
                    lastPlayedLiveChannelId ?: activeLiveChannelId
                } else {
                    null
                }
                val fromSources = openedPlayerFromSourcePicker
                val playedSource = lastPlayedSourceId
                activeStreamUrl = null
                activeStreamSubtitle = null
                activeStreamRequestHeaders = emptyMap()
                activeProgressKey = null
                activeContentMediaType = null
                activeStremioContentId = null
                activeTorrentFileIdx = null
                activeLiveChannelId = null
                openedPlayerFromSourcePicker = false
                returnFocusToChannelId = channelToRefocus
                if (fromSources && playedSource != null) {
                    returnFocusSourceId = playedSource
                }
            }
            PlayerScreen(
                streamUrl = currentUrl,
                title = activeStreamTitle,
                subtitle = activeStreamSubtitle,
                sessionId = playbackSessionId,
                liveChannelId = activeLiveChannelId,
                requestHeaders = activeStreamRequestHeaders,
                progressKey = activeProgressKey,
                contentMediaType = activeContentMediaType,
                stremioContentId = activeStremioContentId,
                torrentFileIdx = activeTorrentFileIdx,
                onLiveChannelChanged = { channelId ->
                    lastPlayedLiveChannelId = channelId
                },
                onChooseAnotherSource = if (openedPlayerFromSourcePicker && currentStreamTarget != null) {
                    exitPlayer
                } else {
                    null
                },
                onExit = exitPlayer,
                modifier = modifier,
            )
        }

        openedAddonsFromSources -> {
            AddonsManagementScreen(
                onBack = {
                    openedAddonsFromSources = false
                    sourcesRefreshTick += 1
                },
                modifier = modifier,
            )
        }

        currentStreamTarget != null -> {
            StreamSourcesScreen(
                target = currentStreamTarget,
                onBack = {
                    activeStreamTarget = null
                    lastPlayedSourceId = null
                    returnFocusSourceId = null
                    activeDetailReturnFocus = pendingDetailReturnFocus
                    pendingDetailReturnFocus = null
                },
                onPlayDirectSource = { source, direct ->
                    if (!CatalogFavoriteKey.isCatalogKey(direct.url)) {
                        playbackSessionId += 1L
                        activeStreamTitle = currentStreamTarget.playerHudTitle()
                        activeStreamSubtitle = formatSeriesSubtitle(currentStreamTarget)
                        activeStreamRequestHeaders = direct.headers
                        activeProgressKey = currentStreamTarget.progressKey()
                        activeContentMediaType = currentStreamTarget.mediaType
                        activeStremioContentId = currentStreamTarget.stremioStreamId()
                        activeTorrentFileIdx = null
                        activeLiveChannelId = null
                        lastPlayedSourceId = source.id
                        openedPlayerFromSourcePicker = true
                        activeStreamUrl = direct.url
                    }
                },
                onPlayTorrentSource = { source, torrent ->
                    val magnetUri = torrent.buildMagnetUri(
                        displayNameFallback = currentStreamTarget.playerHudTitle(),
                    )
                    if (!CatalogFavoriteKey.isCatalogKey(magnetUri)) {
                        BreadcrumbLogger.beginNewTorrentAttempt(
                            initialStep = BreadcrumbStore.STEP_USER_PICKED_TORRENT,
                            detail = "origin=source_picker hasFileIdx=${torrent.fileIdx != null}",
                        )
                        playbackSessionId += 1L
                        activeStreamTitle = currentStreamTarget.playerHudTitle()
                        activeStreamSubtitle = formatSeriesSubtitle(currentStreamTarget)
                        activeStreamRequestHeaders = emptyMap()
                        activeProgressKey = currentStreamTarget.progressKey()
                        activeContentMediaType = currentStreamTarget.mediaType
                        activeStremioContentId = currentStreamTarget.stremioStreamId()
                        activeTorrentFileIdx = torrent.fileIdx
                        activeLiveChannelId = null
                        lastPlayedSourceId = source.id
                        openedPlayerFromSourcePicker = true
                        activeStreamUrl = magnetUri
                    }
                },
                onOpenAddonsSettings = {
                    openedAddonsFromSources = true
                },
                returnFocusSourceId = returnFocusSourceId,
                onReturnFocusConsumed = {
                    returnFocusSourceId = null
                },
                refreshTick = sourcesRefreshTick,
                modifier = modifier,
            )
        }

        currentDetail != null -> {
            MediaDetailScreen(
                item = currentDetail,
                onBack = {
                    val itemToRefocus = currentDetail.id
                    activeDetailItem = null
                    activeDetailReturnFocus = null
                    pendingDetailReturnFocus = null
                    returnFocusToCatalogItemId = itemToRefocus
                },
                onOpenSources = { target, returnFocus ->
                    pendingDetailReturnFocus = returnFocus
                    lastPlayedSourceId = null
                    returnFocusSourceId = null
                    activeStreamTarget = target
                },
                returnFocusTarget = activeDetailReturnFocus,
                onReturnFocusConsumed = {
                    activeDetailReturnFocus = null
                },
                modifier = modifier,
            )
        }

        isSettingsOpen && activeSettingsSubScreen == SettingsSubScreen.ADDONS -> {
            AddonsManagementScreen(
                onBack = {
                    settingsFocusTarget = SettingsFocusTarget.ADDONS
                    activeSettingsSubScreen = null
                },
                modifier = modifier,
            )
        }

        isSettingsOpen && activeSettingsSubScreen == SettingsSubScreen.IPTV -> {
            IptvListsScreen(
                onBack = {
                    if (openedIptvFromLiveTv) {
                        openedIptvFromLiveTv = false
                        activeSettingsSubScreen = null
                        isSettingsOpen = false
                    } else {
                        settingsFocusTarget = SettingsFocusTarget.IPTV
                        activeSettingsSubScreen = null
                    }
                },
                modifier = modifier,
            )
        }

        isSettingsOpen && activeSettingsSubScreen == SettingsSubScreen.LIVE_TV_HIDDEN_CATEGORIES -> {
            HiddenCategoriesScreen(
                onBack = {
                    settingsFocusTarget = SettingsFocusTarget.LIVE_TV_HIDDEN_CATEGORIES
                    activeSettingsSubScreen = null
                },
                modifier = modifier,
            )
        }

        isSettingsOpen && activeSettingsSubScreen == SettingsSubScreen.CRASH_DIAGNOSTICS -> {
            CrashDiagnosticsScreen(
                onBack = {
                    settingsFocusTarget = SettingsFocusTarget.CRASH_DIAGNOSTICS
                    activeSettingsSubScreen = null
                },
                modifier = modifier,
            )
        }

        isSettingsOpen -> {
            SettingsScreen(
                onBack = {
                    activeSettingsSubScreen = null
                    settingsFocusTarget = SettingsFocusTarget.QUALITY
                    isSettingsOpen = false
                    returnFocusToSettings = true
                },
                onOpenAddons = {
                    activeSettingsSubScreen = SettingsSubScreen.ADDONS
                },
                onOpenIptv = {
                    openedIptvFromLiveTv = false
                    activeSettingsSubScreen = SettingsSubScreen.IPTV
                },
                onOpenHiddenCategories = {
                    activeSettingsSubScreen = SettingsSubScreen.LIVE_TV_HIDDEN_CATEGORIES
                },
                onOpenCrashDiagnostics = {
                    activeSettingsSubScreen = SettingsSubScreen.CRASH_DIAGNOSTICS
                },
                onPlayTorrent = { sourceUri, title ->
                    if (!CatalogFavoriteKey.isCatalogKey(sourceUri)) {
                        BreadcrumbLogger.beginNewTorrentAttempt(
                            initialStep = BreadcrumbStore.STEP_USER_PICKED_TORRENT,
                            detail = "origin=settings_magnet",
                        )
                        settingsFocusTarget = SettingsFocusTarget.PLAY_MAGNET
                        playbackSessionId += 1L
                        activeStreamTitle = title
                        activeStreamSubtitle = null
                        activeStreamRequestHeaders = emptyMap()
                        activeProgressKey = null
                        activeContentMediaType = null
                        activeStremioContentId = null
                        activeTorrentFileIdx = null
                        activeLiveChannelId = null
                        openedPlayerFromSourcePicker = false
                        activeStreamUrl = sourceUri
                    }
                },
                initialFocusTarget = settingsFocusTarget,
                modifier = modifier,
            )
        }

        else -> {
            CineTvHomeScreen(
                onOpenCatalogDetail = { item ->
                    activeDetailItem = item
                },
                onOpenLiveChannel = { channel ->
                    if (!CatalogFavoriteKey.isCatalogKey(channel.streamUrl)) {
                        playbackSessionId += 1L
                        activeStreamTitle = channel.name
                        activeStreamSubtitle = null
                        activeStreamRequestHeaders = emptyMap()
                        activeProgressKey = null
                        activeContentMediaType = null
                        activeStremioContentId = null
                        activeLiveChannelId = channel.id
                        lastPlayedLiveChannelId = channel.id
                        openedPlayerFromSourcePicker = false
                        activeStreamUrl = channel.streamUrl
                    }
                },
                onOpenSettings = {
                    openedIptvFromLiveTv = false
                    settingsFocusTarget = SettingsFocusTarget.QUALITY
                    activeSettingsSubScreen = null
                    isSettingsOpen = true
                },
                onOpenIptvSettings = {
                    openedIptvFromLiveTv = true
                    isSettingsOpen = true
                    activeSettingsSubScreen = SettingsSubScreen.IPTV
                },
                focusSettingsOnEnter = returnFocusToSettings,
                onSettingsFocusConsumed = {
                    returnFocusToSettings = false
                },
                returnFocusToChannelId = returnFocusToChannelId,
                onChannelFocusRestored = {
                    returnFocusToChannelId = null
                },
                returnFocusToCatalogItemId = returnFocusToCatalogItemId,
                onCatalogItemFocusRestored = {
                    returnFocusToCatalogItemId = null
                },
                modifier = modifier,
            )
        }
    }

    val incident = pendingCrashIncident
    if (incident != null && currentUrl == null) {
        CrashDetectedStartupDialog(
            reasonSummary = incident.summaryReason,
            onViewDiagnostics = {
                CrashDiagnosticsReporter.acknowledgeCurrentIncidents(appContext)
                pendingCrashIncident = null
                activeDetailItem = null
                activeStreamTarget = null
                openedAddonsFromSources = false
                isSettingsOpen = true
                settingsFocusTarget = SettingsFocusTarget.CRASH_DIAGNOSTICS
                activeSettingsSubScreen = SettingsSubScreen.CRASH_DIAGNOSTICS
            },
            onDismiss = {
                CrashDiagnosticsReporter.acknowledgeCurrentIncidents(appContext)
                pendingCrashIncident = null
            },
        )
    }
}

private fun formatSeriesSubtitle(target: StreamTarget): String? {
    if (target.mediaType != CatalogMediaType.SERIES) return null
    val season = target.season ?: return null
    val episode = target.episode ?: return null
    return "Temporada $season • Episodio $episode"
}
