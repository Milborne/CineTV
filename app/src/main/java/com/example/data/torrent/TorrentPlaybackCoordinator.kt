package com.example.data.torrent

import android.util.Log
import com.example.data.diagnostics.BreadcrumbLogger
import com.example.data.diagnostics.TorrentDiagnosticsLog
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Máquina de estados y detector de estancamiento para streaming de torrents sobre [TorrentEngine]:
 *
 * - **Estados explícitos ([TorrentPlaybackPhase])**: `CONNECTING_DHT`, `FETCHING_METADATA`,
 *   `SEARCHING_PEERS`, `BUFFERING`, `PLAYING`, `STALLED`, `NETWORK_LOST`, `ERROR`.
 * - **Ventana de gracia de 60 s con `peers=0` (o sin metadatos)**: muestra estado
 *   `SEARCHING_PEERS` con cuenta regresiva (`60..0 s`) y ejecuta `forceReannounce()` cada 15 s.
 *   Nunca falla con `DOWNLOAD_STALLED` durante esta ventana.
 * - **Caída a 0 pares o velocidad ~0 a mitad de reproducción (`PLAYING`)**: marca
 *   `isMidPlaybackBuffering = true` para pausar el reproductor con indicador de rebuffering,
 *   re-anuncia cada 15 s y reanuda automáticamente cuando vuelven los datos. Solo agota tras ~90 s
 *   de progreso cero.
 * - **Reinicio silencioso automático (1 intento)**: antes de mostrar la pantalla de error por
 *   estancamiento/timeout, ejecuta un reinicio limpio completo (`engine.restart(...)`) conservando
 *   piezas ya descargadas.
 * - **Pérdida de red (`isNetworkLost`)**: pausa temporizadores de estancamiento, muestra
 *   `NETWORK_LOST` ("Sin conexión") en lugar de `DOWNLOAD_STALLED`, y al recuperar la red
 *   re-anuncia y reanuda automáticamente.
 * - **Causas reales de error**: clasifica `NO_PEERS`, `METADATA_TIMEOUT`, `TRACKERS_FAILED`,
 *   `NETWORK_LOST`, `LOW_MEMORY` o `DOWNLOAD_STALLED` según el estado real observado.
 */
