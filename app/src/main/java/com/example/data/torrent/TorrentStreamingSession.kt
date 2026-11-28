package com.example.data.torrent

import android.content.Context
import android.util.Log
import java.io.File
import java.util.BitSet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.ceil
import kotlin.math.min
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.PieceFinishedAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.swig.add_torrent_params
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.storage_mode_t

/**
 * Controlador de sesión de streaming de torrents basado en `libtorrent4j` (v2.1.0-38).
 *
 * - Se inicializa de forma perezosa SOLO cuando se abre un magnet o `.torrent`.
 * - Sin servicios en segundo plano: vive estrictamente dentro del ciclo de vida del reproductor.
 * - Aplica presupuestos estrictos para TV Boxes de 1 GB de RAM (hilos, conexiones, cola de disco,
 *   almacenamiento disperso y ventana deslizante acotada).
 * - Prioriza piezas iniciales + 2-3 piezas finales (moov/Cues) para inicio rápido y seek estable.
 * - Limpia sesión y borra todos los archivos temporales al salir.
 */
class TorrentStreamingSession(
    private val context: Context,
    private val sessionToken: String,
    private val userLowMemoryMode: Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val preflightSnapshotProvider: () -> TorrentResourceSnapshot = {
        TorrentPreflightChecker.readDeviceSnapshot(context, context.applicationContext.cacheDir)
    },
    private val availableStorageProvider: (File) -> Long = { dir ->
        TorrentPreflightChecker.readAvailableStorageBytes(dir)
    },
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _state = MutableStateFlow<TorrentStreamState>(TorrentStreamState.Idle)
    val state: StateFlow<TorrentStreamState> = _state.asStateFlow()

    private val stopped = AtomicBoolean(false)
    private val pieceLock = ReentrantLock()
    private val pieceCondition = pieceLock.newCondition()
    private val completedPieces = BitSet()

    @Volatile
    private var sessionManager: SessionManager? = null

    @Volatile
    private var alertListener: AlertListener? = null

    @Volatile
    private var torrentHandle: TorrentHandle? = null

    @Volatile
    private var torrentInfo: TorrentInfo? = null

    @Volatile
    private var activeProfile: TorrentMemoryProfile = TorrentMemoryProfile.STANDARD_TV

    @Volatile
    private var sessionDir: File? = null

    @Volatile
    private var selectedFile: TorrentVideoFile? = null

    @Volatile
    private var activeInfoHashHex: String = ""

    @Volatile
    private var preferredFileIndex: Int? = null

    @Volatile
    private var activePieceAccess: LiveTorrentPieceAccess? = null

    @Volatile
    private var isPlayerReadyEmitted: Boolean = false

    @Volatile
    private var isWaitingForSeekPieces: Boolean = false

    @Volatile
    private var headReadyAtMs: Long = 0L

    @Volatile
    private var lastWindowStartPiece: Int = -1

    private var monitorJob: Job? = null

    fun start(rawSource: String) {
        if (stopped.get()) return
        scope.launch {
            startInternal(rawSource)
        }
    }

    fun selectVideoFile(fileIndex: Int) {
        if (stopped.get()) return
        scope.launch {
            val info = torrentInfo ?: return@launch
            val handle = torrentHandle ?: return@launch
            val files = extractTorrentFiles(info)
            val chosen = files.firstOrNull { it.index == fileIndex } ?: return@launch
            configureSelectedFile(info, handle, chosen)
        }
    }

    fun pause() {
        if (stopped.get()) return
        runCatching {
            torrentHandle?.takeIf { it.isValid }?.pause()
        }
    }

    fun resume() {
        if (stopped.get()) return
        runCatching {
            torrentHandle?.takeIf { it.isValid }?.resume()
        }
    }

    fun onDataSourceWaitingChanged(isWaiting: Boolean) {
        isWaitingForSeekPieces = isWaiting
        val current = _state.value
        if (current is TorrentStreamState.ReadyToPlay && current.isBufferingMore != isWaiting) {
            _state.value = current.copy(isBufferingMore = isWaiting)
        }
    }

    /**
     * Detiene la sesión de libtorrent, despierta cualquier lectura bloqueada en [TorrentDataSource]
     * y elimina recursivamente todos los archivos temporales de la sesión.
     */
    fun stopAndCleanup() {
        if (!stopped.compareAndSet(false, true)) return

        monitorJob?.cancel()
        monitorJob = null

        pieceLock.withLock {
            pieceCondition.signalAll()
        }

        val manager = sessionManager
        val handle = torrentHandle
        val listener = alertListener
        val dirToDelete = sessionDir

        sessionManager = null
        torrentHandle = null
        torrentInfo = null
        alertListener = null
        activePieceAccess = null

        runCatching {
            if (manager != null && listener != null) {
                manager.removeListener(listener)
            }
        }
        runCatching {
            if (manager != null && handle != null && handle.isValid) {
                manager.remove(handle, SessionHandle.DELETE_FILES)
            }
        }
        runCatching {
            manager?.stop()
        }
        TorrentTempStorage.deleteSessionDir(dirToDelete)
        scope.cancel()
    }

    private suspend fun startInternal(rawSource: String) {
        _state.value = TorrentStreamState.CheckingResources

        val parsed = TorrentSourceParser.parse(rawSource)
        if (parsed is TorrentParseResult.Invalid) {
            emitError(TorrentErrorType.INVALID_SOURCE, parsed.errorMessage)
            return
        }
        val input = (parsed as TorrentParseResult.Valid).input

        val preflight = TorrentPreflightChecker.checkBeforeStart(
            snapshot = preflightSnapshotProvider(),
            userLowMemoryMode = userLowMemoryMode,
        )
        if (preflight is TorrentPreflightResult.Blocked) {
            emitError(preflight.errorType, preflight.message)
            return
        }

        val useLowMemory = (preflight as TorrentPreflightResult.Ok).forceLowMemoryProfile
        activeProfile = TorrentMemoryProfile.forDevice(useLowMemory)

        val saveDir = TorrentTempStorage.createSessionDir(appContext.cacheDir, sessionToken)
        sessionDir = saveDir

        val displayName = when (input) {
            is TorrentInput.Magnet -> input.displayName
            is TorrentInput.TorrentUrl -> input.displayName
        }
        if (input is TorrentInput.Magnet) {
            activeInfoHashHex = input.infoHashHex
            preferredFileIndex = input.preferredFileIndex
        }

        _state.value = TorrentStreamState.SearchingPeers(displayName = displayName)

        // Si es una URL .torrent, descargar bytes con límite de 2 MB antes de levantar libtorrent
        val downloadedTorrentBytes = if (input is TorrentInput.TorrentUrl) {
            val download = TorrentFileDownloader.downloadTorrentBytes(input.url, ioDispatcher)
            if (stopped.get()) return
            download.getOrElse { error ->
                Log.w(LOG_TAG, "Error descargando archivo .torrent", error)
                val (type, msg) = if (error.message?.contains("UnknownHost", ignoreCase = true) == true) {
                    TorrentErrorType.NO_NETWORK to TorrentErrorMapper.messageFor(TorrentErrorType.NO_NETWORK)
                } else {
                    TorrentErrorType.TORRENT_DOWNLOAD_FAILED to
                        TorrentErrorMapper.messageFor(TorrentErrorType.TORRENT_DOWNLOAD_FAILED)
                }
                emitError(type, msg)
                return
            }
        } else {
            null
        }

        if (stopped.get()) return

        try {
            val manager = SessionManager()
            val params = SessionParams(activeProfile.toSettingsPack())
            val listener = createAlertListener()
            alertListener = listener
            manager.addListener(listener)
            manager.start(params)
            sessionManager = manager

            if (stopped.get()) {
                stopAndCleanup()
                return
            }

            if (downloadedTorrentBytes != null) {
                val info = TorrentInfo(downloadedTorrentBytes)
                activeInfoHashHex = info.infoHash().toHex().lowercase()
                addTorrentFromInfo(manager, info, saveDir)
            } else if (input is TorrentInput.Magnet) {
                addTorrentFromMagnet(manager, input, saveDir)
            }

            startTelemetryMonitor(displayName)
        } catch (error: Throwable) {
            Log.e(LOG_TAG, "Error iniciando sesión de libtorrent4j", error)
            val (type, msg) = when (error) {
                is UnsatisfiedLinkError ->
                    TorrentErrorType.NATIVE_ENGINE_ERROR to TorrentErrorMapper.messageFor(TorrentErrorType.NATIVE_ENGINE_ERROR)
                else -> TorrentErrorMapper.mapThrowable(error)
            }
            emitError(type, msg)
        }
    }

    private fun addTorrentFromInfo(
        manager: SessionManager,
        info: TorrentInfo,
        saveDir: File,
    ) {
        val initialPriorities = Priority.array(Priority.IGNORE, info.numFiles())
        val flags = TorrentFlags.SEQUENTIAL_DOWNLOAD
        manager.download(info, saveDir, null, initialPriorities, null, flags)
        val handle = manager.find(info.infoHash())
        if (handle != null && handle.isValid) {
            torrentHandle = handle
            handle.swig().set_max_connections(activeProfile.maxConnectionsPerTorrent)
            onMetadataReady(info, handle)
        }
    }

    private fun addTorrentFromMagnet(
        manager: SessionManager,
        magnet: TorrentInput.Magnet,
        saveDir: File,
    ) {
        val magnetWithTrackers = ensureFallbackTrackers(magnet)
        val ec = error_code()
        val atp: add_torrent_params = libtorrent.parse_magnet_uri(magnetWithTrackers, ec)
        if (ec.value() != 0) {
            throw IllegalArgumentException("Magnet URI inválido: ${ec.message()}")
        }
        atp.save_path = saveDir.absolutePath
        atp.storage_mode = storage_mode_t.storage_mode_sparse
        atp.flags = atp.flags.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        atp.max_connections = activeProfile.maxConnectionsPerTorrent
        manager.swig().async_add_torrent(atp)
    }

    private fun createAlertListener(): AlertListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.ADD_TORRENT.swig(),
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.PIECE_FINISHED.swig(),
            AlertType.TORRENT_ERROR.swig(),
        )

        override fun alert(alert: Alert<*>) {
            if (stopped.get()) return
            when (alert.type()) {
                AlertType.ADD_TORRENT -> {
                    val addAlert = alert as? AddTorrentAlert ?: return
                    val handle = addAlert.handle()
                    if (handle != null && handle.isValid) {
                        torrentHandle = handle
                        handle.swig().set_max_connections(activeProfile.maxConnectionsPerTorrent)
                        val info = handle.torrentFile()
                        if (info != null && info.isValid && torrentInfo == null) {
                            onMetadataReady(info, handle)
                        }
                    }
                }

                AlertType.METADATA_RECEIVED -> {
                    val metaAlert = alert as? MetadataReceivedAlert ?: return
                    val handle = metaAlert.handle()
                    if (handle != null && handle.isValid) {
                        torrentHandle = handle
                        val info = handle.torrentFile()
                        if (info != null && info.isValid) {
                            onMetadataReady(info, handle)
                        }
                    }
                }

                AlertType.PIECE_FINISHED -> {
                    val pieceAlert = alert as? PieceFinishedAlert ?: return
                    val pieceIndex = pieceAlert.pieceIndex()
                    if (pieceIndex >= 0) {
                        pieceLock.withLock {
                            completedPieces.set(pieceIndex)
                            pieceCondition.signalAll()
                        }
                        evaluateBufferingAndReadyState()
                    }
                }

                AlertType.TORRENT_ERROR -> {
                    val errAlert = alert as? TorrentErrorAlert ?: return
                    val errMsg = errAlert.message().orEmpty()
                    Log.w(LOG_TAG, "TorrentErrorAlert: $errMsg")
                    val lower = errMsg.lowercase()
                    val type = when {
                        lower.contains("no space") || lower.contains("enospc") ->
                            TorrentErrorType.INSUFFICIENT_STORAGE
                        else -> TorrentErrorType.UNKNOWN
                    }
                    scope.launch {
                        emitError(type, TorrentErrorMapper.messageFor(type))
                    }
                }

                else -> Unit
            }
        }
    }

    private fun onMetadataReady(info: TorrentInfo, handle: TorrentHandle) {
        if (torrentInfo != null || stopped.get()) return
        torrentInfo = info
        if (activeInfoHashHex.isBlank()) {
            activeInfoHashHex = info.infoHash().toHex().lowercase()
        }

        // Ignorar todos los archivos inicialmente mientras se selecciona el video correcto
        val allIgnored = Priority.array(Priority.IGNORE, info.numFiles())
        runCatching { handle.prioritizeFiles(allIgnored) }

        val files = extractTorrentFiles(info)
        when (val selection = TorrentFileSelector.selectVideoFile(files, preferredFileIndex)) {
            TorrentFileSelectionResult.NoSupportedVideo -> {
                scope.launch {
                    emitError(
                        TorrentErrorType.UNSUPPORTED_FILE,
                        TorrentErrorMapper.messageFor(TorrentErrorType.UNSUPPORTED_FILE),
                    )
                }
            }

            is TorrentFileSelectionResult.AutoSelected -> {
                configureSelectedFile(info, handle, selection.file)
            }

            is TorrentFileSelectionResult.RequiresUserChoice -> {
                _state.value = TorrentStreamState.AwaitingFileSelection(
                    torrentName = info.name()?.takeIf { it.isNotBlank() },
                    candidates = selection.candidates,
                )
            }
        }
    }

    private fun configureSelectedFile(
        info: TorrentInfo,
        handle: TorrentHandle,
        chosen: TorrentVideoFile,
    ) {
        if (stopped.get()) return
        val dir = sessionDir ?: return

        val availableBytes = availableStorageProvider(dir)
        val storageCheck = TorrentPreflightChecker.checkStorageForSelectedFile(
            availableStorageBytes = availableBytes,
            selectedFileSizeBytes = chosen.sizeBytes,
        )
        if (storageCheck is TorrentPreflightResult.Blocked) {
            scope.launch {
                emitError(storageCheck.errorType, storageCheck.message)
            }
            return
        }

        selectedFile = chosen
        headReadyAtMs = 0L
        lastWindowStartPiece = -1

        // Priorizar únicamente el archivo elegido; todos los demás permanecen en IGNORE
        val filePriorities = Priority.array(Priority.IGNORE, info.numFiles())
        if (chosen.index in filePriorities.indices) {
            filePriorities[chosen.index] = Priority.DEFAULT
        }
        runCatching { handle.prioritizeFiles(filePriorities) }
        runCatching { handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) }

        val targetDiskFile = File(dir, chosen.path)
        val pieceAccess = LiveTorrentPieceAccess(
            file = targetDiskFile,
            fileSizeBytes = chosen.sizeBytes,
            fileOffsetBytes = chosen.offsetBytes,
            pieceLengthBytes = info.pieceLength().coerceAtLeast(16 * 1024),
            firstPieceIndex = chosen.firstPiece,
            lastPieceIndex = chosen.lastPiece,
        )
        activePieceAccess = pieceAccess

        // Aplicar ventana inicial (piezas iniciales secuenciales + 2-3 piezas finales para moov/Cues)
        applySlidingPieceWindow(chosen.firstPiece, force = true)
        runCatching { handle.resume() }

        val status = runCatching { handle.status() }.getOrNull()
        _state.value = TorrentStreamState.Buffering(
            fileName = chosen.name,
            peers = status?.numPeers() ?: 0,
            downloadRateBytesPerSec = status?.downloadPayloadRate()?.toLong() ?: 0L,
            bufferProgressPercent = computeInitialBufferPercent(pieceAccess),
            isSeeking = false,
        )
        evaluateBufferingAndReadyState()
    }

    private fun applySlidingPieceWindow(targetPiece: Int, force: Boolean = false) {
        val handle = torrentHandle?.takeIf { it.isValid } ?: return
        val access = activePieceAccess ?: return
        val clampedStart = targetPiece.coerceIn(access.firstPieceIndex, access.lastPieceIndex)

        if (!force && clampedStart == lastWindowStartPiece) return
        lastWindowStartPiece = clampedStart

        val pieceLen = access.pieceLengthBytes.coerceAtLeast(16 * 1024).toLong()
        val windowPieces = ceil(activeProfile.readAheadWindowBytes.toDouble() / pieceLen.toDouble())
            .toInt()
            .coerceAtLeast(6)
        val urgentPieces = ceil(activeProfile.headPriorityTargetBytes.toDouble() / pieceLen.toDouble())
            .toInt()
            .coerceIn(4, windowPieces)

        val windowEnd = min(clampedStart + windowPieces, access.lastPieceIndex)
        val urgentEnd = min(clampedStart + urgentPieces, windowEnd)
        val tailStart = (access.lastPieceIndex - TAIL_PRIORITY_PIECES + 1).coerceAtLeast(access.firstPieceIndex)

        runCatching {
            val totalPieces = torrentInfo?.numPieces() ?: return
            val priorities = Priority.array(Priority.IGNORE, totalPieces)

            // Mantener las piezas finales (moov/Cues) prioritarias mientras no estén completas
            for (p in tailStart..access.lastPieceIndex) {
                if (p in priorities.indices) {
                    priorities[p] = Priority.TOP_PRIORITY
                }
            }

            // Ventana deslizante activa desde la posición de lectura actual
            for (p in clampedStart..windowEnd) {
                if (p in priorities.indices) {
                    priorities[p] = if (p <= urgentEnd) Priority.TOP_PRIORITY else Priority.DEFAULT
                }
            }

            handle.prioritizePieces(priorities)

            // Plazos ascendentes sobre las primeras piezas urgentes para forzar orden estricto
            var deadlineMs = 0
            for (p in clampedStart..urgentEnd) {
                if (!hasPieceInternal(p)) {
                    handle.setPieceDeadline(p, deadlineMs)
                    deadlineMs += 250
                }
            }
            for (p in tailStart..access.lastPieceIndex) {
                if (!hasPieceInternal(p)) {
                    handle.setPieceDeadline(p, 500)
                }
            }
        }
    }

    private fun startTelemetryMonitor(initialDisplayName: String?) {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            val startedAtMs = System.currentTimeMillis()
            var bufferingStartedAtMs = 0L
            var lastBytesProgress = 0L

            while (!stopped.get()) {
                delay(TELEMETRY_POLL_INTERVAL_MS)
                val now = System.currentTimeMillis()
                val handle = torrentHandle?.takeIf { it.isValid }
                val status = runCatching { handle?.status() }.getOrNull()
                val peers = status?.numPeers() ?: 0
                val speed = status?.downloadPayloadRate()?.toLong()?.coerceAtLeast(0L) ?: 0L

                val currentState = _state.value
                when (currentState) {
                    is TorrentStreamState.SearchingPeers -> {
                        if (now - startedAtMs >= METADATA_TIMEOUT_MS && torrentInfo == null) {
                            emitError(
                                TorrentErrorType.NO_PEERS,
                                TorrentErrorMapper.messageFor(TorrentErrorType.NO_PEERS),
                            )
                            return@launch
                        }
                        _state.value = currentState.copy(
                            displayName = initialDisplayName,
                            peers = peers,
                            downloadRateBytesPerSec = speed,
                        )
                    }

                    is TorrentStreamState.Buffering -> {
                        if (bufferingStartedAtMs == 0L) {
                            bufferingStartedAtMs = now
                        }
                        val totalDone = status?.totalDone() ?: 0L
                        if (totalDone > lastBytesProgress || speed > 0L) {
                            lastBytesProgress = totalDone
                            bufferingStartedAtMs = now
                        } else if (now - bufferingStartedAtMs >= INITIAL_BUFFER_STALL_TIMEOUT_MS && peers == 0) {
                            emitError(
                                TorrentErrorType.NO_PEERS,
                                TorrentErrorMapper.messageFor(TorrentErrorType.NO_PEERS),
                            )
                            return@launch
                        }

                        val access = activePieceAccess
                        if (access != null) {
                            evaluateBufferingAndReadyState(peers, speed)
                        }
                    }

                    is TorrentStreamState.ReadyToPlay -> {
                        _state.value = currentState.copy(
                            peers = peers,
                            downloadRateBytesPerSec = speed,
                            isBufferingMore = isWaitingForSeekPieces,
                        )
                    }

                    is TorrentStreamState.AwaitingFileSelection -> {
                        // En espera de que el usuario elija un archivo en el diálogo D-Pad
                    }

                    is TorrentStreamState.Error,
                    TorrentStreamState.Idle,
                    TorrentStreamState.CheckingResources,
                    -> Unit
                }
            }
        }
    }

    private fun evaluateBufferingAndReadyState(
        peersOverride: Int? = null,
        speedOverride: Long? = null,
    ) {
        if (stopped.get() || isPlayerReadyEmitted) return
        val access = activePieceAccess ?: return
        val chosen = selectedFile ?: return
        val handle = torrentHandle?.takeIf { it.isValid }
        val status = if (peersOverride == null || speedOverride == null) {
            runCatching { handle?.status() }.getOrNull()
        } else {
            null
        }
        val peers = peersOverride ?: status?.numPeers() ?: 0
        val speed = speedOverride ?: status?.downloadPayloadRate()?.toLong()?.coerceAtLeast(0L) ?: 0L

        val requiredHeadPieces = requiredInitialHeadPieces(access)
        val headReady = (access.firstPieceIndex until (access.firstPieceIndex + requiredHeadPieces))
            .all { hasPieceInternal(it) }

        val tailStart = (access.lastPieceIndex - 1).coerceAtLeast(access.firstPieceIndex)
        val tailReady = (tailStart..access.lastPieceIndex).all { hasPieceInternal(it) }

        val now = System.currentTimeMillis()
        if (headReady && headReadyAtMs == 0L) {
            headReadyAtMs = now
        }
        val tailFallbackElapsed = headReadyAtMs > 0L && (now - headReadyAtMs >= TAIL_FALLBACK_WAIT_MS)

        if (headReady && (tailReady || tailFallbackElapsed) && access.file.exists()) {
            isPlayerReadyEmitted = true
            _state.value = TorrentStreamState.ReadyToPlay(
                pieceAccess = access,
                fileName = chosen.name,
                canonicalProgressKey = TorrentSourceParser.canonicalProgressKey(activeInfoHashHex, chosen.index),
                peers = peers,
                downloadRateBytesPerSec = speed,
                isBufferingMore = false,
            )
        } else {
            val pct = computeInitialBufferPercent(access)
            _state.value = TorrentStreamState.Buffering(
                fileName = chosen.name,
                peers = peers,
                downloadRateBytesPerSec = speed,
                bufferProgressPercent = pct,
                isSeeking = false,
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

    private fun computeInitialBufferPercent(access: TorrentPieceAccess): Int {
        val required = requiredInitialHeadPieces(access)
        var done = 0
        for (p in access.firstPieceIndex until (access.firstPieceIndex + required)) {
            if (hasPieceInternal(p)) done++
        }
        return ((done * 100) / required.coerceAtLeast(1)).coerceIn(0, 99)
    }

    private fun hasPieceInternal(pieceIndex: Int): Boolean {
        if (pieceIndex < 0) return false
        val cached = pieceLock.withLock { completedPieces.get(pieceIndex) }
        if (cached) return true
        val handle = torrentHandle?.takeIf { it.isValid } ?: return false
        val liveHas = runCatching { handle.havePiece(pieceIndex) }.getOrDefault(false)
        if (liveHas) {
            pieceLock.withLock { completedPieces.set(pieceIndex) }
        }
        return liveHas
    }

    private fun extractTorrentFiles(info: TorrentInfo): List<TorrentVideoFile> {
        val storage = info.files()
        val count = info.numFiles()
        val pieceLength = info.pieceLength().coerceAtLeast(1).toLong()
        val totalPieces = info.numPieces().coerceAtLeast(1)

        return buildList(count) {
            for (index in 0 until count) {
                val size = storage.fileSize(index)
                val offset = storage.fileOffset(index)
                val path = storage.filePath(index).orEmpty()
                val name = storage.fileName(index).orEmpty().ifBlank {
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

    private fun ensureFallbackTrackers(magnet: TorrentInput.Magnet): String {
        if (magnet.trackers.isNotEmpty()) return magnet.rawUri
        val sb = StringBuilder(magnet.rawUri)
        val hasQuery = magnet.rawUri.contains('?')
        FALLBACK_PUBLIC_TRACKERS.forEachIndexed { idx, tracker ->
            sb.append(if (!hasQuery && idx == 0) '?' else '&')
            sb.append("tr=")
            sb.append(java.net.URLEncoder.encode(tracker, "UTF-8"))
        }
        return sb.toString()
    }

    private fun emitError(type: TorrentErrorType, message: String) {
        if (stopped.get()) return
        _state.value = TorrentStreamState.Error(type = type, message = message)
        // Detener motor y liberar archivos temporales ante cualquier fallo fatal de sesión
        runCatching {
            torrentHandle?.takeIf { it.isValid }?.let { h ->
                sessionManager?.remove(h, SessionHandle.DELETE_FILES)
            }
        }
        TorrentTempStorage.deleteSessionDir(sessionDir)
    }

    private inner class LiveTorrentPieceAccess(
        override val file: File,
        override val fileSizeBytes: Long,
        override val fileOffsetBytes: Long,
        override val pieceLengthBytes: Int,
        override val firstPieceIndex: Int,
        override val lastPieceIndex: Int,
    ) : TorrentPieceAccess {

        override fun hasPiece(pieceIndex: Int): Boolean = hasPieceInternal(pieceIndex)

        override fun prioritizeForByteOffset(byteOffsetInFile: Long) {
            val targetPiece = pieceIndexForFileByte(byteOffsetInFile)
            applySlidingPieceWindow(targetPiece)
        }

        override fun awaitPiece(
            pieceIndex: Int,
            timeoutMs: Long,
            isCancelled: () -> Boolean,
        ): Boolean {
            if (hasPieceInternal(pieceIndex)) return true
            val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(500L))
            pieceLock.withLock {
                while (!stopped.get() && !isCancelled()) {
                    if (completedPieces.get(pieceIndex)) return true
                    val liveCheck = runCatching {
                        torrentHandle?.takeIf { it.isValid }?.havePiece(pieceIndex) ?: false
                    }.getOrDefault(false)
                    if (liveCheck) {
                        completedPieces.set(pieceIndex)
                        return true
                    }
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
        private const val METADATA_TIMEOUT_MS = 35_000L
        private const val INITIAL_BUFFER_STALL_TIMEOUT_MS = 30_000L
        private const val TAIL_FALLBACK_WAIT_MS = 6_000L
        private const val TAIL_PRIORITY_PIECES = 2

        private val FALLBACK_PUBLIC_TRACKERS = listOf(
            "udp://tracker.opentrackr.org:1337/announce",
            "udp://open.stealth.si:80/announce",
            "udp://tracker.torrent.eu.org:451/announce",
            "udp://exodus.desync.com:6969/announce",
        )
    }
}
