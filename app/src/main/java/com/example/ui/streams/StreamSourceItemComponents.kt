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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.streams.StreamLanguage
import com.example.data.streams.StreamQuality
import com.example.data.streams.StreamSource
import com.example.data.streams.StreamTechTag
import com.example.ui.theme.LocalCineTvColors

private val WarningContainerColor = Color(0xFF3A250A)
private val WarningAccentColor = Color(0xFFFBBF24)
private val LanguageChipBgColor = Color(0xFF102A3C)
private val LanguageChipBorderColor = Color(0xFF285877)
private val LanguageChipTextColor = Color(0xFF9CE4FF)
private val TechTagBgColor = Color(0xFF151F31)

@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun StreamSourceRow(
    source: StreamSource,
    isCompact: Boolean,
    focusRequester: FocusRequester,
    upRequester: FocusRequester?,
    isDisabled: Boolean = false,
    disabledReason: String? = null,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()

    val rowShape = RoundedCornerShape(12.dp)
    val containerColor = when {
        isDisabled -> MaterialTheme.colorScheme.surface.copy(alpha = 0.45f)
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.90f)
    }
    val borderColor = when {
        isDisabled && isFocused -> extendedColors.divider
        isDisabled -> extendedColors.divider.copy(alpha = 0.5f)
        isFocused -> extendedColors.focusHalo
        isHovered -> extendedColors.focusRing.copy(alpha = 0.7f)
        source.isSuspiciousSize || source.isLikelyIncompatible -> WarningAccentColor.copy(alpha = 0.45f)
        else -> extendedColors.divider
    }
    val borderWidth = if (isFocused && !isDisabled) 2.5.dp else 1.dp

    val cardModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 66.dp)
        .focusRequester(focusRequester)
        .focusProperties {
            if (upRequester != null) {
                up = upRequester
            }
        }
        .onFocusChanged { focusState ->
            if (focusState.isFocused) {
                onFocused()
            }
        }
        .testTag("stream_source_row_${source.id}")
        .clip(rowShape)
        .background(containerColor)
        .border(borderWidth, borderColor, rowShape)
        .hoverable(interactionSource, enabled = !isDisabled)
        .clickable(
            enabled = !isDisabled,
            interactionSource = interactionSource,
            indication = ripple(color = MaterialTheme.colorScheme.primary),
            role = Role.Button,
            onClick = onClick,
        )
        .padding(
            horizontal = if (isCompact) 12.dp else 14.dp,
            vertical = if (isCompact) 11.dp else 12.dp,
        )

    if (isCompact) {
        // Diseño compacto (< 600 dp): calidad + Directo/Torrent en la línea superior,
        // título completo de hasta 3 líneas a todo el ancho, y metadatos + chips en FlowRow debajo.
        Column(
            modifier = cardModifier,
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QualityBadge(quality = source.quality, isDisabled = isDisabled, compact = true)
                SourceKindBadge(isDirect = source.isDirect, isDisabled = isDisabled, compact = true)
                if (source.isSuspiciousSize) {
                    SuspiciousSizeChip(compact = true)
                }
                if (source.isLikelyIncompatible) {
                    DeviceIncompatibleChip(compact = true)
                }
            }

            Text(
                text = source.title.ifBlank { stringResource(R.string.sources_untitled_fallback) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDisabled) 0.5f else 1f),
                fontWeight = if (isFocused && !isDisabled) FontWeight.Bold else FontWeight.Medium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("stream_source_title_${source.id}"),
            )

            SourceMetadataFlowRow(
                source = source,
                isDisabled = isDisabled,
                disabledReason = disabledReason,
                showSuspiciousChip = false,
            )
        }
    } else {
        // Diseño ancho / TV (>= 600 dp): calidad a la izquierda, título (hasta 3 líneas) y chips al centro,
        // etiqueta compacta Directo/Torrent a la derecha sin restar espacio al título.
        Row(
            modifier = cardModifier,
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            QualityBadge(quality = source.quality, isDisabled = isDisabled, compact = false)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = source.title.ifBlank { stringResource(R.string.sources_untitled_fallback) },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDisabled) 0.5f else 1f),
                    fontWeight = if (isFocused && !isDisabled) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("stream_source_title_${source.id}"),
                )

                SourceMetadataFlowRow(
                    source = source,
                    isDisabled = isDisabled,
                    disabledReason = disabledReason,
                    showSuspiciousChip = true,
                )
            }

            SourceKindBadge(isDirect = source.isDirect, isDisabled = isDisabled, compact = true)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceMetadataFlowRow(
    source: StreamSource,
    isDisabled: Boolean,
    disabledReason: String?,
    showSuspiciousChip: Boolean,
) {
    val extendedColors = LocalCineTvColors.current

    if (isDisabled && !disabledReason.isNullOrBlank()) {
        Text(
            text = disabledReason,
            style = MaterialTheme.typography.labelMedium,
            color = extendedColors.mutedText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        return
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        source.formattedSize?.let { sizeLabel ->
            MetaNeutralChip(text = sizeLabel)
        }

        SeedersChip(seeders = source.seeders)

        if (source.addonName.isNotBlank()) {
            MetaNeutralChip(text = source.addonName)
        }

        if (showSuspiciousChip && source.isSuspiciousSize) {
            SuspiciousSizeChip(compact = true)
        }

        if (showSuspiciousChip && source.isLikelyIncompatible) {
            DeviceIncompatibleChip(compact = true)
        }

        for (language in source.languages) {
            LanguageTextChip(language = language)
        }

        for (tag in source.techTags) {
            TechTagChip(tag = tag)
        }
    }
}

@Composable
internal fun QualityBadge(
    quality: StreamQuality,
    isDisabled: Boolean,
    compact: Boolean,
) {
    val qualityColors = qualityBadgeColors(quality)
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = Modifier
            .widthIn(min = if (compact) 52.dp else 64.dp)
            .clip(shape)
            .background(qualityColors.first.copy(alpha = if (isDisabled) 0.5f else 1f))
            .border(
                1.dp,
                qualityColors.second.copy(alpha = if (isDisabled) 0.35f else 0.75f),
                shape,
            )
            .padding(
                horizontal = if (compact) 8.dp else 10.dp,
                vertical = if (compact) 4.dp else 6.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (quality == StreamQuality.OTHER) {
                stringResource(R.string.sources_quality_other)
            } else {
                quality.badgeLabel
            },
            style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
            color = qualityColors.second.copy(alpha = if (isDisabled) 0.55f else 1f),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun SourceKindBadge(
    isDirect: Boolean,
    isDisabled: Boolean,
    compact: Boolean,
) {
    val extendedColors = LocalCineTvColors.current
    val tagShape = RoundedCornerShape(7.dp)
    val tagBg = when {
        isDisabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        isDirect -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val tagBorder = when {
        isDisabled -> extendedColors.divider.copy(alpha = 0.55f)
        isDirect -> MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
        else -> extendedColors.divider
    }
    val tagColor = when {
        isDisabled -> extendedColors.mutedText
        isDirect -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier
            .clip(tagShape)
            .background(tagBg)
            .border(1.dp, tagBorder, tagShape)
            .padding(
                horizontal = if (compact) 8.dp else 10.dp,
                vertical = if (compact) 4.dp else 5.dp,
            )
            .testTag(
                when {
                    isDisabled -> "source_tag_torrent_unavailable"
                    isDirect -> "source_tag_direct"
                    else -> "source_tag_torrent"
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (isDirect && !isDisabled) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = tagColor,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = stringResource(
                when {
                    isDisabled -> R.string.sources_torrent_unavailable_badge
                    isDirect -> R.string.sources_tag_direct
                    else -> R.string.sources_tag_torrent
                },
            ),
            style = MaterialTheme.typography.labelSmall,
            color = tagColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun SeedersChip(
    seeders: Int?,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(6.dp)
    val displayValue = seeders?.toString() ?: stringResource(R.string.sources_seeders_unknown)
    val cdText = if (seeders != null) {
        stringResource(R.string.sources_seeders_count_cd, seeders)
    } else {
        stringResource(R.string.sources_seeders_unknown_cd)
    }
    val textColor = when {
        seeders == null -> MaterialTheme.colorScheme.onSurfaceVariant
        seeders > 0 -> MaterialTheme.colorScheme.primary
        else -> extendedColors.mutedText
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f))
            .border(1.dp, extendedColors.divider, shape)
            .semantics { contentDescription = cdText }
            .padding(horizontal = 7.dp, vertical = 3.dp)
            .testTag("source_seeders_chip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.People,
            contentDescription = null,
            tint = textColor,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = displayValue,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun MetaNeutralChip(text: String) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f))
            .border(1.dp, extendedColors.divider, shape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun LanguageTextChip(language: StreamLanguage) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(LanguageChipBgColor)
            .border(1.dp, LanguageChipBorderColor, shape)
            .padding(horizontal = 7.dp, vertical = 3.dp)
            .testTag("source_lang_badge_${language.name.lowercase()}"),
    ) {
        Text(
            text = languageDisplayLabel(language),
            style = MaterialTheme.typography.labelSmall,
            color = LanguageChipTextColor,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun TechTagChip(tag: StreamTechTag) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(TechTagBgColor)
            .border(1.dp, extendedColors.divider, shape)
            .padding(horizontal = 7.dp, vertical = 3.dp)
            .testTag("source_tech_badge_${tag.name.lowercase()}"),
    ) {
        Text(
            text = tag.badgeLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun SuspiciousSizeChip(compact: Boolean) {
    val shape = RoundedCornerShape(6.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(WarningContainerColor)
            .border(1.dp, WarningAccentColor.copy(alpha = 0.8f), shape)
            .padding(horizontal = 7.dp, vertical = if (compact) 3.dp else 4.dp)
            .testTag("source_suspicious_size_badge"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.WarningAmber,
            contentDescription = null,
            tint = WarningAccentColor,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = stringResource(R.string.sources_suspicious_size_badge),
            style = MaterialTheme.typography.labelSmall,
            color = WarningAccentColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun DeviceIncompatibleChip(compact: Boolean) {
    val shape = RoundedCornerShape(6.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(WarningContainerColor)
            .border(1.dp, WarningAccentColor.copy(alpha = 0.8f), shape)
            .padding(horizontal = 7.dp, vertical = if (compact) 3.dp else 4.dp)
            .testTag("source_device_incompatible_badge"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.WarningAmber,
            contentDescription = null,
            tint = WarningAccentColor,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = stringResource(R.string.sources_device_incompatible_badge),
            style = MaterialTheme.typography.labelSmall,
            color = WarningAccentColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Panel lateral fijo para TV / pantallas anchas que muestra el título completo sin truncar
 * y todos los metadatos de la fuente enfocada actualmente.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FocusedSourceDetailPanel(
    source: StreamSource?,
    isTorrentEngineAvailable: Boolean,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val panelShape = RoundedCornerShape(14.dp)

    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(panelShape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
            .border(1.5.dp, extendedColors.divider, panelShape)
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
            .testTag("sources_tv_detail_panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.sources_detail_panel_header),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )

        if (source == null) {
            Text(
                text = stringResource(R.string.sources_detail_select_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        val isDisabled = source.isTorrent && !isTorrentEngineAvailable

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            QualityBadge(quality = source.quality, isDisabled = isDisabled, compact = false)
            SourceKindBadge(isDirect = source.isDirect, isDisabled = isDisabled, compact = false)
        }

        // Título completo sin truncado
        Text(
            text = source.title.ifBlank { stringResource(R.string.sources_untitled_fallback) },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("sources_detail_full_title"),
        )

        if (source.isSuspiciousSize) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(WarningContainerColor)
                    .border(1.dp, WarningAccentColor.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                    .padding(10.dp)
                    .testTag("sources_detail_suspicious_banner"),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.WarningAmber,
                    contentDescription = null,
                    tint = WarningAccentColor,
                    modifier = Modifier.size(18.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.sources_suspicious_size_badge),
                        style = MaterialTheme.typography.labelMedium,
                        color = WarningAccentColor,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(R.string.sources_suspicious_size_detail),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                    )
                }
            }
        }

        if (source.isLikelyIncompatible) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(WarningContainerColor)
                    .border(1.dp, WarningAccentColor.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                    .padding(10.dp)
                    .testTag("sources_detail_incompatible_banner"),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.WarningAmber,
                    contentDescription = null,
                    tint = WarningAccentColor,
                    modifier = Modifier.size(18.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.sources_device_incompatible_badge),
                        style = MaterialTheme.typography.labelMedium,
                        color = WarningAccentColor,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = source.incompatibilityReason
                            ?: stringResource(R.string.sources_device_incompatible_detail_fallback),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                    )
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = extendedColors.divider)

        DetailKeyValueRow(
            label = stringResource(R.string.sources_detail_addon_label),
            value = source.addonName.ifBlank { stringResource(R.string.sources_detail_unknown_value) },
        )
        DetailKeyValueRow(
            label = stringResource(R.string.sources_detail_size_label),
            value = source.formattedSize ?: stringResource(R.string.sources_detail_unknown_value),
        )
        DetailKeyValueRow(
            label = stringResource(R.string.sources_detail_seeders_label),
            value = source.seeders?.toString() ?: stringResource(R.string.sources_seeders_unknown),
        )
        DetailKeyValueRow(
            label = stringResource(R.string.sources_detail_type_label),
            value = stringResource(
                when {
                    isDisabled -> R.string.sources_torrent_unavailable_badge
                    source.isDirect -> R.string.sources_tag_direct
                    else -> R.string.sources_tag_torrent
                },
            ),
        )

        if (source.languages.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.sources_detail_languages_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.mutedText,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (lang in source.languages) {
                        LanguageTextChip(language = lang)
                    }
                }
            }
        }

        if (source.techTags.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.sources_detail_tags_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.mutedText,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (tag in source.techTags) {
                        TechTagChip(tag = tag)
                    }
                }
            }
        }

        if (!source.rawDetails.isNullOrBlank()) {
            HorizontalDivider(thickness = 1.dp, color = extendedColors.divider)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.sources_detail_raw_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.mutedText,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = source.rawDetails,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("sources_detail_raw_text"),
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = if (isDisabled) {
                stringResource(R.string.sources_torrent_unavailable_reason)
            } else {
                stringResource(R.string.sources_detail_select_hint)
            },
            style = MaterialTheme.typography.labelSmall,
            color = extendedColors.mutedText,
        )
    }
}

@Composable
private fun DetailKeyValueRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun qualityBadgeColors(quality: StreamQuality): Pair<Color, Color> {
    val extendedColors = LocalCineTvColors.current
    return when (quality) {
        StreamQuality.UHD_4K -> Color(0xFF33260D) to Color(0xFFFFCA62)
        StreamQuality.FHD_1080P -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.primary
        StreamQuality.HD_720P -> Color(0xFF152836) to Color(0xFF8CCFFF)
        StreamQuality.SD_480P -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        StreamQuality.OTHER -> extendedColors.tabSelectedContainer to extendedColors.mutedText
    }
}
