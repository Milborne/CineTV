package com.example.data.torrent

import java.io.IOException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentErrorAndPreflightTest {

    private val mb = 1024L * 1024L

    @Test
    fun errorMapper_providesClearSpanishMessagesForAllErrorTypes() {
        for (type in TorrentErrorType.entries) {
            val message = TorrentErrorMapper.messageFor(type)
            assertTrue("Mensaje vacío para $type", message.isNotBlank())
        }

        assertTrue(TorrentErrorMapper.messageFor(TorrentErrorType.NO_NETWORK).contains("conexión"))
        assertTrue(TorrentErrorMapper.messageFor(TorrentErrorType.INSUFFICIENT_STORAGE).contains("almacenamiento"))
        assertTrue(TorrentErrorMapper.messageFor(TorrentErrorType.NO_PEERS).contains("pares"))
        assertTrue(TorrentErrorMapper.messageFor(TorrentErrorType.UNSUPPORTED_FILE).contains("video compatible"))
        assertTrue(TorrentErrorMapper.messageFor(TorrentErrorType.LOW_MEMORY).contains("Memoria"))
    }

    @Test
    fun errorMapper_mapsCommonThrowablesToStructuredTypes() {
        assertEquals(
            TorrentErrorType.SEEK_TIMEOUT,
            TorrentErrorMapper.mapThrowable(TorrentSeekTimeoutException()).first,
        )
        assertEquals(
            TorrentErrorType.LOW_MEMORY,
            TorrentErrorMapper.mapThrowable(OutOfMemoryError("heap")).first,
        )
        assertEquals(
            TorrentErrorType.NATIVE_ENGINE_ERROR,
            TorrentErrorMapper.mapThrowable(UnsatisfiedLinkError("libtorrent4j")).first,
        )
        assertEquals(
            TorrentErrorType.INSUFFICIENT_STORAGE,
            TorrentErrorMapper.mapThrowable(IOException("write failed: ENOSPC (No space left on device)")).first,
        )
        assertEquals(
            TorrentErrorType.NO_NETWORK,
            TorrentErrorMapper.mapThrowable(UnknownHostException("tracker.invalid")).first,
        )
    }

    @Test
    fun preflightCheck_blocksWhenNoNetworkOrLowStorageOrCriticalRam() {
        val noNet = TorrentPreflightChecker.checkBeforeStart(
            snapshot = TorrentResourceSnapshot(
                isNetworkAvailable = false,
                availableStorageBytes = 1_000 * mb,
                availableRamBytes = 400 * mb,
                isLowMemory = false,
            ),
            userLowMemoryMode = false,
        )
        assertTrue(noNet is TorrentPreflightResult.Blocked)
        assertEquals(TorrentErrorType.NO_NETWORK, (noNet as TorrentPreflightResult.Blocked).errorType)

        val lowStorage = TorrentPreflightChecker.checkBeforeStart(
            snapshot = TorrentResourceSnapshot(
                isNetworkAvailable = true,
                availableStorageBytes = 80 * mb,
                availableRamBytes = 400 * mb,
                isLowMemory = false,
            ),
            userLowMemoryMode = false,
        )
        assertTrue(lowStorage is TorrentPreflightResult.Blocked)
        assertEquals(TorrentErrorType.INSUFFICIENT_STORAGE, (lowStorage as TorrentPreflightResult.Blocked).errorType)

        val criticalRam = TorrentPreflightChecker.checkBeforeStart(
            snapshot = TorrentResourceSnapshot(
                isNetworkAvailable = true,
                availableStorageBytes = 1_000 * mb,
                availableRamBytes = 40 * mb,
                isLowMemory = true,
            ),
            userLowMemoryMode = false,
        )
        assertTrue(criticalRam is TorrentPreflightResult.Blocked)
        assertEquals(TorrentErrorType.LOW_MEMORY, (criticalRam as TorrentPreflightResult.Blocked).errorType)
    }

    @Test
    fun preflightCheck_autoEnablesLowMemoryProfileWhenAvailableRamIsTight() {
        val tightRam = TorrentPreflightChecker.checkBeforeStart(
            snapshot = TorrentResourceSnapshot(
                isNetworkAvailable = true,
                availableStorageBytes = 600 * mb,
                availableRamBytes = 95 * mb,
                isLowMemory = false,
            ),
            userLowMemoryMode = false,
        )
        assertTrue(tightRam is TorrentPreflightResult.Ok)
        assertTrue((tightRam as TorrentPreflightResult.Ok).forceLowMemoryProfile)

        val healthy = TorrentPreflightChecker.checkBeforeStart(
            snapshot = TorrentResourceSnapshot(
                isNetworkAvailable = true,
                availableStorageBytes = 600 * mb,
                availableRamBytes = 350 * mb,
                isLowMemory = false,
            ),
            userLowMemoryMode = false,
        )
        assertTrue(healthy is TorrentPreflightResult.Ok)
        assertFalse((healthy as TorrentPreflightResult.Ok).forceLowMemoryProfile)
    }

    @Test
    fun preflightStorageForSelectedFile_enforcesSlidingCapPlusSafetyMargin() {
        // Para un archivo de 2 GB, se requiere min(2 GB, 300 MB) + 100 MB = 400 MB libres
        val blocked = TorrentPreflightChecker.checkStorageForSelectedFile(
            availableStorageBytes = 320 * mb,
            selectedFileSizeBytes = 2_048 * mb,
        )
        assertTrue(blocked is TorrentPreflightResult.Blocked)
        assertEquals(TorrentErrorType.INSUFFICIENT_STORAGE, (blocked as TorrentPreflightResult.Blocked).errorType)

        val allowed = TorrentPreflightChecker.checkStorageForSelectedFile(
            availableStorageBytes = 450 * mb,
            selectedFileSizeBytes = 2_048 * mb,
        )
        assertTrue(allowed is TorrentPreflightResult.Ok)
    }

    @Test
    fun formatters_formatSpeedsAndFileSizesClearly() {
        assertEquals("512 B/s", TorrentErrorMapper.formatSpeedBytesPerSec(512L))
        assertEquals("250 KB/s", TorrentErrorMapper.formatSpeedBytesPerSec(250 * 1024L))
        assertEquals("2.5 MB/s", TorrentErrorMapper.formatSpeedBytesPerSec((2.5 * mb).toLong()))

        assertEquals("1.50 GB", TorrentErrorMapper.formatFileSizeBytes((1.5 * 1024 * mb).toLong()))
        assertEquals("700.0 MB", TorrentErrorMapper.formatFileSizeBytes(700 * mb))
    }
}
