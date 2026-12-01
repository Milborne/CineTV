package com.example.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.addons.StremioAddonValidator
import com.example.data.local.entity.IptvList
import com.example.data.settings.AppSettings
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.DeviceDiagnosticsProvider
import com.example.ui.util.DeviceDisplayDiagnostics

@Composable
fun PlaybackSettingsSection(
    settings: AppSettings,
    qualityRowFocusRequester: FocusRequester,
    playMagnetRowFocusRequester: FocusRequester? = null,
    onOpenQualitySelector: () -> Unit,
    onAutoPlayNextChanged: (Boolean) -> Unit,
    onResumePlaybackChanged: (Boolean) -> Unit,
    onOpenPlayMagnet: (() -> Unit)? = null,
    showHeader: Boolean = true,
    modifier: Modifier = Modifier,
) {
    SettingsCategoryCard(
        title = stringResource(R.string.settings_category_playback),
        icon = Icons.Filled.PlayCircle,
        testTag = "settings_section_playback",
        showHeader = showHeader,
        modifier = modifier,
    ) {
        SettingSelectorRow(
            title = stringResource(R.string.settings_quality_title),
            subtitle = stringResource(R.string.settings_quality_subtitle),
            currentValue = stringResource(settings.preferredQuality.labelRes),
            onClick = onOpenQualitySelector,
            testTag = "setting_preferred_quality",
            focusRequester = qualityRowFocusRequester,
        )

        SettingsRowDivider()

        SettingToggleRow(
            title = stringResource(R.string.settings_autoplay_next_title),
            subtitle = stringResource(R.string.settings_autoplay_next_subtitle),
            checked = settings.autoPlayNextEpisode,
            onCheckedChange = onAutoPlayNextChanged,
            testTag = "setting_autoplay_next",
        )

        SettingsRowDivider()

        SettingToggleRow(
            title = stringResource(R.string.settings_resume_playback_title),
            subtitle = stringResource(R.string.settings_resume_playback_subtitle),
            checked = settings.resumePlayback,
            onCheckedChange = onResumePlaybackChanged,
            testTag = "setting_resume_playback",
        )

        if (onOpenPlayMagnet != null) {
            SettingsRowDivider()

            SettingActionRow(
                title = stringResource(R.string.settings_play_magnet_title),
                subtitle = stringResource(R.string.settings_play_magnet_subtitle),
                actionLabel = stringResource(R.string.settings_play_magnet_action),
                isWorking = false,
                onClick = onOpenPlayMagnet,
                testTag = "setting_play_magnet",
                focusRequester = playMagnetRowFocusRequester,
            )
        }
    }
}

