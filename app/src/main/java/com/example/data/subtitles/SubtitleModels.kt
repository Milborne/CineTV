package com.example.data.subtitles

import android.net.Uri
import androidx.compose.runtime.Immutable

@Immutable
data class StremioSubtitleItem(
    val id: String,
    val url: String,
    val rawLang: String,
    val normalizedLanguage: String?,
    val languageLabel: String,
    val addonId: Long,
    val addonName: String,
)

@Immutable
data class SubtitleLanguageGroup(
    val languageKey: String,
    val languageLabel: String,
    val isPreferred: Boolean,
    val items: List<StremioSubtitleItem>,
)

@Immutable
sealed interface SubtitleAddonSearchState {
    data object Idle : SubtitleAddonSearchState
    data object Loading : SubtitleAddonSearchState
    data object UnavailableForStream : SubtitleAddonSearchState
    data object NoEligibleAddons : SubtitleAddonSearchState
    data object Empty : SubtitleAddonSearchState
    data object Error : SubtitleAddonSearchState
    data class Success(
        val groups: List<SubtitleLanguageGroup>,
        val totalCount: Int,
        val wasTruncatedToCap: Boolean = false,
    ) : SubtitleAddonSearchState
}

@Immutable
data class SideloadedSubtitle(
    val id: String,
    val fileUri: Uri,
    val mimeType: String,
    val languageCode: String?,
    val label: String,
)
