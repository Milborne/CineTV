package com.example.data.torrent

import android.content.ComponentCallbacks2
import android.content.Context
import android.util.Log
import com.example.data.diagnostics.BreadcrumbLogger
import com.example.data.diagnostics.BreadcrumbStore
import com.example.data.diagnostics.TorrentDiagnosticsLog
import java.io.File
import java.io.FileOutputStream
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.ceil
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock as withMutexLock
import kotlinx.coroutines.withContext
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.Sha256Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.PieceFinishedAlert
import org.libtorrent4j.alerts.StateChangedAlert
import org.libtorrent4j.alerts.TorrentAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TrackerErrorAlert
import org.libtorrent4j.alerts.TrackerReplyAlert
import org.libtorrent4j.alerts.TrackerWarningAlert
import org.libtorrent4j.swig.add_torrent_params
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.storage_mode_t
import org.libtorrent4j.swig.string_int_pair

/**
 * Implementación concreta de [TorrentEngine] basada en `libtorrent4j` (v2.1.0-38).
 *
 * Garantías de fiabilidad y memoria para Android TV Box (1 GB RAM):
 * - **Sesión persistente**: mantiene un único `SessionManager` vivo durante el ciclo de vida del
 *   proceso (nunca se destruye al cerrar el reproductor; solo se elimina el `TorrentHandle`).
 *   Persiste y restaura la tabla de enrutamiento DHT en disco para acelerar el bootstrap.
 * - **Libera recursos bajo presión**: en `onTrimMemory` (cuando no hay descarga activa) guarda el
 *   estado DHT y detiene el `SessionManager` para devolver RAM nativa al sistema.
 * - **Conservación de piezas**: reutiliza la carpeta determinista `session_hash_<infoHash>` entre
 *   reintentos y reaperturas respetando el ajuste `deleteOnExit`.
 * - **Descubrimiento completo**: combina trackers del stream + respaldo UDP público deduplicado,
 *   nodos `dht:` del stream, bootstrap DHT, LSD, UPnP, NAT-PMP e IPv4+IPv6.
 * - **Red y energía**: mantiene `WifiLock`, `PARTIAL_WAKE_LOCK` y `ConnectivityManager.NetworkCallback`
 *   únicamente mientras un torrent está activo.
 * - **Diagnóstico persistente**: registra en [TorrentDiagnosticsLog] eventos de sesión, DHT,
 *   resultados por tracker, metadatos, progreso, memoria cada 10 s y cambios de red.
 */
