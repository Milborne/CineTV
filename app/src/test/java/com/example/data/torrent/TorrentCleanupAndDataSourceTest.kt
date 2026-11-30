package com.example.data.torrent

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TorrentCleanupAndDataSourceTest {

    private lateinit var tempCacheRoot: File

    @Before
    fun setUp() {
        tempCacheRoot = Files.createTempDirectory("cinetv_torrent_test").toFile()
    }

    @After
    fun tearDown() {
        tempCacheRoot.deleteRecursively()
    }

    @Test
    fun deleteSessionDir_removesNestedTorrentFilesCompletelyOnExit() {
        val sessionDir = TorrentTempStorage.createSessionDir(tempCacheRoot, "42_0")
        val nestedDir = File(sessionDir, "MovieFolder").apply { mkdirs() }
        val videoFile = File(nestedDir, "movie.mkv").apply { writeBytes(ByteArray(4_096) { 7 }) }
        assertTrue(videoFile.exists())

        val deleted = TorrentTempStorage.deleteSessionDir(sessionDir)
        assertTrue(deleted)
        assertFalse(sessionDir.exists())
        assertFalse(videoFile.exists())
    }

    @Test
    fun sweepOrphanedSessions_deletesLeftoverTorrentDirsWithoutTouchingOtherCache() {
        val otherCacheDir = File(tempCacheRoot, "channel_logos").apply { mkdirs() }
        val otherFile = File(otherCacheDir, "logo.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        val orphan1 = TorrentTempStorage.createSessionDir(tempCacheRoot, "old_1")
        File(orphan1, "part.mkv").writeBytes(ByteArray(512))
        val orphan2 = TorrentTempStorage.createSessionDir(tempCacheRoot, "old_2")
        File(orphan2, "part2.mp4").writeBytes(ByteArray(512))

        val swept = TorrentTempStorage.sweepOrphanedSessions(tempCacheRoot)
        assertEquals(2, swept)
        assertFalse(orphan1.exists())
        assertFalse(orphan2.exists())
        assertTrue("Otros archivos de caché no deben tocarse", otherFile.exists())
    }

    @Test
    fun torrentDataSource_readsDownloadedPiecesAndPrioritizesOnSeek() {
        val payload = ByteArray(1_024) { idx -> (idx % 251).toByte() }
        val videoFile = File(tempCacheRoot, "video.mp4").apply { writeBytes(payload) }

        val prioritizedOffsets = mutableListOf<Long>()
        val waitingStates = mutableListOf<Boolean>()
        val availablePieces = mutableSetOf(0, 1) // 256 bytes por pieza -> piezas 0..3

        val fakeAccess = object : TorrentPieceAccess {
            override val file: File = videoFile
            override val fileSizeBytes: Long = payload.size.toLong()
            override val fileOffsetBytes: Long = 0L
            override val pieceLengthBytes: Int = 256
            override val firstPieceIndex: Int = 0
            override val lastPieceIndex: Int = 3

            override fun hasPiece(pieceIndex: Int): Boolean = pieceIndex in availablePieces

            override fun prioritizeForByteOffset(byteOffsetInFile: Long) {
                prioritizedOffsets.add(byteOffsetInFile)
            }

            override fun awaitPiece(
                pieceIndex: Int,
                timeoutMs: Long,
                isCancelled: () -> Boolean,
            ): Boolean {
                // Simular descarga exitosa de la pieza solicitada al hacer seek fuera de rango
                availablePieces.add(pieceIndex)
                return true
            }
        }

        val dataSource = TorrentDataSource(
            pieceAccess = fakeAccess,
            seekPieceTimeoutMs = 1_000L,
            onWaitingForPiecesChanged = { waitingStates.add(it) },
        )

        // 1. Lectura inmediata dentro del rango descargado (pieza 0)
        val openLen = dataSource.open(DataSpec(Uri.fromFile(videoFile), 0L, 128L))
        assertEquals(128L, openLen)
        val out1 = ByteArray(128)
        val read1 = dataSource.read(out1, 0, out1.size)
        assertEquals(128, read1)
        assertArrayEquals(payload.copyOfRange(0, 128), out1)
        dataSource.close()

        // 2. Seek fuera del rango descargado (pieza 3, offset 768) -> reprioriza, espera y lee
        val seekLen = dataSource.open(DataSpec(Uri.fromFile(videoFile), 768L, 256L))
        assertEquals(256L, seekLen)
        val out2 = ByteArray(256)
        val read2 = dataSource.read(out2, 0, out2.size)
        assertEquals(256, read2)
        assertArrayEquals(payload.copyOfRange(768, 1_024), out2)
        assertTrue(prioritizedOffsets.contains(768L))
        assertTrue(waitingStates.contains(true))
        assertEquals(false, waitingStates.last())
        dataSource.close()
    }

    @Test
    fun torrentDataSource_throwsSeekTimeoutExceptionWhenPieceNeverArrives() {
        val videoFile = File(tempCacheRoot, "missing.mp4").apply { writeBytes(ByteArray(512)) }
        val awaitCalls = AtomicInteger(0)

        val fakeAccess = object : TorrentPieceAccess {
            override val file: File = videoFile
            override val fileSizeBytes: Long = 512L
            override val fileOffsetBytes: Long = 0L
            override val pieceLengthBytes: Int = 256
            override val firstPieceIndex: Int = 0
            override val lastPieceIndex: Int = 1

            override fun hasPiece(pieceIndex: Int): Boolean = false
            override fun prioritizeForByteOffset(byteOffsetInFile: Long) = Unit
            override fun awaitPiece(
                pieceIndex: Int,
                timeoutMs: Long,
                isCancelled: () -> Boolean,
            ): Boolean {
                awaitCalls.incrementAndGet()
                return false
            }
        }

        val dataSource = TorrentDataSource(pieceAccess = fakeAccess, seekPieceTimeoutMs = 100L)
        dataSource.open(DataSpec(Uri.fromFile(videoFile), 256L, 256L))
        try {
            dataSource.read(ByteArray(64), 0, 64)
            fail("Se esperaba TorrentSeekTimeoutException cuando la pieza no llega")
        } catch (_: TorrentSeekTimeoutException) {
            assertEquals(1, awaitCalls.get())
        } finally {
            dataSource.close()
        }
    }

    @Test
    fun torrentDataSource_returnsEndOfInputCleanlyWhenClosedDuringWait() {
        val videoFile = File(tempCacheRoot, "cancel.mp4").apply { writeBytes(ByteArray(512)) }
        val cancelledObserved = AtomicBoolean(false)
        lateinit var dataSource: TorrentDataSource

        val fakeAccess = object : TorrentPieceAccess {
            override val file: File = videoFile
            override val fileSizeBytes: Long = 512L
            override val fileOffsetBytes: Long = 0L
            override val pieceLengthBytes: Int = 256
            override val firstPieceIndex: Int = 0
            override val lastPieceIndex: Int = 1

            override fun hasPiece(pieceIndex: Int): Boolean = false
            override fun prioritizeForByteOffset(byteOffsetInFile: Long) = Unit
            override fun awaitPiece(
                pieceIndex: Int,
                timeoutMs: Long,
                isCancelled: () -> Boolean,
            ): Boolean {
                // Simular cierre del usuario mientras esperaba la pieza
                dataSource.close()
                cancelledObserved.set(isCancelled())
                return false
            }
        }

        dataSource = TorrentDataSource(pieceAccess = fakeAccess, seekPieceTimeoutMs = 1_000L)
        dataSource.open(DataSpec(Uri.fromFile(videoFile), 0L, 256L))
        val readResult = dataSource.read(ByteArray(64), 0, 64)
        assertEquals(C.RESULT_END_OF_INPUT, readResult)
        assertTrue(cancelledObserved.get())
    }

    @Test
    fun torrentDataSource_blocksUntilPieceArrivesAsync_neverReturnsZerosOrPrematureEof() {
        val expectedBytes = ByteArray(256) { idx -> ((idx % 200) + 17).toByte() }
        // Archivo inicial vacío (0 bytes en disco) para comprobar que nunca devuelve ceros ni EOF prematuro
        val videoFile = File(tempCacheRoot, "async_blocking.mp4").apply { createNewFile() }
        val pieceReady = AtomicBoolean(false)
        val latch = java.util.concurrent.CountDownLatch(1)

        val fakeAccess = object : TorrentPieceAccess {
            override val file: File = videoFile
            override val fileSizeBytes: Long = 256L
            override val fileOffsetBytes: Long = 0L
            override val pieceLengthBytes: Int = 256
            override val firstPieceIndex: Int = 0
            override val lastPieceIndex: Int = 0

            override fun hasPiece(pieceIndex: Int): Boolean = pieceReady.get()
            override fun prioritizeForByteOffset(byteOffsetInFile: Long) = Unit
            override fun awaitPiece(
                pieceIndex: Int,
                timeoutMs: Long,
                isCancelled: () -> Boolean,
            ): Boolean {
                val deadline = System.nanoTime() + timeoutMs * 1_000_000L
                while (!pieceReady.get() && !isCancelled() && System.nanoTime() < deadline) {
                    latch.await(20L, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
                return pieceReady.get()
            }
        }

        val producer = Thread {
            Thread.sleep(120L)
            videoFile.writeBytes(expectedBytes)
            pieceReady.set(true)
            latch.countDown()
        }
        producer.start()

        val dataSource = TorrentDataSource(pieceAccess = fakeAccess, seekPieceTimeoutMs = 3_000L)
        val startMs = System.currentTimeMillis()
        try {
            dataSource.open(DataSpec(Uri.fromFile(videoFile), 0L, 256L))
            val out = ByteArray(256)
            val bytesRead = dataSource.read(out, 0, out.size)
            val elapsedMs = System.currentTimeMillis() - startMs

            assertTrue("Debe haber bloqueado esperando la pieza (${elapsedMs}ms)", elapsedMs >= 80L)
            assertEquals(256, bytesRead)
            assertArrayEquals(expectedBytes, out)
        } finally {
            dataSource.close()
            producer.join(1_000L)
        }
    }

    @Test
    fun torrentDataSource_waitsForDiskFlushWhenHasPieceIsTrueBeforeBytesHitDisk() {
        val expectedBytes = ByteArray(128) { idx -> (idx + 33).toByte() }
        val videoFile = File(tempCacheRoot, "flush_lag.mkv").apply { createNewFile() }

        val fakeAccess = object : TorrentPieceAccess {
            override val file: File = videoFile
            override val fileSizeBytes: Long = 128L
            override val fileOffsetBytes: Long = 0L
            override val pieceLengthBytes: Int = 128
            override val firstPieceIndex: Int = 0
            override val lastPieceIndex: Int = 0

            // Simula ventana donde libtorrent marca la pieza lista antes de terminar el flush a disco
            override fun hasPiece(pieceIndex: Int): Boolean = true
            override fun prioritizeForByteOffset(byteOffsetInFile: Long) = Unit
            override fun awaitPiece(pieceIndex: Int, timeoutMs: Long, isCancelled: () -> Boolean): Boolean = true
        }

        val flusher = Thread {
            Thread.sleep(80L)
            videoFile.writeBytes(expectedBytes)
        }
        flusher.start()

        val dataSource = TorrentDataSource(pieceAccess = fakeAccess, seekPieceTimeoutMs = 2_000L)
        try {
            dataSource.open(DataSpec(Uri.fromFile(videoFile), 0L, 128L))
            val out = ByteArray(128)
            val bytesRead = dataSource.read(out, 0, out.size)
            assertEquals(128, bytesRead)
            assertArrayEquals(expectedBytes, out)
        } finally {
            dataSource.close()
            flusher.join(1_000L)
        }
    }
}
