package com.example.ui.settings

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tv
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.R

/**
 * Categorías principales mostradas en el menú inicial simplificado de Configuración.
 */
enum class SettingsCategory(
    @StringRes val titleRes: Int,
    val icon: ImageVector,
    val testTag: String,
    val opensExternalSubScreen: Boolean = false,
) {
    PLAYBACK(
        titleRes = R.string.settings_category_playback,
        icon = Icons.Filled.PlayCircle,
        testTag = "settings_category_item_playback",
    ),
    SUBTITLES_AUDIO(
        titleRes = R.string.settings_category_subtitles_audio,
        icon = Icons.Filled.Subtitles,
        testTag = "settings_category_item_subtitles_audio",
    ),
    ADDONS(
        titleRes = R.string.settings_category_addons,
        icon = Icons.Filled.Extension,
        testTag = "settings_category_item_addons",
        opensExternalSubScreen = true,
    ),
    IPTV(
        titleRes = R.string.settings_category_iptv,
        icon = Icons.Filled.LiveTv,
        testTag = "settings_category_item_iptv",
        opensExternalSubScreen = true,
    ),
    LIVE_TV(
        titleRes = R.string.settings_category_livetv,
        icon = Icons.Filled.Tv,
        testTag = "settings_category_item_livetv",
    ),
    TORRENTS(
        titleRes = R.string.settings_category_torrents,
        icon = Icons.Filled.CloudDownload,
        testTag = "settings_category_item_torrents",
    ),
    PERFORMANCE(
        titleRes = R.string.settings_category_performance,
        icon = Icons.Filled.Speed,
        testTag = "settings_category_item_performance",
    ),
    ABOUT(
        titleRes = R.string.settings_category_about,
        icon = Icons.Filled.Info,
        testTag = "settings_category_item_about",
    ),
}
