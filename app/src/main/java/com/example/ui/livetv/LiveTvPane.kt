package com.example.ui.livetv

import android.content.Context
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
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
import com.example.data.local.AppDatabase
import com.example.data.local.entity.Channel
import com.example.data.repository.LiveTvRepository
import com.example.data.settings.LiveTvSettingsPolicy
import com.example.data.settings.SettingsRepository
import com.example.ui.theme.LocalCineTvColors
import kotlinx.coroutines.delay

private const val FEEDBACK_DURATION_MS = 2_800L

@Composable
fun LiveTvPane(
    contentFocusRequester: FocusRequester,
    activeTabFocusRequester: FocusRequester,
    onFocusStateChanged: (Boolean) -> Unit,
    onOpenIptvSettings: () -> Unit,
    onPlayChannel: (Channel) -> Unit,
    returnFocusToChannelId: Long? = null,
    onChannelFocusRestored: () -> Unit = {},
    viewModel: LiveTvViewModel = rememberLiveTvViewModel(),
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val extendedColors = LocalCineTvColors.current

    val refreshFocusRequester = remember { FocusRequester() }
    val loadActionFocusRequester = remember { FocusRequester() }
    val categoriesListState = rememberLazyListState()
    val channelsListState = rememberLazyListState()

    // Requesters por categoría y por canal para navegación D-Pad predecible ◀ ▶ y retorno del reproductor
    val categoryFocusRequesters = remember(uiState.categories) {
        uiState.categories.associate { it.groupTitle to FocusRequester() }
    }
    val channelFocusRequesters = remember(uiState.channels) {
        uiState.channels.associate { it.id to FocusRequester() }
    }

    var isSwitchListDialogOpen by remember { mutableStateOf(false) }
    var restoreToolbarFocusAfterDialog by remember { mutableStateOf(false) }
    var lastFocusedChannelId by remember(uiState.selectedCategory) { mutableStateOf<Long?>(null) }

    // Auto-ocultar banner breve de confirmación ("Lista actualizada", "Carga cancelada")
    LaunchedEffect(uiState.feedbackTick) {
        if (uiState.feedbackMessage != null) {
            delay(FEEDBACK_DURATION_MS)
            viewModel.dismissFeedback()
        }
    }

    LaunchedEffect(isSwitchListDialogOpen) {
        if (!isSwitchListDialogOpen && restoreToolbarFocusAfterDialog) {
            restoreToolbarFocusAfterDialog = false
            runCatching { contentFocusRequester.requestFocus() }
        }
    }

    // Al abrir la pestaña TV en Vivo o cambiar la lista activa (sin video reproduciéndose),
    // comprueba si corresponde una actualización automática según el intervalo elegido.
    LaunchedEffect(uiState.hasLoadedLists, uiState.activeList?.id) {
        if (uiState.hasLoadedLists && uiState.activeList != null) {
            viewModel.checkAndTriggerAutoRefresh(isVideoPlaying = false)
        }
    }

    // Al volver del reproductor con Atrás, restaurar la categoría y el foco en el canal que se estaba reproduciendo.
    LaunchedEffect(returnFocusToChannelId) {
        if (returnFocusToChannelId != null) {
            viewModel.ensureChannelVisible(returnFocusToChannelId)
        }
    }

    LaunchedEffect(returnFocusToChannelId, uiState.channels, uiState.categories) {
        val targetId = returnFocusToChannelId ?: return@LaunchedEffect
        val channelIndex = uiState.channels.indexOfFirst { it.id == targetId }
        if (channelIndex >= 0) {
            val categoryIndex = uiState.categories.indexOfFirst {
                it.groupTitle == uiState.selectedCategory
            }
            if (categoryIndex >= 0) {
                categoriesListState.scrollToItem(categoryIndex)
            }
            channelsListState.scrollToItem(channelIndex)
            // Esperar un frame tras scrollToItem para asegurar que el nodo ya esté adjunto en pantalla
            withFrameNanos { }
            runCatching {
                channelFocusRequesters[targetId]?.requestFocus()
            }
            onFocusStateChanged(true)
            onChannelFocusRestored()
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("livetv_pane"),
    ) {
        val availableWidth = maxWidth
        val isTwoPaneLayout = availableWidth >= 600.dp

        when {
            !uiState.hasLoadedLists -> {
                Box(modifier = Modifier.fillMaxSize())
            }

            !uiState.hasLists -> {
                LiveTvEmptyStateCard(
                    icon = Icons.Filled.PlaylistAdd,
                    title = stringResource(R.string.livetv_empty_no_lists_title),
                    subtitle = stringResource(R.string.livetv_empty_no_lists_subtitle),
                    actionLabel = stringResource(R.string.livetv_open_iptv_settings_button),
                    actionIcon = Icons.Filled.LiveTv,
                    actionFocusRequester = contentFocusRequester,
                    upFocusRequester = activeTabFocusRequester,
                    onActionClick = onOpenIptvSettings,
                    onFocusStateChanged = onFocusStateChanged,
                    testTag = "livetv_empty_no_lists",
                    actionTestTag = "livetv_open_iptv_settings_button",
                )
            }

            else -> {
                val activeList = uiState.activeList ?: return@BoxWithConstraints
                val formattedLastUpdated = remember(uiState.activeListLastUpdatedMs) {
                    LiveTvSettingsPolicy.formatLastUpdatedDate(uiState.activeListLastUpdatedMs)
                }
                val lastUpdatedText = if (formattedLastUpdated != null) {
                    stringResource(R.string.livetv_last_updated_value, formattedLastUpdated)
                } else {
                    stringResource(R.string.livetv_last_updated_never)
                }
                val firstCategoryRequester = uiState.selectedCategory?.let { categoryFocusRequesters[it] }
                    ?: uiState.categories.firstOrNull()?.let { categoryFocusRequesters[it.groupTitle] }
                val toolbarDownRequester = when {
                    firstCategoryRequester != null -> firstCategoryRequester
                    !uiState.hasChannels || uiState.allCategoriesHidden -> loadActionFocusRequester
                    else -> FocusRequester.Default
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LiveTvToolbar(
                            activeListName = activeList.name,
                            lastUpdatedText = lastUpdatedText,
                            isWideLayout = isTwoPaneLayout,
                            isRefreshing = uiState.isRefreshing,
                            switchListFocusRequester = contentFocusRequester,
                            refreshFocusRequester = refreshFocusRequester,
                            activeTabFocusRequester = activeTabFocusRequester,
                            downFocusRequester = toolbarDownRequester,
                            onSwitchListClick = {
                                restoreToolbarFocusAfterDialog = true
                                isSwitchListDialogOpen = true
                            },
                            onRefreshClick = { viewModel.refreshActiveList() },
                            onCancelRefreshClick = { viewModel.cancelRefresh() },
                            onFocusStateChanged = onFocusStateChanged,
                        )

                        if (uiState.isRefreshing) {
                            LiveTvProgressBanner(
                                loadedCount = uiState.loadedChannelsCount,
                                onCancelClick = { viewModel.cancelRefresh() },
                            )
                        }

                        val errorMessage = uiState.errorMessage
                        if (errorMessage != null) {
                            LiveTvErrorBanner(
                                message = errorMessage,
                                onRetry = { viewModel.refreshActiveList() },
                                onDismiss = { viewModel.dismissError() },
                            )
                        }

                        if (!uiState.hasChannels) {
                            LiveTvEmptyStateCard(
                                icon = Icons.Filled.CloudDownload,
                                title = stringResource(R.string.livetv_empty_not_loaded_title),
                                subtitle = stringResource(
                                    R.string.livetv_empty_not_loaded_subtitle,
                                    activeList.name,
                                ),
                                actionLabel = stringResource(R.string.livetv_load_button),
                                actionIcon = Icons.Filled.CloudDownload,
                                actionFocusRequester = loadActionFocusRequester,
                                upFocusRequester = contentFocusRequester,
                                onActionClick = { viewModel.refreshActiveList() },
                                onFocusStateChanged = onFocusStateChanged,
                                testTag = "livetv_empty_not_loaded",
                                actionTestTag = "livetv_load_button",
                                modifier = Modifier.weight(1f),
                            )
                        } else if (uiState.allCategoriesHidden) {
                            LiveTvEmptyStateCard(
                                icon = Icons.Filled.VisibilityOff,
                                title = stringResource(R.string.livetv_all_categories_hidden_title),
                                subtitle = stringResource(
                                    R.string.livetv_all_categories_hidden_subtitle,
                                    activeList.name,
                                ),
                                actionLabel = stringResource(R.string.livetv_show_all_categories_button),
                                actionIcon = Icons.Filled.Visibility,
                                actionFocusRequester = loadActionFocusRequester,
                                upFocusRequester = contentFocusRequester,
                                onActionClick = { viewModel.showAllCategoriesForActiveList() },
                                onFocusStateChanged = onFocusStateChanged,
                                testTag = "livetv_empty_all_hidden",
                                actionTestTag = "livetv_show_all_categories_button",
                                modifier = Modifier.weight(1f),
                            )
                        } else if (isTwoPaneLayout) {
                            val selectedCategoryRequester = uiState.selectedCategory?.let {
                                categoryFocusRequesters[it]
                            } ?: firstCategoryRequester

                            val preferredChannelRequester = lastFocusedChannelId?.let { id ->
                                channelFocusRequesters[id]
                            } ?: uiState.channels.firstOrNull()?.let { ch ->
                                channelFocusRequesters[ch.id]
                            }

                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                // Panel izquierdo: categorías con conteo de canales (ancho proporcional al espacio útil en dp)
                                val categoriesPaneWidth = (availableWidth * 0.28f).coerceIn(190.dp, 280.dp)
                                Column(
                                    modifier = Modifier
                                        .width(categoriesPaneWidth)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surface)
                                        .border(1.dp, extendedColors.divider, RoundedCornerShape(14.dp))
                                        .padding(10.dp)
                                        .testTag("livetv_categories_pane"),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "${stringResource(R.string.livetv_categories_header)} (${uiState.categories.size})",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )

                                    LazyColumn(
                                        state = categoriesListState,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("livetv_categories_list"),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        contentPadding = PaddingValues(bottom = 12.dp),
                                    ) {
                                        itemsIndexed(
                                            items = uiState.categories,
                                            key = { _, category -> category.groupTitle },
                                        ) { index, category ->
                                            val requester = categoryFocusRequesters.getValue(category.groupTitle)
                                            CategoryRowItem(
                                                category = category,
                                                isSelected = category.groupTitle == uiState.selectedCategory,
                                                focusRequester = requester,
                                                upRequester = if (index == 0) contentFocusRequester else null,
                                                rightRequester = preferredChannelRequester,
                                                onFocused = {
                                                    onFocusStateChanged(true)
                                                    viewModel.selectCategory(category.groupTitle)
                                                },
                                                onClick = {
                                                    viewModel.selectCategory(category.groupTitle)
                                                    runCatching { preferredChannelRequester?.requestFocus() }
                                                },
                                                modifier = Modifier.testTag("livetv_category_$index"),
                                            )
                                        }
                                    }
                                }

                                // Panel derecho: canales de la categoría enfocada/seleccionada
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f))
                                        .border(1.dp, extendedColors.divider, RoundedCornerShape(14.dp))
                                        .padding(10.dp)
                                        .testTag("livetv_channels_pane"),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = uiState.selectedCategory ?: stringResource(R.string.livetv_channels_header),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = if (uiState.channels.size == 1) {
                                                stringResource(R.string.livetv_channels_count_one)
                                            } else {
                                                stringResource(R.string.livetv_channels_count_other, uiState.channels.size)
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = extendedColors.mutedText,
                                        )
                                    }

                                    LazyColumn(
                                        state = channelsListState,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("livetv_channels_list"),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        contentPadding = PaddingValues(bottom = 16.dp),
                                    ) {
                                        itemsIndexed(
                                            items = uiState.channels,
                                            key = { _, channel -> channel.id },
                                        ) { index, channel ->
                                            val requester = channelFocusRequesters.getValue(channel.id)
                                            ChannelRowItem(
                                                channel = channel,
                                                numberInCategory = index + 1,
                                                focusRequester = requester,
                                                leftRequester = selectedCategoryRequester,
                                                upRequester = if (index == 0) refreshFocusRequester else null,
                                                onFocused = {
                                                    onFocusStateChanged(true)
                                                    lastFocusedChannelId = channel.id
                                                },
                                                onClick = {
                                                    lastFocusedChannelId = channel.id
                                                    onPlayChannel(channel)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            // Diseño adaptable para teléfonos en vertical: franja horizontal de categorías + lista de canales
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                LazyRow(
                                    state = categoriesListState,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("livetv_categories_list"),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    itemsIndexed(
                                        items = uiState.categories,
                                        key = { _, category -> category.groupTitle },
                                    ) { index, category ->
                                        val requester = categoryFocusRequesters.getValue(category.groupTitle)
                                        CategoryChipItem(
                                            category = category,
                                            isSelected = category.groupTitle == uiState.selectedCategory,
                                            focusRequester = requester,
                                            onFocused = {
                                                onFocusStateChanged(true)
                                                viewModel.selectCategory(category.groupTitle)
                                            },
                                            onClick = {
                                                viewModel.selectCategory(category.groupTitle)
                                            },
                                            modifier = Modifier.testTag("livetv_category_$index"),
                                        )
                                    }
                                }

                                LazyColumn(
                                    state = channelsListState,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .testTag("livetv_channels_list"),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(bottom = 16.dp),
                                ) {
                                    itemsIndexed(
                                        items = uiState.channels,
                                        key = { _, channel -> channel.id },
                                    ) { index, channel ->
                                        val requester = channelFocusRequesters.getValue(channel.id)
                                        ChannelRowItem(
                                            channel = channel,
                                            numberInCategory = index + 1,
                                            focusRequester = requester,
                                            leftRequester = null,
                                            upRequester = null,
                                            onFocused = {
                                                onFocusStateChanged(true)
                                                lastFocusedChannelId = channel.id
                                            },
                                            onClick = {
                                                lastFocusedChannelId = channel.id
                                                onPlayChannel(channel)
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        if (isTwoPaneLayout && uiState.hasChannels) {
                            Text(
                                text = stringResource(R.string.livetv_dpad_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = extendedColors.mutedText,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                    }

                    val feedback = uiState.feedbackMessage
                    AnimatedVisibility(
                        visible = feedback != null,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 16.dp),
                    ) {
                        if (feedback != null) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f))
                                    .border(1.5.dp, extendedColors.focusRing, RoundedCornerShape(999.dp))
                                    .padding(horizontal = 18.dp, vertical = 10.dp)
                                    .testTag("livetv_feedback_banner"),
                            ) {
                                Text(
                                    text = feedback,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (isSwitchListDialogOpen && uiState.hasLists) {
        SwitchIptvListDialog(
            lists = uiState.lists,
            activeListId = uiState.activeList?.id,
            onSelect = { selected ->
                viewModel.selectList(selected.id)
                isSwitchListDialogOpen = false
            },
            onDismiss = {
                isSwitchListDialogOpen = false
            },
        )
    }
}

@Composable
private fun rememberLiveTvViewModel(): LiveTvViewModel {
    val appContext = LocalContext.current.applicationContext
    val factory = remember(appContext) {
        val settingsRepository = resolveSettingsRepository(appContext)
        val repository = resolveLiveTvRepository(appContext, settingsRepository)
        LiveTvViewModel.provideFactory(
            liveTvRepository = repository,
            settingsRepository = settingsRepository,
        )
    }
    return viewModel(factory = factory)
}

private fun resolveSettingsRepository(appContext: Context): SettingsRepository {
    val cineTvApp = appContext as? CineTvApplication
    return cineTvApp?.settingsRepository ?: SettingsRepository.create(appContext)
}

private fun resolveLiveTvRepository(
    appContext: Context,
    settingsRepository: SettingsRepository,
): LiveTvRepository {
    val cineTvApp = appContext as? CineTvApplication
    if (cineTvApp != null) {
        return cineTvApp.liveTvRepository
    }
    val database = AppDatabase.getInstance(appContext)
    return LiveTvRepository(
        database = database,
        iptvListDao = database.iptvListDao(),
        channelDao = database.channelDao(),
        settingsRepository = settingsRepository,
    )
}