class TorrentPlaybackCoordinator(
    private val engine: TorrentEngine,
    private val scope: CoroutineScope,
    private val onBackgroundGraceExpired: () -> Unit = {},
) {
    private val _state = MutableStateFlow(TorrentEngineState())
    val state: StateFlow<TorrentEngineState> = _state.asStateFlow()

    private var engineCollectJob: Job? = null
    private var watchdogJob: Job? = null
    private var backgroundGraceJob: Job? = null

    private var lastMagnet: String = ""
    private var lastFileIdx: Int? = null
    private var lastConfig: TorrentStartConfig = TorrentStartConfig()
    private var activeDeleteOnExit: Boolean = true
    private var activeBackgroundGraceMs: Long = TorrentStartConfig.DEFAULT_BACKGROUND_GRACE_MS
    private var sessionToken: Long = 0L
    private var hasStarted: Boolean = false
    private var timedOut: Boolean = false
    private var stopped: Boolean = false

    // Estado interno de la máquina de estados (evaluado por ticks de delay para soportar tests virtuales)
    private var currentWatchdogPhase: TorrentWatchdogPhase = TorrentWatchdogPhase.IDLE
    private var currentPlaybackPhase: TorrentPlaybackPhase = TorrentPlaybackPhase.IDLE
    private var metadataReceived: Boolean = false
    private var metadataElapsedMs: Long = 0L
    private var initialPeersGraceElapsedMs: Long = 0L
    private var bufferingStallElapsedMs: Long = 0L
    private var midPlaybackStallElapsedMs: Long = 0L
    private var reannounceElapsedMs: Long = 0L
    private var slowDownloadElapsedMs: Long = 0L
    private var everSawPeersInAttempt: Boolean = false
    private var everSawProgressInAttempt: Boolean = false
    private var lastDownloadedBytes: Long = 0L
    private var lastWireDownloadedBytes: Long = 0L
    private var lastCompletedPiecesCount: Int = 0
    private var lastBufferedPercent: Int = 0
    private var slowDownloadDismissed: Boolean = false
    private var slowDownloadWarningActive: Boolean = false
    private var autoRestartAttempted: Boolean = false
    private var isPlayerWaitingForPieces: Boolean = false
    private var midPlaybackBufferingActive: Boolean = false
    private var wasNetworkLost: Boolean = false

    fun start(
        magnet: String,
        fileIdx: Int? = null,
        config: TorrentStartConfig = TorrentStartConfig(),
    ) {
        lastMagnet = magnet
        lastFileIdx = fileIdx
        lastConfig = config
        autoRestartAttempted = false
        launchSession(
            magnet = magnet,
            fileIdx = fileIdx,
            config = config,
            useCleanRestart = false,
        )
    }

    /**
     * Reinicio limpio explícito (botón "Reintentar"): elimina el handle anterior, re-añade el
     * torrent con todos los trackers, fuerza re-anuncio + DHT y reinicia toda la máquina de estados.
     */
    fun retryClean(
        magnet: String = lastMagnet,
        fileIdx: Int? = lastFileIdx,
        config: TorrentStartConfig = lastConfig,
    ) {
        if (magnet.isBlank()) return
        lastMagnet = magnet
        lastFileIdx = fileIdx
        lastConfig = config
        autoRestartAttempted = false
        TorrentDiagnosticsLog.logEvent("COORD", "manual_clean_retry")
        launchSession(
            magnet = magnet,
            fileIdx = fileIdx,
            config = config,
            useCleanRestart = true,
        )
    }

    private fun launchSession(
        magnet: String,
        fileIdx: Int?,
        config: TorrentStartConfig,
        useCleanRestart: Boolean,
    ) {
        cancelTimers()
        engineCollectJob?.cancel()
        engineCollectJob = null

        val currentToken = ++sessionToken
        activeDeleteOnExit = config.deleteOnExit
        activeBackgroundGraceMs = config.backgroundGraceMs.coerceAtLeast(0L)
        hasStarted = true
        timedOut = false
        stopped = false

        resetAttemptState()
        transitionWatchdogPhase(TorrentWatchdogPhase.METADATA)
        transitionPlaybackPhase(TorrentPlaybackPhase.CONNECTING_DHT, "session_start")

        val metadataTimeoutMs = config.metadataTimeoutMs.coerceAtLeast(1_000L)
        val peersGraceWindowMs = config.peersGraceWindowMs.coerceAtLeast(1_000L)
        val reannounceIntervalMs = config.reannounceIntervalMs.coerceAtLeast(1_000L)
        val bufferingStallTimeoutMs = config.bufferingStallTimeoutMs.coerceAtLeast(1_000L)
        val midPlaybackStallTimeoutMs = config.midPlaybackStallTimeoutMs.coerceAtLeast(1_000L)
        val slowThresholdBytesPerSec = config.slowDownloadThresholdBytesPerSec.coerceAtLeast(1L)
        val slowPromptDelayMs = config.slowDownloadPromptDelayMs.coerceAtLeast(1_000L)

        _state.value = TorrentEngineState(
            status = TorrentEngineStatus.CHECKING_RESOURCES,
            phase = TorrentPlaybackPhase.CONNECTING_DHT,
            watchdogPhase = TorrentWatchdogPhase.METADATA,
            searchGraceRemainingSec = ceil(peersGraceWindowMs / 1000.0).toInt(),
            autoRestartAttempted = autoRestartAttempted,
        )

        engineCollectJob = scope.launch {
            engine.state.collect { engineState ->
                if (stopped || timedOut || sessionToken != currentToken) return@collect
                handleEngineStateUpdate(
                    engineState = engineState,
                    peersGraceWindowMs = peersGraceWindowMs,
                    slowThresholdBytesPerSec = slowThresholdBytesPerSec,
                )
            }
        }

        watchdogJob = scope.launch {
            while (!stopped && !timedOut && sessionToken == currentToken) {
                delay(WATCHDOG_TICK_MS)
                if (stopped || timedOut || sessionToken != currentToken) return@launch

                val currentLocal = _state.value
                val currentEngineState = runCatching { engine.state.value }.getOrDefault(currentLocal)
                if (currentLocal.status == TorrentEngineStatus.ERROR ||
                    currentEngineState.status == TorrentEngineStatus.ERROR
                ) {
                    return@launch
                }

                // 1. Pérdida de red: mostrar "Sin conexión" y congelar todos los temporizadores de stall.
                val networkLost = currentLocal.isNetworkLost || currentEngineState.isNetworkLost
                if (networkLost) {
                    wasNetworkLost = true
                    transitionPlaybackPhase(TorrentPlaybackPhase.NETWORK_LOST, "connectivity_lost")
                    val shouldPauseMidPlayback = currentLocal.status == TorrentEngineStatus.READY
                    if (shouldPauseMidPlayback) {
                        midPlaybackBufferingActive = true
                    }
                    _state.value = currentLocal.copy(
                        phase = TorrentPlaybackPhase.NETWORK_LOST,
                        isNetworkLost = true,
                        isMidPlaybackBuffering = midPlaybackBufferingActive,
                    )
                    continue
                } else if (wasNetworkLost) {
                    wasNetworkLost = false
                    reannounceElapsedMs = 0L
                    TorrentDiagnosticsLog.logNetworkEvent("coordinator_resuming_after_network_loss")
                    safeEngineCall("forceReannounce") { engine.forceReannounce() }
                }

                when (currentWatchdogPhase) {
                    TorrentWatchdogPhase.METADATA -> {
                        tickMetadataPhase(
                            currentLocal = currentLocal,
                            metadataTimeoutMs = metadataTimeoutMs,
                            peersGraceWindowMs = peersGraceWindowMs,
                            reannounceIntervalMs = reannounceIntervalMs,
                        )
                    }

                    TorrentWatchdogPhase.BUFFERING -> {
                        tickBufferingPhase(
                            currentLocal = currentLocal,
                            peersGraceWindowMs = peersGraceWindowMs,
                            bufferingStallTimeoutMs = bufferingStallTimeoutMs,
                            reannounceIntervalMs = reannounceIntervalMs,
                            slowThresholdBytesPerSec = slowThresholdBytesPerSec,
                            slowPromptDelayMs = slowPromptDelayMs,
                        )
                    }

                    TorrentWatchdogPhase.READY -> {
                        tickPlayingPhase(
                            currentLocal = currentLocal,
                            midPlaybackStallTimeoutMs = midPlaybackStallTimeoutMs,
                            reannounceIntervalMs = reannounceIntervalMs,
                        )
                    }

                    TorrentWatchdogPhase.IDLE -> return@launch
                }
            }
        }

        try {
            if (useCleanRestart) {
                engine.restart(
                    magnet = magnet,
                    fileIdx = fileIdx,
                    config = config,
                )
            } else {
                engine.start(
                    magnet = magnet,
                    fileIdx = fileIdx,
                    config = config,
                )
            }
        } catch (error: Throwable) {
            runCatching {
                Log.e(LOG_TAG, "Fallo sincrónico al iniciar TorrentEngine (${error::class.java.simpleName})")
            }
            if (stopped || sessionToken != currentToken) return
            cancelTimers()
            engineCollectJob?.cancel()
            engineCollectJob = null
            hasStarted = false
            safeEngineCall("stop") { engine.stop(deleteData = activeDeleteOnExit) }
            val (type, message) = TorrentErrorMapper.mapThrowable(error)
            _state.value = TorrentEngineState(
                status = TorrentEngineStatus.ERROR,
                phase = TorrentPlaybackPhase.ERROR,
                watchdogPhase = TorrentWatchdogPhase.IDLE,
                playableSource = null,
                errorType = type,
                errorMessage = message,
            )
        }
    }

    private fun tickMetadataPhase(
        currentLocal: TorrentEngineState,
        metadataTimeoutMs: Long,
        peersGraceWindowMs: Long,
        reannounceIntervalMs: Long,
    ) {
        val peers = currentLocal.peers
        if (peers > 0) {
            everSawPeersInAttempt = true
        }
        metadataElapsedMs += WATCHDOG_TICK_MS
        if (peers == 0) {
            initialPeersGraceElapsedMs += WATCHDOG_TICK_MS
        }

        val effectiveCountdownWindowMs = if (peers == 0) peersGraceWindowMs else metadataTimeoutMs
        val elapsedForCountdown = if (peers == 0) initialPeersGraceElapsedMs else metadataElapsedMs
        val remainingSec = ceil((effectiveCountdownWindowMs - elapsedForCountdown).coerceAtLeast(0L) / 1000.0).toInt()

        val nextPhase = when {
            peers > 0 -> TorrentPlaybackPhase.FETCHING_METADATA
            currentLocal.dhtNodes > 0 || currentLocal.trackersWorking > 0 -> TorrentPlaybackPhase.SEARCHING_PEERS
            initialPeersGraceElapsedMs >= CONNECTING_DHT_DISPLAY_MS -> TorrentPlaybackPhase.SEARCHING_PEERS
            else -> TorrentPlaybackPhase.CONNECTING_DHT
        }
        transitionPlaybackPhase(
            nextPhase,
            "peers=$peers dht=${currentLocal.dhtNodes} trk=${currentLocal.trackersWorking}/${currentLocal.trackersTotal}",
        )

        // Re-anuncio periódico cada 15 s mientras faltan pares o metadatos.
        reannounceElapsedMs += WATCHDOG_TICK_MS
        if (reannounceElapsedMs >= reannounceIntervalMs) {
            reannounceElapsedMs = 0L
            safeEngineCall("forceReannounce") { engine.forceReannounce() }
        }

        _state.value = currentLocal.copy(
            phase = nextPhase,
            searchGraceRemainingSec = remainingSec,
            autoRestartAttempted = autoRestartAttempted,
        )

        // Si llevamos toda la ventana de gracia (60 s) con 0 pares, o se agotó metadataTimeoutMs:
        val peersZeroGraceExpired = !everSawPeersInAttempt && initialPeersGraceElapsedMs >= peersGraceWindowMs
        val metadataExpired = metadataElapsedMs >= metadataTimeoutMs
        if (peersZeroGraceExpired || metadataExpired) {
            val reason = if (peersZeroGraceExpired) {
                "peers=0 for ${initialPeersGraceElapsedMs / 1000}s (dht=${currentLocal.dhtNodes} trk=${currentLocal.trackersWorking}/${currentLocal.trackersTotal})"
            } else {
                "metadata_missing for ${metadataElapsedMs / 1000}s (peers=$peers dht=${currentLocal.dhtNodes})"
            }
            val cause = classifyRealCause(
                state = currentLocal,
                metadataWasReceived = false,
                everSawPeers = everSawPeersInAttempt,
                everSawProgress = false,
            )
            handleStallOrTimeout(cause = cause, reason = reason)
        }
    }

    private fun tickBufferingPhase(
        currentLocal: TorrentEngineState,
        peersGraceWindowMs: Long,
        bufferingStallTimeoutMs: Long,
        reannounceIntervalMs: Long,
        slowThresholdBytesPerSec: Long,
        slowPromptDelayMs: Long,
    ) {
        val peers = currentLocal.peers
        val speed = currentLocal.downloadSpeedBytesPerSec
        if (peers > 0) {
            everSawPeersInAttempt = true
        }

        // Ventana de gracia de 60 s mientras peers == 0 y aún no hubo progreso inicial:
        // NO contar stall ni fallar con DOWNLOAD_STALLED durante estos 60 s.
        if (peers == 0 && !everSawProgressInAttempt && initialPeersGraceElapsedMs < peersGraceWindowMs) {
            initialPeersGraceElapsedMs += WATCHDOG_TICK_MS
            reannounceElapsedMs += WATCHDOG_TICK_MS
            if (reannounceElapsedMs >= reannounceIntervalMs) {
                reannounceElapsedMs = 0L
                safeEngineCall("forceReannounce") { engine.forceReannounce() }
            }
            val remainingSec = ceil((peersGraceWindowMs - initialPeersGraceElapsedMs).coerceAtLeast(0L) / 1000.0).toInt()
            transitionPlaybackPhase(
                TorrentPlaybackPhase.SEARCHING_PEERS,
                "buffering_grace peers=0 rem=${remainingSec}s dht=${currentLocal.dhtNodes}",
            )
            _state.value = currentLocal.copy(
                phase = TorrentPlaybackPhase.SEARCHING_PEERS,
                searchGraceRemainingSec = remainingSec,
                autoRestartAttempted = autoRestartAttempted,
            )
            return
        }

        if (speed >= MIN_ACTIVE_DOWNLOAD_SPEED_BPS && peers > 0) {
            everSawProgressInAttempt = true
            bufferingStallElapsedMs = 0L
            reannounceElapsedMs = 0L
            transitionPlaybackPhase(TorrentPlaybackPhase.BUFFERING, "active_download")
        } else {
            bufferingStallElapsedMs += WATCHDOG_TICK_MS
            reannounceElapsedMs += WATCHDOG_TICK_MS
            if (reannounceElapsedMs >= reannounceIntervalMs) {
                reannounceElapsedMs = 0L
                safeEngineCall("forceReannounce") { engine.forceReannounce() }
            }
            val phaseNow = when {
                peers == 0 && bufferingStallElapsedMs < STALLED_VISUAL_DELAY_MS -> TorrentPlaybackPhase.SEARCHING_PEERS
                bufferingStallElapsedMs >= STALLED_VISUAL_DELAY_MS -> TorrentPlaybackPhase.STALLED
                else -> TorrentPlaybackPhase.BUFFERING
            }
            transitionPlaybackPhase(phaseNow, "buffering_zero_progress=${bufferingStallElapsedMs / 1000}s peers=$peers")
        }

        if (bufferingStallElapsedMs >= bufferingStallTimeoutMs) {
            val cause = classifyRealCause(
                state = currentLocal,
                metadataWasReceived = true,
                everSawPeers = everSawPeersInAttempt,
                everSawProgress = everSawProgressInAttempt,
            )
            val reason = "buffering_zero_progress=${bufferingStallElapsedMs / 1000}s peers=$peers speed=$speed dht=${currentLocal.dhtNodes}"
            handleStallOrTimeout(cause = cause, reason = reason)
            return
        }

        val hasActivityOrPeers = everSawProgressInAttempt || everSawPeersInAttempt || peers > 0 || speed > 0L
        if (speed >= slowThresholdBytesPerSec) {
            slowDownloadElapsedMs = 0L
            if (slowDownloadWarningActive) {
                slowDownloadWarningActive = false
            }
        } else if (hasActivityOrPeers && !slowDownloadDismissed) {
            slowDownloadElapsedMs += WATCHDOG_TICK_MS
            if (slowDownloadElapsedMs >= slowPromptDelayMs && !slowDownloadWarningActive) {
                slowDownloadWarningActive = true
                BreadcrumbLogger.log(
                    "torrent_slow_download_prompt",
                    "speedBps=$speed peers=$peers",
                )
            }
        }

        _state.value = currentLocal.copy(
            phase = currentPlaybackPhase,
            searchGraceRemainingSec = 0,
            isSlowDownloadWarning = slowDownloadWarningActive && !slowDownloadDismissed,
            autoRestartAttempted = autoRestartAttempted,
        )
    }

    private fun tickPlayingPhase(
        currentLocal: TorrentEngineState,
        midPlaybackStallTimeoutMs: Long,
        reannounceIntervalMs: Long,
    ) {
        // Si el archivo ya se descargó al 100%, 0 pares y 0 B/s es completamente normal.
        if (currentLocal.progressPercent >= 100) {
            if (midPlaybackBufferingActive) {
                midPlaybackBufferingActive = false
                midPlaybackStallElapsedMs = 0L
                transitionPlaybackPhase(TorrentPlaybackPhase.PLAYING, "file_complete")
                _state.value = currentLocal.copy(
                    phase = TorrentPlaybackPhase.PLAYING,
                    isMidPlaybackBuffering = false,
                )
            }
            return
        }

        val peers = currentLocal.peers
        val speed = currentLocal.downloadSpeedBytesPerSec
        val hasActiveTransfer = peers > 0 && speed >= MIN_ACTIVE_DOWNLOAD_SPEED_BPS
        val needsDataRecovery = peers == 0 || (speed < MIN_ACTIVE_DOWNLOAD_SPEED_BPS && isPlayerWaitingForPieces)

        if (hasActiveTransfer) {
            val wasBuffering = midPlaybackBufferingActive
            midPlaybackStallElapsedMs = 0L
            reannounceElapsedMs = 0L
            midPlaybackBufferingActive = false
            transitionPlaybackPhase(
                TorrentPlaybackPhase.PLAYING,
                if (wasBuffering) "mid_playback_recovered peers=$peers speed=$speed" else "",
            )
            if (wasBuffering) {
                TorrentDiagnosticsLog.logStallDecision(
                    decision = "resume_playback",
                    reason = "data_returned peers=$peers speed=$speed",
                )
                _state.value = currentLocal.copy(
                    phase = TorrentPlaybackPhase.PLAYING,
                    isMidPlaybackBuffering = false,
                    autoRestartAttempted = autoRestartAttempted,
                )
            }
            return
        }

        if (needsDataRecovery) {
            midPlaybackStallElapsedMs += WATCHDOG_TICK_MS
            reannounceElapsedMs += WATCHDOG_TICK_MS
            if (reannounceElapsedMs >= reannounceIntervalMs) {
                reannounceElapsedMs = 0L
                safeEngineCall("forceReannounce") { engine.forceReannounce() }
            }

            if (!midPlaybackBufferingActive && midPlaybackStallElapsedMs >= MID_PLAYBACK_PAUSE_DEBOUNCE_MS) {
                midPlaybackBufferingActive = true
                TorrentDiagnosticsLog.logStallDecision(
                    decision = "pause_for_rebuffering",
                    reason = "mid_playback_drop peers=$peers speed=$speed waiting=$isPlayerWaitingForPieces",
                )
            }

            val nextPhase = if (midPlaybackStallElapsedMs >= STALLED_VISUAL_DELAY_MS) {
                TorrentPlaybackPhase.STALLED
            } else {
                TorrentPlaybackPhase.BUFFERING
            }
            transitionPlaybackPhase(
                nextPhase,
                "mid_playback_stall=${midPlaybackStallElapsedMs / 1000}s peers=$peers speed=$speed",
            )

            _state.value = currentLocal.copy(
                phase = nextPhase,
                isMidPlaybackBuffering = midPlaybackBufferingActive,
                autoRestartAttempted = autoRestartAttempted,
            )

            if (midPlaybackStallElapsedMs >= midPlaybackStallTimeoutMs) {
                val cause = classifyRealCause(
                    state = currentLocal,
                    metadataWasReceived = true,
                    everSawPeers = true,
                    everSawProgress = true,
                )
                val reason = "mid_playback_zero_progress=${midPlaybackStallElapsedMs / 1000}s peers=$peers speed=$speed dht=${currentLocal.dhtNodes}"
                handleStallOrTimeout(cause = cause, reason = reason)
            }
        } else if (midPlaybackStallElapsedMs > 0L) {
            // El reproductor tiene buffer suficiente y todavía hay pares conectados.
            midPlaybackStallElapsedMs = 0L
            midPlaybackBufferingActive = false
            transitionPlaybackPhase(TorrentPlaybackPhase.PLAYING, "playback_healthy")
            _state.value = currentLocal.copy(
                phase = TorrentPlaybackPhase.PLAYING,
                isMidPlaybackBuffering = false,
            )
        }
    }

    private fun handleStallOrTimeout(
        cause: TorrentErrorType,
        reason: String,
    ) {
        if (lastConfig.autoRestartBeforeError && !autoRestartAttempted && lastMagnet.isNotBlank()) {
            autoRestartAttempted = true
            TorrentDiagnosticsLog.logStallDecision(
                decision = "auto_silent_restart",
                reason = "$reason (candidate_cause=${cause.name})",
            )
            BreadcrumbLogger.log("torrent_auto_silent_restart", "cause=${cause.name}")
            launchSession(
                magnet = lastMagnet,
                fileIdx = lastFileIdx,
                config = lastConfig,
                useCleanRestart = true,
            )
            return
        }

        TorrentDiagnosticsLog.logStallDecision(
            decision = "fail_with_${cause.name}",
            reason = "$reason autoRestartAttempted=$autoRestartAttempted",
        )
        triggerWatchdogFailure(cause)
    }

    fun dismissSlowDownloadWarning() {
        slowDownloadDismissed = true
        slowDownloadWarningActive = false
        if (_state.value.isSlowDownloadWarning) {
            BreadcrumbLogger.log("torrent_slow_download_dismissed")
            _state.value = _state.value.copy(isSlowDownloadWarning = false)
        }
    }

    fun onEnterBackground() {
        if (!hasStarted || stopped || timedOut) return
        val currentToken = sessionToken
        safeEngineCall("pause") { engine.pause() }
        backgroundGraceJob?.cancel()
        backgroundGraceJob = scope.launch {
            delay(activeBackgroundGraceMs)
            if (!stopped && sessionToken == currentToken) {
                TorrentDiagnosticsLog.logPlayerClosed("background_grace_expired")
                stop()
                onBackgroundGraceExpired()
            }
        }
    }

    fun onReturnForeground() {
        backgroundGraceJob?.cancel()
        backgroundGraceJob = null
        if (hasStarted && !stopped && !timedOut) {
            safeEngineCall("resume") { engine.resume() }
        }
    }

    fun onPlaybackBufferingChanged(isWaitingForPieces: Boolean) {
        isPlayerWaitingForPieces = isWaitingForPieces
        if (stopped || timedOut) return
        safeEngineCall("onPlaybackBufferingChanged") {
            engine.onPlaybackBufferingChanged(isWaitingForPieces)
        }
    }

    fun stop(deleteDataOverride: Boolean? = null) {
        val wasAlreadyStopped = stopped && !hasStarted && !timedOut
        if (wasAlreadyStopped) return
        val shouldDelete = deleteDataOverride ?: activeDeleteOnExit
        sessionToken++
        stopped = true
        timedOut = false
        hasStarted = false
        cancelTimers()
        engineCollectJob?.cancel()
        engineCollectJob = null
        resetAttemptState()
        safeEngineCall("stop") { engine.stop(deleteData = shouldDelete) }
        _state.value = TorrentEngineState()
    }

    private fun handleEngineStateUpdate(
        engineState: TorrentEngineState,
        peersGraceWindowMs: Long,
        slowThresholdBytesPerSec: Long,
    ) {
        if (engineState.isNetworkLost) {
            wasNetworkLost = true
            transitionPlaybackPhase(TorrentPlaybackPhase.NETWORK_LOST, "engine_reported_network_lost")
            val pausePlaying = engineState.status == TorrentEngineStatus.READY
            if (pausePlaying) midPlaybackBufferingActive = true
            _state.value = engineState.copy(
                phase = TorrentPlaybackPhase.NETWORK_LOST,
                watchdogPhase = currentWatchdogPhase,
                isNetworkLost = true,
                isMidPlaybackBuffering = midPlaybackBufferingActive,
                autoRestartAttempted = autoRestartAttempted,
            )
            return
        }

        when (engineState.status) {
            TorrentEngineStatus.CHECKING_RESOURCES,
            TorrentEngineStatus.CONNECTING,
            TorrentEngineStatus.DOWNLOADING_METADATA,
            -> {
                if (currentWatchdogPhase != TorrentWatchdogPhase.METADATA) {
                    transitionWatchdogPhase(TorrentWatchdogPhase.METADATA)
                }
                if (engineState.peers > 0) {
                    everSawPeersInAttempt = true
                }
                val nextPhase = when {
                    engineState.peers > 0 -> TorrentPlaybackPhase.FETCHING_METADATA
                    engineState.dhtNodes > 0 || engineState.trackersWorking > 0 -> TorrentPlaybackPhase.SEARCHING_PEERS
                    else -> currentPlaybackPhase.takeIf {
                        it == TorrentPlaybackPhase.SEARCHING_PEERS || it == TorrentPlaybackPhase.CONNECTING_DHT
                    } ?: TorrentPlaybackPhase.CONNECTING_DHT
                }
                transitionPlaybackPhase(nextPhase, "engine_update")
                val remainingSec = ceil(
                    (peersGraceWindowMs - initialPeersGraceElapsedMs).coerceAtLeast(0L) / 1000.0,
                ).toInt()
                _state.value = engineState.copy(
                    phase = nextPhase,
                    watchdogPhase = TorrentWatchdogPhase.METADATA,
                    searchGraceRemainingSec = remainingSec,
                    isSlowDownloadWarning = false,
                    autoRestartAttempted = autoRestartAttempted,
                )
            }

            TorrentEngineStatus.BUFFERING -> {
                metadataReceived = true
                if (currentWatchdogPhase != TorrentWatchdogPhase.BUFFERING) {
                    transitionWatchdogPhase(TorrentWatchdogPhase.BUFFERING)
                    bufferingStallElapsedMs = 0L
                    slowDownloadElapsedMs = 0L
                    slowDownloadDismissed = false
                    slowDownloadWarningActive = false
                    if (engineState.peers > 0) everSawPeersInAttempt = true
                    lastDownloadedBytes = engineState.downloadedBytes
                    lastWireDownloadedBytes = engineState.wireDownloadedBytes
                    lastCompletedPiecesCount = engineState.completedPiecesCount
                    lastBufferedPercent = engineState.bufferedPercent
                    everSawProgressInAttempt = engineState.downloadSpeedBytesPerSec >= MIN_ACTIVE_DOWNLOAD_SPEED_BPS ||
                        (engineState.peers > 0 && engineState.wireDownloadedBytes > 0L)
                } else {
                    if (engineState.peers > 0) everSawPeersInAttempt = true
                    val wireProgressed = engineState.wireDownloadedBytes >= lastWireDownloadedBytes + MIN_WIRE_PROGRESS_DELTA_BYTES
                    val progressed = engineState.downloadedBytes > lastDownloadedBytes ||
                        wireProgressed ||
                        engineState.completedPiecesCount > lastCompletedPiecesCount ||
                        engineState.bufferedPercent > lastBufferedPercent
                    if (progressed) {
                        lastDownloadedBytes = maxOf(lastDownloadedBytes, engineState.downloadedBytes)
                        lastWireDownloadedBytes = maxOf(lastWireDownloadedBytes, engineState.wireDownloadedBytes)
                        lastCompletedPiecesCount = maxOf(lastCompletedPiecesCount, engineState.completedPiecesCount)
                        lastBufferedPercent = maxOf(lastBufferedPercent, engineState.bufferedPercent)
                        everSawProgressInAttempt = true
                        bufferingStallElapsedMs = 0L
                    }
                    if (engineState.downloadSpeedBytesPerSec >= slowThresholdBytesPerSec) {
                        slowDownloadElapsedMs = 0L
                        slowDownloadWarningActive = false
                    }
                }
                val inGrace = engineState.peers == 0 && !everSawProgressInAttempt &&
                    initialPeersGraceElapsedMs < peersGraceWindowMs
                val nextPhase = if (inGrace) {
                    TorrentPlaybackPhase.SEARCHING_PEERS
                } else if (bufferingStallElapsedMs >= STALLED_VISUAL_DELAY_MS) {
                    TorrentPlaybackPhase.STALLED
                } else {
                    TorrentPlaybackPhase.BUFFERING
                }
                transitionPlaybackPhase(nextPhase, "buffering_update")
                val remainingSec = if (inGrace) {
                    ceil((peersGraceWindowMs - initialPeersGraceElapsedMs).coerceAtLeast(0L) / 1000.0).toInt()
                } else {
                    0
                }
                _state.value = engineState.copy(
                    phase = nextPhase,
                    watchdogPhase = TorrentWatchdogPhase.BUFFERING,
                    searchGraceRemainingSec = remainingSec,
                    isSlowDownloadWarning = slowDownloadWarningActive && !slowDownloadDismissed,
                    autoRestartAttempted = autoRestartAttempted,
                )
            }

            TorrentEngineStatus.READY -> {
                metadataReceived = true
                if (currentWatchdogPhase != TorrentWatchdogPhase.READY) {
                    transitionWatchdogPhase(TorrentWatchdogPhase.READY)
                    midPlaybackStallElapsedMs = 0L
                    midPlaybackBufferingActive = false
                    lastDownloadedBytes = engineState.downloadedBytes
                    lastWireDownloadedBytes = engineState.wireDownloadedBytes
                    lastCompletedPiecesCount = engineState.completedPiecesCount
                    transitionPlaybackPhase(TorrentPlaybackPhase.PLAYING, "ready_for_player")
                } else {
                    val wireProgressed = engineState.wireDownloadedBytes >= lastWireDownloadedBytes + MIN_WIRE_PROGRESS_DELTA_BYTES
                    val progressed = engineState.downloadedBytes > lastDownloadedBytes ||
                        wireProgressed ||
                        engineState.completedPiecesCount > lastCompletedPiecesCount ||
                        (engineState.peers > 0 && engineState.downloadSpeedBytesPerSec >= MIN_ACTIVE_DOWNLOAD_SPEED_BPS)
                    if (progressed) {
                        lastDownloadedBytes = maxOf(lastDownloadedBytes, engineState.downloadedBytes)
                        lastWireDownloadedBytes = maxOf(lastWireDownloadedBytes, engineState.wireDownloadedBytes)
                        lastCompletedPiecesCount = maxOf(lastCompletedPiecesCount, engineState.completedPiecesCount)
                        midPlaybackStallElapsedMs = 0L
                        if (midPlaybackBufferingActive) {
                            midPlaybackBufferingActive = false
                            transitionPlaybackPhase(TorrentPlaybackPhase.PLAYING, "mid_playback_progress_resumed")
                        }
                    }
                }
                slowDownloadWarningActive = false
                // IMPORTANTE: NO cancelar watchdogJob en READY para vigilar caídas a 0 pares a mitad de reproducción.
                val effectivePhase = if (midPlaybackBufferingActive) {
                    if (midPlaybackStallElapsedMs >= STALLED_VISUAL_DELAY_MS) {
                        TorrentPlaybackPhase.STALLED
                    } else {
                        TorrentPlaybackPhase.BUFFERING
                    }
                } else {
                    TorrentPlaybackPhase.PLAYING
                }
                _state.value = engineState.copy(
                    phase = effectivePhase,
                    watchdogPhase = TorrentWatchdogPhase.READY,
                    isSlowDownloadWarning = false,
                    isMidPlaybackBuffering = midPlaybackBufferingActive,
                    autoRestartAttempted = autoRestartAttempted,
                )
            }

            TorrentEngineStatus.ERROR -> {
                transitionWatchdogPhase(TorrentWatchdogPhase.IDLE)
                transitionPlaybackPhase(TorrentPlaybackPhase.ERROR, "engine_error=${engineState.errorType?.name}")
                slowDownloadWarningActive = false
                midPlaybackBufferingActive = false
                watchdogJob?.cancel()
                watchdogJob = null
                _state.value = engineState.copy(
                    phase = TorrentPlaybackPhase.ERROR,
                    watchdogPhase = TorrentWatchdogPhase.IDLE,
                    isSlowDownloadWarning = false,
                    isMidPlaybackBuffering = false,
                    autoRestartAttempted = autoRestartAttempted,
                )
            }

            TorrentEngineStatus.IDLE -> {
                _state.value = engineState.copy(
                    phase = currentPlaybackPhase,
                    watchdogPhase = currentWatchdogPhase,
                    isSlowDownloadWarning = false,
                    autoRestartAttempted = autoRestartAttempted,
                )
            }
        }
    }

    private fun triggerWatchdogFailure(errorType: TorrentErrorType) {
        timedOut = true
        slowDownloadWarningActive = false
        midPlaybackBufferingActive = false
        backgroundGraceJob?.cancel()
        backgroundGraceJob = null
        engineCollectJob?.cancel()
        engineCollectJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        transitionPlaybackPhase(TorrentPlaybackPhase.ERROR, "watchdog=${errorType.name}")
        BreadcrumbLogger.log(
            "watchdog_phase_change",
            "phase=ERROR reason=${errorType.name}",
        )
        safeEngineCall("stop") { engine.stop(deleteData = activeDeleteOnExit) }
        _state.value = _state.value.copy(
            status = TorrentEngineStatus.ERROR,
            phase = TorrentPlaybackPhase.ERROR,
            watchdogPhase = TorrentWatchdogPhase.IDLE,
            isSlowDownloadWarning = false,
            isMidPlaybackBuffering = false,
            autoRestartAttempted = autoRestartAttempted,
            playableSource = null,
            errorType = errorType,
            errorMessage = TorrentErrorMapper.messageFor(errorType),
        )
    }

    private fun transitionWatchdogPhase(nextPhase: TorrentWatchdogPhase) {
        if (currentWatchdogPhase == nextPhase) return
        currentWatchdogPhase = nextPhase
        BreadcrumbLogger.log("watchdog_phase_change", "phase=${nextPhase.name}")
    }

    private fun transitionPlaybackPhase(nextPhase: TorrentPlaybackPhase, detail: String = "") {
        if (currentPlaybackPhase == nextPhase) return
        val prev = currentPlaybackPhase
        currentPlaybackPhase = nextPhase
        TorrentDiagnosticsLog.logStateChange(prev.name, nextPhase.name, detail)
    }

    private fun resetAttemptState() {
        currentWatchdogPhase = TorrentWatchdogPhase.IDLE
        currentPlaybackPhase = TorrentPlaybackPhase.IDLE
        metadataReceived = false
        metadataElapsedMs = 0L
        initialPeersGraceElapsedMs = 0L
        bufferingStallElapsedMs = 0L
        midPlaybackStallElapsedMs = 0L
        reannounceElapsedMs = 0L
        slowDownloadElapsedMs = 0L
        everSawPeersInAttempt = false
        everSawProgressInAttempt = false
        lastDownloadedBytes = 0L
        lastWireDownloadedBytes = 0L
        lastCompletedPiecesCount = 0
        lastBufferedPercent = 0
        slowDownloadDismissed = false
        slowDownloadWarningActive = false
        midPlaybackBufferingActive = false
        wasNetworkLost = false
    }

    private fun cancelTimers() {
        watchdogJob?.cancel()
        watchdogJob = null
        backgroundGraceJob?.cancel()
        backgroundGraceJob = null
    }

    private inline fun safeEngineCall(operation: String, block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            runCatching {
                Log.w(LOG_TAG, "Error en TorrentEngine.$operation (${error::class.java.simpleName})")
            }
        }
    }

    companion object {
        private const val LOG_TAG = "CineTV_Torrent"
        internal const val WATCHDOG_TICK_MS: Long = 1_000L
        internal const val MIN_WIRE_PROGRESS_DELTA_BYTES: Long = 16L * 1024L // 1 bloque BitTorrent (16 KB)
        internal const val MIN_ACTIVE_DOWNLOAD_SPEED_BPS: Long = 16L * 1024L // 16 KB/s
        internal const val CONNECTING_DHT_DISPLAY_MS: Long = 4_000L
        internal const val STALLED_VISUAL_DELAY_MS: Long = 15_000L
        internal const val MID_PLAYBACK_PAUSE_DEBOUNCE_MS: Long = 2_000L

        /**
         * Clasifica la causa real del fallo a partir de la telemetría acumulada en lugar de
         * emitir siempre `DOWNLOAD_STALLED`.
         */
        fun classifyRealCause(
            state: TorrentEngineState,
            metadataWasReceived: Boolean,
            everSawPeers: Boolean,
            everSawProgress: Boolean,
        ): TorrentErrorType = when {
            state.isNetworkLost -> TorrentErrorType.NETWORK_LOST
            state.isLowMemory -> TorrentErrorType.LOW_MEMORY
            state.peers == 0 &&
                state.trackersTotal > 0 &&
                state.trackersFailed >= state.trackersTotal &&
                state.trackersWorking == 0 &&
                state.dhtNodes == 0 -> TorrentErrorType.TRACKERS_FAILED
            !metadataWasReceived && !everSawPeers && state.peers == 0 -> TorrentErrorType.NO_PEERS
            !metadataWasReceived -> TorrentErrorType.METADATA_TIMEOUT
            state.peers == 0 && !everSawProgress -> TorrentErrorType.NO_PEERS
            else -> TorrentErrorType.DOWNLOAD_STALLED
        }
    }
}
