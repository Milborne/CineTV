package com.example.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ResumePlaybackOverlay(
    savedPositionMs: Long,
    savedDurationMs: Long,
    onResume: () -> Unit,
    onStartFromBeginning: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val resumeFocusRequester = remember { FocusRequester() }
    val restartFocusRequester = remember { FocusRequester() }

    val savedMinutes = remember(savedPositionMs) { resumeMinutesFromMs(savedPositionMs) }
    val formattedPosition = remember(savedPositionMs) { formatTimeMs(savedPositionMs) }
    val formattedDuration = remember(savedDurationMs) { formatTimeMs(savedDurationMs) }

    val questionText = if (savedMinutes >= 1) {
        stringResource(R.string.player_resume_question_minute, savedMinutes)
    } else {
        stringResource(R.string.player_resume_question_under_minute, formattedPosition)
    }
    val positionDetail = if (savedDurationMs > 0L) {
        stringResource(
            R.string.player_resume_saved_position_with_duration,
            formattedPosition,
            formattedDuration,
        )
    } else {
        stringResource(R.string.player_resume_saved_position, formattedPosition)
    }

    LaunchedEffect(savedPositionMs) {
        resumeFocusRequester.requestFocus()
    }

    val isTelevision = rememberIsTelevisionDevice()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.84f))
            .tvOverscanSafePadding(isTelevision)
            .padding(24.dp)
            .testTag("player_resume_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        val cardShape = RoundedCornerShape(18.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .clip(cardShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.divider, cardShape)
                .padding(horizontal = 32.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.History,
                    contentDescription = stringResource(R.string.cd_player_resume_icon),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp),
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = questionText,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("resume_question_text"),
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = positionDetail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("resume_position_detail"),
            )

            Spacer(modifier = Modifier.height(24.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvActionButton(
                    label = stringResource(R.string.player_resume_confirm),
                    icon = Icons.Filled.PlayArrow,
                    primary = true,
                    focusRequester = resumeFocusRequester,
                    leftRequester = FocusRequester.Cancel,
                    rightRequester = restartFocusRequester,
                    onClick = onResume,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("resume_confirm_button"),
                )

                TvActionButton(
                    label = stringResource(R.string.player_resume_restart),
                    icon = Icons.Filled.Refresh,
                    primary = false,
                    focusRequester = restartFocusRequester,
                    leftRequester = resumeFocusRequester,
                    rightRequester = FocusRequester.Cancel,
                    onClick = onStartFromBeginning,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("resume_restart_button"),
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = stringResource(R.string.player_resume_dpad_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvPlayerControlsOverlay(
    visible: Boolean,
    uiState: PlayerUiState,
    playPauseFocusRequester: FocusRequester,
    onTogglePlayPause: () -> Unit,
    onSeekBackward: () -> Unit,
    onSeekForward: () -> Unit,
    onCycleResizeMode: () -> Unit,
    onSeekToPosition: (Long) -> Unit,
    onBackClick: () -> Unit,
    onUserInteraction: () -> Unit,
    audioSubtitlesFocusRequester: FocusRequester = remember { FocusRequester() },
    onOpenAudioSubtitles: () -> Unit = {},
    autoFocusPlayPause: Boolean = true,
    onPreviousChannel: (() -> Unit)? = null,
    onNextChannel: (() -> Unit)? = null,
    onToggleFavorite: (() -> Unit)? = null,
    torrentTelemetryText: String? = null,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val backFocusRequester = remember { FocusRequester() }
    val rewindFocusRequester = remember { FocusRequester() }
    val forwardFocusRequester = remember { FocusRequester() }
    val prevChannelFocusRequester = remember { FocusRequester() }
    val nextChannelFocusRequester = remember { FocusRequester() }
    val aspectRatioFocusRequester = remember { FocusRequester() }
    val favoriteFocusRequester = remember { FocusRequester() }
    val showFavoriteButton = uiState.canToggleFavorite && onToggleFavorite != null

    val topScrim = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color.Black.copy(alpha = 0.82f),
                Color.Transparent,
            ),
        )
    }
    val bottomScrim = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color.Transparent,
                Color.Black.copy(alpha = 0.88f),
            ),
        )
    }

    val formatLabel = when (uiState.streamFormat) {
        StreamFormat.HLS -> stringResource(R.string.player_format_hls)
        StreamFormat.MPEG_TS -> stringResource(R.string.player_format_mpegts)
        StreamFormat.MP4 -> stringResource(R.string.player_format_mp4)
        StreamFormat.TORRENT -> stringResource(R.string.player_format_torrent)
        StreamFormat.OTHER -> stringResource(R.string.player_format_stream)
    }

    LaunchedEffect(visible) {
        if (visible && autoFocusPlayPause) {
            playPauseFocusRequester.requestFocus()
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = 160)),
        exit = fadeOut(animationSpec = tween(durationMillis = 180)),
        modifier = modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("player_controls_overlay"),
        ) {
            val isTelevision = rememberIsTelevisionDevice()

            // Barra superior del reproductor (Volver + Título + Formato)
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(brush = topScrim)
                    .statusBarsPadding()
                    .tvOverscanSafePadding(isTelevision, includeBottom = false)
                    .padding(horizontal = 28.dp, vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TvCircleIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_player_back),
                    size = 48.dp,
                    iconSize = 24.dp,
                    primary = false,
                    focusRequester = backFocusRequester,
                    leftRequester = FocusRequester.Cancel,
                    rightRequester = FocusRequester.Cancel,
                    upRequester = FocusRequester.Cancel,
                    downRequester = playPauseFocusRequester,
                    onClick = onBackClick,
                    modifier = Modifier.testTag("player_back_button"),
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = uiState.title,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("player_title_text"),
                    )
                    val subtitleText = if (uiState.isLiveChannel) {
                        val category = uiState.liveCategoryName.orEmpty()
                        val positionPart = if (uiState.liveChannelNumber > 0 && uiState.liveCategoryTotal > 0) {
                            stringResource(
                                R.string.player_live_channel_position,
                                uiState.liveChannelNumber,
                                uiState.liveCategoryTotal,
                            )
                        } else {
                            ""
                        }
                        listOf(category, positionPart).filter { it.isNotBlank() }.joinToString(" • ")
                    } else {
                        listOfNotNull(
                            uiState.subtitle?.takeIf { it.isNotBlank() },
                            torrentTelemetryText?.takeIf { it.isNotBlank() },
                        ).joinToString(" • ")
                    }
                    if (subtitleText.isNotEmpty()) {
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("player_subtitle_text"),
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (uiState.isLiveChannel) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(extendedColors.liveBadge.copy(alpha = 0.22f))
                                .border(
                                    1.dp,
                                    extendedColors.liveBadge.copy(alpha = 0.7f),
                                    RoundedCornerShape(6.dp),
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                .testTag("player_live_badge"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(extendedColors.liveBadge),
                            )
                            Text(
                                text = stringResource(R.string.badge_live),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(extendedColors.tabSelectedContainer)
                            .border(1.dp, extendedColors.divider, RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = formatLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("player_format_badge"),
                        )
                    }
                }
            }

            // Barra inferior (VOD: línea de tiempo + ±10s + Play/Pausa + Aspecto; Vivo: canales + Play/Pausa + Aspecto)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(brush = bottomScrim)
                    .navigationBarsPadding()
                    .tvOverscanSafePadding(isTelevision, includeTop = false)
                    .padding(horizontal = 28.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (!uiState.isLiveChannel) {
                    // Tiempos y barra de progreso interactiva (oculta para canales en vivo)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = formatTimeMs(uiState.currentPositionMs),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("player_position_text"),
                        )
                        Text(
                            text = formatTimeMs(uiState.durationMs),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("player_duration_text"),
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    PlayerProgressTrack(
                        positionMs = uiState.currentPositionMs,
                        bufferedPositionMs = uiState.bufferedPositionMs,
                        durationMs = uiState.durationMs,
                        onSeekTo = { target ->
                            onUserInteraction()
                            onSeekToPosition(target)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("player_progress_bar"),
                    )

                    Spacer(modifier = Modifier.height(18.dp))
                }

                Row(
                    modifier = Modifier.focusGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    if (uiState.isLiveChannel) {
                        val hasZapping = onPreviousChannel != null && onNextChannel != null
                        if (hasZapping) {
                            TvCircleIconButton(
                                icon = Icons.Filled.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.cd_player_prev_channel),
                                size = 54.dp,
                                iconSize = 28.dp,
                                primary = false,
                                focusRequester = prevChannelFocusRequester,
                                leftRequester = FocusRequester.Cancel,
                                rightRequester = playPauseFocusRequester,
                                upRequester = backFocusRequester,
                                downRequester = FocusRequester.Cancel,
                                onClick = {
                                    onUserInteraction()
                                    onPreviousChannel?.invoke()
                                },
                                modifier = Modifier.testTag("player_prev_channel_button"),
                            )
                        }

                        TvCircleIconButton(
                            icon = if (uiState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (uiState.isPlaying) {
                                stringResource(R.string.cd_player_pause)
                            } else {
                                stringResource(R.string.cd_player_play)
                            },
                            size = 64.dp,
                            iconSize = 34.dp,
                            primary = true,
                            focusRequester = playPauseFocusRequester,
                            leftRequester = if (hasZapping) prevChannelFocusRequester else FocusRequester.Cancel,
                            rightRequester = if (hasZapping) nextChannelFocusRequester else aspectRatioFocusRequester,
                            upRequester = backFocusRequester,
                            downRequester = FocusRequester.Cancel,
                            onClick = {
                                onUserInteraction()
                                onTogglePlayPause()
                            },
                            modifier = Modifier.testTag("player_play_pause_button"),
                        )

                        if (hasZapping) {
                            TvCircleIconButton(
                                icon = Icons.Filled.KeyboardArrowUp,
                                contentDescription = stringResource(R.string.cd_player_next_channel),
                                size = 54.dp,
                                iconSize = 28.dp,
                                primary = false,
                                focusRequester = nextChannelFocusRequester,
                                leftRequester = playPauseFocusRequester,
                                rightRequester = aspectRatioFocusRequester,
                                upRequester = backFocusRequester,
                                downRequester = FocusRequester.Cancel,
                                onClick = {
                                    onUserInteraction()
                                    onNextChannel?.invoke()
                                },
                                modifier = Modifier.testTag("player_next_channel_button"),
                            )
                        }

                        val resizeModeLabel = stringResource(uiState.resizeMode.labelRes)
                        TvCircleIconButton(
                            icon = Icons.Filled.AspectRatio,
                            contentDescription = stringResource(
                                R.string.cd_player_aspect_ratio,
                                resizeModeLabel,
                            ),
                            size = 54.dp,
                            iconSize = 26.dp,
                            primary = false,
                            focusRequester = aspectRatioFocusRequester,
                            leftRequester = if (hasZapping) nextChannelFocusRequester else playPauseFocusRequester,
                            rightRequester = audioSubtitlesFocusRequester,
                            upRequester = backFocusRequester,
                            downRequester = FocusRequester.Cancel,
                            onClick = {
                                onUserInteraction()
                                onCycleResizeMode()
                            },
                            modifier = Modifier.testTag("player_aspect_ratio_button"),
                        )

                        TvCircleIconButton(
                            icon = Icons.Filled.Subtitles,
                            contentDescription = stringResource(R.string.cd_player_audio_subtitles),
                            size = 54.dp,
                            iconSize = 26.dp,
                            primary = false,
                            focusRequester = audioSubtitlesFocusRequester,
                            leftRequester = aspectRatioFocusRequester,
                            rightRequester = if (showFavoriteButton) favoriteFocusRequester else FocusRequester.Cancel,
                            upRequester = backFocusRequester,
                            downRequester = FocusRequester.Cancel,
                            onClick = {
                                onUserInteraction()
                                onOpenAudioSubtitles()
                            },
                            modifier = Modifier.testTag("player_audio_subtitles_button"),
                        )

                        if (showFavoriteButton) {
                            TvCircleIconButton(
                                icon = if (uiState.isFavorite) {
                                    Icons.Filled.Favorite
                                } else {
                                    Icons.Outlined.FavoriteBorder
                                },
                                contentDescription = stringResource(
                                    if (uiState.isFavorite) {
                                        R.string.cd_player_favorite_remove
                                    } else {
                                        R.string.cd_player_favorite_add
                                    },
                                ),
                                size = 54.dp,
                                iconSize = 26.dp,
                                primary = false,
                                focusRequester = favoriteFocusRequester,
                                leftRequester = audioSubtitlesFocusRequester,
                                rightRequester = FocusRequester.Cancel,
                                upRequester = backFocusRequester,
                                downRequester = FocusRequester.Cancel,
                                iconTintOverride = if (uiState.isFavorite) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    null
                                },
                                onClick = {
                                    onUserInteraction()
                                    onToggleFavorite?.invoke()
                                },
                                modifier = Modifier.testTag("player_favorite_button"),
                            )
                        }
                    } else {
                        TvCircleIconButton(
                            icon = Icons.Filled.Replay10,
                            contentDescription = stringResource(R.string.cd_player_rewind),
                            size = 54.dp,
                            iconSize = 28.dp,
                            primary = false,
                            focusRequester = rewindFocusRequester,
                            leftRequester = FocusRequester.Cancel,
                            rightRequester = playPauseFocusRequester,
                            upRequester = backFocusRequester,
                            downRequester = FocusRequester.Cancel,
                            onClick = {
                                onUserInteraction()
                                onSeekBackward()
                            },
                            modifier = Modifier.testTag("player_rewind_button"),
                        )

                        TvCircleIconButton(
                            icon = if (uiState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (uiState.isPlaying) {
                                stringResource(R.string.cd_player_pause)
                            } else {
                                stringResource(R.string.cd_player_play)
                            },
                            size = 64.dp,
                            iconSize = 34.dp,
                            primary = true,
                            focusRequester = playPauseFocusRequester,
                            leftRequester = rewindFocusRequester,
                            rightRequester = forwardFocusRequester,
                            upRequester = backFocusRequester,
                            downRequester = FocusRequester.Cancel,
                            onClick = {
                                onUserInteraction()
                                onTogglePlayPause()
                            },
                            modifier = Modifier.testTag("player_play_pause_button"),
                        )

                        TvCircleIconButton(
                            icon = Icons.Filled.Forward10,
                            contentDescription = stringResource(R.string.cd_player_forward),
                            size = 54.dp,
                            iconSize = 28.dp,
                            primary = false,
                            focusRequester = forwardFocusRequester,
                            leftRequester = playPauseFocusRequester,
                            rightRequester = aspectRatioFocusRequester,
                            upRequester = backFocusRequester,
                            downRequester = FocusRequester.Cancel,
                            onClick = {
                                onUserInteraction()
                                onSeekForward()
                            },
                            modifier = Modifier.testTag("player_forward_button"),
                        )

                        val resizeModeLabel = stringResource(uiState.resizeMode.labelRes)
                        TvCircleIconButton(
                            icon = Icons.Filled.AspectRatio,
                            contentDescription = stringResource(
                                R.string.cd_player_aspect_ratio,
                                resizeModeLabel,
                            ),
                            size = 54.dp,
                            iconSize = 26.dp,
                            primary = false,
                            focusRequester = aspectRatioFocusRequester,
                            leftRequester = forwardFocusRequester,
                            rightRequester = audioSubtitlesFocusRequester,
                            upRequester = backFocusRequester,
                            downRequester = FocusRequester.Cancel,
                            onClick = {
                                onUserInteraction()
                                onCycleResizeMode()
                            },
                            modifier = Modifier.testTag("player_aspect_ratio_button"),
                        )

                        TvCircleIconButton(
                            icon = Icons.Filled.Subtitles,
                            contentDescription = stringResource(R.string.cd_player_audio_subtitles),
                            size = 54.dp,
                            iconSize = 26.dp,
                            primary = false,
                            focusRequester = audioSubtitlesFocusRequester,
                            leftRequester = aspectRatioFocusRequester,
                            rightRequester = if (showFavoriteButton) favoriteFocusRequester else FocusRequester.Cancel,
                            upRequester = backFocusRequester,
                            downRequester = FocusRequester.Cancel,
                            onClick = {
                                onUserInteraction()
                                onOpenAudioSubtitles()
                            },
                            modifier = Modifier.testTag("player_audio_subtitles_button"),
                        )

                        if (showFavoriteButton) {
                            TvCircleIconButton(
                                icon = if (uiState.isFavorite) {
                                    Icons.Filled.Favorite
                                } else {
                                    Icons.Outlined.FavoriteBorder
                                },
                                contentDescription = stringResource(
                                    if (uiState.isFavorite) {
                                        R.string.cd_player_favorite_remove
                                    } else {
                                        R.string.cd_player_favorite_add
                                    },
                                ),
                                size = 54.dp,
                                iconSize = 26.dp,
                                primary = false,
                                focusRequester = favoriteFocusRequester,
                                leftRequester = audioSubtitlesFocusRequester,
                                rightRequester = FocusRequester.Cancel,
                                upRequester = backFocusRequester,
                                downRequester = FocusRequester.Cancel,
                                iconTintOverride = if (uiState.isFavorite) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    null
                                },
                                onClick = {
                                    onUserInteraction()
                                    onToggleFavorite?.invoke()
                                },
                                modifier = Modifier.testTag("player_favorite_button"),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = stringResource(
                        if (uiState.isLiveChannel) {
                            R.string.player_live_controls_dpad_hint
                        } else {
                            R.string.player_controls_dpad_hint
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.mutedText,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/**
 * Overlay breve de zapping en vivo (~3 s): muestra el nombre del canal,
 * su categoría y su número dentro de la categoría.
 */
@Composable
fun LiveChannelZapOverlay(
    visible: Boolean,
    channelName: String,
    categoryName: String?,
    channelNumber: Int,
    totalInCategory: Int,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = 140)),
        exit = fadeOut(animationSpec = tween(durationMillis = 240)),
        modifier = modifier,
    ) {
        val cardShape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .widthIn(min = 260.dp, max = 480.dp)
                .clip(cardShape)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.75f), cardShape)
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .testTag("player_live_zap_overlay"),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(extendedColors.liveBadge.copy(alpha = 0.22f))
                        .border(
                            1.dp,
                            extendedColors.liveBadge.copy(alpha = 0.7f),
                            RoundedCornerShape(6.dp),
                        )
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(extendedColors.liveBadge),
                    )
                    Text(
                        text = stringResource(R.string.badge_live),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                    )
                }

                if (channelNumber > 0 && totalInCategory > 0) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(extendedColors.tabSelectedContainer)
                            .border(1.dp, extendedColors.divider, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = stringResource(
                                R.string.player_live_channel_position,
                                channelNumber,
                                totalInCategory,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("player_live_zap_number"),
                        )
                    }
                }

                if (!categoryName.isNullOrBlank()) {
                    Text(
                        text = categoryName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Text(
                text = channelName,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("player_live_zap_name"),
            )

            Text(
                text = stringResource(R.string.player_live_zapping_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
            )
        }
    }
}

@Composable
private fun PlayerProgressTrack(
    positionMs: Long,
    bufferedPositionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val progressFraction = if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val bufferedFraction = if (durationMs > 0L) {
        (bufferedPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Box(
        modifier = modifier
            .height(24.dp)
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    if (durationMs > 0L && size.width > 0) {
                        val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeekTo((durationMs * ratio).toLong())
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // Pista base
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(extendedColors.divider),
        ) {
            // Progreso en buffer
            if (bufferedFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(bufferedFraction)
                        .height(6.dp)
                        .background(extendedColors.mutedText.copy(alpha = 0.65f)),
                )
            }
            // Progreso reproducido
            if (progressFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progressFraction)
                        .height(6.dp)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
}

@Composable
fun SeekFeedbackBadge(
    deltaSeconds: Int?,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    AnimatedVisibility(
        visible = deltaSeconds != null,
        enter = fadeIn(animationSpec = tween(100)),
        exit = fadeOut(animationSpec = tween(220)),
        modifier = modifier,
    ) {
        val isForward = (deltaSeconds ?: 0) >= 0
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                .border(1.5.dp, extendedColors.focusRing, RoundedCornerShape(999.dp))
                .padding(horizontal = 18.dp, vertical = 10.dp)
                .testTag("player_seek_feedback"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (isForward) Icons.Filled.Forward10 else Icons.Filled.Replay10,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = if (isForward) {
                    stringResource(R.string.player_seek_forward_badge)
                } else {
                    stringResource(R.string.player_seek_backward_badge)
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
fun ResizeModeFeedbackBadge(
    resizeMode: VideoResizeMode?,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    AnimatedVisibility(
        visible = resizeMode != null,
        enter = fadeIn(animationSpec = tween(110)),
        exit = fadeOut(animationSpec = tween(220)),
        modifier = modifier,
    ) {
        val mode = resizeMode ?: return@AnimatedVisibility
        val modeName = stringResource(mode.labelRes)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                .border(1.5.dp, extendedColors.focusRing, RoundedCornerShape(999.dp))
                .padding(horizontal = 18.dp, vertical = 10.dp)
                .testTag("player_resize_mode_feedback"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.AspectRatio,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(R.string.player_resize_mode_indicator, modeName),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
fun FavoriteFeedbackBadge(
    added: Boolean?,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    AnimatedVisibility(
        visible = added != null,
        enter = fadeIn(animationSpec = tween(110)),
        exit = fadeOut(animationSpec = tween(220)),
        modifier = modifier,
    ) {
        val isAdded = added ?: return@AnimatedVisibility
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                .border(1.5.dp, extendedColors.focusRing, RoundedCornerShape(999.dp))
                .padding(horizontal = 18.dp, vertical = 10.dp)
                .testTag("player_favorite_feedback"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (isAdded) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(
                    if (isAdded) {
                        R.string.player_favorite_added_feedback
                    } else {
                        R.string.player_favorite_removed_feedback
                    },
                ),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * Aviso compacto no bloqueante mostrado cuando ninguna pista de audio puede decodificarse.
 */
@Composable
fun AudioIncompatibleBadge(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(150)),
        exit = fadeOut(animationSpec = tween(220)),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.90f))
                .border(1.5.dp, extendedColors.liveBadge.copy(alpha = 0.85f), RoundedCornerShape(999.dp))
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("player_audio_incompatible_badge"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.VolumeOff,
                contentDescription = stringResource(R.string.cd_player_audio_incompatible),
                tint = extendedColors.liveBadge,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.player_audio_incompatible),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun BufferingOverlay(
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))
            .border(1.dp, extendedColors.divider, RoundedCornerShape(14.dp))
            .padding(horizontal = 24.dp, vertical = 18.dp)
            .testTag("player_buffering_indicator"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            trackColor = extendedColors.divider,
            strokeWidth = 3.dp,
            modifier = Modifier.size(34.dp),
        )
        Text(
            text = stringResource(R.string.player_buffering),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PlayerErrorOverlay(
    message: String,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    technicalDetails: String? = null,
    canRetry: Boolean = true,
    isLiveChannel: Boolean = false,
    channelTitle: String? = null,
    onNextChannel: (() -> Unit)? = null,
    onChooseAnotherSource: (() -> Unit)? = null,
    showLogToggle: Boolean = false,
    diagnosticLogLines: List<String> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val isTelevision = rememberIsTelevisionDevice()
    val retryFocusRequester = remember { FocusRequester() }
    val nextChannelFocusRequester = remember { FocusRequester() }
    val chooseSourceFocusRequester = remember { FocusRequester() }
    val backFocusRequester = remember { FocusRequester() }
    val viewLogFocusRequester = remember { FocusRequester() }

    val showNextChannel = isLiveChannel && onNextChannel != null
    val showChooseAnotherSource = !isLiveChannel && onChooseAnotherSource != null
    val showRetry = canRetry
    val canShowLog = showLogToggle || diagnosticLogLines.isNotEmpty()
    var showLogPanel by remember(message, technicalDetails) { mutableStateOf(false) }

    BackHandler(enabled = showLogPanel) {
        showLogPanel = false
        runCatching { viewLogFocusRequester.requestFocus() }
    }

    LaunchedEffect(message, channelTitle, showRetry, showChooseAnotherSource, showNextChannel) {
        val initialTarget = when {
            showRetry -> retryFocusRequester
            showChooseAnotherSource -> chooseSourceFocusRequester
            showNextChannel -> nextChannelFocusRequester
            else -> backFocusRequester
        }
        runCatching { initialTarget.requestFocus() }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.90f))
            .tvOverscanSafePadding(isTelevision)
            .padding(24.dp)
            .testTag("player_error_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        val cardShape = RoundedCornerShape(18.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = if (showLogPanel) 920.dp else 700.dp)
                .clip(cardShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.divider, cardShape)
                .padding(horizontal = 28.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = stringResource(R.string.cd_player_error_icon),
                tint = extendedColors.liveBadge,
                modifier = Modifier.size(if (showLogPanel) 30.dp else 40.dp),
            )
            Spacer(modifier = Modifier.height(if (showLogPanel) 8.dp else 14.dp))
            Text(
                text = stringResource(
                    if (isLiveChannel) R.string.player_live_error_title else R.string.player_error_title,
                ),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            if (isLiveChannel && !channelTitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = channelTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("player_error_message"),
            )
            if (!technicalDetails.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .border(1.dp, extendedColors.divider, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.player_error_details_label, technicalDetails),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("player_error_details"),
                    )
                }
            }

            if (canShowLog && showLogPanel) {
                Spacer(modifier = Modifier.height(12.dp))
                TorrentErrorLogPanel(
                    lines = diagnosticLogLines,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 300.dp)
                        .testTag("player_error_log_panel"),
                )
            }

            Spacer(modifier = Modifier.height(18.dp))
            val middleFocusRequester = when {
                showNextChannel -> nextChannelFocusRequester
                showChooseAnotherSource -> chooseSourceFocusRequester
                else -> null
            }
            val actionDownTarget = if (canShowLog) viewLogFocusRequester else FocusRequester.Cancel
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (showRetry) {
                    TvActionButton(
                        label = stringResource(R.string.player_retry),
                        icon = Icons.Filled.Refresh,
                        primary = true,
                        focusRequester = retryFocusRequester,
                        leftRequester = FocusRequester.Cancel,
                        rightRequester = middleFocusRequester ?: backFocusRequester,
                        downRequester = actionDownTarget,
                        onClick = onRetry,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("player_retry_button"),
                    )
                }
                if (showNextChannel) {
                    TvActionButton(
                        label = stringResource(R.string.player_live_next_channel),
                        icon = Icons.Filled.KeyboardArrowUp,
                        primary = !showRetry,
                        focusRequester = nextChannelFocusRequester,
                        leftRequester = if (showRetry) retryFocusRequester else FocusRequester.Cancel,
                        rightRequester = backFocusRequester,
                        downRequester = actionDownTarget,
                        onClick = { onNextChannel?.invoke() },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("player_error_next_channel_button"),
                    )
                } else if (showChooseAnotherSource) {
                    TvActionButton(
                        label = stringResource(R.string.player_choose_another_source),
                        icon = Icons.AutoMirrored.Filled.List,
                        primary = !showRetry,
                        focusRequester = chooseSourceFocusRequester,
                        leftRequester = if (showRetry) retryFocusRequester else FocusRequester.Cancel,
                        rightRequester = backFocusRequester,
                        downRequester = actionDownTarget,
                        onClick = { onChooseAnotherSource?.invoke() },
                        modifier = Modifier
                            .weight(1.25f)
                            .testTag("player_error_choose_source_button"),
                    )
                }
                val backLeftTarget = middleFocusRequester
                    ?: if (showRetry) retryFocusRequester else FocusRequester.Cancel
                TvActionButton(
                    label = stringResource(R.string.player_back),
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    primary = !showRetry && middleFocusRequester == null,
                    focusRequester = backFocusRequester,
                    leftRequester = backLeftTarget,
                    rightRequester = FocusRequester.Cancel,
                    downRequester = actionDownTarget,
                    onClick = onBack,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("player_error_back_button"),
                )
            }

            if (canShowLog) {
                Spacer(modifier = Modifier.height(10.dp))
                val upTarget = when {
                    showRetry -> retryFocusRequester
                    middleFocusRequester != null -> middleFocusRequester
                    else -> backFocusRequester
                }
                TvActionButton(
                    label = stringResource(
                        if (showLogPanel) R.string.player_error_hide_log else R.string.player_error_view_log,
                    ),
                    icon = Icons.Filled.Description,
                    primary = false,
                    focusRequester = viewLogFocusRequester,
                    leftRequester = FocusRequester.Cancel,
                    rightRequester = FocusRequester.Cancel,
                    upRequester = upTarget,
                    downRequester = FocusRequester.Cancel,
                    onClick = { showLogPanel = !showLogPanel },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("player_error_view_log_button"),
                )
            }

            if (isLiveChannel) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.player_live_error_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.mutedText,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun TorrentErrorLogPanel(
    lines: List<String>,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val shape = RoundedCornerShape(12.dp)
    val displayLines = remember(lines) { lines.takeLast(25) }
    val chunks = remember(displayLines) {
        if (displayLines.isEmpty()) {
            emptyList()
        } else {
            displayLines.chunked(5).map { it.joinToString("\n") }
        }
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(Color(0xFF0E1117))
            .border(1.5.dp, extendedColors.divider, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.player_error_log_title, displayLines.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.player_error_log_scroll_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
            )
        }

        if (chunks.isEmpty()) {
            Text(
                text = stringResource(R.string.player_error_log_empty),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                ),
                color = extendedColors.mutedText,
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("player_error_log_list"),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(
                    items = chunks,
                    key = { index, _ -> "log_chunk_$index" },
                ) { index, chunk ->
                    val chunkInteraction = remember { MutableInteractionSource() }
                    val isChunkFocused by chunkInteraction.collectIsFocusedAsState()
                    val chunkShape = RoundedCornerShape(8.dp)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(chunkShape)
                            .background(
                                if (isChunkFocused) {
                                    extendedColors.tabFocusedContainer
                                } else {
                                    Color(0xFF151B23)
                                },
                            )
                            .border(
                                width = if (isChunkFocused) 2.dp else 1.dp,
                                color = if (isChunkFocused) extendedColors.focusRing else extendedColors.divider.copy(alpha = 0.5f),
                                shape = chunkShape,
                            )
                            .focusable(interactionSource = chunkInteraction)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("player_error_log_chunk_$index"),
                    ) {
                        Text(
                            text = chunk,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 16.sp,
                                lineHeight = 22.sp,
                            ),
                            color = Color(0xFFF0F6FC),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvActionButton(
    label: String,
    icon: ImageVector,
    primary: Boolean,
    focusRequester: FocusRequester,
    leftRequester: FocusRequester,
    rightRequester: FocusRequester,
    onClick: () -> Unit,
    upRequester: FocusRequester = FocusRequester.Cancel,
    downRequester: FocusRequester = FocusRequester.Cancel,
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
        primary -> MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
        isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = if (primary) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when {
        isFocused -> extendedColors.focusHalo
        isHovered -> extendedColors.focusRing.copy(alpha = 0.7f)
        primary -> MaterialTheme.colorScheme.primary
        else -> extendedColors.divider
    }
    val borderWidth = if (isFocused) 2.5.dp else 1.dp

    Row(
        modifier = modifier
            .heightIn(min = 52.dp)
            .focusRequester(focusRequester)
            .focusProperties {
                left = leftRequester
                right = rightRequester
                up = upRequester
                down = downRequester
            }
            .clip(shape)
            .background(containerColor)
            .border(borderWidth, borderColor, shape)
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.onPrimary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    size: Dp,
    iconSize: Dp,
    primary: Boolean,
    focusRequester: FocusRequester,
    leftRequester: FocusRequester,
    rightRequester: FocusRequester,
    upRequester: FocusRequester,
    downRequester: FocusRequester,
    onClick: () -> Unit,
    iconTintOverride: Color? = null,
    modifier: Modifier = Modifier,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val containerColor = when {
        primary && isPressed -> MaterialTheme.colorScheme.secondary
        primary && isFocused -> MaterialTheme.colorScheme.primary
        primary -> MaterialTheme.colorScheme.primary.copy(alpha = 0.88f)
        isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
        isFocused -> extendedColors.tabFocusedContainer
        isHovered -> extendedColors.tabHoveredContainer
        else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
    }
    val contentColor = when {
        primary -> MaterialTheme.colorScheme.onPrimary
        iconTintOverride != null -> iconTintOverride
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when {
        isFocused -> extendedColors.focusHalo
        isHovered -> extendedColors.focusRing
        primary -> MaterialTheme.colorScheme.primary
        else -> extendedColors.divider
    }
    val borderWidth = if (isFocused) 2.5.dp else 1.5.dp

    Box(
        modifier = modifier
            .size(size)
            .focusRequester(focusRequester)
            .focusProperties {
                left = leftRequester
                right = rightRequester
                up = upRequester
                down = downRequester
            }
            .clip(CircleShape)
            .background(containerColor)
            .border(borderWidth, borderColor, CircleShape)
            .hoverable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(iconSize),
        )
    }
}
