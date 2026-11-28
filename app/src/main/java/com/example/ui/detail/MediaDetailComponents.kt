package com.example.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.catalog.CatalogMediaType
import com.example.data.catalog.EpisodeItem
import com.example.data.catalog.SeasonGroup
import com.example.ui.theme.LocalCineTvColors

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DetailBackButton(
    focusRequester: FocusRequester,
    downRequester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(10.dp)

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag("detail_back_button")
            .focusRequester(focusRequester)
            .focusProperties {
                up = FocusRequester.Cancel
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
                down = downRequester
            }
            .clip(shape)
            .background(
                when {
                    isFocused -> extendedColors.tabFocusedContainer
                    isHovered -> extendedColors.tabHoveredContainer
                    else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                },
            )
            .border(
                width = if (isFocused) 2.5.dp else 1.dp,
                color = if (isFocused) extendedColors.focusRing else extendedColors.divider,
                shape = shape,
            )
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClickLabel = stringResource(R.string.cd_detail_back),
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.cd_detail_back),
            tint = if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = stringResource(R.string.detail_back_button),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DetailActionButton(
    label: String,
    icon: ImageVector,
    contentDescription: String,
    primary: Boolean,
    activeAccent: Boolean = false,
    focusRequester: FocusRequester,
    leftRequester: FocusRequester,
    rightRequester: FocusRequester,
    upRequester: FocusRequester,
    downRequester: FocusRequester,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val shape = RoundedCornerShape(12.dp)

    val containerColor = when {
        primary && isPressed -> MaterialTheme.colorScheme.secondary
        primary && isFocused -> MaterialTheme.colorScheme.primary
        primary && isHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.88f)
        primary -> extendedColors.tabSelectedContainer
        isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        activeAccent -> extendedColors.tabSelectedContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
    }
    val contentColor = when {
        primary && (isFocused || isHovered) -> MaterialTheme.colorScheme.onPrimary
        primary -> MaterialTheme.colorScheme.primary
        isFocused -> MaterialTheme.colorScheme.onSurface
        activeAccent -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = when {
        isFocused -> extendedColors.focusHalo
        primary || activeAccent -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
        else -> extendedColors.divider
    }

    Row(
        modifier = modifier
            .heightIn(min = 50.dp)
            .testTag(testTag)
            .focusRequester(focusRequester)
            .focusProperties {
                left = leftRequester
                right = rightRequester
                up = upRequester
                down = downRequester
            }
            .clip(shape)
            .background(containerColor)
            .border(if (isFocused) 2.5.dp else 1.5.dp, borderColor, shape)
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailMetadataRow(
    mediaType: CatalogMediaType,
    year: String?,
    imdbRating: String?,
    runtime: String?,
    genres: List<String>,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MetadataBadge(
                text = stringResource(
                    if (mediaType == CatalogMediaType.MOVIE) {
                        R.string.detail_type_movie
                    } else {
                        R.string.detail_type_series
                    },
                ),
                accent = true,
            )

            if (!year.isNullOrBlank()) {
                MetadataBadge(text = year)
            }

            if (!imdbRating.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(extendedColors.tabSelectedContainer)
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(R.string.detail_rating_badge, imdbRating),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            if (!runtime.isNullOrBlank()) {
                MetadataBadge(text = runtime)
            }
        }

        if (genres.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                genres.forEach { genre ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
                            .border(1.dp, extendedColors.divider, RoundedCornerShape(999.dp))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = genre,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataBadge(
    text: String,
    accent: Boolean = false,
) {
    val extendedColors = LocalCineTvColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (accent) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
                },
            )
            .border(
                width = 1.dp,
                color = if (accent) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else extendedColors.divider,
                shape = RoundedCornerShape(8.dp),
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (accent) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SeasonChipItem(
    season: SeasonGroup,
    isSelected: Boolean,
    focusRequester: FocusRequester,
    upRequester: FocusRequester,
    downRequester: FocusRequester?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(999.dp)

    val label = if (season.seasonNumber == 0) {
        stringResource(R.string.detail_season_specials)
    } else {
        stringResource(R.string.detail_season_chip, season.seasonNumber)
    }

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag("detail_season_chip_${season.seasonNumber}")
            .semantics { selected = isSelected }
            .focusRequester(focusRequester)
            .focusProperties {
                up = upRequester
                if (downRequester != null) {
                    down = downRequester
                }
            }
            .clip(shape)
            .background(
                when {
                    isFocused -> extendedColors.tabFocusedContainer
                    isHovered -> extendedColors.tabHoveredContainer
                    isSelected -> extendedColors.tabSelectedContainer
                    else -> MaterialTheme.colorScheme.surface
                },
            )
            .border(
                width = if (isFocused) 2.5.dp else 1.dp,
                color = when {
                    isFocused -> extendedColors.focusRing
                    isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                    else -> extendedColors.divider
                },
                shape = shape,
            )
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (isFocused || isSelected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            fontWeight = if (isFocused || isSelected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
        Text(
            text = season.episodes.size.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun EpisodeRowCard(
    episode: EpisodeItem,
    focusRequester: FocusRequester,
    upRequester: FocusRequester?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val shape = RoundedCornerShape(12.dp)

    val containerColor = when {
        isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val borderColor = when {
        isFocused -> extendedColors.focusRing
        isHovered -> extendedColors.focusRing.copy(alpha = 0.55f)
        else -> extendedColors.divider
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .testTag("detail_episode_${episode.season}_${episode.episode}")
            .focusRequester(focusRequester)
            .focusProperties {
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
                if (upRequester != null) {
                    up = upRequester
                }
            }
            .clip(shape)
            .background(containerColor)
            .border(if (isFocused) 2.5.dp else 1.dp, borderColor, shape)
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .widthIn(min = 50.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (isFocused) MaterialTheme.colorScheme.primary else extendedColors.tabSelectedContainer,
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.detail_episode_badge, episode.episode),
                style = MaterialTheme.typography.labelLarge,
                color = if (isFocused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = episode.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!episode.released.isNullOrBlank()) {
                Text(
                    text = episode.released,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isFocused) MaterialTheme.colorScheme.primary else extendedColors.mutedText,
                    maxLines = 1,
                )
            }
        }

        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(
                    if (isFocused || isHovered) MaterialTheme.colorScheme.primary else Color.Transparent,
                )
                .border(
                    width = 1.dp,
                    color = if (isFocused || isHovered) MaterialTheme.colorScheme.primary else extendedColors.divider,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = if (isFocused || isHovered) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
