package com.example.ui.home

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.R

@Immutable
enum class CatalogTab(
    @StringRes val labelRes: Int,
    @StringRes val iconContentDescriptionRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
    val isLive: Boolean = false,
) {
    MOVIES(
        labelRes = R.string.tab_movies,
        iconContentDescriptionRes = R.string.cd_tab_movies_icon,
        selectedIcon = Icons.Filled.Movie,
        unselectedIcon = Icons.Outlined.Movie,
        testTag = "tab_movies",
    ),
    SERIES(
        labelRes = R.string.tab_series,
        iconContentDescriptionRes = R.string.cd_tab_series_icon,
        selectedIcon = Icons.Filled.Tv,
        unselectedIcon = Icons.Outlined.Tv,
        testTag = "tab_series",
    ),
    LIVE_TV(
        labelRes = R.string.tab_live_tv,
        iconContentDescriptionRes = R.string.cd_tab_live_tv_icon,
        selectedIcon = Icons.Filled.LiveTv,
        unselectedIcon = Icons.Outlined.LiveTv,
        testTag = "tab_live_tv",
        isLive = true,
    ),
}
