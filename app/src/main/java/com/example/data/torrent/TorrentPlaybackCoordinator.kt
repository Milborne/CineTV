package com.example.data.torrent

import android.util.Log
import com.example.data.diagnostics.BreadcrumbLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Coordinador puro de ciclo de vida y watchdog multifase basado en progreso sobre [TorrentEngine]:
 *
 * - **Fase de metadatos** ([TorrentWatchdogPhase.METADATA], 90 s por defecto): falla únicamente si
 *   no llegan los metadatos. Emite `"Sin fuentes disponibles"` solo cuando hubo 0 pares durante
 *   toda la fase; de lo contrario emite `"No se pudo obtener la información del torrent (sin pares)"`.
 * - **Fase de buffering** ([TorrentWatchdogPhase.BUFFERING], 45 s de inactividad por defecto):
 *   reinicia el temporizador de estancamiento cada vez que aumentan los bytes descargados, piezas
 *   completadas o porcentaje de buffer. Nunca falla automáticamente mientras sigan llegando bytes.
 * - **Descarga lenta**: si la velocidad permanece por debajo de ~300 KB/s durante 15 s en buffering
 *   (mientras haya pares o progreso), activa `isSlowDownloadWarning = true` sin cancelar la descarga;
 *   al llamar [dismissSlowDownloadWarning] ("Seguir esperando") oculta el aviso por el resto de la
 *   fase de buffering actual.
 * - **Periodo de gracia en segundo plano** (15 s por defecto): pausa al salir de primer plano,
 *   reanuda si vuelve a tiempo y libera recursos al expirar.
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

    private var activeDeleteOnExit: Boolean = true
    private var activeBackgroundGraceMs: Long = TorrentStartConfig.DEFAULT_BACKGROUND_GRACE_MS
    private var sessionToken: Long = 0L
    private var hasStarted: Boolean = false
    private var timedOut: Boolean = false
    private var stopped: Boolean = false

    // Estado del watchdog multifase (evaluado por ticks de coroutine delay para soportar tiempo virtual en tests)
    private var currentPhase: TorrentWatchdogPhase = TorrentWatchdogPhase.IDLE
    private var metadataElapsedMs: Long = 0L
    private var bufferingStallElapsedMs: Long = 0L
    private var slowDownloadElapsedMs: Long = 0L
    private var everSawPeersInMetadata: Boolean = false
    private var everSawPeersInBuffering: Boolean = false
    private var everSawProgressInBuffering: Boolean = false
    private var lastDownloadedBytes: Long = 0L
    private var lastWireDownloadedBytes: Long = 0L
    private var lastCompletedPiecesCount: Int = 0
    private var lastBufferedPercent: Int = 0
    private var slowDownloadDismissed: Boolean = false
    private var slowDownloadWarningActive: Boolean = false

    fun start(
        magnet: String,
        fileIdx: Int? = null,
        config: TorrentStartConfig = TorrentStartConfig(),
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

        resetWatchdogState()
        transitionPhase(TorrentWatchdogPhase.METADATA)

        val metadataTimeoutMs = config.metadataTimeoutMs.coerceAtLeast(1_000L)
        val bufferingStallTimeoutMs = config.bufferingStallTimeoutMs.coerceAtLeast(1_000L)
        val slowThresholdBytesPerSec = config.slowDownloadThresholdBytesPerSec.coerceAtLeast(1L)
        val slowPromptDelayMs = config.slowDownloadPromptDelayMs.coerceAtLeast(1_000L)

        _state.value = TorrentEngineState(
            status = TorrentEngineStatus.CHECKING_RESOURCES,
            watchdogPhase = TorrentWatchdogPhase.METADATA,
        )

        engineCollectJob = scope.launch {
            engine.state.collect { engineState ->
                if (stopped || timedOut || sessionToken != currentToken) return@collect
                handleEngineStateUpdate(
                    engineState = engineState,
                    slowThresholdBytesPerSec = slowThresholdBytesPerSec,
                )
            }
        }

        watchdogJob = scope.launch {
            while (!stopped && !timedOut && sessionToken == currentToken) {
                delay(WATCHDOG_TICK_MS)
                if (stopped || timedOut || sessionToken != currentToken) return@launch

                val currentLocal = _state.value
                val currentEngineStatus = runCatching { engine.state.value.status }
                    .getOrDefault(currentLocal.status)

                if (currentLocal.status == TorrentEngineStatus.READY ||
                    currentLocal.status == TorrentEngineStatus.ERROR ||
                    currentEngineStatus == TorrentEngineStatus.READY ||
                    currentEngineStatus == TorrentEngineStatus.ERROR
                ) {
                    return@launch
                }

                when (currentPhase) {
                    TorrentWatchdogPhase.METADATA -> {
                        if (currentLocal.peers > 0) {
                            everSawPeersInMetadata = true
                        }
                        metadataElapsedMs += WATCHDOG_TICK_MS
                        if (metadataElapsedMs >= metadataTimeoutMs) {
                            val timeoutError = if (!everSawPeersInMetadata) {
                                TorrentErrorType.NO_SOURCES_TIMEOUT
                            } else {
                                TorrentErrorType.METADATA_TIMEOUT
                            }
                            triggerWatchdogFailure(timeoutError)
                            return@launch
                        }
                    }

                    TorrentWatchdogPhase.BUFFERING -> {
                        if (currentLocal.peers > 0) {
                            everSawPeersInBuffering = true
                        }
                        val speed = currentLocal.downloadSpeedBytesPerSec
                        // Si siguen entrando datos a una tasa activa (>= 16 KB/s con pares),
                        // no considerar la descarga detenida aunque una pieza grande (8–16 MB)
                        // tarde más de 45 s en completar su verificación SHA-1.
                        if (speed >= MIN_ACTIVE_DOWNLOAD_SPEED_BPS && currentLocal.peers > 0) {
                            everSawProgressInBuffering = true
                            bufferingStallElapsedMs = 0L
                        } else {
                            bufferingStallElapsedMs += WATCHDOG_TICK_MS
                        }

                        if (bufferingStallElapsedMs >= bufferingStallTimeoutMs) {
                            val stallError = if (!everSawPeersInBuffering && !everSawProgressInBuffering) {
                                TorrentErrorType.NO_SOURCES_TIMEOUT
                            } else {
                                TorrentErrorType.DOWNLOAD_STALLED
                            }
                            triggerWatchdogFailure(stallError)
                            return@launch
                        }
                        val hasActivityOrPeers = everSawProgressInBuffering ||
                            everSawPeersInBuffering ||
                            currentLocal.peers > 0 ||
                            speed > 0L

                        if (speed >= slowThresholdBytesPerSec) {
                            slowDownloadElapsedMs = 0L
                            if (slowDownloadWarningActive) {
                                slowDownloadWarningActive = false
                                _state.value = _state.value.copy(isSlowDownloadWarning = false)
                            }
                        } else if (hasActivityOrPeers && !slowDownloadDismissed) {
                            slowDownloadElapsedMs += WATCHDOG_TICK_MS
                            if (slowDownloadElapsedMs >= slowPromptDelayMs && !slowDownloadWarningActive) {
                                slowDownloadWarningActive = true
                                BreadcrumbLogger.log(
                                    "torrent_slow_download_prompt",
                                    "speedBps=$speed peers=${currentLocal.peers}",
                                )
                                _state.value = _state.value.copy(isSlowDownloadWarning = true)
                            }
                        }
                    }

                    TorrentWatchdogPhase.IDLE,
                    TorrentWatchdogPhase.READY,
                    -> return@launch
                }
            }
        }

        try {
            engine.start(
                magnet = magnet,
                fileIdx = fileIdx,
                config = config,
            )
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
                watchdogPhase = TorrentWatchdogPhase.IDLE,
                playableSource = null,
                errorType = type,
                errorMessage = message,
            )
        }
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
        resetWatchdogState()
        safeEngineCall("stop") { engine.stop(deleteData = shouldDelete) }
        _state.value = TorrentEngineState()
    }

    private fun handleEngineStateUpdate(
        engineState: TorrentEngineState,
        slowThresholdBytesPerSec: Long,
    ) {
        when (engineState.status) {
            TorrentEngineStatus.CHECKING_RESOURCES,
            TorrentEngineStatus.CONNECTING,
            TorrentEngineStatus.DOWNLOADING_METADATA,
            -> {
                if (currentPhase != TorrentWatchdogPhase.METADATA) {
                    transitionPhase(TorrentWatchdogPhase.METADATA)
                }
                if (engineState.peers > 0) {
                    everSawPeersInMetadata = true
                }
                _state.value = engineState.copy(
                    watchdogPhase = TorrentWatchdogPhase.METADATA,
                    isSlowDownloadWarning = false,
                )
            }

            TorrentEngineStatus.BUFFERING -> {
                if (currentPhase != TorrentWatchdogPhase.BUFFERING) {
                    transitionPhase(TorrentWatchdogPhase.BUFFERING)
                    bufferingStallElapsedMs = 0L
                    slowDownloadElapsedMs = 0L
                    slowDownloadDismissed = false
                    slowDownloadWarningActive = false
                    everSawPeersInBuffering = engineState.peers > 0
                    lastDownloadedBytes = engineState.downloadedBytes
                    lastWireDownloadedBytes = engineState.wireDownloadedBytes
                    lastCompletedPiecesCount = engineState.completedPiecesCount
                    lastBufferedPercent = engineState.bufferedPercent
                    everSawProgressInBuffering = engineState.downloadedBytes > 0L ||
                        engineState.wireDownloadedBytes > 0L ||
                        engineState.completedPiecesCount > 0 ||
                        engineState.bufferedPercent > 0 ||
                        engineState.downloadSpeedBytesPerSec >= MIN_ACTIVE_DOWNLOAD_SPEED_BPS
                } else {
                    if (engineState.peers > 0) {
                        everSawPeersInBuffering = true
                    }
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
                        everSawProgressInBuffering = true
                        bufferingStallElapsedMs = 0L
                    }
                    if (engineState.downloadSpeedBytesPerSec >= slowThresholdBytesPerSec) {
                        slowDownloadElapsedMs = 0L
                        slowDownloadWarningActive = false
                    }
                }
                _state.value = engineState.copy(
                    watchdogPhase = TorrentWatchdogPhase.BUFFERING,
                    isSlowDownloadWarning = slowDownloadWarningActive && !slowDownloadDismissed,
                )
            }

            TorrentEngineStatus.READY -> {
                if (currentPhase != TorrentWatchdogPhase.READY) {
                    transitionPhase(TorrentWatchdogPhase.READY)
                }
                slowDownloadWarningActive = false
                watchdogJob?.cancel()
                watchdogJob = null
                _state.value = engineState.copy(
                    watchdogPhase = TorrentWatchdogPhase.READY,
                    isSlowDownloadWarning = false,
                )
            }

            TorrentEngineStatus.ERROR -> {
                transitionPhase(TorrentWatchdogPhase.IDLE)
                slowDownloadWarningActive = false
                watchdogJob?.cancel()
                watchdogJob = null
                _state.value = engineState.copy(
                    watchdogPhase = TorrentWatchdogPhase.IDLE,
                    isSlowDownloadWarning = false,
                )
            }

            TorrentEngineStatus.IDLE -> {
                _state.value = engineState.copy(
                    watchdogPhase = currentPhase,
                    isSlowDownloadWarning = false,
                )
            }
        }
    }

    private fun triggerWatchdogFailure(errorType: TorrentErrorType) {
        timedOut = true
        slowDownloadWarningActive = false
        backgroundGraceJob?.cancel()
        backgroundGraceJob = null
        engineCollectJob?.cancel()
        engineCollectJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        BreadcrumbLogger.log(
            "watchdog_phase_change",
            "phase=ERROR reason=${errorType.name}",
        )
        safeEngineCall("stop") { engine.stop(deleteData = activeDeleteOnExit) }
        _state.value = _state.value.copy(
            status = TorrentEngineStatus.ERROR,
            watchdogPhase = TorrentWatchdogPhase.IDLE,
            isSlowDownloadWarning = false,
            playableSource = null,
            errorType = errorType,
            errorMessage = TorrentErrorMapper.messageFor(errorType),
        )
    }

    private fun transitionPhase(nextPhase: TorrentWatchdogPhase) {
        if (currentPhase == nextPhase) return
        currentPhase = nextPhase
        BreadcrumbLogger.log("watchdog_phase_change", "phase=${nextPhase.name}")
    }

    private fun resetWatchdogState() {
        currentPhase = TorrentWatchdogPhase.IDLE
        metadataElapsedMs = 0L
        bufferingStallElapsedMs = 0L
        slowDownloadElapsedMs = 0L
        everSawPeersInMetadata = false
        everSawPeersInBuffering = false
        everSawProgressInBuffering = false
        lastDownloadedBytes = 0L
        lastWireDownloadedBytes = 0L
        lastCompletedPiecesCount = 0
        lastBufferedPercent = 0
        slowDownloadDismissed = false
        slowDownloadWarningActive = false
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
    }
}
