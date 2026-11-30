package com.example.ui.player

import android.content.Context
import android.view.KeyEvent as AndroidKeyEvent
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.example.CineTvApplication
import com.example.R
import com.example.data.diagnostics.BreadcrumbLogger
import com.example.data.local.AppDatabase
import com.example.data.player.DeviceVideoCapabilitiesProvider
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.MediaRepository
import com.example.data.settings.AppSettings
import com.example.data.settings.SettingsRepository
import com.example.data.torrent.TorrentEngine
import com.example.data.torrent.TorrentEngineState
import com.example.data.torrent.TorrentEngineStatus
import com.example.data.torrent.TorrentErrorMapper
import com.example.data.torrent.TorrentErrorType
import com.example.data.torrent.TorrentPlaybackCoordinator
import com.example.data.torrent.TorrentSourceParser
import com.example.data.torrent.TorrentStartConfig
import com.example.ui.util.LockLandscapeOrientationEffect
import com.example.ui.util.findActivity
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay

private const val CONTROLS_AUTO_HIDE_MS = 4_000L
private const val PLAYBACK_POLL_INTERVAL_MS = 500L
private const val SEEK_BADGE_DURATION_MS = 900L
private const val RESIZE_BADGE_DURATION_MS = 1_600L
private const val LIVE_ZAP_OVERLAY_DURATION_MS = 3_000L
private const val MAX_DECODER_FALLBACK_ATTEMPTS = 2
private val NEXT_PLAYER_ATTEMPT_ID = AtomicLong(1L)

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    streamUrl: String,
    title: String = stringResource(R.string.player_default_title),
    subtitle: String? = null,
    sessionId: Long = 0L,
    liveChannelId: Long? = null,
    requestHeaders: Map<String, String> = emptyMap(),
    progressKey: String? = null,
    torrentFileIdx: Int? = null,
    torrentEngineOverride: TorrentEngine? = null,
    onLiveChannelChanged: (Long) -> Unit = {},
    onChooseAnotherSource: (() -> Unit)? = null,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Fuerza horizontal (ambas direcciones) al entrar al reproductor y restaura la orientación previa al salir
    LockLandscapeOrientationEffect()

    val context = LocalContext.current
    val settingsRepository = remember(context.applicationContext) {
        resolveSettingsRepository(context.applicationContext)
    }

    // Carga la instantánea de ajustes desde DataStore una sola vez por sesión de reproducción
    // para que el LoadControl y las preferencias iniciales de pistas se apliquen al ExoPlayer.
    val initialSettings by produceState<AppSettings?>(
        initialValue = null,
        key1 = sessionId,
    ) {
        value = runCatching {
            settingsRepository.getCurrentSettings()
        }.getOrDefault(AppSettings())
    }

    val resolvedSettings = initialSettings
    if (resolvedSettings == null) {
        BackHandler { onExit() }
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black)
                .testTag("player_screen"),
            contentAlignment = Alignment.Center,
        ) {
            BufferingOverlay()
        }
        return
    }

    PlayerSessionScreen(
        initialStreamUrl = streamUrl,
        initialTitle = title,
        initialSubtitle = subtitle,
        sessionId = sessionId,
        initialLiveChannelId = liveChannelId,
        requestHeaders = requestHeaders,
        initialProgressKey = progressKey,
        torrentFileIdx = torrentFileIdx,
        torrentEngineOverride = torrentEngineOverride,
        initialSettings = resolvedSettings,
        settingsRepository = settingsRepository,
        onLiveChannelChanged = onLiveChannelChanged,
        onChooseAnotherSource = onChooseAnotherSource,
        onExit = onExit,
        modifier = modifier,
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun PlayerSessionScreen(
    initialStreamUrl: String,
    initialTitle: String,
    initialSubtitle: String?,
    sessionId: Long,
    initialLiveChannelId: Long?,
    requestHeaders: Map<String, String>,
    initialProgressKey: String?,
    torrentFileIdx: Int?,
    torrentEngineOverride: TorrentEngine?,
    initialSettings: AppSettings,
    settingsRepository: SettingsRepository,
    onLiveChannelChanged: (Long) -> Unit,
    onChooseAnotherSource: (() -> Unit)?,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val isTelevision = rememberIsTelevisionDevice()

    val isTorrentSource = remember(initialStreamUrl, initialLiveChannelId) {
        initialLiveChannelId == null && TorrentSourceParser.isTorrentSource(initialStreamUrl)
    }
    var torrentRetryTick by remember(sessionId) { mutableIntStateOf(0) }
    val activeAttemptId = remember(sessionId, torrentRetryTick) {
        NEXT_PLAYER_ATTEMPT_ID.getAndIncrement()
    }

    LaunchedEffect(activeAttemptId) {
        BreadcrumbLogger.log(
            "attempt_started",
            "attemptId=$activeAttemptId isTorrent=$isTorrentSource isLive=${initialLiveChannelId != null}",
        )
    }

    val viewModel = rememberPlayerViewModel(
        attemptId = activeAttemptId,
        streamUrl = initialStreamUrl,
        title = initialTitle,
        subtitle = initialSubtitle,
        liveChannelId = initialLiveChannelId,
        progressKey = initialProgressKey,
        settingsRepository = settingsRepository,
    )
    LaunchedEffect(
        activeAttemptId,
        sessionId,
        initialStreamUrl,
        initialTitle,
        initialSubtitle,
        initialLiveChannelId,
        initialProgressKey,
    ) {
        viewModel.openStream(
            streamUrl = initialStreamUrl,
            title = initialTitle,
            sessionId = sessionId,
            liveChannelId = initialLiveChannelId,
            progressKey = initialProgressKey,
            subtitle = initialSubtitle,
            attemptId = activeAttemptId,
        )
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val genericErrorText = stringResource(R.string.player_error_generic)
    val liveGenericErrorText = stringResource(R.string.player_live_error_generic)

    val rootFocusRequester = remember { FocusRequester() }
    val playPauseFocusRequester = remember { FocusRequester() }

    var controlsVisible by remember(sessionId, torrentRetryTick) { mutableStateOf(false) }
    var interactionTick by remember(sessionId) { mutableIntStateOf(0) }
    var seekFeedbackDelta by remember(sessionId) { mutableStateOf<Int?>(null) }
    var seekFeedbackTick by remember(sessionId) { mutableIntStateOf(0) }
    var resizeFeedbackMode by remember(sessionId) { mutableStateOf<VideoResizeMode?>(null) }
    var resizeFeedbackTick by remember(sessionId) { mutableIntStateOf(0) }
    var zapOverlayVisible by remember(sessionId) { mutableStateOf(initialLiveChannelId != null) }
    var zapOverlayTick by remember(sessionId) { mutableIntStateOf(if (initialLiveChannelId != null) 1 else 0) }
    var lastLoadedStreamUrl by remember(sessionId, torrentRetryTick) { mutableStateOf(initialStreamUrl) }

    val torrentStartConfig = remember(initialSettings) {
        TorrentStartConfig.fromSettings(initialSettings)
    }
    var decoderFallbackTick by remember(sessionId, torrentRetryTick) { mutableIntStateOf(0) }
    var excludedVideoDecoders by remember(sessionId, torrentRetryTick) { mutableStateOf<Set<String>>(emptySet()) }
    var isTryingFallbackDecoder by remember(sessionId, torrentRetryTick) { mutableStateOf(false) }
    var fallbackResumePositionMs by remember(sessionId, torrentRetryTick) { mutableLongStateOf(0L) }
    var torrentMediaAttached by remember(sessionId, torrentRetryTick, decoderFallbackTick) { mutableStateOf(false) }
    var showTorrentWifiOnlyDialog by remember(sessionId, torrentRetryTick) { mutableStateOf(false) }

    val videoDiagnosticsListener = remember(sessionId, torrentRetryTick) {
        VideoDiagnosticsListener(
            labelProvider = { viewModel.uiState.value.title },
        )
    }

    // Instancia de ExoPlayer desacoplada del ciclo de vida del torrent para poder cambiar a un
    // decodificador alternativo sin reiniciar ni descartar lo ya descargado del torrent.
    val exoPlayer = remember(sessionId, torrentRetryTick, decoderFallbackTick) {
        ExoPlayerFactory.createLowMemoryPlayer(
            context = context,
            settings = initialSettings,
            videoDiagnosticsListener = videoDiagnosticsListener,
            excludedVideoDecoderNames = excludedVideoDecoders,
        ).apply {
            if (!isTorrentSource) {
                val activeUrl = if (decoderFallbackTick > 0) lastLoadedStreamUrl else initialStreamUrl
                if (initialLiveChannelId == null && requestHeaders.isNotEmpty()) {
                    setMediaSource(
                        ExoPlayerFactory.buildHttpMediaSource(
                            context = context,
                            streamUrl = activeUrl,
                            requestHeaders = requestHeaders,
                        ),
                    )
                } else {
                    setMediaItem(ExoPlayerFactory.buildMediaItem(activeUrl))
                }
                if (decoderFallbackTick > 0 && initialLiveChannelId == null && fallbackResumePositionMs > 0L) {
                    seekTo(fallbackResumePositionMs)
                }
                playWhenReady = initialLiveChannelId != null || decoderFallbackTick > 0
                prepare()
            }
        }
    }

    val audioDiagnosticsListener = remember(sessionId, torrentRetryTick) {
        AudioDiagnosticsListener(
            channelLabelProvider = { viewModel.uiState.value.title },
            onAudioCompatibilityChanged = { incompatible ->
                viewModel.onAudioCompatibilityChanged(incompatible)
            },
        )
    }

    fun persistCurrentProgress(force: Boolean) {
        if (viewModel.uiState.value.isLiveChannel) return
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val dur = exoPlayer.duration.takeIf { it > 0L } ?: uiState.durationMs
        viewModel.saveProgress(positionMs = pos, durationMs = dur, force = force)
    }

    // Motor torrent perezoso detrás de la interfaz TorrentEngine: nunca se crea si no es fuente torrent.
    val torrentInitResult = remember(sessionId, torrentRetryTick, isTorrentSource, torrentEngineOverride) {
        if (!isTorrentSource) {
            null
        } else {
            runCatching {
                val engine = torrentEngineOverride
                    ?: (context.applicationContext as? CineTvApplication)?.torrentEngine
                    ?: throw IllegalStateException("Motor torrent no inicializado")
                TorrentPlaybackCoordinator(
                    engine = engine,
                    scope = coroutineScope,
                    onBackgroundGraceExpired = {
                        persistCurrentProgress(force = true)
                        exoPlayer.stop()
                        onExit()
                    },
                )
            }
        }
    }
    val torrentCoordinator = torrentInitResult?.getOrNull()
    val torrentInitError = torrentInitResult?.exceptionOrNull()
    val torrentState by if (torrentCoordinator != null) {
        torrentCoordinator.state.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(TorrentEngineState()) }
    }

    LaunchedEffect(torrentInitError) {
        if (torrentInitError != null) {
            controlsVisible = false
            val (type, message) = TorrentErrorMapper.mapThrowable(torrentInitError)
            val errorInfo = PlaybackErrorMapper.fromTorrentError(
                type = type,
                message = message,
            )
            BreadcrumbLogger.log("torrent_init_error", errorInfo.technicalDetails)
            viewModel.onPlayerError(errorInfo)
        }
    }

    LaunchedEffect(torrentCoordinator, initialStreamUrl, torrentFileIdx, torrentStartConfig) {
        torrentCoordinator?.start(
            magnet = initialStreamUrl,
            fileIdx = torrentFileIdx,
            config = torrentStartConfig,
        )
    }

    // Vincular TorrentDataSource al ExoPlayer activo apenas el buffer inicial del torrent esté listo
    // (también se reutiliza automáticamente al cambiar a un decodificador de respaldo sin reiniciar el torrent).
    LaunchedEffect(torrentState, torrentCoordinator, torrentRetryTick, decoderFallbackTick) {
        when (torrentState.status) {
            TorrentEngineStatus.READY -> {
                val pieceAccess = torrentState.playableSource
                if (!torrentMediaAttached && pieceAccess != null) {
                    torrentMediaAttached = true
                    val selectedExt = torrentState.selectedFileName
                        ?.substringAfterLast('.', "")
                        ?.takeIf { it.isNotBlank() }
                    val mediaSource = ExoPlayerFactory.buildTorrentMediaSource(
                        pieceAccess = pieceAccess,
                        onWaitingForPiecesChanged = { waiting ->
                            torrentCoordinator?.onPlaybackBufferingChanged(waiting)
                        },
                    )
                    exoPlayer.stop()
                    audioDiagnosticsListener.resetForNewStream()
                    videoDiagnosticsListener.resetForNewStream(containerExtensionHint = selectedExt)
                    exoPlayer.setMediaSource(mediaSource)
                    if (decoderFallbackTick > 0 && fallbackResumePositionMs > 0L) {
                        exoPlayer.seekTo(fallbackResumePositionMs)
                    }
                    exoPlayer.prepare()
                    if (decoderFallbackTick > 0) {
                        exoPlayer.playWhenReady = true
                        exoPlayer.play()
                    } else {
                        exoPlayer.playWhenReady = false
                        viewModel.onTorrentReadyToPlay(
                            fileName = torrentState.selectedFileName ?: uiState.title,
                            canonicalProgressKey = torrentState.canonicalProgressKey.orEmpty(),
                        )
                    }
                }
            }

            TorrentEngineStatus.ERROR -> {
                controlsVisible = false
                isTryingFallbackDecoder = false
                if (torrentState.errorType == TorrentErrorType.WIFI_ONLY_BLOCKED) {
                    showTorrentWifiOnlyDialog = true
                } else {
                    val selectedExt = torrentState.selectedFileName
                        ?.substringAfterLast('.', "")
                        ?.takeIf { it.isNotBlank() }
                    val errorInfo = PlaybackErrorMapper.fromTorrentError(
                        type = torrentState.errorType,
                        message = torrentState.errorMessage ?: genericErrorText,
                        containerExtensionHint = selectedExt,
                        peers = torrentState.peers,
                        pieceLengthBytes = torrentState.pieceLengthBytes.takeIf { it > 0 },
                        downloadSpeedBytesPerSec = torrentState.downloadSpeedBytesPerSec.takeIf { it > 0L },
                    )
                    BreadcrumbLogger.log("torrent_playback_error", errorInfo.technicalDetails)
                    viewModel.onPlayerError(errorInfo)
                }
            }

            else -> Unit
        }
    }

    // Al cambiar de canal en vivo (zapping) o de contenido (p. ej. siguiente episodio), reemplazar MediaItem
    // sobre el mismo ExoPlayer y ocultar silenciosamente cualquier indicador previo de relación de aspecto.
    LaunchedEffect(uiState.channelSwitchTick, uiState.streamUrl, uiState.liveChannelId) {
        if (uiState.isLiveChannel && uiState.channelSwitchTick > 0) {
            uiState.liveChannelId?.let(onLiveChannelChanged)
            zapOverlayVisible = true
            zapOverlayTick++
            if (uiState.streamUrl != lastLoadedStreamUrl) {
                resizeFeedbackMode = null
                lastLoadedStreamUrl = uiState.streamUrl
                audioDiagnosticsListener.resetForNewStream()
                videoDiagnosticsListener.resetForNewStream()
                exoPlayer.stop()
                exoPlayer.setMediaItem(ExoPlayerFactory.buildMediaItem(uiState.streamUrl))
                exoPlayer.prepare()
                exoPlayer.playWhenReady = true
            }
        } else if (!uiState.isLiveChannel && !isTorrentSource && uiState.streamUrl != lastLoadedStreamUrl) {
            resizeFeedbackMode = null
            lastLoadedStreamUrl = uiState.streamUrl
            audioDiagnosticsListener.resetForNewStream()
            videoDiagnosticsListener.resetForNewStream()
            exoPlayer.stop()
            if (requestHeaders.isNotEmpty()) {
                exoPlayer.setMediaSource(
                    ExoPlayerFactory.buildHttpMediaSource(
                        context = context,
                        streamUrl = uiState.streamUrl,
                        requestHeaders = requestHeaders,
                    ),
                )
            } else {
                exoPlayer.setMediaItem(ExoPlayerFactory.buildMediaItem(uiState.streamUrl))
            }
            exoPlayer.prepare()
            exoPlayer.playWhenReady = uiState.shouldStartPlayback
        }
    }

    // Modo pantalla completa inmersivo (oculta barras de estado y navegación)
    DisposableEffect(context) {
        val window = context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.apply {
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    fun saveAndExitTo(action: () -> Unit) {
        persistCurrentProgress(force = true)
        exoPlayer.stop()
        torrentCoordinator?.stop()
        action()
    }

    fun saveAndExit() {
        saveAndExitTo(onExit)
    }

    fun triggerControlsVisible() {
        controlsVisible = true
        interactionTick++
    }

    fun performZap(next: Boolean) {
        if (!viewModel.uiState.value.isLiveChannel) return
        controlsVisible = false
        viewModel.zapChannel(next = next)
    }

    fun performRelativeSeek(deltaMs: Long) {
        if (viewModel.uiState.value.isLiveChannel) return
        val duration = exoPlayer.duration.takeIf { it > 0L } ?: uiState.durationMs
        val target = PlayerViewModel.clampSeekPosition(
            targetMs = exoPlayer.currentPosition + deltaMs,
            durationMs = duration,
        )
        exoPlayer.seekTo(target)
        viewModel.updatePlaybackSnapshot(
            isPlaying = exoPlayer.isPlaying,
            isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING,
            positionMs = target,
            durationMs = duration,
            bufferedPositionMs = exoPlayer.bufferedPosition,
        )
        seekFeedbackDelta = (deltaMs / 1_000L).toInt()
        seekFeedbackTick++
        triggerControlsVisible()
    }

    fun togglePlayPause() {
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
            persistCurrentProgress(force = true)
        } else {
            if (!viewModel.uiState.value.isLiveChannel && exoPlayer.playbackState == Player.STATE_ENDED) {
                exoPlayer.seekTo(0L)
            }
            exoPlayer.play()
        }
        triggerControlsVisible()
    }

    // Garantizar limpieza del motor torrent cuando cambia la instancia (reintento o salida).
    // Declarado ANTES de DisposableEffect(exoPlayer) para que al salir de la pantalla Compose libere
    // primero ExoPlayer (cierra TorrentDataSource) y luego detenga el motor torrent.
    DisposableEffect(torrentCoordinator) {
        onDispose {
            torrentCoordinator?.stop()
        }
    }

    // Listener del motor ExoPlayer (desacoplado de torrentCoordinator para permitir cambio de decodificador)
    DisposableEffect(exoPlayer) {
        var loggedFirstTorrentFrame = false
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                isTryingFallbackDecoder = false
                if (isTorrentSource && !loggedFirstTorrentFrame) {
                    loggedFirstTorrentFrame = true
                    BreadcrumbLogger.log("first_video_frame_rendered")
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                viewModel.updatePlaybackSnapshot(
                    isPlaying = isPlaying,
                    isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING,
                    positionMs = exoPlayer.currentPosition,
                    durationMs = exoPlayer.duration.coerceAtLeast(0L),
                    bufferedPositionMs = exoPlayer.bufferedPosition,
                )
                if (!isPlaying && exoPlayer.playbackState == Player.STATE_READY) {
                    persistCurrentProgress(force = true)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val duration = exoPlayer.duration.coerceAtLeast(0L)
                if (playbackState == Player.STATE_READY) {
                    isTryingFallbackDecoder = false
                    if (!viewModel.uiState.value.isLiveChannel) {
                        val pendingSeek = viewModel.uiState.value.pendingSeekPositionMs
                        if (pendingSeek != null) {
                            val clamped = PlayerViewModel.clampSeekPosition(pendingSeek, duration)
                            exoPlayer.seekTo(clamped)
                            viewModel.consumePendingSeek()
                        }
                    }
                }
                if (playbackState == Player.STATE_ENDED) {
                    viewModel.onPlaybackEnded()
                    if (!viewModel.uiState.value.isLiveChannel) {
                        controlsVisible = true
                    }
                } else {
                    viewModel.updatePlaybackSnapshot(
                        isPlaying = exoPlayer.isPlaying,
                        isBuffering = playbackState == Player.STATE_BUFFERING,
                        positionMs = exoPlayer.currentPosition,
                        durationMs = duration,
                        bufferedPositionMs = exoPlayer.bufferedPosition,
                    )
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val isLive = viewModel.uiState.value.isLiveChannel
                val fallback = if (isLive) liveGenericErrorText else genericErrorText
                val snap = videoDiagnosticsListener.snapshot()
                val errorInfo = PlaybackErrorMapper.map(
                    error = error,
                    diagnostics = snap,
                    isLiveChannel = isLive,
                    isTorrent = isTorrentSource,
                    fallbackMessage = fallback,
                )

                val failingDecoder = errorInfo.failingDecoderName
                val is4kStream = snap.videoWidth >= 3000 || snap.videoHeight >= 1800
                val is10BitStream = snap.bitDepth >= 10 ||
                    snap.videoCodecs?.lowercase()?.let {
                        it.startsWith("hvc1.2") || it.startsWith("hev1.2")
                    } == true
                val shouldTryFallback = errorInfo.canTryFallbackDecoder &&
                    failingDecoder != null &&
                    excludedVideoDecoders.size < MAX_DECODER_FALLBACK_ATTEMPTS &&
                    excludedVideoDecoders.none { it.equals(failingDecoder, ignoreCase = true) } &&
                    DeviceVideoCapabilitiesProvider.hasViableAlternativeVideoDecoder(
                        mimeType = snap.videoMimeType,
                        excludedDecoderNames = excludedVideoDecoders + failingDecoder,
                        is4k = is4kStream,
                        is10Bit = is10BitStream,
                    )

                if (shouldTryFallback) {
                    val resumePos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    fallbackResumePositionMs = resumePos
                    val nextExcluded = excludedVideoDecoders + failingDecoder
                    excludedVideoDecoders = nextExcluded
                    isTryingFallbackDecoder = true
                    BreadcrumbLogger.log(
                        "video_decoder_runtime_fallback",
                        "failed=$failingDecoder attempt=${nextExcluded.size} code=${errorInfo.errorCodeName ?: "unknown"}",
                    )
                    decoderFallbackTick++
                    return
                }

                isTryingFallbackDecoder = false
                if (errorInfo.isVideoDecoderFailure) {
                    DeviceVideoCapabilitiesProvider.recordRuntimeVideoFailure(
                        mimeType = snap.videoMimeType,
                        is10Bit = snap.bitDepth >= 10,
                        width = snap.videoWidth,
                        height = snap.videoHeight,
                    )
                }
                BreadcrumbLogger.log(
                    "playback_error",
                    errorInfo.technicalDetails ?: errorInfo.errorCodeName,
                )
                if (isTorrentSource) {
                    exoPlayer.stop()
                    torrentCoordinator?.stop()
                }
                viewModel.onPlayerError(errorInfo)
                controlsVisible = false
            }
        }
        exoPlayer.addListener(listener)
        exoPlayer.addAnalyticsListener(audioDiagnosticsListener)
        exoPlayer.addAnalyticsListener(videoDiagnosticsListener)
        onDispose {
            persistCurrentProgress(force = true)
            exoPlayer.removeAnalyticsListener(videoDiagnosticsListener)
            exoPlayer.removeAnalyticsListener(audioDiagnosticsListener)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Inicia reproducción una vez resuelta la consulta inicial en Room (o inmediato en vivo)
    LaunchedEffect(
        exoPlayer,
        uiState.shouldStartPlayback,
        uiState.pendingSeekPositionMs,
        uiState.errorMessage,
        torrentMediaAttached,
    ) {
        if (isTorrentSource && !torrentMediaAttached) {
            return@LaunchedEffect
        }
        if (uiState.shouldStartPlayback && uiState.errorMessage == null) {
            val pendingSeek = uiState.pendingSeekPositionMs
            if (!uiState.isLiveChannel && pendingSeek != null && exoPlayer.playbackState != Player.STATE_IDLE) {
                val duration = exoPlayer.duration.takeIf { it > 0L } ?: uiState.durationMs
                val clamped = PlayerViewModel.clampSeekPosition(pendingSeek, duration)
                exoPlayer.seekTo(clamped)
                if (duration > 0L) {
                    viewModel.consumePendingSeek()
                }
            }
            exoPlayer.playWhenReady = true
            exoPlayer.play()
        } else if (uiState.isShowingResumePrompt) {
            exoPlayer.playWhenReady = false
            exoPlayer.pause()
        }
    }

    // Gestión de ciclo de vida de la Activity:
    // - ON_PAUSE: pausa ExoPlayer e inicia el periodo de gracia de 15 s en segundo plano para torrents.
    // - ON_RESUME: cancela el periodo de gracia y reanuda la sesión torrent.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exoPlayer, torrentCoordinator) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    persistCurrentProgress(force = true)
                    exoPlayer.pause()
                    torrentCoordinator?.onEnterBackground()
                }

                Lifecycle.Event.ON_STOP -> {
                    persistCurrentProgress(force = true)
                    exoPlayer.pause()
                }

                Lifecycle.Event.ON_RESUME -> {
                    torrentCoordinator?.onReturnForeground()
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Sondeo ligero cada 500 ms para la barra de tiempo VOD y autoguardado en Room cada 10 s
    LaunchedEffect(exoPlayer, uiState.isLiveChannel) {
        var elapsedActiveMs = 0L
        while (true) {
            delay(PLAYBACK_POLL_INTERVAL_MS)
            val isPlayingNow = exoPlayer.isPlaying
            val positionNow = exoPlayer.currentPosition.coerceAtLeast(0L)
            val durationNow = exoPlayer.duration.coerceAtLeast(0L)
            val bufferedNow = exoPlayer.bufferedPosition.coerceAtLeast(0L)

            viewModel.updatePlaybackSnapshot(
                isPlaying = isPlayingNow,
                isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING,
                positionMs = positionNow,
                durationMs = durationNow,
                bufferedPositionMs = bufferedNow,
            )

            if (!uiState.isLiveChannel && isPlayingNow) {
                elapsedActiveMs += PLAYBACK_POLL_INTERVAL_MS
                if (elapsedActiveMs >= PlayerViewModel.AUTOSAVE_INTERVAL_MS) {
                    elapsedActiveMs = 0L
                    viewModel.saveProgress(
                        positionMs = positionNow,
                        durationMs = durationNow,
                        force = false,
                    )
                }
            }
        }
    }

    // Ocultar automáticamente los controles tras 4 s si está reproduciendo
    val isTorrentPrePlaybackOverlay = isTorrentSource &&
        uiState.errorMessage == null &&
        !showTorrentWifiOnlyDialog &&
        (
            torrentState.status == TorrentEngineStatus.CHECKING_RESOURCES ||
                torrentState.status == TorrentEngineStatus.CONNECTING ||
                torrentState.status == TorrentEngineStatus.DOWNLOADING_METADATA ||
                torrentState.status == TorrentEngineStatus.BUFFERING ||
                (torrentState.status == TorrentEngineStatus.IDLE && !torrentMediaAttached)
            )
    val isBlockingOverlay =
        uiState.isShowingResumePrompt ||
            uiState.errorMessage != null ||
            showTorrentWifiOnlyDialog ||
            isTorrentPrePlaybackOverlay
    LaunchedEffect(controlsVisible, interactionTick, uiState.isPlaying, isBlockingOverlay) {
        if (controlsVisible && uiState.isPlaying && !isBlockingOverlay) {
            delay(CONTROLS_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }

    // Ocultar automáticamente el banner de zapping en vivo tras ~3 s
    LaunchedEffect(zapOverlayTick) {
        if (zapOverlayVisible && zapOverlayTick > 0) {
            delay(LIVE_ZAP_OVERLAY_DURATION_MS)
            zapOverlayVisible = false
        }
    }

    // Devolver foco D-Pad al contenedor principal cuando el HUD y los modales están ocultos
    LaunchedEffect(controlsVisible, isBlockingOverlay) {
        if (!controlsVisible && !isBlockingOverlay) {
            rootFocusRequester.requestFocus()
        }
    }

    // Ocultar píldora temporal de salto (-10 s / +10 s)
    LaunchedEffect(seekFeedbackTick) {
        if (seekFeedbackDelta != null) {
            delay(SEEK_BADGE_DURATION_MS)
            seekFeedbackDelta = null
        }
    }

    // Ocultar indicador temporal del modo de ajuste de pantalla
    LaunchedEffect(resizeFeedbackTick) {
        if (resizeFeedbackMode != null) {
            delay(RESIZE_BADGE_DURATION_MS)
            resizeFeedbackMode = null
        }
    }

    // Botón Atrás: guarda progreso (si VOD) y regresa limpiamente a Home / canal en vivo
    BackHandler {
        saveAndExit()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocusRequester)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) {
                    return@onPreviewKeyEvent false
                }
                val keyCode = keyEvent.nativeKeyEvent.keyCode

                // En TV en vivo, permitir zapping incluso cuando se muestra un error de transmisión
                if (uiState.isLiveChannel) {
                    when (keyCode) {
                        AndroidKeyEvent.KEYCODE_CHANNEL_UP -> {
                            performZap(next = true)
                            return@onPreviewKeyEvent true
                        }

                        AndroidKeyEvent.KEYCODE_CHANNEL_DOWN -> {
                            performZap(next = false)
                            return@onPreviewKeyEvent true
                        }

                        AndroidKeyEvent.KEYCODE_DPAD_UP -> {
                            if (!controlsVisible || uiState.errorMessage != null) {
                                performZap(next = true)
                                return@onPreviewKeyEvent true
                            }
                        }

                        AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (!controlsVisible || uiState.errorMessage != null) {
                                performZap(next = false)
                                return@onPreviewKeyEvent true
                            }
                        }
                    }
                }

                // Mientras el overlay de reanudación o error está visible, dejar que sus botones manejen el D-Pad
                if (isBlockingOverlay) {
                    return@onPreviewKeyEvent false
                }

                when (keyCode) {
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        togglePlayPause()
                        true
                    }

                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> {
                        exoPlayer.play()
                        triggerControlsVisible()
                        true
                    }

                    AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> {
                        exoPlayer.pause()
                        persistCurrentProgress(force = true)
                        triggerControlsVisible()
                        true
                    }

                    AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> {
                        if (!uiState.isLiveChannel) {
                            performRelativeSeek(-PlayerViewModel.SEEK_INCREMENT_MS)
                        }
                        true
                    }

                    AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        if (!uiState.isLiveChannel) {
                            performRelativeSeek(PlayerViewModel.SEEK_INCREMENT_MS)
                        }
                        true
                    }

                    AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                    AndroidKeyEvent.KEYCODE_ENTER,
                    AndroidKeyEvent.KEYCODE_NUMPAD_ENTER,
                    AndroidKeyEvent.KEYCODE_SPACE,
                    -> {
                        if (!controlsVisible) {
                            if (uiState.isLiveChannel) {
                                triggerControlsVisible()
                            } else {
                                togglePlayPause()
                            }
                            true
                        } else {
                            interactionTick++
                            false
                        }
                    }

                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (!controlsVisible) {
                            if (uiState.isLiveChannel) {
                                triggerControlsVisible()
                            } else {
                                performRelativeSeek(-PlayerViewModel.SEEK_INCREMENT_MS)
                            }
                            true
                        } else {
                            interactionTick++
                            false
                        }
                    }

                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (!controlsVisible) {
                            if (uiState.isLiveChannel) {
                                triggerControlsVisible()
                            } else {
                                performRelativeSeek(PlayerViewModel.SEEK_INCREMENT_MS)
                            }
                            true
                        } else {
                            interactionTick++
                            false
                        }
                    }

                    AndroidKeyEvent.KEYCODE_DPAD_UP,
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN,
                    -> {
                        if (!controlsVisible) {
                            triggerControlsVisible()
                            true
                        } else {
                            interactionTick++
                            false
                        }
                    }

                    else -> false
                }
            }
            .pointerInput(isBlockingOverlay) {
                detectTapGestures {
                    if (!isBlockingOverlay) {
                        if (controlsVisible) {
                            controlsVisible = false
                        } else {
                            triggerControlsVisible()
                        }
                    }
                }
            }
            .testTag("player_screen"),
    ) {
        // Superficie nativa de video SurfaceView (mínima memoria en 1 GB de RAM)
        val media3ResizeMode = uiState.resizeMode.toMedia3ResizeMode()
        AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    player = exoPlayer
                    useController = false
                    keepScreenOn = true
                    resizeMode = media3ResizeMode
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    isFocusable = false
                    isFocusableInTouchMode = false
                    ExoPlayerFactory.applySubtitleStyle(subtitleView, initialSettings.subtitleSize)
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { playerView ->
                if (playerView.player !== exoPlayer) {
                    playerView.player = exoPlayer
                }
                if (playerView.resizeMode != media3ResizeMode) {
                    playerView.resizeMode = media3ResizeMode
                }
                ExoPlayerFactory.applySubtitleStyle(
                    playerView.subtitleView,
                    initialSettings.subtitleSize,
                )
            },
            modifier = Modifier
                .fillMaxSize()
                .testTag("player_video_surface"),
        )

        // Contenedor HUD respetando margen seguro de overscan en TV (el video se mantiene de borde a borde).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .tvOverscanSafePadding(isTelevision)
                .testTag("player_hud_safe_area"),
        ) {
            // Indicador genérico centrado solo cuando no hay descarga de piezas torrent activa
            val isReadyTorrent = torrentState.status == TorrentEngineStatus.READY
            val showCompactTorrentDownloading =
                !isBlockingOverlay && isReadyTorrent && torrentState.isSeekingBuffer
            if (!isBlockingOverlay && !showCompactTorrentDownloading && uiState.isBuffering) {
                BufferingOverlay(
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            // Pila HUD superior derecha compartida (descarga torrent compacta + audio incompatible).
            // Se desplaza debajo de la barra superior cuando los controles están visibles.
            val topRightHudTopPadding by animateDpAsState(
                targetValue = if (controlsVisible && !isBlockingOverlay) 90.dp else 14.dp,
                animationSpec = tween(durationMillis = 160),
                label = "topRightHudTopPadding",
            )
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = topRightHudTopPadding, end = 24.dp)
                    .testTag("player_top_right_hud"),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AnimatedVisibility(
                    visible = showCompactTorrentDownloading,
                    enter = fadeIn(animationSpec = tween(150)),
                    exit = fadeOut(animationSpec = tween(220)),
                ) {
                    TorrentSeekingOverlay(
                        peers = torrentState.peers,
                        downloadRateBytesPerSec = torrentState.downloadSpeedBytesPerSec,
                    )
                }

                // Aviso compacto no bloqueante si ninguna pista de audio puede decodificarse
                AudioIncompatibleBadge(
                    visible = uiState.isAudioIncompatible && !isBlockingOverlay && uiState.errorMessage == null,
                )
            }

            // Banner breve de zapping en vivo (nombre del canal + número en categoría, se oculta tras ~3 s)
            if (uiState.isLiveChannel) {
                LiveChannelZapOverlay(
                    visible = zapOverlayVisible && !controlsVisible && uiState.errorMessage == null,
                    channelName = uiState.title,
                    categoryName = uiState.liveCategoryName,
                    channelNumber = uiState.liveChannelNumber,
                    totalInCategory = uiState.liveCategoryTotal,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .navigationBarsPadding()
                        .padding(start = 28.dp, bottom = 28.dp, end = 28.dp),
                )
            }

            // Indicador rápido de salto (-10 s / +10 s) solo para VOD
            if (!uiState.isLiveChannel) {
                SeekFeedbackBadge(
                    deltaSeconds = seekFeedbackDelta,
                    modifier = Modifier
                        .align(
                            if ((seekFeedbackDelta ?: 0) >= 0) {
                                Alignment.CenterEnd
                            } else {
                                Alignment.CenterStart
                            },
                        )
                        .padding(horizontal = 44.dp),
                )
            }

            // Indicador temporal del modo de escalado ("Modo: Rellenar", etc.)
            ResizeModeFeedbackBadge(
                resizeMode = resizeFeedbackMode,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 84.dp),
            )

            // Píldora breve mientras se intenta un decodificador de video alternativo sin perder el buffer
            AnimatedVisibility(
                visible = isTryingFallbackDecoder && uiState.errorMessage == null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 24.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                    border = BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                    ),
                    shadowElevation = 6.dp,
                    modifier = Modifier.testTag("player_fallback_decoder_badge"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = stringResource(R.string.player_trying_fallback_decoder),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // Controles ligeros en Compose para D-Pad
        TvPlayerControlsOverlay(
            visible = controlsVisible && !isBlockingOverlay,
            uiState = uiState,
            playPauseFocusRequester = playPauseFocusRequester,
            onTogglePlayPause = { togglePlayPause() },
            onSeekBackward = { performRelativeSeek(-PlayerViewModel.SEEK_INCREMENT_MS) },
            onSeekForward = { performRelativeSeek(PlayerViewModel.SEEK_INCREMENT_MS) },
            onCycleResizeMode = {
                val nextMode = viewModel.cycleResizeMode()
                resizeFeedbackMode = nextMode
                resizeFeedbackTick++
                triggerControlsVisible()
            },
            onSeekToPosition = { targetMs ->
                if (!uiState.isLiveChannel) {
                    val duration = exoPlayer.duration.takeIf { it > 0L } ?: uiState.durationMs
                    val clamped = PlayerViewModel.clampSeekPosition(targetMs, duration)
                    exoPlayer.seekTo(clamped)
                    viewModel.updatePlaybackSnapshot(
                        isPlaying = exoPlayer.isPlaying,
                        isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING,
                        positionMs = clamped,
                        durationMs = duration,
                        bufferedPositionMs = exoPlayer.bufferedPosition,
                    )
                }
            },
            onBackClick = { saveAndExit() },
            onUserInteraction = { interactionTick++ },
            onPreviousChannel = if (uiState.isLiveChannel) {
                { performZap(next = false) }
            } else {
                null
            },
            onNextChannel = if (uiState.isLiveChannel) {
                { performZap(next = true) }
            } else {
                null
            },
            torrentTelemetryText = if (torrentState.status == TorrentEngineStatus.READY) {
                stringResource(
                    R.string.torrent_hud_telemetry,
                    torrentState.peers,
                    TorrentErrorMapper.formatSpeedBytesPerSec(torrentState.downloadSpeedBytesPerSec),
                )
            } else {
                null
            },
        )

        // Overlays de estado del motor de torrents (antes de iniciar video)
        if (isTorrentPrePlaybackOverlay) {
            when (torrentState.status) {
                TorrentEngineStatus.IDLE,
                TorrentEngineStatus.CHECKING_RESOURCES,
                -> {
                    TorrentStatusOverlay(
                        statusLabel = stringResource(R.string.torrent_status_checking),
                        title = uiState.title,
                        peers = 0,
                        downloadRateBytesPerSec = 0L,
                        bufferProgressPercent = null,
                        onCancel = { saveAndExit() },
                    )
                }

                TorrentEngineStatus.CONNECTING -> {
                    TorrentStatusOverlay(
                        statusLabel = stringResource(R.string.torrent_status_connecting),
                        title = torrentState.title ?: uiState.title,
                        peers = torrentState.peers,
                        downloadRateBytesPerSec = torrentState.downloadSpeedBytesPerSec,
                        bufferProgressPercent = null,
                        onCancel = { saveAndExit() },
                    )
                }

                TorrentEngineStatus.DOWNLOADING_METADATA -> {
                    TorrentStatusOverlay(
                        statusLabel = stringResource(R.string.torrent_status_metadata),
                        title = torrentState.title ?: uiState.title,
                        peers = torrentState.peers,
                        downloadRateBytesPerSec = torrentState.downloadSpeedBytesPerSec,
                        bufferProgressPercent = null,
                        onCancel = { saveAndExit() },
                    )
                }

                TorrentEngineStatus.BUFFERING -> {
                    TorrentStatusOverlay(
                        statusLabel = stringResource(R.string.torrent_status_downloading_to_play),
                        title = uiState.title.ifBlank { torrentState.selectedFileName.orEmpty() },
                        peers = torrentState.peers,
                        downloadRateBytesPerSec = torrentState.downloadSpeedBytesPerSec,
                        bufferProgressPercent = torrentState.bufferedPercent,
                        onCancel = { saveAndExit() },
                        isSlowDownload = torrentState.isSlowDownloadWarning,
                        onKeepWaiting = { torrentCoordinator?.dismissSlowDownloadWarning() },
                        onChooseAnotherSource = onChooseAnotherSource?.let { chooseAnother ->
                            { saveAndExitTo(chooseAnother) }
                        },
                    )
                }

                TorrentEngineStatus.READY,
                TorrentEngineStatus.ERROR,
                -> Unit
            }
        }

        if (showTorrentWifiOnlyDialog) {
            TorrentWifiOnlyDialog(
                onDismiss = {
                    showTorrentWifiOnlyDialog = false
                    saveAndExit()
                },
            )
        }

        // Overlay de Room: "¿Reanudar desde el minuto X?" (nunca para canales en vivo)
        val resumePosition = uiState.resumePromptPositionMs
        if (!uiState.isLiveChannel && resumePosition != null) {
            ResumePlaybackOverlay(
                savedPositionMs = resumePosition,
                savedDurationMs = uiState.resumePromptDurationMs,
                onResume = {
                    val targetMs = viewModel.confirmResume()
                    val duration = exoPlayer.duration.takeIf { it > 0L } ?: uiState.durationMs
                    val clamped = PlayerViewModel.clampSeekPosition(targetMs, duration)
                    exoPlayer.seekTo(clamped)
                    if (duration > 0L) {
                        viewModel.consumePendingSeek()
                    }
                    exoPlayer.playWhenReady = true
                    exoPlayer.play()
                    triggerControlsVisible()
                },
                onStartFromBeginning = {
                    viewModel.startFromBeginning()
                    exoPlayer.seekTo(0L)
                    viewModel.consumePendingSeek()
                    exoPlayer.playWhenReady = true
                    exoPlayer.play()
                    triggerControlsVisible()
                },
            )
        }

        // Overlay de error recuperable con detalles técnicos sanitizados y foco adaptativo
        val errorMessage = uiState.errorMessage
        if (errorMessage != null) {
            PlayerErrorOverlay(
                message = errorMessage,
                technicalDetails = uiState.errorInfo?.technicalDetails,
                canRetry = uiState.errorInfo?.canRetry ?: true,
                isLiveChannel = uiState.isLiveChannel,
                channelTitle = if (uiState.isLiveChannel) uiState.title else null,
                onRetry = {
                    BreadcrumbLogger.log("playback_retry_requested", "attemptId=$activeAttemptId")
                    exoPlayer.stop()
                    torrentCoordinator?.stop()
                    audioDiagnosticsListener.resetForNewStream()
                    videoDiagnosticsListener.resetForNewStream()
                    torrentMediaAttached = false
                    showTorrentWifiOnlyDialog = false
                    viewModel.clearError()
                    torrentRetryTick++
                },
                onNextChannel = if (uiState.isLiveChannel) {
                    { performZap(next = true) }
                } else {
                    null
                },
                onChooseAnotherSource = onChooseAnotherSource?.let { chooseAnother ->
                    { saveAndExitTo(chooseAnother) }
                },
                onBack = { saveAndExit() },
            )
        }
    }
}