@Composable
fun SubtitlesAudioSettingsSection(
    settings: AppSettings,
    subtitleLangFocusRequester: FocusRequester,
    audioLangFocusRequester: FocusRequester,
    subtitleSizeFocusRequester: FocusRequester,
    subtitleTextColorFocusRequester: FocusRequester,
    subtitleBackgroundFocusRequester: FocusRequester,
    subtitleEdgeFocusRequester: FocusRequester,
    subtitlePositionFocusRequester: FocusRequester,
    onOpenSubtitleLanguageSelector: () -> Unit,
    onOpenAudioLanguageSelector: () -> Unit,
    onOpenSubtitleSizeSelector: () -> Unit,
    onOpenSubtitleTextColorSelector: () -> Unit,
    onOpenSubtitleBackgroundSelector: () -> Unit,
    onOpenSubtitleEdgeSelector: () -> Unit,
    onOpenSubtitlePositionSelector: () -> Unit,
    onAutoEnableSubtitlesChanged: (Boolean) -> Unit,
    showHeader: Boolean = true,
    modifier: Modifier = Modifier,
) {
    SettingsCategoryCard(
        title = stringResource(R.string.settings_category_subtitles_audio),
        icon = Icons.Filled.Subtitles,
        testTag = "settings_section_subtitles_audio",
        showHeader = showHeader,
        modifier = modifier,
    ) {
        SettingSelectorRow(
            title = stringResource(R.string.settings_subtitle_language_title),
            subtitle = stringResource(R.string.settings_subtitle_language_subtitle),
            currentValue = stringResource(settings.subtitleLanguage.labelRes),
            onClick = onOpenSubtitleLanguageSelector,
            testTag = "setting_subtitle_language",
            focusRequester = subtitleLangFocusRequester,
        )

        SettingsRowDivider()

        SettingSelectorRow(
            title = stringResource(R.string.settings_audio_language_title),
            subtitle = stringResource(R.string.settings_audio_language_subtitle),
            currentValue = stringResource(settings.audioLanguage.labelRes),
            onClick = onOpenAudioLanguageSelector,
            testTag = "setting_audio_language",
            focusRequester = audioLangFocusRequester,
        )

        SettingsRowDivider()

        SettingSelectorRow(
            title = stringResource(R.string.settings_subtitle_size_title),
            subtitle = stringResource(R.string.settings_subtitle_size_subtitle),
            currentValue = stringResource(settings.subtitleSize.labelRes),
            onClick = onOpenSubtitleSizeSelector,
            testTag = "setting_subtitle_size",
            focusRequester = subtitleSizeFocusRequester,
        )

        SettingsRowDivider()

        SettingSelectorRow(
            title = stringResource(R.string.settings_subtitle_text_color_title),
            subtitle = stringResource(R.string.settings_subtitle_text_color_subtitle),
            currentValue = stringResource(settings.subtitleTextColor.labelRes),
            onClick = onOpenSubtitleTextColorSelector,
            testTag = "setting_subtitle_text_color",
            focusRequester = subtitleTextColorFocusRequester,
        )

        SettingsRowDivider()

        SettingSelectorRow(
            title = stringResource(R.string.settings_subtitle_bg_title),
            subtitle = stringResource(R.string.settings_subtitle_bg_subtitle),
            currentValue = stringResource(settings.subtitleBackground.labelRes),
            onClick = onOpenSubtitleBackgroundSelector,
            testTag = "setting_subtitle_background",
            focusRequester = subtitleBackgroundFocusRequester,
        )

        SettingsRowDivider()

        SettingSelectorRow(
            title = stringResource(R.string.settings_subtitle_edge_title),
            subtitle = stringResource(R.string.settings_subtitle_edge_subtitle),
            currentValue = stringResource(settings.subtitleEdge.labelRes),
            onClick = onOpenSubtitleEdgeSelector,
            testTag = "setting_subtitle_edge",
            focusRequester = subtitleEdgeFocusRequester,
        )

        SettingsRowDivider()

        SettingSelectorRow(
            title = stringResource(R.string.settings_subtitle_position_title),
            subtitle = stringResource(R.string.settings_subtitle_position_subtitle),
            currentValue = stringResource(settings.subtitleVerticalPosition.labelRes),
            onClick = onOpenSubtitlePositionSelector,
            testTag = "setting_subtitle_vertical_position",
            focusRequester = subtitlePositionFocusRequester,
        )

        SettingsRowDivider()

        SettingToggleRow(
            title = stringResource(R.string.settings_auto_subtitles_title),
            subtitle = stringResource(R.string.settings_auto_subtitles_subtitle),
            checked = settings.autoEnableSubtitles,
            onCheckedChange = onAutoEnableSubtitlesChanged,
            testTag = "setting_auto_subtitles",
        )
    }
}

@Composable
fun AddonsSettingsSection(
    addonCount: Int,
    addonsRowFocusRequester: FocusRequester,
    onOpenAddons: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val countLabel = if (addonCount == 1) {
        stringResource(R.string.settings_addons_count_one)
    } else {
        stringResource(R.string.settings_addons_count_other, addonCount)
    }

    SettingsCategoryCard(
        title = stringResource(R.string.settings_category_addons),
        icon = Icons.Filled.Extension,
        testTag = "settings_section_addons",
        modifier = modifier,
    ) {
        SettingSelectorRow(
            title = stringResource(R.string.settings_addons_row_title),
            subtitle = stringResource(R.string.settings_addons_row_subtitle),
            currentValue = countLabel,
            onClick = onOpenAddons,
            testTag = "setting_addons_manage",
            focusRequester = addonsRowFocusRequester,
        )
    }
}

