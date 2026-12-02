package com.example.ui.player

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.torrent.TorrentErrorMapper
import com.example.data.torrent.TorrentVideoFile
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding

/**
 * Overlay de estado en español durante la búsqueda de pares y descarga inicial del buffer
 * de un torrent, completamente navegable con D-Pad.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TorrentStatusOverlay(
    statusLabel: String,
    title: String?,
    peers: Int,
    downloadRateBytesPerSec: Long,
    bufferProgressPercent: Int?,
    onCancel: () -> Unit,
    isSlowDownload: Boolean = false,
    onKeepWaiting: () -> Unit = {},
    onChooseAnotherSource: (() -> Unit)? = null,
    secondaryLabel: String? = null,
    isNetworkLost: Boolean = false,
    dhtNodes: Int? = null,
    trackersWorking: Int? = null,
    trackersTotal: Int? = null,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val cancelFocusRequester = remember { FocusRequester() }
    val keepWaitingFocusRequester = remember { FocusRequester() }
    val chooseSourceFocusRequester = remember { FocusRequester() }
    val cancelInteraction = remember { MutableInteractionSource() }
    val isCancelFocused by cancelInteraction.collectIsFocusedAsState()
    val isCancelHovered by cancelInteraction.collectIsHoveredAsState()

    val formattedSpeed = remember(downloadRateBytesPerSec) {
        TorrentErrorMapper.formatSpeedBytesPerSec(downloadRateBytesPerSec)
    }

    LaunchedEffect(isSlowDownload) {
        val target = if (isSlowDownload) keepWaitingFocusRequester else cancelFocusRequester
        runCatching { target.requestFocus() }
    }

    val isTelevision = rememberIsTelevisionDevice()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.90f))
            .tvOverscanSafePadding(isTelevision)
            .padding(24.dp)
            .testTag("torrent_status_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        val cardShape = RoundedCornerShape(18.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 620.dp)
                .clip(cardShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.divider, cardShape)
                .padding(horizontal = 30.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val accentColor = if (isNetworkLost) extendedColors.liveBadge else MaterialTheme.colorScheme.primary
            val iconContainerColor = if (isNetworkLost) {
                extendedColors.liveBadge.copy(alpha = 0.16f)
            } else {
                MaterialTheme.colorScheme.primaryContainer
            }
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(iconContainerColor)
                    .border(1.5.dp, accentColor, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isNetworkLost) Icons.Filled.WifiOff else Icons.Filled.CloudDownload,
                    contentDescription = stringResource(R.string.cd_torrent_status_icon),
                    tint = accentColor,
                    modifier = Modifier.size(30.dp),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = statusLabel,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("torrent_status_label"),
            )

            if (!secondaryLabel.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = secondaryLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isNetworkLost) extendedColors.liveBadge else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("torrent_status_secondary_label"),
                )
            }

            if (!title.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("torrent_status_title"),
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            if (bufferProgressPercent != null && !isNetworkLost) {
                LinearProgressIndicator(
                    progress = { (bufferProgressPercent.coerceIn(0, 100)) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .testTag("torrent_buffer_progress"),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = extendedColors.divider,
                )
                Spacer(modifier = Modifier.height(12.dp))
            } else {
                CircularProgressIndicator(
                    color = accentColor,
                    trackColor = extendedColors.divider,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(34.dp),
                )
                Spacer(modifier = Modifier.height(14.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TorrentMetricChip(
                    text = stringResource(R.string.torrent_stats_peers, peers),
                    testTag = "torrent_peers_chip",
                )
                TorrentMetricChip(
                    text = stringResource(R.string.torrent_stats_speed, formattedSpeed),
                    testTag = "torrent_speed_chip",
                )
                if (bufferProgressPercent != null) {
                    TorrentMetricChip(
                        text = stringResource(R.string.torrent_stats_buffer, bufferProgressPercent),
                        testTag = "torrent_buffer_chip",
                    )
                }
            }

            if (dhtNodes != null || (trackersTotal != null && trackersTotal > 0)) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (dhtNodes != null) {
                        TorrentMetricChip(
                            text = stringResource(R.string.torrent_stats_dht, dhtNodes),
                            testTag = "torrent_dht_chip",
                        )
                    }
                    if (trackersTotal != null && trackersTotal > 0) {
                        TorrentMetricChip(
                            text = stringResource(
                                R.string.torrent_stats_trackers,
                                (trackersWorking ?: 0).coerceAtLeast(0),
                                trackersTotal,
                            ),
                            testTag = "torrent_trackers_chip",
                        )
                    }
                }
            }

            if (isSlowDownload) {
                Spacer(modifier = Modifier.height(18.dp))
                val warningColor = Color(0xFFFFB74D)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(warningColor.copy(alpha = 0.14f))
                        .border(1.dp, warningColor.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("torrent_slow_download_banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.WarningAmber,
                        contentDescription = null,
                        tint = warningColor,
                        modifier = Modifier.size(22.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.torrent_slow_download_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = warningColor,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.torrent_slow_download_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                val keepInteraction = remember { MutableInteractionSource() }
                val isKeepFocused by keepInteraction.collectIsFocusedAsState()
                val isKeepHovered by keepInteraction.collectIsHoveredAsState()

                val altInteraction = remember { MutableInteractionSource() }
                val isAltFocused by altInteraction.collectIsFocusedAsState()
                val isAltHovered by altInteraction.collectIsHoveredAsState()
                val btnShape = RoundedCornerShape(12.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .focusRequester(keepWaitingFocusRequester)
                            .focusProperties {
                                left = FocusRequester.Cancel
                                right = chooseSourceFocusRequester
                                up = FocusRequester.Cancel
                                down = FocusRequester.Cancel
                            }
                            .testTag("torrent_slow_keep_waiting_button")
                            .clip(btnShape)
                            .background(
                                when {
                                    isKeepFocused -> MaterialTheme.colorScheme.primary
                                    isKeepHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.90f)
                                    else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.82f)
                                },
                            )
                            .border(
                                width = if (isKeepFocused) 2.5.dp else 1.dp,
                                color = if (isKeepFocused) extendedColors.focusHalo else MaterialTheme.colorScheme.primary,
                                shape = btnShape,
                            )
                            .hoverable(keepInteraction)
                            .clickable(
                                interactionSource = keepInteraction,
                                indication = ripple(color = MaterialTheme.colorScheme.onPrimary),
                                role = Role.Button,
                                onClick = onKeepWaiting,
                            )
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.HourglassTop,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.torrent_slow_download_keep_waiting),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .focusRequester(chooseSourceFocusRequester)
                            .focusProperties {
                                left = keepWaitingFocusRequester
                                right = FocusRequester.Cancel
                                up = FocusRequester.Cancel
                                down = FocusRequester.Cancel
                            }
                            .testTag(
                                if (onChooseAnotherSource != null) {
                                    "torrent_slow_choose_source_button"
                                } else {
                                    "torrent_cancel_button"
                                },
                            )
                            .clip(btnShape)
                            .background(
                                when {
                                    isAltFocused -> extendedColors.tabFocusedContainer
                                    isAltHovered -> extendedColors.tabHoveredContainer
                                    else -> MaterialTheme.colorScheme.surfaceVariant
                                },
                            )
                            .border(
                                width = if (isAltFocused) 2.5.dp else 1.dp,
                                color = if (isAltFocused) extendedColors.focusRing else extendedColors.divider,
                                shape = btnShape,
                            )
                            .hoverable(altInteraction)
                            .clickable(
                                interactionSource = altInteraction,
                                indication = ripple(color = MaterialTheme.colorScheme.primary),
                                role = Role.Button,
                                onClick = { (onChooseAnotherSource ?: onCancel).invoke() },
                            )
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (onChooseAnotherSource != null) {
                                Icons.AutoMirrored.Filled.List
                            } else {
                                Icons.AutoMirrored.Filled.ArrowBack
                            },
                            contentDescription = null,
                            tint = if (isAltFocused) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (onChooseAnotherSource != null) {
                                    R.string.player_choose_another_source
                                } else {
                                    R.string.dialog_cancel
                                },
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(22.dp))

                val buttonShape = RoundedCornerShape(12.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .focusRequester(cancelFocusRequester)
                        .testTag("torrent_cancel_button")
                        .clip(buttonShape)
                        .background(
                            when {
                                isCancelFocused -> extendedColors.tabFocusedContainer
                                isCancelHovered -> extendedColors.tabHoveredContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                        )
                        .border(
                            width = if (isCancelFocused) 2.5.dp else 1.dp,
                            color = if (isCancelFocused) extendedColors.focusRing else extendedColors.divider,
                            shape = buttonShape,
                        )
                        .hoverable(cancelInteraction)
                        .clickable(
                            interactionSource = cancelInteraction,
                            indication = ripple(color = MaterialTheme.colorScheme.primary),
                            role = Role.Button,
                            onClick = onCancel,
                        )
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = null,
                        tint = if (isCancelFocused) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.dialog_cancel),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = stringResource(R.string.torrent_overlay_back_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Indicador centrado durante reproducción activa cuando se pierde la red ("Sin conexión")
 * o cuando los pares/velocidad caen a 0 y el motor intenta reconectar antes de reanudar.
 */
