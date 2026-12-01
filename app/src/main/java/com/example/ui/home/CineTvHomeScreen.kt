package com.example.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.CineTvApplication
import com.example.data.catalog.CatalogItem
import com.example.data.catalog.CatalogMediaType
import com.example.data.local.AppDatabase
import com.example.data.local.entity.Channel
import com.example.data.repository.MediaRepository
import com.example.ui.catalog.CatalogBrowsePane
import com.example.ui.livetv.LiveTvPane
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding

@Composable
fun CineTvHomeScreen(
    onOpenCatalogDetail: (CatalogItem) -> Unit = {},
    onOpenLiveChannel: (Channel) -> Unit = {},
    onOpenLiveChannelWithZapList: ((Channel, List<Long>) -> Unit)? = null,
    onOpenFavorites: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenIptvSettings: () -> Unit = {},
    focusFavoritesOnEnter: Boolean = false,
    onFavoritesFocusConsumed: () -> Unit = {},
    focusSettingsOnEnter: Boolean = false,
    onSettingsFocusConsumed: () -> Unit = {},
    returnFocusToChannelId: Long? = null,
    onChannelFocusRestored: () -> Unit = {},
    returnFocusToCatalogItemId: String? = null,
    onCatalogItemFocusRestored: () -> Unit = {},
    viewModel: HomeViewModel = rememberHomeViewModel(),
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

    val tabFocusRequesters = remember {
        CatalogTab.entries.associateWith { FocusRequester() }
    }
    val favoritesFocusRequester = remember { FocusRequester() }
    val settingsFocusRequester = remember { FocusRequester() }
    val contentFocusRequester = remember { FocusRequester() }
    var isContentFocused by remember { mutableStateOf(false) }
    var hasAppliedInitialFocus by remember { mutableStateOf(false) }

    // Foco inicial:
    // - Si volvemos desde el reproductor en vivo o desde el detalle de catálogo, dejar que
    //   el panel activo restaure el foco exactamente en el ítem correspondiente.
    // - Si volvemos desde Favoritos, enfocar el corazón.
    // - Si volvemos desde Configuración, enfocar el engranaje.
    // - Al abrir Home normalmente, enfocar la pestaña activa.
    LaunchedEffect(
        focusFavoritesOnEnter,
        focusSettingsOnEnter,
        returnFocusToChannelId,
        returnFocusToCatalogItemId,
    ) {
        if (returnFocusToChannelId != null || returnFocusToCatalogItemId != null) {
            hasAppliedInitialFocus = true
        } else if (focusFavoritesOnEnter) {
            favoritesFocusRequester.requestFocus()
            onFavoritesFocusConsumed()
            hasAppliedInitialFocus = true
        } else if (focusSettingsOnEnter) {
            settingsFocusRequester.requestFocus()
            onSettingsFocusConsumed()
            hasAppliedInitialFocus = true
        } else if (!hasAppliedInitialFocus) {
            tabFocusRequesters[uiState.selectedTab]?.requestFocus()
            hasAppliedInitialFocus = true
        }
    }

    // Predictable Android TV Back button handling:
    // 1. If focused inside content pane -> return focus to the active top tab.
    // 2. If on Series or TV en Vivo -> reset to Movies and focus the Movies tab.
    // 3. If already focused on Movies tab -> allow system Back to exit cleanly.
    BackHandler(enabled = isContentFocused || uiState.selectedTab != CatalogTab.MOVIES) {
        if (isContentFocused) {
            tabFocusRequesters[uiState.selectedTab]?.requestFocus()
        } else {
            viewModel.resetToDefaultTab()
            tabFocusRequesters[CatalogTab.MOVIES]?.requestFocus()
        }
    }

    val isTelevision = rememberIsTelevisionDevice()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(brush = backgroundBrush)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .tvOverscanSafePadding(isTelevision)
            .testTag("cinetv_home_screen"),
    ) {
        val isWideLayout = maxWidth >= 560.dp

        Column(modifier = Modifier.fillMaxSize()) {
            TopNavigationBar(
                selectedTab = uiState.selectedTab,
                isWideLayout = isWideLayout,
                isContentFocused = isContentFocused,
                tabFocusRequesters = tabFocusRequesters,
                favoritesFocusRequester = favoritesFocusRequester,
                settingsFocusRequester = settingsFocusRequester,
                contentFocusRequester = contentFocusRequester,
                onTabSelected = { tab ->
                    viewModel.selectTab(tab)
                },
                onTabFocused = {
                    isContentFocused = false
                },
                onFavoritesClick = onOpenFavorites,
                onFavoritesFocused = {
                    isContentFocused = false
                },
                onSettingsClick = onOpenSettings,
                onSettingsFocused = {
                    isContentFocused = false
                },
            )

            when (uiState.selectedTab) {
                CatalogTab.LIVE_TV -> {
                    LiveTvPane(
                        contentFocusRequester = contentFocusRequester,
                        activeTabFocusRequester = tabFocusRequesters.getValue(CatalogTab.LIVE_TV),
                        onFocusStateChanged = { focused ->
                            isContentFocused = focused
                        },
                        onOpenIptvSettings = onOpenIptvSettings,
                        onPlayChannel = onOpenLiveChannel,
                        onPlayChannelWithContext = onOpenLiveChannelWithZapList,
                        returnFocusToChannelId = returnFocusToChannelId,
                        onChannelFocusRestored = onChannelFocusRestored,
                        modifier = Modifier.weight(1f),
                    )
                }

                CatalogTab.MOVIES -> {
                    CatalogBrowsePane(
                        mediaType = CatalogMediaType.MOVIE,
                        contentFocusRequester = contentFocusRequester,
                        activeTabFocusRequester = tabFocusRequesters.getValue(CatalogTab.MOVIES),
                        onFocusStateChanged = { focused ->
                            isContentFocused = focused
                        },
                        onOpenDetail = onOpenCatalogDetail,
                        returnFocusToItemId = returnFocusToCatalogItemId,
                        onItemFocusRestored = onCatalogItemFocusRestored,
                        modifier = Modifier.weight(1f),
                    )
                }

                CatalogTab.SERIES -> {
                    CatalogBrowsePane(
                        mediaType = CatalogMediaType.SERIES,
                        contentFocusRequester = contentFocusRequester,
                        activeTabFocusRequester = tabFocusRequesters.getValue(CatalogTab.SERIES),
                        onFocusStateChanged = { focused ->
                            isContentFocused = focused
                        },
                        onOpenDetail = onOpenCatalogDetail,
                        returnFocusToItemId = returnFocusToCatalogItemId,
                        onItemFocusRestored = onCatalogItemFocusRestored,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberHomeViewModel(): HomeViewModel {
    val appContext = LocalContext.current.applicationContext
    val factory = remember(appContext) {
        val repository = resolveMediaRepository(appContext)
        HomeViewModel.provideFactory(repository)
    }
    return viewModel(factory = factory)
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

