package com.example.ui.settings.livetv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import com.example.data.local.AppDatabase
import com.example.data.repository.LiveTvRepository
import com.example.data.settings.SettingsRepository
import com.example.ui.settings.SettingToggleRow
import com.example.ui.settings.SettingsSubScreenHeaderBar
import com.example.ui.settings.SubScreenEmptyState
import com.example.ui.settings.TvActionButton
import com.example.ui.settings.TvButtonTone
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding

@Composable
fun HiddenCategoriesScreen(
    onBack: () -> Unit,
    viewModel: HiddenCategoriesViewModel = rememberHiddenCategoriesViewModel(),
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

    val firstCategoryFocusRequester = remember { FocusRequester() }
    val showAllFocusRequester = remember { FocusRequester() }

    LaunchedEffect(uiState.hasLoaded, uiState.categories.isNotEmpty()) {
        if (uiState.hasLoaded && uiState.categories.isNotEmpty()) {
            runCatching { firstCategoryFocusRequester.requestFocus() }
        }
    }

    BackHandler {
        onBack()
    }

    val isTelevision = rememberIsTelevisionDevice()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(brush = backgroundBrush)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .tvOverscanSafePadding(isTelevision)
            .testTag("hidden_categories_screen"),
    ) {
        val isWideLayout = maxWidth >= 600.dp

        Column(modifier = Modifier.fillMaxSize()) {
            SettingsSubScreenHeaderBar(
                title = stringResource(R.string.hidden_categories_screen_title),
                dpadHint = stringResource(R.string.hidden_categories_dpad_hint),
                isWideLayout = isWideLayout,
                onBackClick = onBack,
                backButtonTestTag = "hidden_categories_back_button",
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                when {
                    !uiState.hasLoaded -> Unit

                    uiState.defaultList == null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 760.dp)
                                .padding(horizontal = if (isWideLayout) 32.dp else 16.dp, vertical = 24.dp),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            SubScreenEmptyState(
                                icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                                title = stringResource(R.string.hidden_categories_empty_no_list_title),
                                subtitle = stringResource(R.string.hidden_categories_empty_no_list_subtitle),
                                testTag = "hidden_categories_empty_no_list",
                            )
                        }
                    }

                    uiState.categories.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 760.dp)
                                .padding(horizontal = if (isWideLayout) 32.dp else 16.dp, vertical = 24.dp),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            SubScreenEmptyState(
                                icon = Icons.Filled.Category,
                                title = stringResource(R.string.hidden_categories_empty_no_channels_title),
                                subtitle = stringResource(
                                    R.string.hidden_categories_empty_no_channels_subtitle,
                                    uiState.defaultList!!.name,
                                ),
                                testTag = "hidden_categories_empty_no_channels",
                            )
                        }
                    }

                    else -> {
                        val defaultList = uiState.defaultList!!
                        val summaryText = if (uiState.hiddenCount == 0) {
                            stringResource(
                                R.string.hidden_categories_summary_all_visible,
                                uiState.totalCount,
                            )
                        } else {
                            stringResource(
                                R.string.hidden_categories_summary_some_hidden,
                                uiState.visibleCount,
                                uiState.totalCount,
                                uiState.hiddenCount,
                            )
                        }

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 760.dp)
                                .testTag("hidden_categories_list"),
                            contentPadding = PaddingValues(
                                horizontal = if (isWideLayout) 32.dp else 16.dp,
                                vertical = 20.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item(key = "header_summary") {
                                val cardShape = RoundedCornerShape(14.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(cardShape)
                                        .background(MaterialTheme.colorScheme.surface)
                                        .border(1.dp, extendedColors.divider, cardShape)
                                        .padding(horizontal = 18.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = stringResource(
                                                R.string.hidden_categories_list_label,
                                                defaultList.name,
                                            ),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = summaryText,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("hidden_categories_summary"),
                                        )
                                    }

                                    TvActionButton(
                                        label = stringResource(R.string.hidden_categories_show_all_button),
                                        onClick = viewModel::showAllCategories,
                                        testTag = "hidden_categories_show_all_button",
                                        tone = TvButtonTone.PRIMARY,
                                        icon = Icons.Filled.Visibility,
                                        enabled = uiState.hiddenCount > 0,
                                        focusRequester = showAllFocusRequester,
                                    )
                                }
                            }

                            itemsIndexed(
                                items = uiState.categories,
                                key = { _, item -> item.categoryKey },
                            ) { index, item ->
                                val countText = if (item.channelCount == 1) {
                                    stringResource(R.string.livetv_channels_count_one)
                                } else {
                                    stringResource(R.string.livetv_channels_count_other, item.channelCount)
                                }
                                val subtitle = if (item.isVisible) {
                                    stringResource(R.string.hidden_categories_status_visible, countText)
                                } else {
                                    stringResource(R.string.hidden_categories_status_hidden, countText)
                                }
                                val rowCardShape = RoundedCornerShape(12.dp)

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(rowCardShape)
                                        .background(MaterialTheme.colorScheme.surface)
                                        .border(1.dp, extendedColors.divider, rowCardShape),
                                ) {
                                    SettingToggleRow(
                                        title = item.groupTitle,
                                        subtitle = subtitle,
                                        checked = item.isVisible,
                                        onCheckedChange = { visible ->
                                            viewModel.setCategoryVisible(item.categoryKey, visible)
                                        },
                                        testTag = "hidden_category_row_$index",
                                        focusRequester = if (index == 0) firstCategoryFocusRequester else null,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberHiddenCategoriesViewModel(): HiddenCategoriesViewModel {
    val appContext = LocalContext.current.applicationContext
    val factory = remember(appContext) {
        val cineTvApp = appContext as? CineTvApplication
        val settingsRepo = cineTvApp?.settingsRepository ?: SettingsRepository.create(appContext)
        val liveTvRepo = cineTvApp?.liveTvRepository ?: AppDatabase.getInstance(appContext).let { db ->
            LiveTvRepository(
                database = db,
                iptvListDao = db.iptvListDao(),
                channelDao = db.channelDao(),
                settingsRepository = settingsRepo,
            )
        }
        HiddenCategoriesViewModel.provideFactory(
            liveTvRepository = liveTvRepo,
            settingsRepository = settingsRepo,
        )
    }
    return viewModel(factory = factory)
}