@Composable
fun TorrentMidPlaybackRecoveryOverlay(
    isNetworkLost: Boolean,
    peers: Int,
    dhtNodes: Int,
    trackersWorking: Int,
    trackersTotal: Int,
    downloadRateBytesPerSec: Long,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(16.dp)
    val accentColor = if (isNetworkLost) extendedColors.liveBadge else MaterialTheme.colorScheme.primary
    val formattedSpeed = remember(downloadRateBytesPerSec) {
        TorrentErrorMapper.formatSpeedBytesPerSec(downloadRateBytesPerSec)
    }

    Column(
        modifier = modifier
            .widthIn(min = 320.dp, max = 560.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            .border(1.5.dp, accentColor.copy(alpha = 0.75f), shape)
            .padding(horizontal = 24.dp, vertical = 18.dp)
            .testTag(if (isNetworkLost) "torrent_mid_playback_no_connection" else "torrent_mid_playback_recovery"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (isNetworkLost) {
            Icon(
                imageVector = Icons.Filled.WifiOff,
                contentDescription = stringResource(R.string.torrent_status_no_connection),
                tint = accentColor,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = stringResource(R.string.torrent_status_no_connection),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.torrent_status_no_connection_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        } else {
            CircularProgressIndicator(
                color = accentColor,
                trackColor = extendedColors.divider,
                strokeWidth = 3.dp,
                modifier = Modifier.size(30.dp),
            )
            Text(
                text = stringResource(
                    R.string.torrent_status_mid_playback_rebuffering,
                    dhtNodes,
                    trackersWorking,
                    trackersTotal,
                ),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TorrentMetricChip(
                    text = stringResource(R.string.torrent_stats_peers, peers),
                    testTag = "torrent_mid_recovery_peers",
                )
                TorrentMetricChip(
                    text = stringResource(R.string.torrent_stats_speed, formattedSpeed),
                    testTag = "torrent_mid_recovery_speed",
                )
            }
        }
    }
}

/**
 * Píldora compacta y no intrusiva mostrada en la esquina superior derecha mientras se descargan
 * piezas futuras o tras un salto en la reproducción de un torrent.
 */
@Composable
fun TorrentSeekingOverlay(
    peers: Int,
    downloadRateBytesPerSec: Long,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val formattedSpeed = remember(downloadRateBytesPerSec) {
        TorrentErrorMapper.formatSpeedBytesPerSec(downloadRateBytesPerSec)
    }
    val pillShape = RoundedCornerShape(999.dp)

    Row(
        modifier = modifier
            .clip(pillShape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.78f))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), pillShape)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("torrent_seeking_overlay"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            trackColor = extendedColors.divider,
            strokeWidth = 2.dp,
            modifier = Modifier
                .size(14.dp)
                .testTag("torrent_seeking_spinner"),
        )
        Text(
            text = stringResource(R.string.torrent_status_downloading_compact),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Text(
            text = "•",
            style = MaterialTheme.typography.labelSmall,
            color = extendedColors.mutedText,
            maxLines = 1,
        )
        Text(
            text = stringResource(R.string.torrent_hud_telemetry, peers, formattedSpeed),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Diálogo navegable con D-Pad para elegir qué archivo de video reproducir cuando un torrent
 * contiene múltiples candidatos (por ejemplo, una temporada de serie).
 */
@Composable
fun TorrentFileSelectionOverlay(
    torrentName: String?,
    candidates: List<TorrentVideoFile>,
    onSelectFile: (TorrentVideoFile) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val itemFocusRequesters = remember(candidates) {
        List(candidates.size) { FocusRequester() }
    }

    LaunchedEffect(candidates) {
        if (itemFocusRequesters.isNotEmpty()) {
            runCatching { itemFocusRequesters.first().requestFocus() }
        }
    }

    val isTelevision = rememberIsTelevisionDevice()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f))
            .tvOverscanSafePadding(isTelevision)
            .padding(24.dp)
            .testTag("torrent_file_selection_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        val cardShape = RoundedCornerShape(18.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 620.dp)
                .clip(cardShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.55f), cardShape)
                .padding(24.dp),
        ) {
            Text(
                text = stringResource(R.string.torrent_file_picker_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            if (!torrentName.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = torrentName,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = stringResource(R.string.torrent_file_picker_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(16.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .testTag("torrent_file_picker_list"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = candidates,
                    key = { _, file -> file.index },
                ) { index, file ->
                    val interaction = remember { MutableInteractionSource() }
                    val isFocused by interaction.collectIsFocusedAsState()
                    val isHovered by interaction.collectIsHoveredAsState()
                    val rowShape = RoundedCornerShape(12.dp)
                    val formattedSize = remember(file.sizeBytes) {
                        TorrentErrorMapper.formatFileSizeBytes(file.sizeBytes)
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .focusRequester(itemFocusRequesters[index])
                            .testTag("torrent_file_option_${file.index}")
                            .clip(rowShape)
                            .background(
                                when {
                                    isFocused -> extendedColors.tabFocusedContainer
                                    isHovered -> extendedColors.tabHoveredContainer
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                },
                            )
                            .border(
                                width = if (isFocused) 2.5.dp else 1.dp,
                                color = if (isFocused) extendedColors.focusRing else extendedColors.divider,
                                shape = rowShape,
                            )
                            .hoverable(interaction)
                            .clickable(
                                interactionSource = interaction,
                                indication = ripple(color = MaterialTheme.colorScheme.primary),
                                role = Role.Button,
                                onClick = { onSelectFile(file) },
                            )
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Movie,
                            contentDescription = stringResource(R.string.cd_torrent_video_file),
                            tint = if (isFocused) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp),
                        )

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = file.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = formattedSize,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (file.extension.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(extendedColors.tabSelectedContainer)
                                    .border(1.dp, extendedColors.divider, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = file.extension,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.torrent_file_picker_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.mutedText,
                    modifier = Modifier.weight(1f),
                )

                val cancelInteraction = remember { MutableInteractionSource() }
                val cancelFocused by cancelInteraction.collectIsFocusedAsState()
                val btnShape = RoundedCornerShape(10.dp)
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("torrent_file_picker_cancel")
                        .clip(btnShape)
                        .background(
                            if (cancelFocused) extendedColors.tabFocusedContainer
                            else MaterialTheme.colorScheme.surfaceVariant,
                        )
                        .border(
                            width = if (cancelFocused) 2.5.dp else 1.dp,
                            color = if (cancelFocused) extendedColors.focusRing else extendedColors.divider,
                            shape = btnShape,
                        )
                        .clickable(
                            interactionSource = cancelInteraction,
                            indication = ripple(color = MaterialTheme.colorScheme.primary),
                            role = Role.Button,
                            onClick = onCancel,
                        )
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.dialog_cancel),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun TorrentMetricChip(
    text: String,
    testTag: String,
) {
    val extendedColors = LocalCineTvColors.current
    Box(
        modifier = Modifier
            .testTag(testTag)
            .clip(RoundedCornerShape(8.dp))
            .background(extendedColors.tabSelectedContainer)
            .border(1.dp, extendedColors.divider, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * Diálogo modal navegable con D-Pad mostrado cuando "Solo Wi-Fi" está activo y el dispositivo
 * está conectado únicamente por datos móviles.
 */
@Composable
fun TorrentWifiOnlyDialog(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val okFocusRequester = remember { FocusRequester() }
    val okInteraction = remember { MutableInteractionSource() }
    val isFocused by okInteraction.collectIsFocusedAsState()
    val isHovered by okInteraction.collectIsHoveredAsState()
    val isTelevision = rememberIsTelevisionDevice()

    BackHandler(onBack = onDismiss)

    LaunchedEffect(Unit) {
        runCatching { okFocusRequester.requestFocus() }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.86f))
            .tvOverscanSafePadding(isTelevision)
            .padding(24.dp)
            .testTag("torrent_wifi_only_dialog"),
        contentAlignment = Alignment.Center,
    ) {
        val cardShape = RoundedCornerShape(18.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .clip(cardShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.6f), cardShape)
                .padding(horizontal = 28.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.WifiOff,
                    contentDescription = stringResource(R.string.cd_torrent_wifi_only_icon),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.torrent_wifi_only_dialog_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = stringResource(R.string.torrent_wifi_only_dialog_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(22.dp))

            val btnShape = RoundedCornerShape(12.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .focusRequester(okFocusRequester)
                    .testTag("torrent_wifi_only_ok_button")
                    .clip(btnShape)
                    .background(
                        when {
                            isFocused -> MaterialTheme.colorScheme.primary
                            isHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
                            else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                        },
                    )
                    .border(
                        width = if (isFocused) 2.5.dp else 1.dp,
                        color = if (isFocused) extendedColors.focusHalo else MaterialTheme.colorScheme.primary,
                        shape = btnShape,
                    )
                    .hoverable(okInteraction)
                    .clickable(
                        interactionSource = okInteraction,
                        indication = ripple(color = MaterialTheme.colorScheme.onPrimary),
                        role = Role.Button,
                        onClick = onDismiss,
                    )
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.torrent_wifi_only_dialog_ok),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