@Composable
fun IptvSettingsSection(
    iptvListCount: Int,
    iptvRowFocusRequester: FocusRequester,
    onOpenIptv: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val countLabel = if (iptvListCount == 1) {
        stringResource(R.string.settings_iptv_count_one)
    } else {
        stringResource(R.string.settings_iptv_count_other, iptvListCount)
    }

    SettingsCategoryCard(
        title = stringResource(R.string.settings_category_iptv),
        icon = Icons.Filled.LiveTv,
        testTag = "settings_section_iptv",
        modifier = modifier,
    ) {
        SettingSelectorRow(
            title = stringResource(R.string.settings_iptv_row_title),
            subtitle = stringResource(R.string.settings_iptv_row_subtitle),
            currentValue = countLabel,
            onClick = onOpenIptv,
            testTag = "setting_iptv_manage",
            focusRequester = iptvRowFocusRequester,
        )
    }
}

@Composable
fun LiveTvSettingsSection(
    settings: AppSettings,
    resolvedDefaultList: IptvList?,
    hiddenCategoryCount: Int,
    defaultListRowFocusRequester: FocusRequester,
    autoUpdateRowFocusRequester: FocusRequester,
    hiddenCategoriesRowFocusRequester: FocusRequester,
    epgUrlRowFocusRequester: FocusRequester,
    onOpenDefaultListSelector: () -> Unit,
    onOpenAutoUpdateSelector: () -> Unit,
    onOpenHiddenCategories: () -> Unit,
    onOpenEpgDialog: () -> Unit,
    onGroupByFirstCategoryChanged: (Boolean) -> Unit = {},
    showHeader: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val defaultListLabel = resolvedDefaultList?.name
        ?: stringResource(R.string.settings_livetv_default_list_none)

    val hiddenCategoriesLabel = when {
        resolvedDefaultList == null ->
            stringResource(R.string.settings_livetv_hidden_categories_no_list)
        hiddenCategoryCount <= 0 ->
            stringResource(R.string.settings_livetv_hidden_categories_all_visible)
        hiddenCategoryCount == 1 ->
            stringResource(R.string.settings_livetv_hidden_categories_one)
        else ->
            stringResource(R.string.settings_livetv_hidden_categories_other, hiddenCategoryCount)
    }

    val epgBadgeLabel = if (settings.epgUrl.isBlank()) {
        stringResource(R.string.settings_livetv_epg_not_set)
    } else {
        StremioAddonValidator.shortenUrlForDisplay(settings.epgUrl, maxLength = 24)
    }

    SettingsCategoryCard(
        title = stringResource(R.string.settings_category_livetv),
        icon = Icons.Filled.Tv,
        testTag = "settings_section_livetv",
        showHeader = showHeader,
        modifier = modifier,
    ) {
        SettingSelectorRow(
            title = stringResource(R.string.settings_livetv_default_list_title),
            subtitle = stringResource(R.string.settings_livetv_default_list_subtitle),
            currentValue = defaultListLabel,
            onClick = onOpenDefaultListSelector,
            testTag = "setting_livetv_default_list",
            focusRequester = defaultListRowFocusRequester,
        )

        SettingsRowDivider()

        SettingSelectorRow(
            title = stringResource(R.string.settings_livetv_autoupdate_title),
            subtitle = stringResource(R.string.settings_livetv_autoupdate_subtitle),
            currentValue = stringResource(settings.iptvAutoUpdateInterval.labelRes),
            onClick = onOpenAutoUpdateSelector,
            testTag = "setting_livetv_auto_update",
            focusRequester = autoUpdateRowFocusRequester,
        )

        SettingsRowDivider()

        SettingToggleRow(
            title = stringResource(R.string.settings_livetv_group_first_category_title),
            subtitle = stringResource(R.string.settings_livetv_group_first_category_subtitle),
            checked = settings.groupByFirstCategory,
            onCheckedChange = onGroupByFirstCategoryChanged,
            testTag = "setting_livetv_group_first_category",
        )

        SettingsRowDivider()

        SettingSelectorRow(
            title = stringResource(R.string.settings_livetv_hidden_categories_title),
            subtitle = stringResource(R.string.settings_livetv_hidden_categories_subtitle),
            currentValue = hiddenCategoriesLabel,
            onClick = onOpenHiddenCategories,
            testTag = "setting_livetv_hidden_categories",
            focusRequester = hiddenCategoriesRowFocusRequester,
        )

        SettingsRowDivider()

        SettingSelectorRow(
            title = stringResource(R.string.settings_livetv_epg_title),
            subtitle = stringResource(R.string.settings_livetv_epg_subtitle),
            currentValue = epgBadgeLabel,
            onClick = onOpenEpgDialog,
            testTag = "setting_livetv_epg_url",
            focusRequester = epgUrlRowFocusRequester,
        )
    }
}

