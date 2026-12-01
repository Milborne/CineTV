package com.example.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import com.example.R
import com.example.data.settings.AppSettings

/**
 * Categoría independiente "Torrents" en Configuración, completamente navegable con D-Pad
 * y persistida en DataStore.
 */
@Composable
fun TorrentSettingsSection(
    settings: AppSettings,
    maxCacheFocusRequester: FocusRequester,
    downloadLimitFocusRequester: FocusRequester,
    uploadLimitFocusRequester: FocusRequester,
    selfTestFocusRequester: FocusRequester? = null,
    onOpenMaxCacheSelector: () -> Unit,
    onOpenDownloadLimitSelector: () -> Unit,
    onOpenUploadLimitSelector: () -> Unit,
    onWifiOnlyChanged: (Boolean) -> Unit,
    onDeleteOnExitChanged: (Boolean) -> Unit,
    onRunSelfTest: (() -> Unit)? = null,
    showHeader: Boolean = true,
    modifier: Modifier = Modifier,
) {
    SettingsCategoryCard(
        title = stringResource(R.string.settings_category_torrents),
        icon = Icons.Filled.CloudDownload,
        testTag = "settings_section_torrents",
        showHeader = showHeader,
        modifier = modifier,
    ) {
        SettingSelectorRow(
            title = stringResource(R.string.settings_torrent_max_cache_title),
            subtitle = stringResource(R.string.settings_torrent_max_cache_subtitle),
            currentValue = stringResource(settings.torrentMaxCacheSize.labelRes),
            onClick = onOpenMaxCacheSelector,
            testTag = "setting_torrent_max_cache",
            focusRequester = maxCacheFocusRequester,
        )

        SettingsRowDivider()

        SettingSelectorRow(
            title = stringResource(R.string.settings_torrent_down_limit_title),
            subtitle = stringResource(R.string.settings_torrent_down_limit_subtitle),
            currentValue = stringResource(settings.torrentDownloadLimit.labelRes),
            onClick = onOpenDownloadLimitSelector,
            testTag = "setting_torrent_download_limit",
            focusRequester = downloadLimitFocusRequester,
        )

        SettingsRowDivider()

        SettingSelectorRow(
            title = stringResource(R.string.settings_torrent_up_limit_title),
            subtitle = stringResource(R.string.settings_torrent_up_limit_subtitle),
            currentValue = stringResource(settings.torrentUploadLimit.labelRes),
            onClick = onOpenUploadLimitSelector,
            testTag = "setting_torrent_upload_limit",
            focusRequester = uploadLimitFocusRequester,
        )

        SettingsRowDivider()

        SettingToggleRow(
            title = stringResource(R.string.settings_torrent_wifi_only_title),
            subtitle = stringResource(R.string.settings_torrent_wifi_only_subtitle),
            checked = settings.torrentWifiOnly,
            onCheckedChange = onWifiOnlyChanged,
            testTag = "setting_torrent_wifi_only",
        )

        SettingsRowDivider()

        SettingToggleRow(
            title = stringResource(R.string.settings_torrent_delete_on_exit_title),
            subtitle = stringResource(R.string.settings_torrent_delete_on_exit_subtitle),
            checked = settings.torrentDeleteOnExit,
            onCheckedChange = onDeleteOnExitChanged,
            testTag = "setting_torrent_delete_on_exit",
        )

        if (onRunSelfTest != null) {
            SettingsRowDivider()

            SettingActionRow(
                title = stringResource(R.string.settings_torrent_selftest_title),
                subtitle = stringResource(R.string.settings_torrent_selftest_subtitle),
                actionLabel = stringResource(R.string.settings_torrent_selftest_action),
                isWorking = false,
                onClick = onRunSelfTest,
                testTag = "setting_torrent_selftest",
                focusRequester = selfTestFocusRequester,
            )
        }
    }
}
