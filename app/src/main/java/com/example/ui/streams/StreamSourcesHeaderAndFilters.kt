package com.example.ui.streams

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.streams.AddonErrorReason
import com.example.data.streams.AddonQueryState
import com.example.data.streams.AddonQueryStatus
import com.example.data.streams.StreamLanguage
import com.example.data.streams.StreamTarget
import com.example.ui.theme.LocalCineTvColors

@Composable
internal fun languageDisplayLabel(language: StreamLanguage): String = when (language) {
    StreamLanguage.SPANISH -> stringResource(R.string.sources_lang_spanish)
    StreamLanguage.LATIN_SPANISH -> stringResource(R.string.sources_lang_latin)
    StreamLanguage.ENGLISH -> stringResource(R.string.sources_lang_english)
    StreamLanguage.MULTI -> stringResource(R.string.sources_lang_multi)
    StreamLanguage.SUBTITLES -> stringResource(R.string.sources_lang_subs)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SourcesHeaderBar(
    target: StreamTarget,
    isWideLayout: Boolean,
    showSearchInAction: Boolean,
    hasCustomAddonSelection: Boolean,
    backFocusRequester: FocusRequester,
    searchInFocusRequester: FocusRequester,
    retryFocusRequester: FocusRequester,
    downRequester: FocusRequester,
    onHeaderFocused: () -> Unit,
    onBack: () -> Unit,
    onOpenAddonPicker: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val compactButtons = !isWideLayout

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compactButtons) 8.dp else 12.dp),
    ) {
        SourcesHeaderButton(
            label = if (compactButtons) null else stringResource(R.string.sources_back_button),
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.cd_sources_back),
            isHighlighted = false,
            focusRequester = backFocusRequester,
            leftRequester = FocusRequester.Cancel,
            rightRequester = if (showSearchInAction) searchInFocusRequester else retryFocusRequester,
            downRequester = downRequester,
            onFocused = onHeaderFocused,
            onClick = onBack,
            testTag = "sources_back_button",
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = target.title,
                style = if (isWideLayout) {
                    MaterialTheme.typography.headlineMedium
                } else {
                    MaterialTheme.typography.titleMedium
                },
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("sources_header_title"),
            )
            val episodeSubtitle = target.episodeHeaderSubtitle()
            if (!episodeSubtitle.isNullOrBlank()) {
                Text(
                    text = episodeSubtitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("sources_header_episode"),
                )
            } else {
                Text(
                    text = if (compactButtons) {
                        stringResource(R.string.sources_screen_title_short)
                    } else {
                        stringResource(R.string.sources_screen_title)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("sources_header_subtitle"),
                )
            }
        }

        if (showSearchInAction) {
            SourcesHeaderButton(
                label = if (compactButtons) null else stringResource(R.string.sources_search_in_button),
                icon = Icons.Filled.Tune,
                contentDescription = stringResource(R.string.cd_sources_search_in),
                isHighlighted = hasCustomAddonSelection,
                focusRequester = searchInFocusRequester,
                leftRequester = backFocusRequester,
                rightRequester = retryFocusRequester,
                downRequester = downRequester,
                onFocused = onHeaderFocused,
                onClick = onOpenAddonPicker,
                testTag = "sources_search_in_button",
            )
        }

        SourcesHeaderButton(
            label = if (compactButtons) null else stringResource(R.string.sources_retry_button),
            icon = Icons.Filled.Refresh,
            contentDescription = stringResource(R.string.cd_sources_retry),
            isHighlighted = false,
            focusRequester = retryFocusRequester,
            leftRequester = if (showSearchInAction) searchInFocusRequester else backFocusRequester,
            rightRequester = FocusRequester.Cancel,
            downRequester = downRequester,
            onFocused = onHeaderFocused,
            onClick = onRetry,
            testTag = "sources_retry_button",
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SourcesHeaderButton(
    label: String?,
    icon: ImageVector,
    contentDescription: String,
    isHighlighted: Boolean,
    focusRequester: FocusRequester,
    leftRequester: FocusRequester,
    rightRequester: FocusRequester,
    downRequester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    testTag: String,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(10.dp)
    val isIconOnly = label == null

    val bgColor = when {
        isFocused -> extendedColors.tabFocusedContainer
        isHighlighted -> MaterialTheme.colorScheme.primaryContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val borderColor = when {
        isFocused -> extendedColors.focusHalo
        isHighlighted -> MaterialTheme.colorScheme.primary
        else -> extendedColors.divider
    }
    val iconTint = when {
        isFocused || isHighlighted -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }

    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .focusRequester(focusRequester)
            .focusProperties {
                left = leftRequester
                right = rightRequester
                up = FocusRequester.Cancel
                down = downRequester
            }
            .onFocusChanged { focusState ->
                if (focusState.isFocused) {
                    onFocused()
                }
            }
            .testTag(testTag)
            .clip(shape)
            .background(bgColor)
            .border(
                width = if (isFocused) 2.5.dp else 1.dp,
                color = borderColor,
                shape = shape,
            )
            .hoverable(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(
                horizontal = if (isIconOnly) 12.dp else 14.dp,
                vertical = 10.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(20.dp),
        )
        if (!isIconOnly) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun AddonFilterStrip(
    statuses: List<AddonQueryStatus>,
    selectedAddonId: Long?,
    totalSourcesCount: Int,
    isLoading: Boolean,
    firstChipFocusRequester: FocusRequester,
    upRequester: FocusRequester,
    downRequester: FocusRequester,
    onStripFocused: () -> Unit,
    onSelectAddon: (Long?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current

    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag("sources_addon_filter_strip"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "addon_filter_all") {
            val allLabel = if (totalSourcesCount > 0) {
                stringResource(R.string.sources_addons_all_count, totalSourcesCount)
            } else {
                stringResource(R.string.sources_addons_all)
            }
            SourcesFilterChip(
                text = allLabel,
                isSelected = selectedAddonId == null,
                isError = false,
                isLoading = isLoading && statuses.isEmpty(),
                focusRequester = firstChipFocusRequester,
                upRequester = upRequester,
                downRequester = downRequester,
                onFocused = onStripFocused,
                onClick = { onSelectAddon(null) },
                testTag = "sources_addon_chip_all",
            )
        }

        items(
            items = statuses,
            key = { "addon_chip_${it.addonId}" },
        ) { status ->
            val state = status.state
            val chipText = when (state) {
                AddonQueryState.Loading -> "${status.addonName} (${stringResource(R.string.sources_addon_loading)})"
                is AddonQueryState.Success -> "${status.addonName} (${state.count})"
                AddonQueryState.Empty -> "${status.addonName} (${stringResource(R.string.sources_addon_empty)})"
                is AddonQueryState.Error -> {
                    val reasonText = addonErrorReasonLabel(state)
                    "${status.addonName}: $reasonText"
                }
            }
            val isError = state is AddonQueryState.Error
            val isMuted = state is AddonQueryState.Empty

            SourcesFilterChip(
                text = chipText,
                isSelected = selectedAddonId == status.addonId,
                isError = isError,
                isMuted = isMuted,
                isLoading = state is AddonQueryState.Loading,
                leadingIcon = if (isError) Icons.Filled.ErrorOutline else null,
                upRequester = upRequester,
                downRequester = downRequester,
                onFocused = onStripFocused,
                onClick = { onSelectAddon(status.addonId) },
                accentColorOverride = if (isError) extendedColors.liveBadge else null,
                testTag = "sources_addon_chip_${status.addonId}",
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun LanguageFilterStrip(
    languages: List<LanguageFilterOption>,
    selectedLanguage: StreamLanguage?,
    firstChipFocusRequester: FocusRequester,
    upRequester: FocusRequester,
    downRequester: FocusRequester,
    onStripFocused: () -> Unit,
    onSelectLanguage: (StreamLanguage?) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag("sources_language_filter_strip"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "lang_filter_all") {
            SourcesFilterChip(
                text = stringResource(R.string.sources_lang_all),
                isSelected = selectedLanguage == null,
                isError = false,
                focusRequester = firstChipFocusRequester,
                upRequester = upRequester,
                downRequester = downRequester,
                onFocused = onStripFocused,
                onClick = { onSelectLanguage(null) },
                testTag = "sources_lang_chip_all",
            )
        }

        items(
            items = languages,
            key = { "lang_chip_${it.language.name}" },
        ) { option ->
            val label = "${languageDisplayLabel(option.language)} (${option.count})"
            SourcesFilterChip(
                text = label,
                isSelected = selectedLanguage == option.language,
                isError = false,
                upRequester = upRequester,
                downRequester = downRequester,
                onFocused = onStripFocused,
                onClick = { onSelectLanguage(option.language) },
                testTag = "sources_lang_chip_${option.language.name.lowercase()}",
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SourcesFilterChip(
    text: String,
    isSelected: Boolean,
    isError: Boolean,
    isMuted: Boolean = false,
    isLoading: Boolean = false,
    leadingIcon: ImageVector? = null,
    focusRequester: FocusRequester? = null,
    upRequester: FocusRequester? = null,
    downRequester: FocusRequester? = null,
    accentColorOverride: Color? = null,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    testTag: String,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val chipShape = RoundedCornerShape(10.dp)

    val containerColor = when {
        isFocused -> extendedColors.tabFocusedContainer
        isSelected -> MaterialTheme.colorScheme.primaryContainer
        isError -> extendedColors.liveBadge.copy(alpha = 0.14f)
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)
    }
    val borderColor = when {
        isFocused -> extendedColors.focusHalo
        isError -> extendedColors.liveBadge.copy(alpha = 0.85f)
        isSelected -> MaterialTheme.colorScheme.primary
        else -> extendedColors.divider
    }
    val textColor = when {
        accentColorOverride != null && !isFocused -> accentColorOverride
        isSelected || isFocused -> MaterialTheme.colorScheme.onSurface
        isMuted -> extendedColors.mutedText
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    var chipModifier = Modifier
        .heightIn(min = 40.dp)
        .testTag(testTag)
        .clip(chipShape)
        .background(containerColor)
        .border(
            width = if (isFocused) 2.5.dp else 1.dp,
            color = borderColor,
            shape = chipShape,
        )
        .onFocusChanged { state ->
            if (state.isFocused) onFocused()
        }
        .focusProperties {
            if (upRequester != null) up = upRequester
            if (downRequester != null) down = downRequester
        }
        .hoverable(interactionSource)
        .clickable(
            interactionSource = interactionSource,
            indication = ripple(color = MaterialTheme.colorScheme.primary),
            role = Role.Tab,
            onClick = onClick,
        )
        .padding(horizontal = 12.dp, vertical = 8.dp)

    if (focusRequester != null) {
        chipModifier = Modifier
            .focusRequester(focusRequester)
            .then(chipModifier)
    }

    Row(
        modifier = chipModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(13.dp),
            )
        } else if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = accentColorOverride ?: textColor,
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            fontWeight = if (isSelected || isFocused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun addonErrorReasonLabel(error: AddonQueryState.Error): String = when (error.reason) {
    AddonErrorReason.TIMEOUT -> stringResource(R.string.sources_addon_error_timeout)
    AddonErrorReason.HTTP_ERROR -> {
        val code = error.httpCode
        if (code != null) {
            stringResource(R.string.sources_addon_error_http, code)
        } else {
            stringResource(R.string.sources_addon_error)
        }
    }

    AddonErrorReason.NETWORK -> stringResource(R.string.sources_addon_error_network)
    AddonErrorReason.GENERIC -> stringResource(R.string.sources_addon_error)
}