@Composable
fun PerformanceSettingsSection(
    settings: AppSettings,
    isClearingCache: Boolean,
    bufferSizeFocusRequester: FocusRequester,
    clearCacheFocusRequester: FocusRequester? = null,
    onClearCache: () -> Unit,
    onOpenBufferSizeSelector: () -> Unit,
    onLowMemoryModeChanged: (Boolean) -> Unit,
    showHeader: Boolean = true,
    modifier: Modifier = Modifier,
) {
    SettingsCategoryCard(
        title = stringResource(R.string.settings_category_performance),
        icon = Icons.Filled.Speed,
        testTag = "settings_section_performance",
        showHeader = showHeader,
        modifier = modifier,
    ) {
        SettingActionRow(
            title = stringResource(R.string.settings_clear_cache_title),
            subtitle = stringResource(R.string.settings_clear_cache_subtitle),
            actionLabel = if (isClearingCache) {
                stringResource(R.string.settings_clear_cache_working)
            } else {
                stringResource(R.string.settings_clear_cache_action)
            },
            isWorking = isClearingCache,
            onClick = onClearCache,
            testTag = "setting_clear_cache",
            focusRequester = clearCacheFocusRequester,
        )

        SettingsRowDivider()

        val bufferSubtitle = if (settings.lowMemoryMode) {
            stringResource(R.string.settings_buffer_size_overridden_subtitle)
        } else {
            stringResource(R.string.settings_buffer_size_subtitle)
        }
        SettingSelectorRow(
            title = stringResource(R.string.settings_buffer_size_title),
            subtitle = bufferSubtitle,
            currentValue = stringResource(settings.bufferSize.labelRes),
            onClick = onOpenBufferSizeSelector,
            testTag = "setting_buffer_size",
            focusRequester = bufferSizeFocusRequester,
        )

        SettingsRowDivider()

        SettingToggleRow(
            title = stringResource(R.string.settings_low_memory_title),
            subtitle = stringResource(R.string.settings_low_memory_subtitle),
            checked = settings.lowMemoryMode,
            onCheckedChange = onLowMemoryModeChanged,
            testTag = "setting_low_memory_mode",
        )
    }
}

@Composable
fun AboutSettingsSection(
    appVersion: String,
    versionFocusRequester: FocusRequester? = null,
    crashDiagnosticsFocusRequester: FocusRequester? = null,
    onOpenCrashDiagnostics: (() -> Unit)? = null,
    showHeader: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val diagnostics = remember(context, configuration) {
        DeviceDiagnosticsProvider.collect(context)
    }

    SettingsCategoryCard(
        title = stringResource(R.string.settings_category_about),
        icon = Icons.Filled.Info,
        testTag = "settings_section_about",
        showHeader = showHeader,
        modifier = modifier,
    ) {
        SettingInfoRow(
            title = stringResource(R.string.settings_about_version_title),
            subtitle = stringResource(R.string.settings_about_version_subtitle),
            badgeText = "v$appVersion",
            highlightBadge = true,
            testTag = "setting_about_version",
            focusRequester = versionFocusRequester,
        )

        if (onOpenCrashDiagnostics != null) {
            SettingsRowDivider()

            SettingSelectorRow(
                title = stringResource(R.string.settings_about_crash_diagnostics_title),
                subtitle = stringResource(R.string.settings_about_crash_diagnostics_subtitle),
                currentValue = stringResource(R.string.settings_about_crash_diagnostics_action),
                onClick = onOpenCrashDiagnostics,
                testTag = "setting_about_crash_diagnostics",
                focusRequester = crashDiagnosticsFocusRequester,
            )
        }

        SettingsRowDivider()

        DeviceDiagnosticsBlock(
            diagnostics = diagnostics,
        )
    }
}

