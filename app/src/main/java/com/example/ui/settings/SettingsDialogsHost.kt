package com.example.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.example.R
import com.example.data.settings.BufferSize
import com.example.data.settings.IptvAutoUpdateInterval
import com.example.data.settings.MediaLanguage
import com.example.data.settings.PreferredQuality
import com.example.data.settings.SubtitleBackground
import com.example.data.settings.SubtitleEdge
import com.example.data.settings.SubtitleSize
import com.example.data.settings.SubtitleTextColor
import com.example.data.settings.SubtitleVerticalPosition
import com.example.data.settings.TorrentDownloadLimit
import com.example.data.settings.TorrentMaxCacheSize
import com.example.data.settings.TorrentUploadLimit

internal enum class ActiveSelectorDialog {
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
internal fun SettingsSelectorDialogsHost(
    activeDialog: ActiveSelectorDialog?,
    uiState: SettingsUiState,
    viewModel: SettingsViewModel,
    onPlayTorrent: ((sourceUri: String, title: String) -> Unit)?,
    onDismiss: () -> Unit,
) {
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
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        }

        ActiveSelectorDialog.PLAY_MAGNET -> {
            PlayMagnetDialog(
                onPlayTorrent = { sourceUri, title ->
                    onDismiss()
                    onPlayTorrent?.invoke(sourceUri, title)
                },
                onDismiss = onDismiss,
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
                    onDismiss()
                },
                onDismiss = onDismiss,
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
                    onDismiss()
                },
                onDismiss = onDismiss,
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
                    onDismiss()
                },
                onDismiss = onDismiss,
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
                    onDismiss()
                },
                onDismiss = onDismiss,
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
                    onDismiss()
                },
                onDismiss = onDismiss,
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
                    onDismiss()
                },
                onDismiss = onDismiss,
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
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        }

        ActiveSelectorDialog.DEFAULT_IPTV_LIST -> {
            DefaultIptvListSelectorDialog(
                lists = uiState.iptvLists,
                selectedListId = uiState.resolvedDefaultIptvList?.id,
                onSelect = { selected ->
                    viewModel.setDefaultIptvListId(selected.id)
                    onDismiss()
                },
                onDismiss = onDismiss,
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
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        }

        ActiveSelectorDialog.EPG_URL -> {
            EpgUrlDialog(
                initialUrl = uiState.settings.epgUrl,
                onValidateAndSave = { rawUrl ->
                    viewModel.validateAndSaveEpgUrl(rawUrl)
                },
                onDismiss = onDismiss,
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
                    onDismiss()
                },
                onDismiss = onDismiss,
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
                    onDismiss()
                },
                onDismiss = onDismiss,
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
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        }

        ActiveSelectorDialog.TORRENT_SELF_TEST -> {
            TorrentSelfTestDialog(
                settings = uiState.settings,
                onDismiss = onDismiss,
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
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        }

        null -> Unit
    }
}
