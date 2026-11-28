package com.example.ui.player

import android.content.Context
import android.view.KeyEvent as AndroidKeyEvent
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import com.example.data.local.AppDatabase
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.MediaRepository
import com.example.data.settings.AppSettings
import com.example.data.settings.SettingsRepository
import com.example.data.torrent.TorrentErrorMapper
import com.example.data.torrent.TorrentSourceParser
import com.example.data.torrent.TorrentStreamState
import com.example.data.torrent.TorrentStreamingSession
import com.example.ui.util.LockLandscapeOrientationEffect
import com.example.ui.util.findActivity
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding
import kotlinx.coroutines.delay

private const val CONTROLS_AUTO_HIDE_MS = 4_000L
private const val PLAYBACK_POLL_INTERVAL_MS = 500L
private const val SEEK_BADGE_DURATION_MS = 900L
private const val RESIZE_BADGE_DURATION_MS = 1_600L
private const val LIVE_ZAP_OVERLAY_DURATION_MS = 3_000L

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    streamUrl: String,
    title: String = stringResource(R.string.player_default_title),
    sessionId: Long = 0L,
    liveChannelId: Long? = null,
    requestHeaders: Map<String, String> = emptyMap(),
    progressKey: String? = null,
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
        sessionId = sessionId,
        initialLiveChannelId = liveChannelId,
        requestHeaders = requestHeaders,
        initialProgressKey = progressKey,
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
    sessionId: Long,
    initialLiveChannelId: Long?,
    requestHeaders: Map<String, String>,
    initialProgressKey: String?,
    initialSettings: AppSettings,
    settingsRepository: SettingsRepository,
    onLiveChannelChanged: (Long) -> Unit,
    onChooseAnotherSource: (() -> Unit)?,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isTelevision = rememberIsTelevisionDevice()
    val viewModel = rememberPlayerViewModel(
        streamUrl = initialStreamUrl,
        title = initialTitle,
        liveChannelId = initialLiveChannelId,
        progressKey = initialProgressKey,
        settingsRepository = settingsRepository,
    )
    LaunchedEffect(sessionId, initialStreamUrl, initialTitle, initialLiveChannelId, initialProgressKey) {
        viewModel.openStream(
            streamUrl = initialStreamUrl,
            title = initialTitle,
            sessionId = sessionId,
            liveChannelId = initialLiveChannelId,
            progressKey = initialProgressKey,
        )
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val genericErrorText = stringResource(R.string.player_error_generic)
    val liveGenericErrorText = stringResource(R.string.player_live_error_generic)

    val rootFocusRequester = remember { FocusRequester() }
    val playPauseFocusRequester = remember { FocusRequester() }

    var controlsVisible by remember(sessionId) { mutableStateOf(false) }
    var interactionTick by remember(sessionId) { mutableIntStateOf(0) }
    var seekFeedbackDelta by remember(sessionId) { mutableStateOf<Int?>(null) }
    var seekFeedbackTick by remember(sessionId) { mutableIntStateOf(0) }
    var resizeFeedbackMode by remember(sessionId) { mutableStateOf<VideoResizeMode?>(null) }
    var resizeFeedbackTick by remember(sessionId) { mutableIntStateOf(0) }
    var zapOverlayVisible by remember(sessionId) { mutableStateOf(initialLiveChannelId != null) }
    var zapOverlayTick by remember(sessionId) { mutableIntStateOf(if (initialLiveChannelId != null) 1 else 0) }
    var lastLoadedStreamUrl by remember(sessionId) { mutableStateOf(initialStreamUrl) }

    val isTorrentSource = remember(initialStreamUrl, initialLiveChannelId) {
        initialLiveChannelId == null && TorrentSourceParser.isTorrentSource(initialStreamUrl)
    }
    var torrentRetryTick by remember(sessionId) { mutableIntStateOf(0) }
    var torrentMediaAttached by remember(sessionId, torrentRetryTick) { mutableStateOf(false) }

    // Sesión perezosa de libtorrent4j: solo existe cuando la fuente es un magnet o .torrent.
    val torrentSession = remember(sessionId, torrentRetryTick, isTorrentSource) {
        if (isTorrentSource) {
            TorrentStreamingSession(
                context = context.applicationContext,
                sessionToken = "${sessionId}_$torrentRetryTick",
                userLowMemoryMode = initialSettings.lowMemoryMode,
            )
        } else {
            null
        }
    }
    val torrentState by if (torrentSession != null) {
        torrentSession.state.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf<TorrentStreamState>(TorrentStreamState.Idle) }
    }

    LaunchedEffect(torrentSession, initialStreamUrl) {
        torrentSession?.start(initialStreamUrl)
    }

    // Una sola instancia de ExoPlayer por sesión: las cabeceras HTTP se aplican solo al MediaSource de este stream.
    val exoPlayer = remember(sessionId) {
        ExoPlayerFactory.createLowMemoryPlayer(
            context = context,
            settings = initialSettings,
        ).apply {
            if (!isTorrentSource) {
                if (initialLiveChannelId == null && requestHeaders.isNotEmpty()) {
                    setMediaSource(
                        ExoPlayerFactory.buildHttpMediaSource(
                            context = context,
                            streamUrl = initialStreamUrl,
                            requestHeaders = requestHeaders,
                        ),
                    )
                } else {
                    setMediaItem(ExoPlayerFactory.buildMediaItem(initialStreamUrl))
                }
                playWhenReady = initialLiveChannelId != null
                prepare()
            }
        }
    }

    // Vincular TorrentDataSource al ExoPlayer existente apenas el buffer inicial del torrent esté listo.
    LaunchedEffect(torrentState, torrentSession, torrentRetryTick) {
        val currentTorrentState = torrentState
        when (currentTorrentState) {
            is TorrentStreamState.ReadyToPlay -> {
                if (!torrentMediaAttached) {
                    torrentMediaAttached = true
                    val mediaSource = ExoPlayerFactory.buildTorrentMediaSource(
                        pieceAccess = currentTorrentState.pieceAccess,
                        onWaitingForPiecesChanged = { waiting ->
                            torrentSession?.onDataSourceWaitingChanged(waiting)
                        },
                    )
                    exoPlayer.stop()
                    exoPlayer.setMediaSource(mediaSource)
                    exoPlayer.prepare()
                    exoPlayer.playWhenReady = false
                    viewModel.onTorrentReadyToPlay(
                        fileName = currentTorrentState.fileName,
                        canonicalProgressKey = currentTorrentState.canonicalProgressKey,
                    )
                }
            }

            is TorrentStreamState.Error -> {
                viewModel.onPlayerError(currentTorrentState.message)
                controlsVisible = false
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
                exoPlayer.stop()
                exoPlayer.setMediaItem(ExoPlayerFactory.buildMediaItem(uiState.streamUrl))
                exoPlayer.prepare()
                exoPlayer.playWhenReady = true
            }
        } else if (!uiState.isLiveChannel && !isTorrentSource && uiState.streamUrl != lastLoadedStreamUrl) {
            resizeFeedbackMode = null
            lastLoadedStreamUrl = uiState.streamUrl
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

    fun persistCurrentProgress(force: Boolean) {
        if (viewModel.uiState.value.isLiveChannel) return
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val dur = exoPlayer.duration.takeIf { it > 0L } ?: uiState.durationMs
        viewModel.saveProgress(positionMs = pos, durationMs = dur, force = force)
    }

    fun saveAndExitTo(action: () -> Unit) {
        persistCurrentProgress(force = true)
        exoPlayer.stop()
        torrentSession?.stopAndCleanup()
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

    // Listener del motor ExoPlayer
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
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
                if (playbackState == Player.STATE_READY && !viewModel.uiState.value.isLiveChannel) {
                    val pendingSeek = viewModel.uiState.value.pendingSeekPositionMs
                    if (pendingSeek != null) {
                        val clamped = PlayerViewModel.clampSeekPosition(pendingSeek, duration)
                        exoPlayer.seekTo(clamped)
                        viewModel.consumePendingSeek()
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
                val detail = ExoPlayerFactory.mapPlaybackErrorToSpanish(
                    error = error,
                    isLiveChannel = isLive,
                    fallbackMessage = fallback,
                )
                viewModel.onPlayerError(detail)
                controlsVisible = false
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            persistCurrentProgress(force = true)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
            torrentSession?.stopAndCleanup()
        }
    }

    // Garantizar limpieza del motor torrent cuando cambia la instancia (p. ej. reintento o salida)
    DisposableEffect(torrentSession) {
        onDispose {
            if (torrentSession != null) {
                exoPlayer.stop()
                torrentSession.stopAndCleanup()
            }
        }
    }

    // Inicia reproducción una vez resuelta la consulta inicial en Room (o inmediato en vivo)
    LaunchedEffect(uiState.shouldStartPlayback, uiState.pendingSeekPositionMs, uiState.errorMessage, torrentMediaAttached) {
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

    // Gestión de ciclo de vida de la Activity (pausa en ON_PAUSE; detiene sesión torrent en ON_STOP)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exoPlayer, torrentSession) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    persistCurrentProgress(force = true)
                    exoPlayer.pause()
                    torrentSession?.pause()
                }

                Lifecycle.Event.ON_STOP -> {
                    persistCurrentProgress(force = true)
                    exoPlayer.pause()
                    if (torrentSession != null) {
                        exoPlayer.stop()
                        torrentSession.stopAndCleanup()
                    }
                }

                Lifecycle.Event.ON_RESUME -> {
                    torrentSession?.resume()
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
        (
            torrentState is TorrentStreamState.CheckingResources ||
                torrentState is TorrentStreamState.SearchingPeers ||
                torrentState is TorrentStreamState.AwaitingFileSelection ||
                torrentState is TorrentStreamState.Buffering ||
                (torrentState is TorrentStreamState.Idle && !torrentMediaAttached)
            )
    val isBlockingOverlay =
        uiState.isShowingResumePrompt || uiState.errorMessage != null || isTorrentPrePlaybackOverlay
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
            // Indicador de carga mientras hace buffering sin modal bloqueante
            val readyTorrentState = torrentState as? TorrentStreamState.ReadyToPlay
            if (!isBlockingOverlay) {
                if (readyTorrentState != null && readyTorrentState.isBufferingMore) {
                    TorrentSeekingOverlay(
                        peers = readyTorrentState.peers,
                        downloadRateBytesPerSec = readyTorrentState.downloadRateBytesPerSec,
                        modifier = Modifier.align(Alignment.Center),
                    )
                } else if (uiState.isBuffering) {
                    BufferingOverlay(
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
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
        }

        val readyTorrentState = torrentState as? TorrentStreamState.ReadyToPlay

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
            torrentTelemetryText = readyTorrentState?.let { ready ->
                stringResource(
                    R.string.torrent_hud_telemetry,
                    ready.peers,
                    TorrentErrorMapper.formatSpeedBytesPerSec(ready.downloadRateBytesPerSec),
                )
            },
        )

        // Overlays de estado y selector de archivo del motor de torrents (antes de iniciar video)
        if (isTorrentPrePlaybackOverlay) {
            when (val currentTorrent = torrentState) {
                TorrentStreamState.Idle,
                TorrentStreamState.CheckingResources,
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

                is TorrentStreamState.SearchingPeers -> {
                    TorrentStatusOverlay(
                        statusLabel = stringResource(R.string.torrent_status_searching_peers),
                        title = currentTorrent.displayName ?: uiState.title,
                        peers = currentTorrent.peers,
                        downloadRateBytesPerSec = currentTorrent.downloadRateBytesPerSec,
                        bufferProgressPercent = null,
                        onCancel = { saveAndExit() },
                    )
                }

                is TorrentStreamState.AwaitingFileSelection -> {
                    TorrentFileSelectionOverlay(
                        torrentName = currentTorrent.torrentName,
                        candidates = currentTorrent.candidates,
                        onSelectFile = { chosen ->
                            torrentSession?.selectVideoFile(chosen.index)
                        },
                        onCancel = { saveAndExit() },
                    )
                }

                is TorrentStreamState.Buffering -> {
                    TorrentStatusOverlay(
                        statusLabel = stringResource(
                            if (currentTorrent.isSeeking) {
                                R.string.torrent_status_seeking_pieces
                            } else {
                                R.string.torrent_status_downloading_to_play
                            },
                        ),
                        title = currentTorrent.fileName,
                        peers = currentTorrent.peers,
                        downloadRateBytesPerSec = currentTorrent.downloadRateBytesPerSec,
                        bufferProgressPercent = currentTorrent.bufferProgressPercent,
                        onCancel = { saveAndExit() },
                    )
                }

                is TorrentStreamState.ReadyToPlay,
                is TorrentStreamState.Error,
                -> Unit
            }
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

        // Overlay de error recuperable (en vivo permite reintentar o cambiar de canal; en VOD permite elegir otra fuente)
        val errorMessage = uiState.errorMessage
        if (errorMessage != null) {
            PlayerErrorOverlay(
                message = errorMessage,
                isLiveChannel = uiState.isLiveChannel,
                channelTitle = if (uiState.isLiveChannel) uiState.title else null,
                onRetry = {
                    viewModel.clearError()
                    if (isTorrentSource) {
                        exoPlayer.stop()
                        torrentSession?.stopAndCleanup()
                        torrentMediaAttached = false
                        torrentRetryTick++
                    } else {
                        exoPlayer.stop()
                        if (!uiState.isLiveChannel && requestHeaders.isNotEmpty()) {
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
                        exoPlayer.playWhenReady = true
                        exoPlayer.play()
                    }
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
    streamUrl: String,
    title: String,
    liveChannelId: Long?,
    progressKey: String?,
    settingsRepository: SettingsRepository,
): PlayerViewModel {
    val appContext = LocalContext.current.applicationContext
    val factory = remember(appContext, settingsRepository) {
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
            persistenceScope = cineTvApp?.applicationScope,
        )
    }
    return viewModel(
        key = "cinetv_active_player",
        factory = factory,
    )
}

private fun resolveSettingsRepository(appContext: Context): SettingsRepository {
    val cineTvApp = appContext as? CineTvApplication
    return cineTvApp?.settingsRepository ?: SettingsRepository.create(appContext)
}