@Composable
private fun rememberPlayerViewModel(
    attemptId: Long,
    streamUrl: String,
    title: String,
    subtitle: String?,
    liveChannelId: Long?,
    progressKey: String?,
    settingsRepository: SettingsRepository,
): PlayerViewModel {
    val appContext = LocalContext.current.applicationContext
    val factory = remember(appContext, settingsRepository, attemptId) {
        val cineTvApp = appContext as? CineTvApplication
        val database = cineTvApp?.database ?: AppDatabase.getInstance(appContext)
        val repository = cineTvApp?.mediaRepository ?: MediaRepository(
            favoriteDao = database.favoriteDao(),
            playbackProgressDao = database.playbackProgressDao(),
        )
        val liveTvRepository = cineTvApp?.liveTvRepository ?: LiveTvRepository(
            database = database,
            iptvListDao = database.iptvListDao(),
            channelDao = database.channelDao(),
        )
        PlayerViewModel.provideFactory(
            streamUrl = streamUrl,
            title = title,
            mediaRepository = repository,
            settingsRepository = settingsRepository,
            liveTvRepository = liveTvRepository,
            initialLiveChannelId = liveChannelId,
            initialProgressKey = progressKey,
            initialSubtitle = subtitle,
            initialAttemptId = attemptId,
            persistenceScope = cineTvApp?.applicationScope,
        )
    }
    return viewModel(
        key = "cinetv_player_$attemptId",
        factory = factory,
    )
}

private fun resolveSettingsRepository(appContext: Context): SettingsRepository {
    val cineTvApp = appContext as? CineTvApplication
    return cineTvApp?.settingsRepository ?: SettingsRepository.create(appContext)
}