class Libtorrent4jEngine(
    context: Context,
    private val engineDispatcher: CoroutineDispatcher = createDedicatedEngineDispatcher(),
    private val networkDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nativeSupportChecker: () -> TorrentNativeStatus = {
        TorrentNativeSupport.checkAvailability()
    },
    private val preflightSnapshotProvider: () -> TorrentResourceSnapshot = {
        TorrentPreflightChecker.readDeviceSnapshot(context, context.applicationContext.cacheDir)
    },
    private val availableStorageProvider: (File) -> Long = { dir ->
        TorrentPreflightChecker.readAvailableStorageBytes(dir)
    },
) : TorrentEngine {

    private val appContext = context.applicationContext

    private val exceptionHandler: CoroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        if (throwable is CancellationException) return@CoroutineExceptionHandler
        Log.e(LOG_TAG, "Excepción no controlada en coroutine torrent (${throwable::class.java.simpleName})")
        val currentGen = sessionGeneration.get()
        val (type, message) = TorrentErrorMapper.mapThrowable(throwable)
        engineScope.launch {
            emitErrorOnEngineThread(currentGen, type, message)
        }
    }

    private val engineScope: CoroutineScope = CoroutineScope(SupervisorJob() + engineDispatcher + exceptionHandler)

    private val _state = MutableStateFlow(TorrentEngineState())
    override val state: StateFlow<TorrentEngineState> = _state.asStateFlow()

    private val pieceLock = ReentrantLock()
    private val pieceCondition = pieceLock.newCondition()
    private val completedPieces = BitSet()
    private val sessionGeneration = AtomicLong(0L)
    private val activeAlertGeneration = AtomicLong(0L)
    private val operationMutex = Mutex()
    private val stopInProgress = AtomicBoolean(false)
    private val activeStartJob = AtomicReference<Job?>(null)
    private val trackerOutcomes = ConcurrentHashMap<String, TrackerStatus>()

    private val systemResources = TorrentSystemResources(appContext) { isLost ->
        engineScope.launch {
            handleNetworkLostChangedOnEngineThread(isLost)
        }
    }

    // Estado interno manipulado exclusivamente en `engineDispatcher`
    private var sessionManager: SessionManager? = null
    private var alertListener: AlertListener? = null
    // Siempre un TorrentHandle con propiedad nativa (`swigCMemOwn = true`) obtenido vía `find_torrent`,
    // nunca el puntero prestado devuelto por `TorrentAlert.handle()`.
    private var torrentHandle: TorrentHandle? = null
    // Instantánea Kotlin inmutable; jamás retener un `TorrentInfo` prestado (`torrent_file_ptr()`).
    private var metadataSnapshot: TorrentMetadataSnapshot? = null
    private var activeProfile: TorrentMemoryProfile = TorrentMemoryProfile.STANDARD_TV
    private var activeConfig: TorrentStartConfig = TorrentStartConfig()
    private var sessionDir: File? = null
    private var selectedFile: TorrentVideoFile? = null
    private var activeInfoHashHex: String = ""
    private var preferredFileIndex: Int? = null
    private var activePieceAccess: LiveTorrentPieceAccess? = null
    private var pendingMagnetInput: TorrentInput.Magnet? = null
    private var retriedDuplicateForGeneration: Boolean = false
    private var forceAnnounceOnAddTorrent: Boolean = false
    private var isPlayerReadyEmitted: Boolean = false
    private var headReadyAtMs: Long = 0L
    private var lastWindowStartPiece: Int = -1
    private var monitorJob: Job? = null
    private var loggedFirstTelemetryStatus: Boolean = false
    private var loggedPieceFinishedCount: Int = 0
    private var peakDownloadedBytes: Long = 0L
    private var peakWireDownloadedBytes: Long = 0L
    private var lastLoggedDhtNodes: Int = -1
    private var lastSessionStateSavedAtMs: Long = 0L
    private var isLowMemoryFlag: Boolean = false

    @Volatile
    private var isWaitingForSeekPieces: Boolean = false

    private enum class TrackerStatus {
        PENDING,
        OK,
        FAILED,
    }

    override fun start(
        magnet: String,
        fileIdx: Int?,
        config: TorrentStartConfig,
    ) {
        launchStartOrRestart(
            magnet = magnet,
            fileIdx = fileIdx,
            config = config,
            isCleanRestart = false,
        )
    }

    override fun restart(
        magnet: String,
        fileIdx: Int?,
        config: TorrentStartConfig,
    ) {
        TorrentDiagnosticsLog.logEvent("ENGINE", "clean_restart requested (remove handle + re-add + reannounce)")
        launchStartOrRestart(
            magnet = magnet,
            fileIdx = fileIdx,
            config = config,
            isCleanRestart = true,
        )
    }

    private fun launchStartOrRestart(
        magnet: String,
        fileIdx: Int?,
        config: TorrentStartConfig,
        isCleanRestart: Boolean,
    ) {
        val nextGen = sessionGeneration.incrementAndGet()
        activeAlertGeneration.set(nextGen)
        val waitingForPendingStop = stopInProgress.get()
        wakePieceWaiters()
        activeStartJob.getAndSet(null)?.cancel()
        _state.value = TorrentEngineState(
            status = TorrentEngineStatus.CHECKING_RESOURCES,
            phase = TorrentPlaybackPhase.CONNECTING_DHT,
        )

        val job = engineScope.launch {
            if (waitingForPendingStop || stopInProgress.get()) {
                BreadcrumbLogger.log("start_waits_for_stop", "gen=$nextGen")
            }
            operationMutex.withMutexLock {
                if (!isGenerationActive(nextGen)) return@withMutexLock
                startOnEngineThread(
                    generation = nextGen,
                    rawSource = magnet,
                    explicitFileIdx = fileIdx,
                    config = config,
                    isCleanRestart = isCleanRestart,
                )
            }
        }
        activeStartJob.set(job)
    }

    override fun forceReannounce() {
        val currentGen = sessionGeneration.get()
        engineScope.launch {
            if (!isGenerationActive(currentGen)) return@launch
            forceReannounceOnEngineThread(reason = "requested")
        }
    }

    override fun pause() {
        val currentGen = sessionGeneration.get()
        engineScope.launch {
            if (!isGenerationActive(currentGen)) return@launch
            runCatching {
                val handle = torrentHandle?.takeIf { it.isValid } ?: return@runCatching
                BreadcrumbLogger.log("lt_handle_pause_begin")
                handle.pause()
                BreadcrumbLogger.log("lt_handle_pause_ok")
                TorrentDiagnosticsLog.logEvent("ENGINE", "handle paused")
            }
        }
    }

    override fun resume() {
        val currentGen = sessionGeneration.get()
        engineScope.launch {
            if (!isGenerationActive(currentGen)) return@launch
            runCatching {
                val handle = torrentHandle?.takeIf { it.isValid } ?: return@runCatching
                BreadcrumbLogger.log("lt_handle_resume_begin")
                handle.resume()
                BreadcrumbLogger.log("lt_handle_resume_ok")
                TorrentDiagnosticsLog.logEvent("ENGINE", "handle resumed")
            }
        }
    }

    override fun onPlaybackBufferingChanged(isWaitingForPieces: Boolean) {
        isWaitingForSeekPieces = isWaitingForPieces
        _state.update { current ->
            if (current.status == TorrentEngineStatus.READY && current.isSeekingBuffer != isWaitingForPieces) {
                current.copy(isSeekingBuffer = isWaitingForPieces)
            } else {
                current
            }
        }
    }

    override fun stop(deleteData: Boolean) {
        val stopGen = sessionGeneration.incrementAndGet()
        activeAlertGeneration.set(0L)
        stopInProgress.set(true)
        wakePieceWaiters()
        activeStartJob.getAndSet(null)?.cancel()
        _state.value = TorrentEngineState()

        engineScope.launch {
            operationMutex.withMutexLock {
                try {
                    removeActiveTorrentOnEngineThread(
                        deleteData = deleteData,
                        resetState = sessionGeneration.get() == stopGen,
                        logStopLifecycle = true,
                    )
                } finally {
                    stopInProgress.set(false)
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN &&
            level != ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            return
        }
        engineScope.launch {
            operationMutex.withMutexLock {
                // Solo destruir la sesión persistente si NO hay un torrent activo en primer plano.
                if (torrentHandle == null && sessionManager != null) {
                    shutdownSessionOnEngineThread(reason = "trim_memory_$level")
                }
            }
        }
    }

    override suspend fun clearCache(): Long = withContext(engineDispatcher) {
        sessionGeneration.incrementAndGet()
        activeAlertGeneration.set(0L)
        stopInProgress.set(true)
        wakePieceWaiters()
        activeStartJob.getAndSet(null)?.cancel()
        operationMutex.withMutexLock {
            try {
                removeActiveTorrentOnEngineThread(
                    deleteData = true,
                    resetState = true,
                    logStopLifecycle = true,
                )
            } finally {
                stopInProgress.set(false)
            }
            TorrentTempStorage.clearAllCache(appContext.cacheDir)
        }
    }

    private fun wakePieceWaiters() {
        pieceLock.withLock {
            pieceCondition.signalAll()
        }
    }

    private fun isGenerationActive(generation: Long): Boolean =
        generation > 0L && sessionGeneration.get() == generation

    /**
     * Retira ÚNICAMENTE el handle del torrent activo, guarda el estado DHT en disco y libera los
     * locks de energía/red. Mantiene vivo [sessionManager] para arranques instantáneos siguientes.
     */
    private fun removeActiveTorrentOnEngineThread(
        deleteData: Boolean,
        resetState: Boolean,
        logStopLifecycle: Boolean = true,
    ) {
        BreadcrumbLogger.log("teardown_begin", "deleteData=$deleteData keepSession=true")
        if (logStopLifecycle) {
            BreadcrumbLogger.log("stop_begin", "deleteData=$deleteData")
        }
        monitorJob?.cancel()
        monitorJob = null
        systemResources.release()

        pieceLock.withLock {
            completedPieces.clear()
            pieceCondition.signalAll()
        }

        val manager = sessionManager
        val handle = torrentHandle
        val dir = sessionDir
        val maxCacheBytes = activeConfig.maxCacheBytes

        torrentHandle = null
        metadataSnapshot = null
        activePieceAccess = null
        selectedFile = null
        sessionDir = null
        activeInfoHashHex = ""
        preferredFileIndex = null
        pendingMagnetInput = null
        retriedDuplicateForGeneration = false
        forceAnnounceOnAddTorrent = false
        isPlayerReadyEmitted = false
        isWaitingForSeekPieces = false
        headReadyAtMs = 0L
        lastWindowStartPiece = -1
        loggedFirstTelemetryStatus = false
        loggedPieceFinishedCount = 0
        peakDownloadedBytes = 0L
        peakWireDownloadedBytes = 0L
        trackerOutcomes.clear()

        if (manager != null) {
            runCatching {
                if (handle != null && handle.isValid) {
                    BreadcrumbLogger.log("remove_torrent_begin", "deleteData=$deleteData")
                    if (deleteData) {
                        manager.remove(handle, SessionHandle.DELETE_FILES)
                    } else {
                        manager.remove(handle)
                    }
                    BreadcrumbLogger.log("remove_torrent_ok")
                    TorrentDiagnosticsLog.logEvent("ENGINE", "torrent_handle removed deleteData=$deleteData (session kept alive)")
                }
            }
            saveSessionStateOnEngineThread(manager, force = true)
        }

        runCatching {
            if (deleteData) {
                TorrentTempStorage.deleteSessionDir(dir)
            } else {
                dir?.takeIf { it.exists() }?.setLastModified(System.currentTimeMillis())
                TorrentTempStorage.enforceMaxCacheSize(
                    cacheDir = appContext.cacheDir,
                    maxBytes = maxCacheBytes,
                )
            }
        }

        if (resetState) {
            _state.value = TorrentEngineState()
        }
        BreadcrumbLogger.log("teardown_ok")
        if (logStopLifecycle) {
            BreadcrumbLogger.log(BreadcrumbStore.STEP_STOP_OK)
        }
    }

    /**
     * Cierra completamente [sessionManager] solo bajo presión severa de memoria (`onTrimMemory`)
     * cuando no hay reproducción activa. Guarda el estado DHT antes de detener.
     */
    private fun shutdownSessionOnEngineThread(reason: String) {
        val manager = sessionManager ?: return
        val listener = alertListener
        saveSessionStateOnEngineThread(manager, force = true)
        sessionManager = null
        alertListener = null
        runCatching {
            if (listener != null) {
                BreadcrumbLogger.log("lt_remove_listener_begin")
                manager.removeListener(listener)
                BreadcrumbLogger.log("lt_remove_listener_ok")
            }
        }
        runCatching {
            BreadcrumbLogger.log("lt_session_stop_begin")
            manager.stop()
            BreadcrumbLogger.log("lt_session_stop_ok")
        }
        TorrentDiagnosticsLog.logSessionStop(reason)
    }

    private fun sessionStateFile(): File =
        File(File(appContext.filesDir, BreadcrumbStore.DIAGNOSTICS_DIR_NAME), SESSION_STATE_FILE_NAME)

    private fun loadSavedSessionStateBytes(): ByteArray? = runCatching {
        val file = sessionStateFile()
        if (!file.exists() || file.length() <= 0L || file.length() > MAX_SESSION_STATE_BYTES) {
            return@runCatching null
        }
        file.readBytes()
    }.getOrNull()

    private fun saveSessionStateOnEngineThread(manager: SessionManager, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && (now - lastSessionStateSavedAtMs) < SESSION_STATE_SAVE_INTERVAL_MS) return
        runCatching {
            if (!manager.isRunning) return
            val bytes = manager.saveState() ?: return
            if (bytes.isEmpty() || bytes.size > MAX_SESSION_STATE_BYTES) return
            val file = sessionStateFile()
            val parent = file.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val tmp = File(file.parentFile, "$SESSION_STATE_FILE_NAME.tmp")
            FileOutputStream(tmp, false).use { fos ->
                fos.write(bytes)
                fos.flush()
            }
            if (!tmp.renameTo(file)) {
                FileOutputStream(file, false).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                }
                tmp.delete()
            }
            lastSessionStateSavedAtMs = now
        }
    }

    private fun ensureSessionManagerStartedOnEngineThread(config: TorrentStartConfig): SessionManager {
        val existing = sessionManager
        if (existing != null && runCatching { existing.isRunning }.getOrDefault(false)) {
            val pack = activeProfile.toSettingsPack(
                downloadLimitBytesPerSec = config.downloadLimitBytesPerSec,
                uploadLimitBytesPerSec = config.uploadLimitBytesPerSec,
                disableUpload = config.disableUpload,
            )
            runCatching { existing.applySettings(pack) }
            val currentDht = runCatching { existing.dhtNodes().toInt() }.getOrDefault(0)
            TorrentDiagnosticsLog.logEvent("SESSION", "reused alive session dht=$currentDht")
            return existing
        }

        // Si había una instancia muerta, limpiarla antes de crear una nueva.
        if (existing != null) {
            runCatching { alertListener?.let { existing.removeListener(it) } }
            runCatching { existing.stop() }
            sessionManager = null
            alertListener = null
        }

        BreadcrumbLogger.log("session_create_begin")
        val manager = SessionManager()
        BreadcrumbLogger.log("session_create_ok")

        val savedBytes = loadSavedSessionStateBytes()
        BreadcrumbLogger.log("settings_apply_begin")
        val params = activeProfile.createSessionParams(
            downloadLimitBytesPerSec = config.downloadLimitBytesPerSec,
            uploadLimitBytesPerSec = config.uploadLimitBytesPerSec,
            disableUpload = config.disableUpload,
            savedSessionState = savedBytes,
        )
        BreadcrumbLogger.log("settings_apply_ok")

        val listener = createPersistentAlertListener()
        sessionManager = manager
        alertListener = listener

        BreadcrumbLogger.log("alert_listener_register_begin")
        manager.addListener(listener)
        BreadcrumbLogger.log("alert_listener_registered")

        BreadcrumbLogger.log("lt_session_start_begin")
        manager.start(params)
        BreadcrumbLogger.log("lt_session_start_ok")

        // Aplicar siempre el SettingsPack actualizado sobre el estado restaurado (DHT bootstrap,
        // listen_interfaces dual-stack, LSD/UPnP/NAT-PMP, mínimo de subida y límites 1 GB).
        val freshPack = activeProfile.toSettingsPack(
            downloadLimitBytesPerSec = config.downloadLimitBytesPerSec,
            uploadLimitBytesPerSec = config.uploadLimitBytesPerSec,
            disableUpload = config.disableUpload,
        )
        runCatching { manager.applySettings(freshPack) }

        // Reforzar explícitamente nodos bootstrap DHT en la sesión recién arrancada.
        seedDhtBootstrapNodesOnEngineThread(manager, TorrentMemoryProfile.DHT_BOOTSTRAP_NODES_LIST)

        TorrentDiagnosticsLog.logSessionStart(
            restoredStateBytes = savedBytes?.size ?: 0,
            dhtBootstrapCount = TorrentMemoryProfile.DHT_BOOTSTRAP_NODES_LIST.size,
            listenInterfaces = TorrentMemoryProfile.LISTEN_INTERFACES_DUAL_STACK,
        )
        return manager
    }

    private fun seedDhtBootstrapNodesOnEngineThread(manager: SessionManager, nodes: List<String>) {
        val swigSession = runCatching { manager.swig() }.getOrNull() ?: return
        for (raw in nodes) {
            val clean = TorrentSourceParser.sanitizeDhtNode(raw) ?: continue
            val lastColon = clean.lastIndexOf(':')
            if (lastColon <= 0) continue
            val host = clean.substring(0, lastColon).removePrefix("[").removeSuffix("]")
            val port = clean.substring(lastColon + 1).toIntOrNull() ?: continue
            runCatching {
                swigSession.add_dht_node(string_int_pair(host, port))
            }
        }
    }

    private suspend fun startOnEngineThread(
        generation: Long,
        rawSource: String,
        explicitFileIdx: Int?,
        config: TorrentStartConfig,
        isCleanRestart: Boolean,
    ) {
        try {
            // 1. Retirar el handle anterior sin destruir la sesión persistente.
            //    En reinicio limpio (Reintentar o auto-restart) NUNCA borramos piezas ya descargadas.
            val deletePreviousData = if (isCleanRestart) false else false
            removeActiveTorrentOnEngineThread(
                deleteData = deletePreviousData,
                resetState = false,
                logStopLifecycle = false,
            )
            if (!isGenerationActive(generation)) return

            if (isCleanRestart) {
                // Breve pausa para permitir que libtorrent complete la retirada del handle previo
                // antes de re-añadir el mismo infoHash con estado fresco.
                delay(CLEAN_RESTART_HANDLE_SETTLE_MS)
                if (!isGenerationActive(generation)) return
            }

            BreadcrumbLogger.log(
                BreadcrumbStore.STEP_ENGINE_START_BEGIN,
                "gen=$generation restart=$isCleanRestart hasFileIdx=${explicitFileIdx != null} lowMem=${config.lowMemoryMode}",
            )

            activeConfig = config
            preferredFileIndex = explicitFileIdx
            forceAnnounceOnAddTorrent = isCleanRestart
            _state.value = TorrentEngineState(
                status = TorrentEngineStatus.CHECKING_RESOURCES,
                phase = TorrentPlaybackPhase.CONNECTING_DHT,
            )

            // 2. Validar enlace magnet o URL .torrent antes de tocar la librería nativa.
            val parsed = TorrentSourceParser.parse(rawSource)
            if (parsed is TorrentParseResult.Invalid) {
                BreadcrumbLogger.log("source_parse_invalid")
                emitErrorOnEngineThread(generation, TorrentErrorType.INVALID_SOURCE, parsed.errorMessage)
                return
            }
            val input = (parsed as TorrentParseResult.Valid).input
            BreadcrumbLogger.log(
                "source_parse_ok",
                if (input is TorrentInput.Magnet) "kind=magnet" else "kind=torrent_url",
            )

            // 3. Verificar disponibilidad real de la librería nativa `libtorrent4j.so`.
            BreadcrumbLogger.log("native_check_begin")
            val nativeStatus = nativeSupportChecker()
            if (nativeStatus is TorrentNativeStatus.Unavailable) {
                BreadcrumbLogger.log("native_check_unavailable")
                emitErrorOnEngineThread(
                    generation = generation,
                    type = TorrentErrorType.NATIVE_ENGINE_ERROR,
                    message = TorrentErrorMapper.engineFailureMessage(nativeStatus.shortReason),
                )
                return
            }
            BreadcrumbLogger.log("native_check_ok")
            if (!isGenerationActive(generation)) return

            // 4. Preflight de red, política Solo Wi-Fi/Ethernet, memoria y espacio libre.
            val preflight = TorrentPreflightChecker.checkBeforeStart(
                snapshot = preflightSnapshotProvider(),
                userLowMemoryMode = config.lowMemoryMode,
                wifiOnly = config.wifiOnly,
            )
            if (preflight is TorrentPreflightResult.Blocked) {
                BreadcrumbLogger.log("preflight_blocked", "type=${preflight.errorType.name}")
                emitErrorOnEngineThread(generation, preflight.errorType, preflight.message)
                return
            }
            if (!isGenerationActive(generation)) return

            val useLowMemory = (preflight as TorrentPreflightResult.Ok).forceLowMemoryProfile
            activeProfile = TorrentMemoryProfile.forDevice(useLowMemory)
            BreadcrumbLogger.log(
                "preflight_ok",
                "lowMemProfile=$useLowMemory conn=${activeProfile.connectionsLimit} aio=${activeProfile.aioThreads}",
            )

            val displayName = when (input) {
                is TorrentInput.Magnet -> input.displayName
                is TorrentInput.TorrentUrl -> input.displayName
            }

            if (input is TorrentInput.Magnet) {
                activeInfoHashHex = input.infoHashHex
                preferredFileIndex = explicitFileIdx ?: input.preferredFileIndex
            } else {
                preferredFileIndex = explicitFileIdx
            }

            // 5. Usar carpeta determinista por infoHash para conservar piezas descargadas al
            //    reintentar o reabrir el mismo torrent (se borra al salir solo si deleteOnExit=true).
            val dirToken = if (input is TorrentInput.Magnet) {
                "hash_${input.infoHashHex}"
            } else {
                "gen_$generation"
            }
            val saveDirResult = TorrentTempStorage.ensureWritableSessionDir(appContext.cacheDir, dirToken)
            val saveDir = saveDirResult.getOrElse { storageError ->
                BreadcrumbLogger.log(
                    "storage_dir_fail",
                    "class=${storageError::class.java.simpleName}",
                )
                Log.e(LOG_TAG, "Almacenamiento temporal no disponible (${storageError::class.java.simpleName})")
                val (_, storageMsg) = TorrentErrorMapper.mapThrowable(storageError)
                emitErrorOnEngineThread(
                    generation = generation,
                    type = TorrentErrorType.INSUFFICIENT_STORAGE,
                    message = storageMsg,
                )
                return
            }
            BreadcrumbLogger.log("storage_dir_ok")
            runCatching { saveDir.setLastModified(System.currentTimeMillis()) }
            sessionDir = saveDir

            // Aplicar cuota de disco antes de iniciar la descarga (sin borrar la sesión en curso).
            runCatching {
                TorrentTempStorage.enforceMaxCacheSize(
                    cacheDir = appContext.cacheDir,
                    maxBytes = config.maxCacheBytes,
                    protectedDir = saveDir,
                )
            }

            if (!isGenerationActive(generation)) {
                removeActiveTorrentOnEngineThread(deleteData = config.deleteOnExit, resetState = false)
                return
            }

            // Adquirir WifiLock, WakeLock parcial y NetworkCallback solo mientras el torrent está activo.
            systemResources.acquire()

            // Capturar instantánea inicial de memoria en el diagnóstico.
            val initialMem = TorrentDiagnosticsLog.logMemorySnapshot(appContext)
            isLowMemoryFlag = initialMem.lowMemory

            _state.value = TorrentEngineState(
                status = TorrentEngineStatus.CONNECTING,
                phase = TorrentPlaybackPhase.CONNECTING_DHT,
                title = displayName,
                infoHashHex = activeInfoHashHex.takeIf { it.isNotBlank() },
                isNetworkLost = systemResources.isNetworkCurrentlyLost(),
                isLowMemory = isLowMemoryFlag,
            )

            // 6. Descargar archivo .torrent si la fuente es una URL HTTP(S).
            val downloadedTorrentBytes = if (input is TorrentInput.TorrentUrl) {
                BreadcrumbLogger.log("torrent_file_download_begin")
                val download = TorrentFileDownloader.downloadTorrentBytes(input.url, networkDispatcher)
                if (!isGenerationActive(generation)) {
                    removeActiveTorrentOnEngineThread(deleteData = config.deleteOnExit, resetState = false)
                    return
                }
                download.getOrElse { error ->
                    BreadcrumbLogger.log(
                        "torrent_file_download_fail",
                        "class=${error::class.java.simpleName}",
                    )
                    Log.w(LOG_TAG, "Error descargando archivo .torrent (${error::class.java.simpleName})")
                    val type = if (error.message?.contains("UnknownHost", ignoreCase = true) == true) {
                        TorrentErrorType.NO_NETWORK
                    } else {
                        TorrentErrorType.TORRENT_DOWNLOAD_FAILED
                    }
                    emitErrorOnEngineThread(generation, type, TorrentErrorMapper.messageFor(type))
                    return
                }.also { bytes ->
                    BreadcrumbLogger.log("torrent_file_download_ok", "bytes=${bytes.size}")
                }
            } else {
                null
            }

            if (!isGenerationActive(generation)) {
                removeActiveTorrentOnEngineThread(deleteData = config.deleteOnExit, resetState = false)
                return
            }

            // 7. Reutilizar o iniciar la sesión persistente de libtorrent con estado DHT restaurado.
            val manager = ensureSessionManagerStartedOnEngineThread(config)

            if (!isGenerationActive(generation)) {
                removeActiveTorrentOnEngineThread(deleteData = config.deleteOnExit, resetState = false)
                return
            }

            if (downloadedTorrentBytes != null) {
                BreadcrumbLogger.log("lt_torrent_info_ctor_begin", "bytes=${downloadedTorrentBytes.size}")
                val info = TorrentInfo(downloadedTorrentBytes)
                BreadcrumbLogger.log("lt_torrent_info_ctor_ok")
                if (!info.isValid || info.numFiles() <= 0 || info.numPieces() <= 0) {
                    BreadcrumbLogger.log("torrent_info_invalid")
                    emitErrorOnEngineThread(
                        generation = generation,
                        type = TorrentErrorType.INVALID_SOURCE,
                        message = TorrentErrorMapper.messageFor(TorrentErrorType.INVALID_SOURCE),
                    )
                    return
                }
                activeInfoHashHex = extractInfoHashHex(info)
                addTorrentFromInfoOnEngineThread(generation, manager, info, saveDir)
            } else if (input is TorrentInput.Magnet) {
                val magnetAdded = addTorrentFromMagnetOnEngineThread(generation, manager, input, saveDir)
                if (!magnetAdded) return
            }

            if (isGenerationActive(generation)) {
                startTelemetryMonitorOnEngineThread(generation, displayName)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            BreadcrumbLogger.log("engine_start_exception", "class=${error::class.java.simpleName}")
            Log.e(LOG_TAG, "Error iniciando motor torrent (${error::class.java.simpleName})")
            val (type, message) = TorrentErrorMapper.mapThrowable(error)
            emitErrorOnEngineThread(generation, type, message)
        }
    }

    private fun handleNetworkLostChangedOnEngineThread(isLost: Boolean) {
        val current = _state.value
        if (current.status == TorrentEngineStatus.IDLE || current.status == TorrentEngineStatus.ERROR) {
            return
        }
        _state.update { it.copy(isNetworkLost = isLost) }
        if (!isLost) {
            val handle = torrentHandle?.takeIf { runCatching { it.isValid }.getOrDefault(false) }
            if (handle != null) {
                runCatching { handle.resume() }
                forceReannounceOnEngineThread(reason = "network_regained")
            }
        }
    }

    private fun forceReannounceOnEngineThread(reason: String) {
        val handle = torrentHandle?.takeIf { runCatching { it.isValid }.getOrDefault(false) } ?: return
        runCatching {
            handle.swig().force_reannounce()
        }
        runCatching {
            handle.swig().force_dht_announce()
        }
        val manager = sessionManager
        val dhtNodes = runCatching { manager?.dhtNodes()?.toInt() ?: 0 }.getOrDefault(0)
        if (manager != null && dhtNodes == 0) {
            seedDhtBootstrapNodesOnEngineThread(manager, TorrentMemoryProfile.DHT_BOOTSTRAP_NODES_LIST)
        }
        val counts = snapshotTrackerCounts()
        TorrentDiagnosticsLog.logEvent(
            "REANNOUNCE",
            "force_reannounce+dht reason=$reason dht=$dhtNodes trk=${counts.working}/${counts.total}",
        )
    }

    private fun removeExistingHandleIfDuplicateOnEngineThread(
        manager: SessionManager,
        infoHashHex: String?,
        deleteData: Boolean = false,
    ): Boolean {
        val existing = findOwnedTorrentHandleOnEngineThread(manager, infoHashHex) ?: return false
        return runCatching {
            if (existing.isValid) {
                BreadcrumbLogger.log("remove_torrent_begin", "ctx=duplicate deleteData=$deleteData")
                if (deleteData) {
                    manager.remove(existing, SessionHandle.DELETE_FILES)
                } else {
                    manager.remove(existing)
                }
                BreadcrumbLogger.log("remove_torrent_ok", "ctx=duplicate")
                BreadcrumbLogger.log("duplicate_handled")
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    private fun addTorrentFromInfoOnEngineThread(
        generation: Long,
        manager: SessionManager,
        info: TorrentInfo,
        saveDir: File,
    ) {
        BreadcrumbLogger.log("add_torrent_begin", "kind=torrent_info")
        val snapshot = buildMetadataSnapshotFromInfo(info)
        if (snapshot == null || !snapshot.isValid) {
            emitErrorOnEngineThread(
                generation = generation,
                type = TorrentErrorType.NO_DIRECT_VIDEO,
                message = TorrentErrorMapper.messageFor(TorrentErrorType.NO_DIRECT_VIDEO),
            )
            return
        }
        removeExistingHandleIfDuplicateOnEngineThread(manager, snapshot.infoHashHex, deleteData = false)
        trackerOutcomes.clear()
        for (fallback in TorrentTrackerMerger.FALLBACK_PUBLIC_UDP_TRACKERS) {
            trackerOutcomes[TorrentTrackerMerger.extractTrackerHost(fallback)] = TrackerStatus.PENDING
        }

        val initialPriorities = Priority.array(Priority.IGNORE, snapshot.numFiles)
        val flags = TorrentFlags.SEQUENTIAL_DOWNLOAD
        BreadcrumbLogger.log("lt_manager_download_begin", "files=${snapshot.numFiles}")
        manager.download(info, saveDir, null, initialPriorities, null, flags)
        BreadcrumbLogger.log("lt_manager_download_ok")

        val handle = findOwnedTorrentHandleOnEngineThread(manager, snapshot.infoHashHex)
        BreadcrumbLogger.log("add_torrent_ok", "kind=torrent_info")

        if (handle != null && handle.isValid) {
            torrentHandle = handle
            runCatching {
                BreadcrumbLogger.log("lt_set_max_connections_begin")
                handle.swig().set_max_connections(activeProfile.maxConnectionsPerTorrent)
                BreadcrumbLogger.log("lt_set_max_connections_ok")
            }
            for (fallback in TorrentTrackerMerger.FALLBACK_PUBLIC_UDP_TRACKERS) {
                runCatching { handle.addTracker(org.libtorrent4j.AnnounceEntry(fallback)) }
            }
            if (forceAnnounceOnAddTorrent) {
                forceReannounceOnEngineThread(reason = "clean_restart_torrent_info")
            }
            onMetadataReadyOnEngineThread(generation, snapshot, handle)
        }
    }

    private fun addTorrentFromMagnetOnEngineThread(
        generation: Long,
        manager: SessionManager,
        magnet: TorrentInput.Magnet,
        saveDir: File,
    ): Boolean {
        BreadcrumbLogger.log("add_torrent_begin", "kind=magnet")
        pendingMagnetInput = magnet
        removeExistingHandleIfDuplicateOnEngineThread(manager, magnet.infoHashHex, deleteData = false)

        val mergedTrackers = TorrentTrackerMerger.mergeTrackers(
            primaryTrackers = magnet.trackers,
            fallbackTrackers = TorrentTrackerMerger.FALLBACK_PUBLIC_UDP_TRACKERS,
        )
        trackerOutcomes.clear()
        for (trackerUrl in mergedTrackers) {
            trackerOutcomes[TorrentTrackerMerger.extractTrackerHost(trackerUrl)] = TrackerStatus.PENDING
        }

        if (magnet.dhtNodes.isNotEmpty()) {
            seedDhtBootstrapNodesOnEngineThread(manager, magnet.dhtNodes)
        }

        val canonicalMagnet = TorrentSourceParser.buildCanonicalMagnetUri(
            magnet = magnet,
            fallbackTrackers = TorrentTrackerMerger.FALLBACK_PUBLIC_UDP_TRACKERS,
        )
        TorrentDiagnosticsLog.logEvent(
            "TORRENT",
            "add_magnet trackers=${mergedTrackers.size} (stream=${magnet.trackers.size}) dhtHints=${magnet.dhtNodes.size}",
        )

        BreadcrumbLogger.log("lt_parse_magnet_uri_begin")
        val ec = error_code()
        val atp: add_torrent_params = libtorrent.parse_magnet_uri(canonicalMagnet, ec)
        BreadcrumbLogger.log("lt_parse_magnet_uri_ok", "ec=${ec.value()}")
        if (ec.value() != 0) {
            Log.w(LOG_TAG, "libtorrent rechazó el enlace magnet (code=${ec.value()})")
            emitErrorOnEngineThread(
                generation = generation,
                type = TorrentErrorType.INVALID_SOURCE,
                message = TorrentErrorMapper.messageFor(TorrentErrorType.INVALID_SOURCE),
            )
            return false
        }

        BreadcrumbLogger.log("lt_atp_configure_begin")
        atp.save_path = saveDir.absolutePath
        if (atp.name.isNullOrBlank()) {
            atp.name = magnet.infoHashHex
        }
        atp.storage_mode = storage_mode_t.storage_mode_sparse
        atp.flags = atp.flags.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        atp.max_connections = activeProfile.maxConnectionsPerTorrent
        BreadcrumbLogger.log("lt_atp_configure_ok")

        BreadcrumbLogger.log("lt_async_add_torrent_begin")
        manager.swig().async_add_torrent(atp)
        BreadcrumbLogger.log("lt_async_add_torrent_ok")
        BreadcrumbLogger.log("add_torrent_ok", "kind=magnet")
        return true
    }

    private fun createPersistentAlertListener(): AlertListener = object : AlertListener {
        override fun types(): IntArray {
            return try {
                intArrayOf(
                    AlertType.ADD_TORRENT.swig(),
                    AlertType.METADATA_RECEIVED.swig(),
                    AlertType.PIECE_FINISHED.swig(),
                    AlertType.TORRENT_ERROR.swig(),
                    AlertType.TRACKER_REPLY.swig(),
                    AlertType.TRACKER_ERROR.swig(),
                    AlertType.TRACKER_WARNING.swig(),
                    AlertType.STATE_CHANGED.swig(),
                )
            } catch (error: Throwable) {
                Log.e(LOG_TAG, "Error registrando tipos de alerta (${error::class.java.simpleName})")
                IntArray(0)
            }
        }

        override fun alert(alert: Alert<*>) {
            // Todo callback invocado desde el hilo nativo/alertas debe quedar blindado con try/catch(Throwable).
            try {
                val generation = activeAlertGeneration.get()
                if (!isGenerationActive(generation)) return
                when (alert.type()) {
                    AlertType.ADD_TORRENT -> {
                        BreadcrumbLogger.log("alert_add_torrent")
                        val addAlert = alert as? AddTorrentAlert ?: return
                        // Extraer ÚNICAMENTE valores JVM inmutables de forma síncrona mientras el
                        // búfer nativo de alertas sigue vivo. Nunca pasar `addAlert.handle()` fuera
                        // de este callback.
                        val err = runCatching { addAlert.error() }.getOrNull()
                        val hasError = err?.isError == true
                        val errCode = err?.value ?: 0
                        val errMsg = err?.message.orEmpty()
                        val infoHashHex = if (!hasError) extractAlertHandleHashHex(addAlert) else null
                        val event = AddTorrentAlertEvent(
                            infoHashHex = infoHashHex,
                            hasError = hasError,
                            errorCodeValue = errCode,
                            errorMessage = errMsg,
                        )
                        engineScope.launch {
                            handleAddTorrentOnEngineThread(generation, event)
                        }
                    }

                    AlertType.METADATA_RECEIVED -> {
                        BreadcrumbLogger.log("alert_metadata_received")
                        val metaAlert = alert as? MetadataReceivedAlert ?: return
                        val infoHashHex = extractAlertHandleHashHex(metaAlert)
                        engineScope.launch {
                            handleMetadataReceivedOnEngineThread(generation, infoHashHex)
                        }
                    }

                    AlertType.PIECE_FINISHED -> {
                        val pieceAlert = alert as? PieceFinishedAlert ?: return
                        val pieceIndex = runCatching { pieceAlert.pieceIndex() }.getOrDefault(-1)
                        if (pieceIndex >= 0) {
                            loggedPieceFinishedCount += 1
                            if (loggedPieceFinishedCount <= 3 || loggedPieceFinishedCount % 25 == 0) {
                                BreadcrumbLogger.log(
                                    "alert_piece_finished",
                                    "piece=$pieceIndex count=$loggedPieceFinishedCount",
                                )
                            }
                            pieceLock.withLock {
                                completedPieces.set(pieceIndex)
                                pieceCondition.signalAll()
                            }
                            engineScope.launch {
                                evaluateBufferingAndReadyStateOnEngineThread(generation)
                            }
                        }
                    }

                    AlertType.TRACKER_REPLY -> {
                        val replyAlert = alert as? TrackerReplyAlert ?: return
                        val trackerUrl = runCatching { replyAlert.trackerUrl().orEmpty() }.getOrDefault("")
                        val numPeers = runCatching { replyAlert.numPeers() }.getOrDefault(0)
                        val host = TorrentTrackerMerger.extractTrackerHost(trackerUrl)
                        if (host.isNotBlank()) {
                            trackerOutcomes[host] = TrackerStatus.OK
                            TorrentDiagnosticsLog.logTrackerResult(host, "ok", "peers=$numPeers")
                        }
                    }

                    AlertType.TRACKER_ERROR -> {
                        val errAlert = alert as? TrackerErrorAlert ?: return
                        val trackerUrl = runCatching { errAlert.trackerUrl().orEmpty() }.getOrDefault("")
                        val errCode = runCatching { errAlert.error()?.value ?: 0 }.getOrDefault(0)
                        val errMsg = runCatching {
                            errAlert.errorMessage()?.takeIf { it.isNotBlank() }
                                ?: errAlert.error()?.message.orEmpty()
                        }.getOrDefault("")
                        val host = TorrentTrackerMerger.extractTrackerHost(trackerUrl)
                        if (host.isNotBlank()) {
                            trackerOutcomes[host] = TrackerStatus.FAILED
                            val lower = errMsg.lowercase()
                            val statusLabel = if (lower.contains("timed out") || lower.contains("timeout")) {
                                "timeout"
                            } else {
                                "error"
                            }
                            TorrentDiagnosticsLog.logTrackerResult(
                                host,
                                statusLabel,
                                "code=$errCode ${errMsg.take(60)}".trim(),
                            )
                        }
                    }

                    AlertType.TRACKER_WARNING -> {
                        val warnAlert = alert as? TrackerWarningAlert ?: return
                        val trackerUrl = runCatching { warnAlert.trackerUrl().orEmpty() }.getOrDefault("")
                        val msg = runCatching { warnAlert.warningMessage().orEmpty() }.getOrDefault("")
                        val host = TorrentTrackerMerger.extractTrackerHost(trackerUrl)
                        if (host.isNotBlank()) {
                            TorrentDiagnosticsLog.logTrackerResult(host, "warn", msg.take(60))
                        }
                    }

                    AlertType.STATE_CHANGED -> {
                        val stateAlert = alert as? StateChangedAlert ?: return
                        val prev = runCatching { stateAlert.prevState?.name ?: "?" }.getOrDefault("?")
                        val curr = runCatching { stateAlert.state?.name ?: "?" }.getOrDefault("?")
                        if (prev != curr) {
                            TorrentDiagnosticsLog.logStateChange("lt:$prev", "lt:$curr")
                        }
                    }

                    AlertType.TORRENT_ERROR -> {
                        val errAlert = alert as? TorrentErrorAlert ?: return
                        val errMsg = runCatching { errAlert.message().orEmpty().lowercase() }.getOrDefault("")
                        val type = when {
                            errMsg.contains("no space") || errMsg.contains("enospc") ->
                                TorrentErrorType.INSUFFICIENT_STORAGE
                            else -> TorrentErrorType.UNKNOWN
                        }
                        BreadcrumbLogger.log("alert_torrent_error", "type=${type.name}")
                        TorrentDiagnosticsLog.logEvent("ERROR", "torrent_error_alert type=${type.name} msg=${errMsg.take(80)}")
                        Log.w(LOG_TAG, "Error en sesión torrent: type=$type")
                        engineScope.launch {
                            emitErrorOnEngineThread(generation, type, TorrentErrorMapper.messageFor(type))
                        }
                    }

                    else -> Unit
                }
            } catch (error: Throwable) {
                BreadcrumbLogger.log("alert_callback_exception", "class=${error::class.java.simpleName}")
                Log.e(LOG_TAG, "Excepción atrapada en callback de alerta (${error::class.java.simpleName})")
            }
        }
    }

    /**
     * Lee el infohash hex de un alert de forma síncrona sin permitir que el `TorrentHandle`
     * no-propietario (`swigCMemOwn = false`) escape fuera de `AlertListener.alert()`.
     */
    private fun extractAlertHandleHashHex(alert: TorrentAlert<*>): String? = runCatching {
        val borrowedHandle = alert.handle()
        if (!borrowedHandle.isValid) return@runCatching null
        val hashes = runCatching { borrowedHandle.swig().info_hashes() }.getOrNull()
        val hex = when {
            hashes != null && hashes.has_v1() -> Sha1Hash(hashes.v1).toHex()
            hashes != null && hashes.has_v2() -> Sha256Hash(hashes.v2).toHex()
            else -> borrowedHandle.infoHash().toHex()
        }
        TorrentLookupKey.fromHex(hex)?.hex
    }.getOrNull()

    /**
     * Obtiene un `TorrentHandle` propietario (`swigCMemOwn = true`) desde `SessionManager`
     * mediante `find_torrent`, seguro durante toda la vida de la sesión.
     */
    private fun findOwnedTorrentHandleOnEngineThread(
        manager: SessionManager,
        preferredHashHex: String?,
    ): TorrentHandle? {
        val key = TorrentLookupKey.fromHex(preferredHashHex)
            ?: TorrentLookupKey.fromHex(activeInfoHashHex)
            ?: return null

        BreadcrumbLogger.log("lt_find_owned_handle_begin", "kind=${key.kind.name}")
        val ownedHandle = runCatching {
            when (key.kind) {
                TorrentInfoHashKind.SHA1_V1 -> {
                    manager.find(Sha1Hash.parseHex(key.hex))
                }
                TorrentInfoHashKind.SHA256_V2 -> {
                    val raw = manager.swig()?.find_torrent(Sha256Hash.parseHex(key.hex).swig())
                    if (raw != null && raw.is_valid()) TorrentHandle(raw) else null
                }
            }
        }.getOrNull()
        val isValid = ownedHandle != null && runCatching { ownedHandle.isValid }.getOrDefault(false)
        BreadcrumbLogger.log("lt_find_owned_handle_ok", "valid=$isValid")
        return if (isValid) ownedHandle else null
    }

    private fun resolveOwnedHandleOnEngineThread(preferredHashHex: String?): TorrentHandle? {
        val existing = torrentHandle
        if (existing != null && runCatching { existing.isValid }.getOrDefault(false)) {
            return existing
        }
        val manager = sessionManager ?: return null
        val found = findOwnedTorrentHandleOnEngineThread(manager, preferredHashHex)
        if (found != null) {
            torrentHandle = found
        }
        return found
    }

    private fun handleAddTorrentOnEngineThread(
        generation: Long,
        event: AddTorrentAlertEvent,
    ) {
        if (!isGenerationActive(generation)) return
        try {
            if (event.hasError) {
                if (event.isDuplicateTorrentError() && !retriedDuplicateForGeneration) {
                    val manager = sessionManager
                    val magnet = pendingMagnetInput
                    val dir = sessionDir
                    if (manager != null && magnet != null && dir != null) {
                        retriedDuplicateForGeneration = true
                        removeExistingHandleIfDuplicateOnEngineThread(
                            manager = manager,
                            infoHashHex = event.infoHashHex ?: activeInfoHashHex,
                            deleteData = false,
                        )
                        torrentHandle = null
                        BreadcrumbLogger.log("duplicate_handled", "action=readd_fresh")
                        TorrentDiagnosticsLog.logEvent("ENGINE", "duplicate_handle_removed -> readd_fresh")
                        addTorrentFromMagnetOnEngineThread(generation, manager, magnet, dir)
                        return
                    }
                }
                val errType = event.classifyErrorType()
                BreadcrumbLogger.log(
                    "add_torrent_alert_error",
                    "code=${event.errorCodeValue} type=${errType.name}",
                )
                TorrentDiagnosticsLog.logEvent(
                    "ERROR",
                    "add_torrent_error code=${event.errorCodeValue} type=${errType.name} msg=${event.errorMessage.take(60)}",
                )
                emitErrorOnEngineThread(generation, errType, TorrentErrorMapper.messageFor(errType))
                return
            }

            if (activeInfoHashHex.isBlank() && !event.infoHashHex.isNullOrBlank()) {
                activeInfoHashHex = event.infoHashHex
            }

            val handle = resolveOwnedHandleOnEngineThread(event.infoHashHex) ?: return
            runCatching {
                BreadcrumbLogger.log("lt_set_max_connections_begin")
                handle.swig().set_max_connections(activeProfile.maxConnectionsPerTorrent)
                BreadcrumbLogger.log("lt_set_max_connections_ok")
            }

            // En reinicio limpio (o al añadir un handle fresco) forzar anuncio inmediato a trackers + DHT.
            if (forceAnnounceOnAddTorrent) {
                forceAnnounceOnAddTorrent = false
                forceReannounceOnEngineThread(reason = "clean_restart_added")
            } else {
                runCatching { handle.swig().force_dht_announce() }
            }

            val snapshot = extractMetadataSnapshotFromHandle(handle, ctx = "add_torrent")
            if (snapshot != null && snapshot.isValid && metadataSnapshot == null) {
                onMetadataReadyOnEngineThread(generation, snapshot, handle)
            } else {
                _state.update { current ->
                    if (current.status == TorrentEngineStatus.CONNECTING) {
                        current.copy(status = TorrentEngineStatus.DOWNLOADING_METADATA)
                    } else {
                        current
                    }
                }
            }
        } catch (error: Throwable) {
            BreadcrumbLogger.log("handle_add_torrent_exception", "class=${error::class.java.simpleName}")
            Log.e(LOG_TAG, "Error procesando ADD_TORRENT (${error::class.java.simpleName})")
            val (type, message) = TorrentErrorMapper.mapThrowable(error)
            emitErrorOnEngineThread(generation, type, message)
        }
    }

    private fun handleMetadataReceivedOnEngineThread(
        generation: Long,
        alertInfoHashHex: String?,
    ) {
        if (!isGenerationActive(generation)) return
        try {
            if (activeInfoHashHex.isBlank() && !alertInfoHashHex.isNullOrBlank()) {
                activeInfoHashHex = alertInfoHashHex
            }
            val handle = resolveOwnedHandleOnEngineThread(alertInfoHashHex) ?: return
            val snapshot = extractMetadataSnapshotFromHandle(handle, ctx = "metadata")
            if (snapshot != null && snapshot.isValid) {
                onMetadataReadyOnEngineThread(generation, snapshot, handle)
            }
        } catch (error: Throwable) {
            BreadcrumbLogger.log("handle_metadata_exception", "class=${error::class.java.simpleName}")
            Log.e(LOG_TAG, "Error procesando METADATA_RECEIVED (${error::class.java.simpleName})")
            val (type, message) = TorrentErrorMapper.mapThrowable(error)
            emitErrorOnEngineThread(generation, type, message)
        }
    }

    /**
     * Lee el `TorrentInfo` prestado (`torrent_file_ptr()`, `swigCMemOwn = false`), copia sus
     * metadatos en un [TorrentMetadataSnapshot] inmutable en Kotlin y descarta el puntero SWIG
     * de inmediato.
     */
    private fun extractMetadataSnapshotFromHandle(
        handle: TorrentHandle,
        ctx: String,
    ): TorrentMetadataSnapshot? {
        BreadcrumbLogger.log("lt_handle_torrent_file_begin", "ctx=$ctx")
        val borrowedInfo = runCatching { handle.torrentFile() }.getOrNull()
        val snapshot = if (borrowedInfo != null && borrowedInfo.isValid) {
            buildMetadataSnapshotFromInfo(borrowedInfo)
        } else {
            null
        }
        BreadcrumbLogger.log("lt_handle_torrent_file_ok", "hasInfo=${snapshot != null}")
        return snapshot
    }

    private fun buildMetadataSnapshotFromInfo(info: TorrentInfo): TorrentMetadataSnapshot? {
        val fileCount = runCatching { info.numFiles() }.getOrDefault(0)
        val pieceCount = runCatching { info.numPieces() }.getOrDefault(0)
        if (!info.isValid || fileCount <= 0 || pieceCount <= 0) return null
        val pieceLength = runCatching { info.pieceLength() }.getOrDefault(0).coerceAtLeast(16 * 1024)
        val name = runCatching { info.name() }.getOrNull()?.takeIf { it.isNotBlank() }
        val hashHex = extractInfoHashHex(info)
        val files = extractTorrentFiles(info)
        return TorrentMetadataSnapshot(
            name = name,
            infoHashHex = hashHex,
            numFiles = fileCount,
            numPieces = pieceCount,
            pieceLengthBytes = pieceLength,
            files = files,
        )
    }

    private fun onMetadataReadyOnEngineThread(
        generation: Long,
        snapshot: TorrentMetadataSnapshot,
        handle: TorrentHandle,
    ) {
        if (metadataSnapshot != null || !isGenerationActive(generation)) return
        if (!snapshot.isValid) return

        val fileCount = snapshot.numFiles
        val pieceCount = snapshot.numPieces
        BreadcrumbLogger.log("metadata_received", "files=$fileCount pieces=$pieceCount")
        metadataSnapshot = snapshot
        if (activeInfoHashHex.isBlank() && snapshot.infoHashHex.isNotBlank()) {
            activeInfoHashHex = snapshot.infoHashHex
        }

        // Ignorar todos los archivos inicialmente solo después de confirmar que los metadatos están listos.
        val allIgnored = Priority.array(Priority.IGNORE, fileCount)
        runCatching {
            BreadcrumbLogger.log("lt_prioritize_files_ignore_begin", "files=$fileCount")
            handle.prioritizeFiles(allIgnored)
            BreadcrumbLogger.log("lt_prioritize_files_ignore_ok")
        }

        val files = snapshot.files
        BreadcrumbLogger.log("file_list_size", "count=${files.size}")
        // Validar fileIdx contra el número real de archivos; rechazar samples/archivos/BDMV.
        val validatedPreferredIdx = preferredFileIndex?.takeIf { it in 0 until fileCount }
        val chosen = when (
            val outcome = TorrentFileSelector.selectPlayableVideoOutcome(files, validatedPreferredIdx)
        ) {
            is TorrentPlayableSelectionOutcome.Selected -> outcome.file
            is TorrentPlayableSelectionOutcome.NoDirectVideo -> {
                BreadcrumbLogger.log(
                    "file_selected_none",
                    "reason=${outcome.reason} archiveOrDisc=${outcome.hasArchivesOrDiscStructure}",
                )
                TorrentDiagnosticsLog.logEvent("META", "no_direct_video reason=${outcome.reason}")
                emitErrorOnEngineThread(
                    generation = generation,
                    type = TorrentErrorType.NO_DIRECT_VIDEO,
                    message = TorrentErrorMapper.messageFor(TorrentErrorType.NO_DIRECT_VIDEO),
                )
                return
            }
        }

        TorrentDiagnosticsLog.logMetadataReceived(
            files = fileCount,
            pieces = pieceCount,
            pieceSizeBytes = snapshot.pieceLengthBytes.toLong(),
            selectedFileIdx = chosen.index,
        )
        BreadcrumbLogger.log(
            "file_selected",
            "index=${chosen.index} sizeMB=${chosen.sizeBytes / (1024L * 1024L)} pieces=${chosen.firstPiece}..${chosen.lastPiece}",
        )
        configureSelectedFileOnEngineThread(generation, snapshot, handle, chosen)
    }

    private fun configureSelectedFileOnEngineThread(
        generation: Long,
        snapshot: TorrentMetadataSnapshot,
        handle: TorrentHandle,
        chosen: TorrentVideoFile,
    ) {
        if (!isGenerationActive(generation)) return
        val dir = sessionDir ?: return
        val fileCount = snapshot.numFiles
        if (chosen.index !in 0 until fileCount) {
            emitErrorOnEngineThread(
                generation = generation,
                type = TorrentErrorType.UNSUPPORTED_FILE,
                message = TorrentErrorMapper.messageFor(TorrentErrorType.UNSUPPORTED_FILE),
            )
            return
        }

        val availableBytes = availableStorageProvider(dir)
        val storageCheck = TorrentPreflightChecker.checkStorageForSelectedFile(
            availableStorageBytes = availableBytes,
            selectedFileSizeBytes = chosen.sizeBytes,
        )
        if (storageCheck is TorrentPreflightResult.Blocked) {
            BreadcrumbLogger.log("storage_for_file_blocked", "type=${storageCheck.errorType.name}")
            emitErrorOnEngineThread(generation, storageCheck.errorType, storageCheck.message)
            return
        }

        selectedFile = chosen
        headReadyAtMs = 0L
        lastWindowStartPiece = -1

        // Priorizar únicamente el archivo elegido; todos los demás quedan con prioridad 0 (IGNORE).
        val priorityMask = TorrentFileSelector.buildFilePriorityMask(fileCount, chosen.index)
        val filePriorities = Array(priorityMask.size) { idx ->
            if (priorityMask[idx] > 0) Priority.DEFAULT else Priority.IGNORE
        }
        runCatching {
            BreadcrumbLogger.log("lt_prioritize_files_selected_begin", "index=${chosen.index}")
            handle.prioritizeFiles(filePriorities)
            BreadcrumbLogger.log("lt_prioritize_files_selected_ok")
        }
        runCatching {
            BreadcrumbLogger.log("lt_set_flags_begin")
            handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            BreadcrumbLogger.log("lt_set_flags_ok")
        }

        val targetDiskFile = File(dir, chosen.path)
        val pieceAccess = LiveTorrentPieceAccess(
            generation = generation,
            file = targetDiskFile,
            fileSizeBytes = chosen.sizeBytes,
            fileOffsetBytes = chosen.offsetBytes,
            pieceLengthBytes = snapshot.pieceLengthBytes.coerceAtLeast(16 * 1024),
            firstPieceIndex = chosen.firstPiece,
            lastPieceIndex = chosen.lastPiece,
        )
        activePieceAccess = pieceAccess

        // Sincronizar piezas ya descargadas (reutilización de caché al reabrir/reintentar).
        syncCompletedPiecesFromHandleOnEngineThread(handle, chosen.firstPiece, chosen.lastPiece)
        applySlidingPieceWindowOnEngineThread(chosen.firstPiece, force = true)
        runCatching {
            BreadcrumbLogger.log("lt_handle_resume_begin")
            handle.resume()
            BreadcrumbLogger.log("lt_handle_resume_ok")
        }

        BreadcrumbLogger.log("lt_handle_status_begin", "ctx=configure")
        val status = runCatching { handle.status() }.getOrNull()
        BreadcrumbLogger.log("lt_handle_status_ok", "peers=${status?.numPeers() ?: 0}")
        val counts = snapshotTrackerCounts()
        val dhtNodes = readDhtNodesOnEngineThread()
        _state.value = TorrentEngineState(
            status = TorrentEngineStatus.BUFFERING,
            phase = TorrentPlaybackPhase.BUFFERING,
            title = snapshot.name ?: chosen.name,
            selectedFileName = chosen.name,
            selectedFileIndex = chosen.index,
            infoHashHex = activeInfoHashHex.takeIf { it.isNotBlank() },
            progressPercent = computeOverallFileProgressPercent(pieceAccess),
            bufferedPercent = computeInitialBufferPercent(pieceAccess, peakWireDownloadedBytes),
            downloadedBytes = peakDownloadedBytes,
            wireDownloadedBytes = peakWireDownloadedBytes,
            pieceLengthBytes = pieceAccess.pieceLengthBytes,
            downloadSpeedBytesPerSec = status?.downloadPayloadRate()?.toLong()?.coerceAtLeast(0L) ?: 0L,
            peers = status?.numPeers() ?: 0,
            seeds = status?.numSeeds() ?: 0,
            dhtNodes = dhtNodes,
            trackersWorking = counts.working,
            trackersTotal = counts.total,
            trackersFailed = counts.failed,
            isNetworkLost = systemResources.isNetworkCurrentlyLost(),
            isLowMemory = isLowMemoryFlag,
            canonicalProgressKey = TorrentSourceParser.canonicalProgressKey(activeInfoHashHex, chosen.index),
        )
        evaluateBufferingAndReadyStateOnEngineThread(generation)
    }

    private fun syncCompletedPiecesFromHandleOnEngineThread(
        handle: TorrentHandle,
        firstPiece: Int,
        lastPiece: Int,
    ) {
        if (!handle.isValid || firstPiece < 0 || lastPiece < firstPiece) return
        val totalPieces = metadataSnapshot?.numPieces ?: return
        val clampedLast = min(lastPiece, totalPieces - 1)
        BreadcrumbLogger.log("lt_have_piece_sync_begin", "range=$firstPiece..$clampedLast")
        val found = mutableListOf<Int>()
        for (p in firstPiece..clampedLast) {
            if (runCatching { handle.havePiece(p) }.getOrDefault(false)) {
                found.add(p)
            }
        }
        BreadcrumbLogger.log("lt_have_piece_sync_ok", "found=${found.size}")
        if (found.isNotEmpty()) {
            TorrentDiagnosticsLog.logEvent("CACHE", "reused_pieces=${found.size}")
            pieceLock.withLock {
                for (p in found) {
                    completedPieces.set(p)
                }
                pieceCondition.signalAll()
            }
        }
    }

    private fun applySlidingPieceWindowOnEngineThread(
        targetPiece: Int,
        force: Boolean = false,
    ) {
        val handle = torrentHandle?.takeIf { it.isValid } ?: return
        val access = activePieceAccess ?: return
        val totalPieces = metadataSnapshot?.numPieces?.takeIf { it > 0 } ?: return
        val clampedStart = targetPiece.coerceIn(access.firstPieceIndex, access.lastPieceIndex)

        if (!force && clampedStart == lastWindowStartPiece) return
        lastWindowStartPiece = clampedStart

        val readAheadWindowBytes = activeProfile.resolveReadAheadWindowBytes(activeConfig.bufferSize)
        val plan = TorrentPiecePriorityPlanner.planForPlaybackPosition(
            firstPieceIndex = access.firstPieceIndex,
            lastPieceIndex = access.lastPieceIndex,
            pieceLengthBytes = access.pieceLengthBytes,
            targetPieceIndex = clampedStart,
            readAheadWindowBytes = readAheadWindowBytes,
            headPriorityBytes = TorrentPiecePriorityPlanner.HEAD_PRIORITY_BYTES,
            tailPriorityBytes = TorrentPiecePriorityPlanner.TAIL_PRIORITY_BYTES,
            includeInitialHeadAndTail = !isPlayerReadyEmitted || clampedStart == access.firstPieceIndex,
        )

        runCatching {
            val priorities = Priority.array(Priority.IGNORE, totalPieces)

            // Mantener el resto del archivo seleccionado en LOW para no dejar sin solicitudes a
            // pares lentos mientras cabecera, cola (Cues MKV / moov MP4) y ventana avanzan con prioridad alta.
            for (p in access.firstPieceIndex..access.lastPieceIndex) {
                if (p in priorities.indices) {
                    priorities[p] = Priority.LOW
                }
            }

            // Priorizar últimos ~4 MB (átomo moov de MP4, Cues de MKV, índices AVI/TS)
            for (p in plan.tailPieces) {
                if (p in priorities.indices) {
                    priorities[p] = Priority.TOP_PRIORITY
                }
            }
            // Priorizar primeros ~8 MB al iniciar
            if (!isPlayerReadyEmitted || clampedStart == access.firstPieceIndex) {
                for (p in plan.headPieces) {
                    if (p in priorities.indices) {
                        priorities[p] = Priority.TOP_PRIORITY
                    }
                }
            }
            // Ventana secuencial dimensionada por el ajuste BufferSize sin exceder el tope de RAM
            for (p in plan.windowPieces) {
                if (p in priorities.indices) {
                    priorities[p] = if (p in plan.urgentPieces) Priority.TOP_PRIORITY else Priority.DEFAULT
                }
            }

            BreadcrumbLogger.log(
                "lt_prioritize_pieces_begin",
                "target=$clampedStart window=${plan.windowPieces.first}..${plan.windowPieces.last} tail=${plan.tailPieces.first}..${plan.tailPieces.last}",
            )
            handle.prioritizePieces(priorities)
            BreadcrumbLogger.log("lt_prioritize_pieces_ok")

            BreadcrumbLogger.log(
                "lt_set_piece_deadlines_begin",
                "urgent=${plan.urgentPieces.first}..${plan.urgentPieces.last} count=${plan.pieceDeadlinesMs.size}",
            )
            for ((pieceIdx, deadlineMs) in plan.pieceDeadlinesMs) {
                if (pieceIdx in 0 until totalPieces && !hasPieceOnEngineThread(pieceIdx, handle)) {
                    handle.setPieceDeadline(pieceIdx, deadlineMs)
                }
            }
            BreadcrumbLogger.log("piece_priorities_set", "start=$clampedStart end=${plan.windowPieces.last}")
        }
    }

    private fun startTelemetryMonitorOnEngineThread(
        generation: Long,
        initialDisplayName: String?,
    ) {
        monitorJob?.cancel()
        monitorJob = engineScope.launch {
            var pollCount = 0L
            while (isGenerationActive(generation)) {
                delay(TELEMETRY_POLL_INTERVAL_MS)
                if (!isGenerationActive(generation)) return@launch
                pollCount++

                val currentHandle = torrentHandle
                val shouldLogFirstPoll = !loggedFirstTelemetryStatus && currentHandle != null
                if (shouldLogFirstPoll) {
                    BreadcrumbLogger.log("lt_telemetry_valid_begin")
                }
                val handle = currentHandle?.takeIf { runCatching { it.isValid }.getOrDefault(false) }
                if (shouldLogFirstPoll) {
                    BreadcrumbLogger.log("lt_telemetry_valid_ok", "valid=${handle != null}")
                    BreadcrumbLogger.log("lt_telemetry_status_begin")
                }
                val status = runCatching { handle?.status() }.getOrNull()
                if (shouldLogFirstPoll) {
                    loggedFirstTelemetryStatus = true
                    BreadcrumbLogger.log(
                        "lt_telemetry_status_ok",
                        "peers=${status?.numPeers() ?: 0}",
                    )
                }
                val peers = status?.numPeers() ?: 0
                val seeds = status?.numSeeds() ?: 0
                val speed = status?.downloadPayloadRate()?.toLong()?.coerceAtLeast(0L) ?: 0L
                val dhtNodes = readDhtNodesOnEngineThread()
                val trackerCounts = snapshotTrackerCounts()
                val networkLost = systemResources.isNetworkCurrentlyLost()

                if (dhtNodes != lastLoggedDhtNodes &&
                    (lastLoggedDhtNodes <= 0 || kotlin.math.abs(dhtNodes - lastLoggedDhtNodes) >= 20)
                ) {
                    lastLoggedDhtNodes = dhtNodes
                    TorrentDiagnosticsLog.logDhtNodes(dhtNodes)
                    if (dhtNodes >= 10) {
                        sessionManager?.let { saveSessionStateOnEngineThread(it, force = false) }
                    }
                }

                // Instantánea de memoria cada 10 s (20 ticks x 500 ms).
                if (pollCount % MEMORY_SNAPSHOT_POLL_EVERY == 0L) {
                    val memSnapshot = TorrentDiagnosticsLog.logMemorySnapshot(appContext)
                    isLowMemoryFlag = memSnapshot.lowMemory
                }

                val current = _state.value
                when (current.status) {
                    TorrentEngineStatus.CONNECTING,
                    TorrentEngineStatus.DOWNLOADING_METADATA,
                    -> {
                        val nextStatus = if (peers > 0 || handle != null) {
                            TorrentEngineStatus.DOWNLOADING_METADATA
                        } else {
                            TorrentEngineStatus.CONNECTING
                        }
                        _state.value = current.copy(
                            status = nextStatus,
                            title = current.title ?: initialDisplayName,
                            peers = peers,
                            seeds = seeds,
                            dhtNodes = dhtNodes,
                            trackersWorking = trackerCounts.working,
                            trackersTotal = trackerCounts.total,
                            trackersFailed = trackerCounts.failed,
                            downloadSpeedBytesPerSec = speed,
                            isNetworkLost = networkLost,
                            isLowMemory = isLowMemoryFlag,
                        )
                    }

                    TorrentEngineStatus.BUFFERING -> {
                        val wantedDone = runCatching { status?.totalWantedDone() }.getOrNull()?.coerceAtLeast(0L)
                        val wirePayload = runCatching { status?.totalPayloadDownload() }.getOrNull()?.coerceAtLeast(0L)
                        evaluateBufferingAndReadyStateOnEngineThread(
                            generation = generation,
                            peersOverride = peers,
                            seedsOverride = seeds,
                            speedOverride = speed,
                            downloadedBytesOverride = wantedDone,
                            wireDownloadedBytesOverride = wirePayload,
                            dhtNodesOverride = dhtNodes,
                            trackerCountsOverride = trackerCounts,
                        )
                    }

                    TorrentEngineStatus.READY -> {
                        val access = activePieceAccess
                        val completedCount = access?.let { countCompletedFilePieces(it) } ?: current.completedPiecesCount
                        val overallProgress = access?.let { computeOverallFileProgressPercent(it) }
                            ?: current.progressPercent
                        val statusDone = runCatching { status?.totalWantedDone() }.getOrNull()?.coerceAtLeast(0L) ?: 0L
                        val wirePayload = runCatching { status?.totalPayloadDownload() }.getOrNull()?.coerceAtLeast(0L) ?: 0L
                        val pieceBytes = completedCount.toLong() * (access?.pieceLengthBytes?.toLong() ?: 0L)
                        peakDownloadedBytes = maxOf(peakDownloadedBytes, statusDone, pieceBytes)
                        peakWireDownloadedBytes = maxOf(peakWireDownloadedBytes, wirePayload, peakDownloadedBytes)
                        _state.value = current.copy(
                            progressPercent = overallProgress,
                            bufferedPercent = 100,
                            downloadedBytes = peakDownloadedBytes,
                            wireDownloadedBytes = peakWireDownloadedBytes,
                            pieceLengthBytes = access?.pieceLengthBytes ?: current.pieceLengthBytes,
                            completedPiecesCount = completedCount,
                            peers = peers,
                            seeds = seeds,
                            dhtNodes = dhtNodes,
                            trackersWorking = trackerCounts.working,
                            trackersTotal = trackerCounts.total,
                            trackersFailed = trackerCounts.failed,
                            downloadSpeedBytesPerSec = speed,
                            isSeekingBuffer = isWaitingForSeekPieces,
                            isNetworkLost = networkLost,
                            isLowMemory = isLowMemoryFlag,
                        )
                    }

                    TorrentEngineStatus.IDLE,
                    TorrentEngineStatus.CHECKING_RESOURCES,
                    TorrentEngineStatus.ERROR,
                    -> Unit
                }

                // Registro periódico de progreso cada 5 s (10 ticks x 500 ms).
                if (pollCount == 2L || pollCount % PROGRESS_LOG_POLL_EVERY == 0L) {
                    val firstPiecePct = _state.value.bufferedPercent
                    TorrentDiagnosticsLog.logProgress(
                        peers = peers,
                        seeds = seeds,
                        rateBytesPerSec = speed,
                        firstPiecePercent = firstPiecePct,
                        dhtNodes = dhtNodes,
                        trackersWorking = trackerCounts.working,
                        trackersTotal = trackerCounts.total,
                    )
                }
            }
        }
    }

    private fun readDhtNodesOnEngineThread(): Int {
        val manager = sessionManager ?: return 0
        return runCatching { manager.dhtNodes().toInt().coerceAtLeast(0) }.getOrDefault(0)
    }

    private data class TrackerCounts(
        val working: Int,
        val total: Int,
        val failed: Int,
    )

    private fun snapshotTrackerCounts(): TrackerCounts {
        var working = 0
        var failed = 0
        val total = trackerOutcomes.size
        for (status in trackerOutcomes.values) {
            when (status) {
                TrackerStatus.OK -> working++
                TrackerStatus.FAILED -> failed++
                TrackerStatus.PENDING -> Unit
            }
        }
        return TrackerCounts(working = working, total = total, failed = failed)
    }

    private fun evaluateBufferingAndReadyStateOnEngineThread(
        generation: Long,
        peersOverride: Int? = null,
        seedsOverride: Int? = null,
        speedOverride: Long? = null,
        downloadedBytesOverride: Long? = null,
        wireDownloadedBytesOverride: Long? = null,
        dhtNodesOverride: Int? = null,
        trackerCountsOverride: TrackerCounts? = null,
    ) {
        if (!isGenerationActive(generation) || isPlayerReadyEmitted) return
        val access = activePieceAccess ?: return
        val chosen = selectedFile ?: return
        val handle = torrentHandle?.takeIf { it.isValid }
        val status = if (peersOverride == null ||
            seedsOverride == null ||
            speedOverride == null ||
            downloadedBytesOverride == null ||
            wireDownloadedBytesOverride == null
        ) {
            runCatching { handle?.status() }.getOrNull()
        } else {
            null
        }
        val peers = peersOverride ?: status?.numPeers() ?: 0
        val seeds = seedsOverride ?: status?.numSeeds() ?: 0
        val speed = speedOverride ?: status?.downloadPayloadRate()?.toLong()?.coerceAtLeast(0L) ?: 0L
        val statusWantedDone = downloadedBytesOverride
            ?: runCatching { status?.totalWantedDone() }.getOrNull()?.coerceAtLeast(0L)
            ?: 0L
        val statusWirePayload = wireDownloadedBytesOverride
            ?: runCatching { status?.totalPayloadDownload() }.getOrNull()?.coerceAtLeast(0L)
            ?: 0L
        val dhtNodes = dhtNodesOverride ?: readDhtNodesOnEngineThread()
        val trackerCounts = trackerCountsOverride ?: snapshotTrackerCounts()
        val networkLost = systemResources.isNetworkCurrentlyLost()

        val requiredHeadPieces = requiredInitialHeadPieces(access)
        val headReady = (access.firstPieceIndex until (access.firstPieceIndex + requiredHeadPieces))
            .all { hasPieceOnEngineThread(it, handle) }

        val tailStart = (access.lastPieceIndex - 1).coerceAtLeast(access.firstPieceIndex)
        val tailReady = (tailStart..access.lastPieceIndex).all { hasPieceOnEngineThread(it, handle) }

        val now = System.currentTimeMillis()
        if (headReady && headReadyAtMs == 0L) {
            headReadyAtMs = now
        }
        val tailFallbackElapsed = headReadyAtMs > 0L && (now - headReadyAtMs >= TAIL_FALLBACK_WAIT_MS)
        val completedCount = countCompletedFilePieces(access)
        val overallProgress = computeOverallFileProgressPercent(access)
        val estimatedPieceBytes = completedCount.toLong() * access.pieceLengthBytes.toLong()
        peakDownloadedBytes = maxOf(peakDownloadedBytes, statusWantedDone, estimatedPieceBytes)
        peakWireDownloadedBytes = maxOf(peakWireDownloadedBytes, statusWirePayload, peakDownloadedBytes)

        if (headReady && (tailReady || tailFallbackElapsed) && access.file.exists()) {
            isPlayerReadyEmitted = true
            BreadcrumbLogger.log("torrent_ready_for_player", "peers=$peers")
            TorrentDiagnosticsLog.logEvent(
                "READY",
                "player_ready peers=$peers seeds=$seeds tailReady=$tailReady dht=$dhtNodes",
            )
            _state.value = TorrentEngineState(
                status = TorrentEngineStatus.READY,
                phase = TorrentPlaybackPhase.PLAYING,
                title = _state.value.title ?: chosen.name,
                selectedFileName = chosen.name,
                selectedFileIndex = chosen.index,
                infoHashHex = activeInfoHashHex.takeIf { it.isNotBlank() },
                progressPercent = overallProgress,
                bufferedPercent = 100,
                downloadedBytes = peakDownloadedBytes,
                wireDownloadedBytes = peakWireDownloadedBytes,
                pieceLengthBytes = access.pieceLengthBytes,
                completedPiecesCount = completedCount,
                downloadSpeedBytesPerSec = speed,
                peers = peers,
                seeds = seeds,
                dhtNodes = dhtNodes,
                trackersWorking = trackerCounts.working,
                trackersTotal = trackerCounts.total,
                trackersFailed = trackerCounts.failed,
                isNetworkLost = networkLost,
                isLowMemory = isLowMemoryFlag,
                isSeekingBuffer = false,
                playableSource = access,
                canonicalProgressKey = TorrentSourceParser.canonicalProgressKey(activeInfoHashHex, chosen.index),
            )
        } else {
            val pct = computeInitialBufferPercent(access, peakWireDownloadedBytes)
            _state.value = _state.value.copy(
                status = TorrentEngineStatus.BUFFERING,
                selectedFileName = chosen.name,
                selectedFileIndex = chosen.index,
                progressPercent = overallProgress,
                bufferedPercent = pct,
                downloadedBytes = peakDownloadedBytes,
                wireDownloadedBytes = peakWireDownloadedBytes,
                pieceLengthBytes = access.pieceLengthBytes,
                completedPiecesCount = completedCount,
                downloadSpeedBytesPerSec = speed,
                peers = peers,
                seeds = seeds,
                dhtNodes = dhtNodes,
                trackersWorking = trackerCounts.working,
                trackersTotal = trackerCounts.total,
                trackersFailed = trackerCounts.failed,
                isNetworkLost = networkLost,
                isLowMemory = isLowMemoryFlag,
                canonicalProgressKey = TorrentSourceParser.canonicalProgressKey(activeInfoHashHex, chosen.index),
            )
        }
    }

    private fun requiredInitialHeadPieces(access: TorrentPieceAccess): Int {
        val totalFilePieces = (access.lastPieceIndex - access.firstPieceIndex + 1).coerceAtLeast(1)
        val targetBytes = min(activeProfile.initialBufferTargetBytes, access.fileSizeBytes.coerceAtLeast(1L))
        val needed = ceil(targetBytes.toDouble() / access.pieceLengthBytes.coerceAtLeast(1).toDouble())
            .toInt()
            .coerceAtLeast(1)
        return min(needed, totalFilePieces)
    }

    private fun computeInitialBufferPercent(
        access: TorrentPieceAccess,
        wireDownloadedBytes: Long = 0L,
    ): Int {
        val required = requiredInitialHeadPieces(access)
        var done = 0
        for (p in access.firstPieceIndex until (access.firstPieceIndex + required)) {
            if (hasPieceCached(p)) done++
        }
        val piecePct = ((done * 100) / required.coerceAtLeast(1)).coerceIn(0, 99)
        val targetBytes = (required.toLong() * access.pieceLengthBytes.coerceAtLeast(1).toLong())
            .coerceAtLeast(activeProfile.initialBufferTargetBytes)
            .coerceAtMost(access.fileSizeBytes.coerceAtLeast(1L))
        val wirePct = if (wireDownloadedBytes > 0L && targetBytes > 0L) {
            ((wireDownloadedBytes * 95L) / targetBytes).toInt().coerceIn(0, 95)
        } else {
            0
        }
        return maxOf(piecePct, wirePct).coerceIn(0, 99)
    }

    private fun countCompletedFilePieces(access: TorrentPieceAccess): Int {
        var done = 0
        pieceLock.withLock {
            var idx = completedPieces.nextSetBit(access.firstPieceIndex)
            while (idx in access.firstPieceIndex..access.lastPieceIndex) {
                done++
                idx = completedPieces.nextSetBit(idx + 1)
            }
        }
        return done
    }

    private fun computeOverallFileProgressPercent(access: TorrentPieceAccess): Int {
        val totalPieces = (access.lastPieceIndex - access.firstPieceIndex + 1).coerceAtLeast(1)
        val done = countCompletedFilePieces(access)
        return ((done * 100) / totalPieces).coerceIn(0, 100)
    }

    private fun hasPieceCached(pieceIndex: Int): Boolean {
        if (pieceIndex < 0) return false
        return pieceLock.withLock { completedPieces.get(pieceIndex) }
    }

    private fun hasPieceOnEngineThread(
        pieceIndex: Int,
        handle: TorrentHandle?,
    ): Boolean {
        if (pieceIndex < 0) return false
        if (hasPieceCached(pieceIndex)) return true
        val validHandle = handle?.takeIf { it.isValid } ?: return false
        val liveHas = runCatching { validHandle.havePiece(pieceIndex) }.getOrDefault(false)
        if (liveHas) {
            pieceLock.withLock {
                completedPieces.set(pieceIndex)
                pieceCondition.signalAll()
            }
        }
        return liveHas
    }

    private fun extractInfoHashHex(info: TorrentInfo): String {
        val hashes = runCatching { info.swig().info_hashes() }.getOrNull()
        val preferred = when {
            hashes != null && hashes.has_v1() -> runCatching { Sha1Hash(hashes.v1).toHex() }.getOrNull()
            hashes != null && hashes.has_v2() -> runCatching { Sha256Hash(hashes.v2).toHex() }.getOrNull()
            else -> null
        }
        val best = preferred ?: runCatching { info.infoHashes().getBest().toHex() }.getOrNull()
        val fallback = runCatching { info.infoHash().toHex() }.getOrNull()
        return (best ?: fallback).orEmpty().lowercase()
    }

    private fun extractTorrentFiles(info: TorrentInfo): List<TorrentVideoFile> {
        val storage = info.files()
        val count = info.numFiles().coerceAtLeast(0)
        val pieceLength = info.pieceLength().coerceAtLeast(1).toLong()
        val totalPieces = info.numPieces().coerceAtLeast(1)

        return buildList(count) {
            for (index in 0 until count) {
                val size = runCatching { storage.fileSize(index) }.getOrDefault(0L).coerceAtLeast(0L)
                val offset = runCatching { storage.fileOffset(index) }.getOrDefault(0L).coerceAtLeast(0L)
                val path = runCatching { storage.filePath(index).orEmpty() }.getOrDefault("")
                val name = runCatching { storage.fileName(index).orEmpty() }.getOrDefault("").ifBlank {
                    path.substringAfterLast('/').substringAfterLast('\\')
                }
                val firstPiece = (offset / pieceLength).toInt().coerceIn(0, totalPieces - 1)
                val lastByte = (offset + (size - 1L).coerceAtLeast(0L))
                val lastPiece = (lastByte / pieceLength).toInt().coerceIn(firstPiece, totalPieces - 1)
                add(
                    TorrentVideoFile(
                        index = index,
                        name = name,
                        path = path,
                        sizeBytes = size,
                        offsetBytes = offset,
                        firstPiece = firstPiece,
                        lastPiece = lastPiece,
                    ),
                )
            }
        }
    }

    private fun emitErrorOnEngineThread(
        generation: Long,
        type: TorrentErrorType,
        message: String,
    ) {
        if (!isGenerationActive(generation)) return
        val previous = _state.value
        val counts = snapshotTrackerCounts()
        val dht = readDhtNodesOnEngineThread()
        TorrentDiagnosticsLog.logEvent(
            "ERROR",
            "emit type=${type.name} peers=${previous.peers} dht=$dht trk=${counts.working}/${counts.total}",
        )
        // Retirar solo el handle sin destruir la sesión persistente ni borrar piezas ya bajadas
        // (las piezas se limpian al salir si `deleteOnExit == true`).
        removeActiveTorrentOnEngineThread(deleteData = false, resetState = false)
        if (!isGenerationActive(generation)) return
        _state.value = TorrentEngineState(
            status = TorrentEngineStatus.ERROR,
            phase = TorrentPlaybackPhase.ERROR,
            title = previous.title,
            selectedFileName = previous.selectedFileName,
            selectedFileIndex = previous.selectedFileIndex,
            infoHashHex = previous.infoHashHex,
            pieceLengthBytes = previous.pieceLengthBytes,
            peers = previous.peers,
            seeds = previous.seeds,
            dhtNodes = dht,
            trackersWorking = counts.working,
            trackersTotal = counts.total,
            trackersFailed = counts.failed,
            isLowMemory = isLowMemoryFlag,
            errorType = type,
            errorMessage = message,
        )
    }

    /**
     * Acceso de piezas seguro para el hilo lector de Media3 ([TorrentDataSource]):
     * nunca invoca JNI directamente sobre `TorrentHandle`; consulta solo el [BitSet] sincronizado
     * y despacha repriorizaciones hacia el hilo único del motor.
     */
    private inner class LiveTorrentPieceAccess(
        private val generation: Long,
        override val file: File,
        override val fileSizeBytes: Long,
        override val fileOffsetBytes: Long,
        override val pieceLengthBytes: Int,
        override val firstPieceIndex: Int,
        override val lastPieceIndex: Int,
    ) : TorrentPieceAccess {

        override fun hasPiece(pieceIndex: Int): Boolean = hasPieceCached(pieceIndex)

        override fun prioritizeForByteOffset(byteOffsetInFile: Long) {
            if (!isGenerationActive(generation)) return
            val targetPiece = pieceIndexForFileByte(byteOffsetInFile)
            engineScope.launch {
                if (!isGenerationActive(generation)) return@launch
                applySlidingPieceWindowOnEngineThread(targetPiece)
            }
        }

        override fun awaitPiece(
            pieceIndex: Int,
            timeoutMs: Long,
            isCancelled: () -> Boolean,
        ): Boolean {
            if (hasPieceCached(pieceIndex)) return true
            val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(500L))
            // Solicitar al hilo del motor comprobar si la pieza ya existe en libtorrent.
            engineScope.launch {
                if (!isGenerationActive(generation)) return@launch
                hasPieceOnEngineThread(pieceIndex, torrentHandle)
            }
            pieceLock.withLock {
                while (isGenerationActive(generation) && !isCancelled()) {
                    if (completedPieces.get(pieceIndex)) return true
                    val remainingNanos = deadlineNanos - System.nanoTime()
                    if (remainingNanos <= 0L) return false
                    val waitNanos = min(remainingNanos, TimeUnit.MILLISECONDS.toNanos(400L))
                    try {
                        pieceCondition.awaitNanos(waitNanos)
                    } catch (_: InterruptedException) {
                        return false
                    }
                }
                return false
            }
        }
    }

    companion object {
        private const val LOG_TAG = "CineTV_Torrent"
        private const val TELEMETRY_POLL_INTERVAL_MS = 500L
        private const val PROGRESS_LOG_POLL_EVERY = 10L // cada 5 s
        private const val MEMORY_SNAPSHOT_POLL_EVERY = 20L // cada 10 s
        private const val TAIL_FALLBACK_WAIT_MS = 6_000L
        private const val CLEAN_RESTART_HANDLE_SETTLE_MS = 150L
        private const val SESSION_STATE_FILE_NAME = "lt_session.state"
        private const val MAX_SESSION_STATE_BYTES = 512 * 1024L
        private const val SESSION_STATE_SAVE_INTERVAL_MS = 3 * 60 * 1000L

        private fun createDedicatedEngineDispatcher(): CoroutineDispatcher =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "CineTV-TorrentEngine").apply {
                    isDaemon = true
                }
            }.asCoroutineDispatcher()
    }
}
