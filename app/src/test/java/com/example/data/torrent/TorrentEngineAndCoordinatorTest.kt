package com.example.data.torrent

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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TorrentEngineAndCoordinatorTest {

    private class FakeTorrentEngine : TorrentEngine {
        private val _state = MutableStateFlow(TorrentEngineState())
        override val state: StateFlow<TorrentEngineState> = _state.asStateFlow()

        var startedMagnet: String? = null
        var startedFileIdx: Int? = null
        var startedConfig: TorrentStartConfig? = null
        var startCount: Int = 0
        var restartCount: Int = 0
        var forceReannounceCount: Int = 0
        var pauseCount: Int = 0
        var resumeCount: Int = 0
        var stopCount: Int = 0
        var lastStopDeleteData: Boolean? = null
        var lastBufferingWaiting: Boolean? = null

        override fun start(magnet: String, fileIdx: Int?, config: TorrentStartConfig) {
            startCount++
            startedMagnet = magnet
            startedFileIdx = fileIdx
            startedConfig = config
            _state.value = TorrentEngineState(
                status = TorrentEngineStatus.CONNECTING,
                peers = 0,
            )
        }

        override fun restart(magnet: String, fileIdx: Int?, config: TorrentStartConfig) {
            restartCount++
            startedMagnet = magnet
            startedFileIdx = fileIdx
            startedConfig = config
            _state.value = TorrentEngineState(
                status = TorrentEngineStatus.CONNECTING,
                peers = 0,
            )
        }

        override fun forceReannounce() {
            forceReannounceCount++
        }

        override fun pause() {
            pauseCount++
        }

        override fun resume() {
            resumeCount++
        }

        override fun onPlaybackBufferingChanged(isWaitingForPieces: Boolean) {
            lastBufferingWaiting = isWaitingForPieces
        }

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

    private class FakePieceAccess(
        override val file: File = File("/tmp/fake.mkv"),
    ) : TorrentPieceAccess {
        override val fileSizeBytes: Long = 100L * 1024L * 1024L
        override val fileOffsetBytes: Long = 0L
        override val pieceLengthBytes: Int = 512 * 1024
        override val firstPieceIndex: Int = 0
        override val lastPieceIndex: Int = 199
        override fun hasPiece(pieceIndex: Int): Boolean = true
        override fun prioritizeForByteOffset(byteOffsetInFile: Long) = Unit
        override fun awaitPiece(pieceIndex: Int, timeoutMs: Long, isCancelled: () -> Boolean): Boolean = true
    }

    @Test
    fun `selectPlayableVideoFile uses fileIdx when provided and sets all other files to priority 0`() {
        val files = listOf(
            TorrentVideoFile(0, "README.txt", "README.txt", 4_096L),
            TorrentVideoFile(1, "Show.S01E01.mkv", "Show/Show.S01E01.mkv", 800_000_000L),
            TorrentVideoFile(2, "Show.S01E02.mp4", "Show/Show.S01E02.mp4", 650_000_000L),
            TorrentVideoFile(3, "Show.S01E02.srt", "Show/Show.S01E02.srt", 45_000L),
        )

        val selected = TorrentFileSelector.selectPlayableVideoFile(files, preferredFileIndex = 2)
        assertNotNull(selected)
        assertEquals(2, selected!!.index)
        assertEquals("Show.S01E02.mp4", selected.name)

        val mask = TorrentFileSelector.buildFilePriorityMask(files.size, selected.index)
        assertArrayEquals(intArrayOf(0, 0, 1, 0), mask)
    }

    @Test
    fun `selectPlayableVideoFile auto-selects largest video ignoring samples trailers and subtitles`() {
        val files = listOf(
            TorrentVideoFile(0, "sample_trailer.mp4", "Sample/sample_trailer.mp4", 900_000_000L),
            TorrentVideoFile(1, "Movie.es.srt", "Movie.es.srt", 60_000L),
            TorrentVideoFile(2, "Bonus.avi", "Extras/Bonus.avi", 120_000_000L),
            TorrentVideoFile(3, "Season.S01E05.webm", "Season/Season.S01E05.webm", 740_000_000L),
            TorrentVideoFile(4, "Feature.m4v", "Feature.m4v", 500_000_000L),
            TorrentVideoFile(5, "Clip.ts", "Clip.ts", 200_000_000L),
        )

        val selected = TorrentFileSelector.selectPlayableVideoFile(files, preferredFileIndex = null)
        assertNotNull(selected)
        assertEquals(3, selected!!.index)
        assertEquals("Season.S01E05.webm", selected.name)

        val onlyNonVideos = listOf(
            TorrentVideoFile(0, "subs.srt", "subs.srt", 10_000L),
            TorrentVideoFile(1, "info.nfo", "info.nfo", 2_000L),
        )
        assertNull(TorrentFileSelector.selectPlayableVideoFile(onlyNonVideos))
    }

    @Test
    fun `magnet building preserves trackers and coordinator forwards magnet and fileIdx to engine`() = runTest {
        val torrentKind = StreamSourceKind.Torrent(
            infoHash = "0123456789ABCDEF0123456789ABCDEF01234567",
            fileIdx = 4,
            trackers = listOf(
                "tracker:udp://tracker.opentrackr.org:1337/announce",
                "https://tracker.example.org/announce",
            ),
            filename = "Episode.04.1080p.mkv",
        )
        val magnet = torrentKind.buildMagnetUri(displayNameFallback = "Fallback Title")
        assertTrue(magnet.startsWith("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"))
        assertTrue(magnet.contains("tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce"))
        assertTrue(magnet.contains("tr=https%3A%2F%2Ftracker.example.org%2Fannounce"))

        val fakeEngine = FakeTorrentEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = fakeEngine, scope = this)
        val config = TorrentStartConfig(
            lowMemoryMode = true,
            maxCacheBytes = 512L * 1024L * 1024L,
            wifiOnly = true,
            deleteOnExit = true,
        )

        coordinator.start(magnet = magnet, fileIdx = torrentKind.fileIdx, config = config)
        runCurrent()

        assertEquals(1, fakeEngine.startCount)
        assertEquals(magnet, fakeEngine.startedMagnet)
        assertEquals(4, fakeEngine.startedFileIdx)
        assertEquals(config, fakeEngine.startedConfig)

        coordinator.stop()
    }

    @Test
    fun `cache size cleanup deletes oldest sessions first while preserving protected active session`() {
        val cacheRoot = Files.createTempDirectory("cinetv_torrent_cache_test").toFile()
        try {
            val oldestDir = TorrentTempStorage.createSessionDir(cacheRoot, "oldest")
            val middleDir = TorrentTempStorage.createSessionDir(cacheRoot, "middle")
            val activeDir = TorrentTempStorage.createSessionDir(cacheRoot, "active")

            val oldestFile = File(oldestDir, "chunk.mkv").apply { writeBytes(ByteArray(4_000)) }
            val middleFile = File(middleDir, "chunk.mkv").apply { writeBytes(ByteArray(4_000)) }
            val activeFile = File(activeDir, "chunk.mkv").apply { writeBytes(ByteArray(4_000)) }

            oldestFile.setLastModified(1_000L)
            oldestDir.setLastModified(1_000L)
            middleFile.setLastModified(2_000L)
            middleDir.setLastModified(2_000L)
            activeFile.setLastModified(3_000L)
            activeDir.setLastModified(3_000L)

            // Total = 12_000 bytes; cap = 8_000 bytes -> solo debe eliminar oldestDir
            val freed = TorrentTempStorage.enforceMaxCacheSize(
                cacheDir = cacheRoot,
                maxBytes = 8_000L,
                protectedDir = activeDir,
            )

            assertEquals(4_000L, freed)
            assertFalse(oldestDir.exists())
            assertTrue(middleDir.exists())
            assertTrue(activeDir.exists())

            // Si el límite es menor al tamaño del activo, borra middleDir pero respeta protectedDir
            val freedMore = TorrentTempStorage.enforceMaxCacheSize(
                cacheDir = cacheRoot,
                maxBytes = 2_000L,
                protectedDir = activeDir,
            )
            assertEquals(4_000L, freedMore)
            assertFalse(middleDir.exists())
            assertTrue(activeDir.exists())

            // clearAllCache elimina todo (incluyendo torrents/ y torrent_stream/ legado)
            val legacyDir = File(TorrentTempStorage.legacyRootDir(cacheRoot), "old_session").apply {
                mkdirs()
                File(this, "stale.bin").writeBytes(ByteArray(1_000))
            }
            assertTrue(legacyDir.exists())

            val totalCleared = TorrentTempStorage.clearAllCache(cacheRoot)
            assertEquals(5_000L, totalCleared)
            assertFalse(activeDir.exists())
            assertFalse(legacyDir.exists())
        } finally {
            cacheRoot.deleteRecursively()
        }
    }

    @Test
    fun `peers=0 grace window runs 60s, does one silent auto-restart, then emits NO_PEERS and stops engine`() = runTest {
        val fakeEngine = FakeTorrentEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = fakeEngine, scope = this)

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            fileIdx = null,
            config = TorrentStartConfig(
                startupTimeoutMs = 60_000L,
                peersGraceWindowMs = 60_000L,
                deleteOnExit = true,
            ),
        )
        runCurrent()

        advanceTimeBy(59_000L)
        runCurrent()
        assertEquals(TorrentEngineStatus.CONNECTING, coordinator.state.value.status)
        assertEquals(TorrentPlaybackPhase.SEARCHING_PEERS, coordinator.state.value.phase)
        assertEquals(0, fakeEngine.stopCount)
        assertEquals(0, fakeEngine.restartCount)

        // Tras los primeros 60 s con 0 pares -> 1 reinicio silencioso automático (no falla todavía)
        advanceTimeBy(1_500L)
        runCurrent()
        assertEquals(1, fakeEngine.restartCount)
        assertTrue(coordinator.state.value.autoRestartAttempted)
        assertEquals(TorrentEngineStatus.CONNECTING, coordinator.state.value.status)

        // Tras otros 60 s con 0 pares -> ahora sí emite NO_PEERS y detiene motor
        advanceTimeBy(60_500L)
        runCurrent()

        assertEquals(TorrentEngineStatus.ERROR, coordinator.state.value.status)
        assertEquals(TorrentErrorType.NO_PEERS, coordinator.state.value.errorType)
        assertEquals(TorrentErrorMapper.messageFor(TorrentErrorType.NO_PEERS), coordinator.state.value.errorMessage)
        assertEquals(1, fakeEngine.stopCount)
        assertEquals(true, fakeEngine.lastStopDeleteData)
    }

    @Test
    fun `reaching READY before 60 seconds with active peers cancels startup timeout`() = runTest {
        val fakeEngine = FakeTorrentEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = fakeEngine, scope = this)

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(startupTimeoutMs = 60_000L),
        )
        runCurrent()

        advanceTimeBy(12_000L)
        fakeEngine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.READY,
                peers = 5,
                downloadSpeedBytesPerSec = 500L * 1024L,
                selectedFileName = "Movie.mkv",
                bufferedPercent = 100,
                playableSource = FakePieceAccess(),
                canonicalProgressKey = "torrent://0123456789abcdef0123456789abcdef01234567/0",
            ),
        )
        runCurrent()

        // Avanzar mucho más allá de los 60 s con pares activos no debe disparar error
        advanceTimeBy(120_000L)
        runCurrent()

        assertEquals(TorrentEngineStatus.READY, coordinator.state.value.status)
        assertEquals(TorrentPlaybackPhase.PLAYING, coordinator.state.value.phase)
        assertEquals(0, fakeEngine.stopCount)

        coordinator.stop()
    }

    @Test
    fun `background grace period resumes before 15s and stops engine after 15s`() = runTest {
        val fakeEngine = FakeTorrentEngine()
        var graceExpiredCalls = 0
        val coordinator = TorrentPlaybackCoordinator(
            engine = fakeEngine,
            scope = this,
            onBackgroundGraceExpired = { graceExpiredCalls++ },
        )

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(
                startupTimeoutMs = 60_000L,
                backgroundGraceMs = 15_000L,
                deleteOnExit = true,
            ),
        )
        fakeEngine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.READY,
                playableSource = FakePieceAccess(),
            ),
        )
        runCurrent()

        // Entrar a segundo plano y volver a los 10 s -> pausa y reanuda sin detener motor
        coordinator.onEnterBackground()
        assertEquals(1, fakeEngine.pauseCount)
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(0, fakeEngine.stopCount)

        coordinator.onReturnForeground()
        assertEquals(1, fakeEngine.resumeCount)
        advanceTimeBy(20_000L)
        runCurrent()
        assertEquals(0, fakeEngine.stopCount)
        assertEquals(0, graceExpiredCalls)

        // Entrar a segundo plano y permanecer 15 s -> detiene motor y dispara callback
        coordinator.onEnterBackground()
        assertEquals(2, fakeEngine.pauseCount)
        advanceTimeBy(15_000L)
        runCurrent()

        assertEquals(1, fakeEngine.stopCount)
        assertEquals(true, fakeEngine.lastStopDeleteData)
        assertEquals(1, graceExpiredCalls)
    }

    @Test
    fun `wifi only preflight allows wifi or ethernet and blocks mobile cellular data`() {
        val wifiSnapshot = TorrentResourceSnapshot(
            isNetworkAvailable = true,
            availableStorageBytes = 500L * 1024L * 1024L,
            availableRamBytes = 300L * 1024L * 1024L,
            isLowMemory = false,
            isWifiOrEthernet = true,
        )
        val cellularSnapshot = wifiSnapshot.copy(isWifiOrEthernet = false)

        assertTrue(
            TorrentPreflightChecker.checkBeforeStart(wifiSnapshot, userLowMemoryMode = false, wifiOnly = true)
                is TorrentPreflightResult.Ok,
        )

        val blocked = TorrentPreflightChecker.checkBeforeStart(
            snapshot = cellularSnapshot,
            userLowMemoryMode = false,
            wifiOnly = true,
        )
        assertTrue(blocked is TorrentPreflightResult.Blocked)
        assertEquals(TorrentErrorType.WIFI_ONLY_BLOCKED, (blocked as TorrentPreflightResult.Blocked).errorType)

        assertTrue(
            TorrentPreflightChecker.checkBeforeStart(cellularSnapshot, userLowMemoryMode = false, wifiOnly = false)
                is TorrentPreflightResult.Ok,
        )
    }

    @Test
    fun `engine throws on start maps UnsatisfiedLinkError and RuntimeException to readable error state`() = runTest {
        val crashingNativeEngine = object : TorrentEngine {
            private val _state = MutableStateFlow(TorrentEngineState())
            override val state: StateFlow<TorrentEngineState> = _state.asStateFlow()
            var stopCalls = 0
            override fun start(magnet: String, fileIdx: Int?, config: TorrentStartConfig) {
                throw UnsatisfiedLinkError("dlopen failed: libtorrent4j.so")
            }
            override fun pause() = Unit
            override fun resume() = Unit
            override fun onPlaybackBufferingChanged(isWaitingForPieces: Boolean) = Unit
            override fun stop(deleteData: Boolean) {
                stopCalls++
            }
            override suspend fun clearCache(): Long = 0L
        }

        val nativeCoordinator = TorrentPlaybackCoordinator(engine = crashingNativeEngine, scope = this)
        nativeCoordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(startupTimeoutMs = 60_000L),
        )
        runCurrent()

        assertEquals(TorrentEngineStatus.ERROR, nativeCoordinator.state.value.status)
        assertEquals(TorrentErrorType.NATIVE_ENGINE_ERROR, nativeCoordinator.state.value.errorType)
        assertTrue(
            nativeCoordinator.state.value.errorMessage.orEmpty().startsWith("El motor de torrents falló:"),
        )
        assertEquals(1, crashingNativeEngine.stopCalls)

        // Avanzar pasado el timeout de 60 s no debe sobrescribir el error real con NO_SOURCES_TIMEOUT
        advanceTimeBy(65_000L)
        runCurrent()
        assertEquals(TorrentErrorType.NATIVE_ENGINE_ERROR, nativeCoordinator.state.value.errorType)

        // También probar RuntimeException inesperada al arrancar
        val crashingRuntimeEngine = object : TorrentEngine {
            private val _state = MutableStateFlow(TorrentEngineState())
            override val state: StateFlow<TorrentEngineState> = _state.asStateFlow()
            override fun start(magnet: String, fileIdx: Int?, config: TorrentStartConfig) {
                throw IllegalStateException("Session init failed")
            }
            override fun pause() = Unit
            override fun resume() = Unit
            override fun onPlaybackBufferingChanged(isWaitingForPieces: Boolean) = Unit
            override fun stop(deleteData: Boolean) = Unit
            override suspend fun clearCache(): Long = 0L
        }

        val runtimeCoordinator = TorrentPlaybackCoordinator(engine = crashingRuntimeEngine, scope = this)
        runtimeCoordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
        )
        runCurrent()

        assertEquals(TorrentEngineStatus.ERROR, runtimeCoordinator.state.value.status)
        assertEquals(TorrentErrorType.UNKNOWN, runtimeCoordinator.state.value.errorType)
        assertTrue(
            runtimeCoordinator.state.value.errorMessage.orEmpty().startsWith("El motor de torrents falló:"),
        )
    }

    @Test
    fun `stop during start is idempotent cancels startup timeout and ignores late engine emissions`() = runTest {
        val fakeEngine = FakeTorrentEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = fakeEngine, scope = this)

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            fileIdx = 0,
            config = TorrentStartConfig(
                startupTimeoutMs = 60_000L,
                deleteOnExit = true,
            ),
        )
        runCurrent()
        assertEquals(TorrentEngineStatus.CONNECTING, coordinator.state.value.status)

        // El usuario pulsa Atrás mientras start() aún está en progreso
        coordinator.stop()
        // Llamar stop() una segunda vez debe ser idempotente (sin doble stop al motor)
        coordinator.stop()
        runCurrent()

        assertEquals(1, fakeEngine.stopCount)
        assertEquals(TorrentEngineStatus.IDLE, coordinator.state.value.status)

        // Simular emisiones tardías del motor que llegan después de stop()
        fakeEngine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.READY,
                selectedFileName = "Late.mkv",
                playableSource = FakePieceAccess(),
            ),
        )
        advanceTimeBy(70_000L)
        runCurrent()

        // El coordinador debe permanecer en IDLE (sin transicionar a READY ni disparar timeout)
        assertEquals(TorrentEngineStatus.IDLE, coordinator.state.value.status)
        assertNull(coordinator.state.value.playableSource)
        assertEquals(1, fakeEngine.stopCount)
    }

    @Test
    fun `out-of-range fileIdx falls back to largest supported video file`() {
        val files = listOf(
            TorrentVideoFile(0, "Subs.srt", "Subs.srt", 40_000L),
            TorrentVideoFile(1, "Episode.01.mp4", "Episode.01.mp4", 450_000_000L),
            TorrentVideoFile(2, "Episode.02.mkv", "Episode.02.mkv", 720_000_000L),
        )

        val outOfRangeHigh = TorrentFileSelector.selectPlayableVideoFile(files, preferredFileIndex = 99)
        assertNotNull(outOfRangeHigh)
        assertEquals(2, outOfRangeHigh!!.index)

        val negativeIdx = TorrentFileSelector.selectPlayableVideoFile(files, preferredFileIndex = -1)
        assertNotNull(negativeIdx)
        assertEquals(2, negativeIdx!!.index)

        val nonVideoIdx = TorrentFileSelector.selectPlayableVideoFile(files, preferredFileIndex = 0)
        assertNotNull(nonVideoIdx)
        assertEquals(2, nonVideoIdx!!.index)
    }

    @Test
    fun `magnet parser sanitizes odd trackers and builds clean canonical magnet URI`() {
        val raw = "magnet:?xt=urn:btih:0123456789ABCDEF0123456789ABCDEF01234567" +
            "&dn=Big+Buck+Bunny" +
            "&tr=javascript%3Aalert(1)" +
            "&tr=udp%3A%2F%2Fbad+host%2Fannounce" +
            "&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce" +
            "&tr=not-a-valid-tracker"

        val parsed = TorrentSourceParser.parse(raw)
        assertTrue(parsed is TorrentParseResult.Valid)
        val magnet = (parsed as TorrentParseResult.Valid).input as TorrentInput.Magnet
        assertEquals(listOf("udp://tracker.opentrackr.org:1337/announce"), magnet.trackers)

        val canonical = TorrentSourceParser.buildCanonicalMagnetUri(
            magnet = magnet,
            fallbackTrackers = listOf("https://fallback.example.org/announce"),
        )
        assertTrue(canonical.startsWith("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"))
        assertTrue(canonical.contains("tracker.opentrackr.org"))
        assertFalse(canonical.contains("javascript"))
        assertFalse(canonical.contains("not-a-valid-tracker"))
    }

    @Test
    fun `ensureWritableSessionDir fails cleanly when cache path is a file instead of directory`() {
        val tempFile = Files.createTempFile("cinetv_not_a_dir", ".tmp").toFile()
        try {
            val result = TorrentTempStorage.ensureWritableSessionDir(tempFile, "gen_1")
            assertTrue(result.isFailure)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `TorrentNativeSupport probes cleanly and reports Unavailable on UnsatisfiedLinkError`() {
        val ok = TorrentNativeSupport.probeWithCustomLoader { /* cargado */ }
        assertTrue(ok is TorrentNativeStatus.Available)

        val missing = TorrentNativeSupport.probeWithCustomLoader {
            throw UnsatisfiedLinkError("libtorrent4j.so not found")
        }
        assertTrue(missing is TorrentNativeStatus.Unavailable)
        assertTrue((missing as TorrentNativeStatus.Unavailable).shortReason.isNotBlank())
    }

    @Test
    fun `slow but progressing download never auto-fails and shows slow banner after 15s until dismissed`() = runTest {
        val fakeEngine = FakeTorrentEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = fakeEngine, scope = this)

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(
                metadataTimeoutMs = 90_000L,
                bufferingStallTimeoutMs = 45_000L,
                slowDownloadThresholdBytesPerSec = 300L * 1024L,
                slowDownloadPromptDelayMs = 15_000L,
            ),
        )
        runCurrent()

        // Metadatos obtenidos -> pasa a fase BUFFERING con descarga lenta (50 KB/s)
        var downloaded = 50L * 1024L
        fakeEngine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.BUFFERING,
                peers = 6,
                downloadSpeedBytesPerSec = 50L * 1024L,
                bufferedPercent = 2,
                downloadedBytes = downloaded,
                completedPiecesCount = 1,
                selectedFileName = "SlowMovie.mkv",
            ),
        )
        runCurrent()
        assertFalse(coordinator.state.value.isSlowDownloadWarning)

        // Simular 90 segundos a 50 KB/s con bytes avanzando cada 5 s -> NUNCA debe fallar
        for (step in 1..18) {
            advanceTimeBy(5_000L)
            downloaded += 250L * 1024L
            fakeEngine.emit(
                TorrentEngineState(
                    status = TorrentEngineStatus.BUFFERING,
                    peers = 6,
                    downloadSpeedBytesPerSec = 50L * 1024L,
                    bufferedPercent = (step * 4).coerceAtMost(95),
                    downloadedBytes = downloaded,
                    completedPiecesCount = step,
                    selectedFileName = "SlowMovie.mkv",
                ),
            )
            runCurrent()

            if (step == 3) {
                // Tras 15 s por debajo del umbral -> debe aparecer el aviso "Descarga lenta"
                assertTrue(coordinator.state.value.isSlowDownloadWarning)
                // El usuario pulsa "Seguir esperando" -> ocultar por el resto del buffering
                coordinator.dismissSlowDownloadWarning()
                runCurrent()
                assertFalse(coordinator.state.value.isSlowDownloadWarning)
            } else if (step > 3) {
                assertFalse(coordinator.state.value.isSlowDownloadWarning)
            }
        }

        assertEquals(TorrentEngineStatus.BUFFERING, coordinator.state.value.status)
        assertEquals(0, fakeEngine.stopCount)
        coordinator.stop()
    }

    @Test
    fun `zero progress for 45s during buffering triggers DOWNLOAD_STALLED with peers when autoRestart disabled`() = runTest {
        val fakeEngine = FakeTorrentEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = fakeEngine, scope = this)

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(
                metadataTimeoutMs = 90_000L,
                bufferingStallTimeoutMs = 45_000L,
                autoRestartBeforeError = false,
            ),
        )
        runCurrent()

        fakeEngine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.BUFFERING,
                peers = 4,
                downloadSpeedBytesPerSec = 0L,
                bufferedPercent = 12,
                downloadedBytes = 1_000_000L,
                completedPiecesCount = 2,
                selectedFileName = "Stalled.mkv",
            ),
        )
        runCurrent()

        advanceTimeBy(44_000L)
        runCurrent()
        assertEquals(TorrentEngineStatus.BUFFERING, coordinator.state.value.status)

        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(TorrentEngineStatus.ERROR, coordinator.state.value.status)
        assertEquals(TorrentErrorType.DOWNLOAD_STALLED, coordinator.state.value.errorType)
        assertEquals("La descarga se detuvo", coordinator.state.value.errorMessage)
        assertEquals(1, fakeEngine.stopCount)
    }

    @Test
    fun `metadata timeout differentiates METADATA_TIMEOUT with peers vs NO_PEERS with zero peers`() = runTest {
        val fakeEngineWithPeers = FakeTorrentEngine()
        val coordinatorWithPeers = TorrentPlaybackCoordinator(engine = fakeEngineWithPeers, scope = this)
        coordinatorWithPeers.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(
                metadataTimeoutMs = 90_000L,
                autoRestartBeforeError = false,
            ),
        )
        runCurrent()
        fakeEngineWithPeers.emit(TorrentEngineState(status = TorrentEngineStatus.CONNECTING, peers = 3))
        runCurrent()

        advanceTimeBy(91_000L)
        runCurrent()
        assertEquals(TorrentEngineStatus.ERROR, coordinatorWithPeers.state.value.status)
        assertEquals(TorrentErrorType.METADATA_TIMEOUT, coordinatorWithPeers.state.value.errorType)
        assertEquals(
            TorrentErrorMapper.messageFor(TorrentErrorType.METADATA_TIMEOUT),
            coordinatorWithPeers.state.value.errorMessage,
        )

        val fakeEngineNoPeers = FakeTorrentEngine()
        val coordinatorNoPeers = TorrentPlaybackCoordinator(engine = fakeEngineNoPeers, scope = this)
        coordinatorNoPeers.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(
                metadataTimeoutMs = 90_000L,
                peersGraceWindowMs = 60_000L,
                autoRestartBeforeError = false,
            ),
        )
        runCurrent()
        advanceTimeBy(61_000L)
        runCurrent()
        assertEquals(TorrentEngineStatus.ERROR, coordinatorNoPeers.state.value.status)
        assertEquals(TorrentErrorType.NO_PEERS, coordinatorNoPeers.state.value.errorType)
        assertEquals(
            TorrentErrorMapper.messageFor(TorrentErrorType.NO_PEERS),
            coordinatorNoPeers.state.value.errorMessage,
        )
    }

    @Test
    fun `error followed by stop and re-selecting same magnet starts cleanly without stale error`() = runTest {
        val fakeEngine = FakeTorrentEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = fakeEngine, scope = this)
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"

        coordinator.start(
            magnet = magnet,
            config = TorrentStartConfig(
                metadataTimeoutMs = 10_000L,
                peersGraceWindowMs = 10_000L,
                autoRestartBeforeError = false,
            ),
        )
        runCurrent()
        advanceTimeBy(11_000L)
        runCurrent()
        assertEquals(TorrentEngineStatus.ERROR, coordinator.state.value.status)
        assertEquals(1, fakeEngine.stopCount)

        // Simular Atrás / teardown y re-selección de la misma fuente
        coordinator.stop()
        runCurrent()
        assertEquals(TorrentEngineStatus.IDLE, coordinator.state.value.status)

        coordinator.start(magnet = magnet, config = TorrentStartConfig(metadataTimeoutMs = 90_000L))
        runCurrent()
        assertEquals(TorrentEngineStatus.CONNECTING, coordinator.state.value.status)
        assertNull(coordinator.state.value.errorMessage)
        assertEquals(2, fakeEngine.startCount)

        fakeEngine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.READY,
                peers = 4,
                downloadSpeedBytesPerSec = 400L * 1024L,
                selectedFileName = "Recovered.mkv",
                bufferedPercent = 100,
                playableSource = FakePieceAccess(),
            ),
        )
        runCurrent()
        assertEquals(TorrentEngineStatus.READY, coordinator.state.value.status)
        coordinator.stop()
    }

    @Test
    fun `duplicate torrent alert detection recognizes standard libtorrent error messages`() {
        val dupEvent = AddTorrentAlertEvent(
            infoHashHex = "0123456789abcdef0123456789abcdef01234567",
            hasError = true,
            errorCodeValue = 160,
            errorMessage = "torrent already exists in session",
        )
        assertTrue(dupEvent.isDuplicateTorrentError())

        val duplicateWordEvent = AddTorrentAlertEvent(
            infoHashHex = "0123456789abcdef0123456789abcdef01234567",
            hasError = true,
            errorCodeValue = 1,
            errorMessage = "duplicate torrent",
        )
        assertTrue(duplicateWordEvent.isDuplicateTorrentError())

        val otherEvent = AddTorrentAlertEvent(
            infoHashHex = "0123456789abcdef0123456789abcdef01234567",
            hasError = true,
            errorCodeValue = 5,
            errorMessage = "invalid bencoding",
        )
        assertFalse(otherEvent.isDuplicateTorrentError())
    }

    @Test
    fun `slow wifi large 16MB piece torrent advancing via wireDownloadedBytes never triggers DOWNLOAD_STALLED`() = runTest {
        val fakeEngine = FakeTorrentEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = fakeEngine, scope = this)

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(
                metadataTimeoutMs = 90_000L,
                bufferingStallTimeoutMs = 45_000L,
                slowDownloadThresholdBytesPerSec = 300L * 1024L,
                slowDownloadPromptDelayMs = 15_000L,
            ),
        )
        runCurrent()

        // Simular MKV 4K con piezas de 16 MB en WiFi lento (~120 KB/s): durante 70 segundos ninguna
        // pieza completa su SHA-1 (downloadedBytes = 0, completedPiecesCount = 0), pero wireDownloadedBytes avanza.
        var wireBytes = 0L
        for (sec in 1..70) {
            advanceTimeBy(1_000L)
            wireBytes += 120L * 1024L
            fakeEngine.emit(
                TorrentEngineState(
                    status = TorrentEngineStatus.BUFFERING,
                    peers = 5,
                    downloadSpeedBytesPerSec = 120L * 1024L,
                    bufferedPercent = ((wireBytes * 100L) / (12L * 1024L * 1024L)).toInt().coerceAtMost(95),
                    downloadedBytes = 0L,
                    wireDownloadedBytes = wireBytes,
                    pieceLengthBytes = 16 * 1024 * 1024,
                    completedPiecesCount = 0,
                    selectedFileName = "Large4K.mkv",
                ),
            )
            runCurrent()
        }

        // Nunca debe disparar DOWNLOAD_STALLED mientras el payload de red siga avanzando
        assertEquals(TorrentEngineStatus.BUFFERING, coordinator.state.value.status)
        assertNull(coordinator.state.value.errorType)
        assertTrue(coordinator.state.value.isSlowDownloadWarning)
        assertEquals(0, fakeEngine.stopCount)
        coordinator.stop()
    }

    @Test
    fun `real stall with zero wire progress and zero speed for 45s triggers DOWNLOAD_STALLED preserving peers and pieceLengthBytes`() = runTest {
        val fakeEngine = FakeTorrentEngine()
        val coordinator = TorrentPlaybackCoordinator(engine = fakeEngine, scope = this)

        coordinator.start(
            magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            config = TorrentStartConfig(
                metadataTimeoutMs = 90_000L,
                bufferingStallTimeoutMs = 45_000L,
                autoRestartBeforeError = false,
            ),
        )
        runCurrent()

        fakeEngine.emit(
            TorrentEngineState(
                status = TorrentEngineStatus.BUFFERING,
                peers = 3,
                downloadSpeedBytesPerSec = 0L,
                bufferedPercent = 18,
                downloadedBytes = 2_000_000L,
                wireDownloadedBytes = 2_500_000L,
                pieceLengthBytes = 8 * 1024 * 1024,
                completedPiecesCount = 0,
                selectedFileName = "ActuallyStalled.mkv",
            ),
        )
        runCurrent()

        advanceTimeBy(46_000L)
        runCurrent()

        assertEquals(TorrentEngineStatus.ERROR, coordinator.state.value.status)
        assertEquals(TorrentErrorType.DOWNLOAD_STALLED, coordinator.state.value.errorType)
        assertEquals(3, coordinator.state.value.peers)
        assertEquals(8 * 1024 * 1024, coordinator.state.value.pieceLengthBytes)
        assertEquals(1, fakeEngine.stopCount)
    }
}
