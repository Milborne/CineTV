package com.example.data.torrent

import com.example.data.diagnostics.TorrentDiagnosticsStore
import com.example.data.settings.BufferSize
import com.example.data.streams.StreamSourceKind
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TorrentStallAndTrackerTest {

    private class RecordingFakeEngine : TorrentEngine {
        private val _state = MutableStateFlow(TorrentEngineState())
        override val state: StateFlow<TorrentEngineState> = _state.asStateFlow()

        var startCount = 0
        var restartCount = 0
        var forceReannounceCount = 0
        var stopCount = 0
        var lastStopDeleteData: Boolean? = null

        override fun start(magnet: String, fileIdx: Int?, config: TorrentStartConfig) {
            startCount++
            _state.value = TorrentEngineState(
                status = TorrentEngineStatus.CONNECTING,
                peers = 0,
                dhtNodes = 12,
                trackersWorking = 2,
                trackersTotal = 5,
            )
        }

        override fun restart(magnet: String, fileIdx: Int?, config: TorrentStartConfig) {
            restartCount++
            _state.value = TorrentEngineState(
                status = TorrentEngineStatus.CONNECTING,
                peers = 0,
                dhtNodes = 18,
                trackersWorking = 2,
                trackersTotal = 5,
            )
        }

        override fun forceReannounce() {
            forceReannounceCount++
        }

        override fun pause() = Unit
        override fun resume() = Unit
        override fun onPlaybackBufferingChanged(isWaitingForPieces: Boolean) = Unit
        override fun stop(deleteData: Boolean) {
            stopCount++
            lastStopDeleteData = deleteData
            _state.value = TorrentEngineState(status = TorrentEngineStatus.IDLE)
        }

        override suspend fun clearCache(): Long = 0L

        fun emit(next: TorrentEngineState) {
            _state.value = next
        }
    }

    private class FakePieceAccess : TorrentPieceAccess {
        override val file: File = File("/tmp/fake.mkv")
        override val fileSizeBytes: Long = 500L * 1024L * 1024L
        override val fileOffsetBytes: Long = 0L
        override val pieceLengthBytes: Int = 8 * 1024 * 1024
        override val firstPieceIndex: Int = 0
        override val lastPieceIndex: Int = 62
        override fun hasPiece(pieceIndex: Int): Boolean = true
        override fun prioritizeForByteOffset(byteOffsetInFile: Long) = Unit
        override fun awaitPiece(pieceIndex: Int, timeoutMs: Long, isCancelled: () -> Boolean): Boolean = true
    }

    @Test
    fun `peers=0 grace window shows SEARCHING_PEERS countdown, reannounces every 15s, and never fails with DOWNLOAD_STALLED`() = runTest {
        val engine = RecordingFakeEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = engine, scope = this)

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(
                peersGraceWindowMs = 60_000L,
                reannounceIntervalMs = 15_000L,
                metadataTimeoutMs = 90_000L,
                bufferingStallTimeoutMs = 90_000L,
            ),
        )
        runCurrent()

        // Avanzar 46 s: debe haber re-anunciado 3 veces (15s, 30s, 45s) y seguir en SEARCHING_PEERS
        advanceTimeBy(46_000L)
        runCurrent()

        assertEquals(TorrentEngineStatus.CONNECTING, coordinator.state.value.status)
        assertEquals(TorrentPlaybackPhase.SEARCHING_PEERS, coordinator.state.value.phase)
        assertEquals(14, coordinator.state.value.searchGraceRemainingSec)
        assertEquals(3, engine.forceReannounceCount)
        assertEquals(0, engine.restartCount)
        assertEquals(0, engine.stopCount)

        coordinator.stop()
    }

    @Test
    fun `mid-playback peers drop pauses player with buffering indicator, reannounces, and auto-resumes when data returns`() = runTest {
        val engine = RecordingFakeEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = engine, scope = this)

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(
                midPlaybackStallTimeoutMs = 90_000L,
                reannounceIntervalMs = 15_000L,
            ),
        )
        runCurrent()

        // Entra en reproducción normal (READY)
        engine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.READY,
                peers = 6,
                downloadSpeedBytesPerSec = 900L * 1024L,
                progressPercent = 25,
                playableSource = FakePieceAccess(),
            ),
        )
        runCurrent()
        assertEquals(TorrentPlaybackPhase.PLAYING, coordinator.state.value.phase)
        assertFalse(coordinator.state.value.isMidPlaybackBuffering)

        // Los pares caen a 0 en medio de la reproducción
        engine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.READY,
                peers = 0,
                downloadSpeedBytesPerSec = 0L,
                progressPercent = 25,
                playableSource = FakePieceAccess(),
            ),
        )
        runCurrent()

        // Tras 32 s: debe mostrar rebuffering (pausar ExoPlayer), re-anunciar 2 veces y NO fallar todavía
        advanceTimeBy(32_000L)
        runCurrent()
        assertEquals(TorrentEngineStatus.READY, coordinator.state.value.status)
        assertTrue(coordinator.state.value.isMidPlaybackBuffering)
        assertEquals(TorrentPlaybackPhase.STALLED, coordinator.state.value.phase)
        assertEquals(2, engine.forceReannounceCount)
        assertEquals(0, engine.restartCount)
        assertEquals(0, engine.stopCount)

        // Vuelven los datos -> reanuda automáticamente la reproducción
        engine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.READY,
                peers = 4,
                downloadSpeedBytesPerSec = 650L * 1024L,
                progressPercent = 26,
                playableSource = FakePieceAccess(),
            ),
        )
        runCurrent()
        assertEquals(TorrentPlaybackPhase.PLAYING, coordinator.state.value.phase)
        assertFalse(coordinator.state.value.isMidPlaybackBuffering)
        assertEquals(0, engine.stopCount)

        coordinator.stop()
    }

    @Test
    fun `mid-playback 90s zero progress triggers one automatic silent restart before failing`() = runTest {
        val engine = RecordingFakeEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = engine, scope = this)

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(
                midPlaybackStallTimeoutMs = 90_000L,
                peersGraceWindowMs = 60_000L,
                reannounceIntervalMs = 15_000L,
                autoRestartBeforeError = true,
            ),
        )
        runCurrent()

        engine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.READY,
                peers = 0,
                downloadSpeedBytesPerSec = 0L,
                progressPercent = 40,
                playableSource = FakePieceAccess(),
            ),
        )
        runCurrent()

        // 89 s: todavía intentando recuperar sin reiniciar
        advanceTimeBy(89_000L)
        runCurrent()
        assertEquals(0, engine.restartCount)
        assertEquals(TorrentEngineStatus.READY, coordinator.state.value.status)

        // 90 s: dispara 1 reinicio silencioso completo antes de mostrar pantalla de error
        advanceTimeBy(1_500L)
        runCurrent()
        assertEquals(1, engine.restartCount)
        assertTrue(coordinator.state.value.autoRestartAttempted)
        assertEquals(TorrentEngineStatus.CONNECTING, coordinator.state.value.status)

        // Si en el reinicio sigue sin pares durante los 60 s -> ahora sí muestra error real
        advanceTimeBy(60_500L)
        runCurrent()
        assertEquals(TorrentEngineStatus.ERROR, coordinator.state.value.status)
        assertEquals(TorrentErrorType.NO_PEERS, coordinator.state.value.errorType)
    }

    @Test
    fun `completed 100 percent file with zero peers during READY does not stall or pause`() = runTest {
        val engine = RecordingFakeEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = engine, scope = this)

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(midPlaybackStallTimeoutMs = 90_000L),
        )
        runCurrent()

        engine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.READY,
                peers = 0,
                downloadSpeedBytesPerSec = 0L,
                progressPercent = 100,
                playableSource = FakePieceAccess(),
            ),
        )
        runCurrent()

        advanceTimeBy(120_000L)
        runCurrent()

        assertEquals(TorrentEngineStatus.READY, coordinator.state.value.status)
        assertEquals(TorrentPlaybackPhase.PLAYING, coordinator.state.value.phase)
        assertFalse(coordinator.state.value.isMidPlaybackBuffering)
        assertEquals(0, engine.restartCount)
        assertEquals(0, engine.stopCount)
        coordinator.stop()
    }

    @Test
    fun `network loss freezes stall timers, shows NETWORK_LOST, and reannounces on regain`() = runTest {
        val engine = RecordingFakeEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = engine, scope = this)

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(
                peersGraceWindowMs = 30_000L,
                bufferingStallTimeoutMs = 30_000L,
                autoRestartBeforeError = false,
            ),
        )
        runCurrent()

        // Red caída durante 120 s (4x el timeout): NUNCA debe disparar stall ni error
        engine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.CONNECTING,
                peers = 0,
                isNetworkLost = true,
            ),
        )
        runCurrent()
        assertEquals(TorrentPlaybackPhase.NETWORK_LOST, coordinator.state.value.phase)

        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(TorrentPlaybackPhase.NETWORK_LOST, coordinator.state.value.phase)
        assertEquals(TorrentEngineStatus.CONNECTING, coordinator.state.value.status)
        assertEquals(0, engine.stopCount)

        // Red recuperada -> debe forzar re-anuncio y reanudar búsqueda
        engine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.CONNECTING,
                peers = 0,
                dhtNodes = 15,
                isNetworkLost = false,
            ),
        )
        advanceTimeBy(1_500L)
        runCurrent()

        assertTrue(engine.forceReannounceCount >= 1)
        assertEquals(TorrentPlaybackPhase.SEARCHING_PEERS, coordinator.state.value.phase)
        coordinator.stop()
    }

    @Test
    fun `retryClean calls engine restart and resets state machine cleanly`() = runTest {
        val engine = RecordingFakeEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = engine, scope = this)
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"

        coordinator.start(
            magnet = magnet,
            fileIdx = 2,
            config = TorrentStartConfig(
                peersGraceWindowMs = 10_000L,
                autoRestartBeforeError = false,
            ),
        )
        runCurrent()
        advanceTimeBy(11_000L)
        runCurrent()
        assertEquals(TorrentEngineStatus.ERROR, coordinator.state.value.status)

        coordinator.retryClean()
        runCurrent()
        assertEquals(1, engine.restartCount)
        assertEquals(TorrentEngineStatus.CONNECTING, coordinator.state.value.status)
        assertFalse(coordinator.state.value.autoRestartAttempted)
        coordinator.stop()
    }

    @Test
    fun `classifyRealCause selects accurate error type instead of always DOWNLOAD_STALLED`() {
        assertEquals(
            TorrentErrorType.NETWORK_LOST,
            TorrentPlaybackCoordinator.classifyRealCause(
                state = TorrentEngineState(isNetworkLost = true, peers = 0),
                metadataWasReceived = false,
                everSawPeers = false,
                everSawProgress = false,
            ),
        )
        assertEquals(
            TorrentErrorType.LOW_MEMORY,
            TorrentPlaybackCoordinator.classifyRealCause(
                state = TorrentEngineState(isLowMemory = true, peers = 0),
                metadataWasReceived = true,
                everSawPeers = true,
                everSawProgress = false,
            ),
        )
        assertEquals(
            TorrentErrorType.TRACKERS_FAILED,
            TorrentPlaybackCoordinator.classifyRealCause(
                state = TorrentEngineState(
                    peers = 0,
                    dhtNodes = 0,
                    trackersTotal = 5,
                    trackersWorking = 0,
                    trackersFailed = 5,
                ),
                metadataWasReceived = false,
                everSawPeers = false,
                everSawProgress = false,
            ),
        )
        assertEquals(
            TorrentErrorType.NO_PEERS,
            TorrentPlaybackCoordinator.classifyRealCause(
                state = TorrentEngineState(peers = 0, dhtNodes = 40, trackersTotal = 5, trackersWorking = 3),
                metadataWasReceived = false,
                everSawPeers = false,
                everSawProgress = false,
            ),
        )
        assertEquals(
            TorrentErrorType.METADATA_TIMEOUT,
            TorrentPlaybackCoordinator.classifyRealCause(
                state = TorrentEngineState(peers = 4, dhtNodes = 40),
                metadataWasReceived = false,
                everSawPeers = true,
                everSawProgress = false,
            ),
        )
        assertEquals(
            TorrentErrorType.DOWNLOAD_STALLED,
            TorrentPlaybackCoordinator.classifyRealCause(
                state = TorrentEngineState(peers = 3, dhtNodes = 50),
                metadataWasReceived = true,
                everSawPeers = true,
                everSawProgress = true,
            ),
        )
    }

    @Test
    fun `tracker merger always appends deduplicated public UDP fallback trackers and preserves Stremio dht nodes`() {
        val merged = TorrentTrackerMerger.mergeTrackers(
            primaryTrackers = listOf(
                "tracker:udp://tracker.opentrackr.org:1337/announce",
                "udp://custom.example.org:6969/announce",
                "udp://custom.example.org:6969/announce",
            ),
        )

        assertEquals("udp://tracker.opentrackr.org:1337/announce", merged.first())
        assertTrue(merged.contains("udp://custom.example.org:6969/announce"))
        // Todos los trackers públicos de respaldo deben estar presentes sin duplicados
        for (fallback in TorrentTrackerMerger.FALLBACK_PUBLIC_UDP_TRACKERS) {
            assertTrue("Missing fallback tracker: $fallback", merged.contains(fallback))
        }
        assertEquals(merged.distinctBy { it.lowercase() }.size, merged.size)

        // Stremio sources con tracker: y dht: se preservan en magnet URI y parser
        val torrentSource = StreamSourceKind.Torrent(
            infoHash = "0123456789abcdef0123456789abcdef01234567",
            fileIdx = 1,
            trackers = listOf("udp://custom.example.org:6969/announce"),
            dhtNodes = listOf("router.bittorrent.com:6881", "198.51.100.10:6881"),
            filename = "Movie.mkv",
        )
        val magnetUri = torrentSource.buildMagnetUri()
        val parsed = TorrentSourceParser.parse(magnetUri) as TorrentParseResult.Valid
        val magnet = parsed.input as TorrentInput.Magnet
        assertEquals(listOf("udp://custom.example.org:6969/announce"), magnet.trackers)
        assertEquals(listOf("router.bittorrent.com:6881", "198.51.100.10:6881"), magnet.dhtNodes)

        val canonical = TorrentSourceParser.buildCanonicalMagnetUri(magnet)
        assertTrue(canonical.contains("tracker.opentrackr.org"))
        assertTrue(canonical.contains("open.tracker.cl"))
        assertTrue(canonical.contains("exodus.desync.com"))
    }

    @Test
    fun `upload limit clamping never chokes leechers and read-ahead scales with BufferSize within RAM caps`() {
        // Incluso con disableUpload=true o límite 0/1 KB/s, se aplica el mínimo sano (50 KB/s)
        assertEquals(
            TorrentMemoryProfile.MIN_UPLOAD_RATE_BYTES_PER_SEC,
            TorrentMemoryProfile.resolveEffectiveUploadLimit(uploadLimitBytesPerSec = 0, disableUpload = true),
        )
        assertEquals(
            TorrentMemoryProfile.MIN_UPLOAD_RATE_BYTES_PER_SEC,
            TorrentMemoryProfile.resolveEffectiveUploadLimit(uploadLimitBytesPerSec = 1024, disableUpload = false),
        )
        assertEquals(
            150 * 1024,
            TorrentMemoryProfile.resolveEffectiveUploadLimit(uploadLimitBytesPerSec = 150 * 1024, disableUpload = false),
        )

        // Ventana read-ahead escalada por BufferSize respetando techo de memoria baja
        val lowMem = TorrentMemoryProfile.LOW_MEMORY_TV
        assertEquals(16L * 1024L * 1024L, lowMem.resolveReadAheadWindowBytes(BufferSize.SMALL))
        assertEquals(24L * 1024L * 1024L, lowMem.resolveReadAheadWindowBytes(BufferSize.MEDIUM))
        assertEquals(24L * 1024L * 1024L, lowMem.resolveReadAheadWindowBytes(BufferSize.LARGE)) // cap 24 MB

        val standard = TorrentMemoryProfile.STANDARD_TV
        assertEquals(16L * 1024L * 1024L, standard.resolveReadAheadWindowBytes(BufferSize.SMALL))
        assertEquals(24L * 1024L * 1024L, standard.resolveReadAheadWindowBytes(BufferSize.MEDIUM))
        assertEquals(32L * 1024L * 1024L, standard.resolveReadAheadWindowBytes(BufferSize.LARGE))
    }

    @Test
    fun `diagnostics store enforces 300-line ring buffer, persists to disk, and detects unexpected shutdown`() {
        val tempRoot = Files.createTempDirectory("cinetv_diag_test").toFile()
        try {
            val logFile = File(tempRoot, "torrent_diagnostics.log")
            val flagFile = File(tempRoot, "session_clean_shutdown.flag")

            val store1 = TorrentDiagnosticsStore(
                logFile = logFile,
                shutdownFlagFile = flagFile,
                maxLines = 300,
                clockMs = { 1_700_000_000_000L },
            )
            // Primera sesión: marca inicio sin cerrar limpiamente (simula OOM/SIGKILL)
            store1.checkAndMarkSessionStart()
            for (i in 1..350) {
                store1.append("TEST", "line_$i")
            }

            val allLines = store1.readAllLines()
            assertEquals(300, allLines.size)
            assertTrue(allLines.first().contains("line_51"))
            assertTrue(allLines.last().contains("line_350"))
            assertEquals(25, store1.readLastLines(25).size)

            // Segunda sesión con mismo archivo: detecta que la sesión anterior no cerró limpiamente
            val store2 = TorrentDiagnosticsStore(
                logFile = logFile,
                shutdownFlagFile = flagFile,
                maxLines = 300,
                clockMs = { 1_700_000_010_000L },
            )
            val endedUnexpectedly = store2.checkAndMarkSessionStart(exitInfoSummary = "reason=LOW_MEMORY")
            assertTrue(endedUnexpectedly)
            assertTrue(
                store2.readLastLines(5).any {
                    it.contains("previous session ended unexpectedly") && it.contains("LOW_MEMORY")
                },
            )

            // Tercera sesión tras cierre limpio: NO reporta cierre inesperado
            store2.markCleanShutdown()
            val store3 = TorrentDiagnosticsStore(
                logFile = logFile,
                shutdownFlagFile = flagFile,
                maxLines = 300,
                clockMs = { 1_700_000_020_000L },
            )
            assertFalse(store3.checkAndMarkSessionStart())
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