@Composable
fun DeviceDiagnosticsBlock(
    diagnostics: DeviceDisplayDiagnostics,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)

    val containerColor = when {
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> Color.Transparent
    }

    val tvLabel = stringResource(
        if (diagnostics.isTelevision) R.string.settings_about_yes else R.string.settings_about_no,
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("setting_about_diagnostics")
            .padding(horizontal = 6.dp, vertical = 6.dp)
            .clip(shape)
            .background(containerColor)
            .then(
                if (isFocused) {
                    Modifier.border(2.5.dp, extendedColors.focusRing, shape)
                } else {
                    Modifier
                },
            )
            .hoverable(interactionSource = interactionSource)
            .focusable(interactionSource = interactionSource)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_about_diagnostics_title),
            style = MaterialTheme.typography.bodyLarge,
            color = if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )

        DiagnosticMetricRow(
            label = stringResource(R.string.settings_about_diag_resolution),
            value = diagnostics.resolutionPxFormatted,
            testTag = "diag_resolution_px",
        )
        DiagnosticMetricRow(
            label = stringResource(R.string.settings_about_diag_density),
            value = diagnostics.densityFormatted,
            testTag = "diag_density",
        )
        DiagnosticMetricRow(
            label = stringResource(R.string.settings_about_diag_size_dp),
            value = diagnostics.sizeDpFormatted,
            testTag = "diag_size_dp",
        )
        DiagnosticMetricRow(
            label = stringResource(R.string.settings_about_diag_android),
            value = diagnostics.androidApiFormatted,
            testTag = "diag_android_api",
        )
        DiagnosticMetricRow(
            label = stringResource(R.string.settings_about_diag_abis),
            value = diagnostics.abisFormatted,
            testTag = "diag_abis",
        )
        DiagnosticMetricRow(
            label = stringResource(R.string.settings_about_diag_ram),
            value = diagnostics.ramFormatted,
            testTag = "diag_total_ram",
        )
        DiagnosticMetricRow(
            label = stringResource(R.string.settings_about_diag_tv_mode),
            value = tvLabel,
            highlightValue = diagnostics.isTelevision,
            testTag = "diag_tv_detected",
        )

        val videoCaps = diagnostics.videoCapabilities
        Text(
            text = stringResource(R.string.settings_about_diag_video_codecs_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .padding(top = 6.dp)
                .testTag("diag_video_codecs_header"),
        )
        DiagnosticMetricRow(
            label = stringResource(R.string.settings_about_diag_codec_h264),
            value = videoCaps.h264.formatCompactSummary(),
            highlightValue = videoCaps.h264.hasHardwareDecoder,
            testTag = "diag_codec_h264",
        )
        DiagnosticMetricRow(
            label = stringResource(R.string.settings_about_diag_codec_hevc),
            value = videoCaps.hevc.formatCompactSummary(),
            highlightValue = videoCaps.hevc.hasHardwareDecoder,
            testTag = "diag_codec_hevc",
        )
        DiagnosticMetricRow(
            label = stringResource(R.string.settings_about_diag_codec_vp9),
            value = videoCaps.vp9.formatCompactSummary(),
            highlightValue = videoCaps.vp9.hasHardwareDecoder,
            testTag = "diag_codec_vp9",
        )
        DiagnosticMetricRow(
            label = stringResource(R.string.settings_about_diag_codec_av1),
            value = videoCaps.av1.formatCompactSummary(),
            highlightValue = videoCaps.av1.hasHardwareDecoder,
            testTag = "diag_codec_av1",
        )
        DiagnosticMetricRow(
            label = stringResource(R.string.settings_about_diag_codec_dv),
            value = videoCaps.formatDolbyVisionSummary(),
            highlightValue = videoCaps.hasHardwareDolbyVisionDecoder,
            testTag = "diag_codec_dolby_vision",
        )
    }
}

@Composable
private fun DiagnosticMetricRow(
    label: String,
    value: String,
    testTag: String,
    highlightValue: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.45f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (highlightValue) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(0.55f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
