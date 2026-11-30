package com.example.data.diagnostics

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DiagnosticsTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("cinetv_diag_test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    // --- 1. Breadcrumb Ring Buffer & Rotation ---

    @Test
    fun breadcrumbRingBuffer_enforces300LineLimitAndKeepsNewestLines() {
        var now = 1_700_000_000_000L
        val store = BreadcrumbStore(
            diagnosticsDir = tempDir,
            maxLines = 300,
            memorySnapshotProvider = { "jvm=10MB/32MB sysAvail=200MB" },
            clockProvider = { now++ },
        )

        for (i in 1..420) {
            store.log("step_$i")
        }

        val lines = store.readCurrentLines()
        assertEquals(300, lines.size)
        assertTrue("First retained line should be step_121", lines.first().contains(" step_121 "))
        assertTrue("Last retained line should be step_420", lines.last().contains(" step_420 "))

        // Reloading from disk must see the exact same 300 lines
        val reloaded = BreadcrumbStore(diagnosticsDir = tempDir, maxLines = 300)
        assertEquals(lines, reloaded.readCurrentLines())
    }

    @Test
    fun breadcrumbRotation_preservesPreviousAttemptInPrevFile() {
        val store = BreadcrumbStore(diagnosticsDir = tempDir)

        store.beginNewTorrentAttempt("user_picked_torrent", "origin=source_picker")
        store.log("native_lib_load_begin")
        store.log("native_lib_load_ok")

        // Start a second attempt; first attempt must rotate to breadcrumbs_prev.log
        store.beginNewTorrentAttempt("user_picked_torrent", "origin=settings_magnet")
        store.log("session_create_begin")

        val current = store.readCurrentLines()
        val previous = store.readPreviousLines()

        assertEquals(2, current.size)
        assertTrue(current[0].contains("origin=settings_magnet"))
        assertTrue(current[1].contains("session_create_begin"))

        assertEquals(3, previous.size)
        assertTrue(previous[0].contains("origin=source_picker"))
        assertTrue(previous[2].contains("native_lib_load_ok"))
    }

    @Test
    fun breadcrumbSanitizer_redactsMagnetsInfoHashesAndUrls() {
        val store = BreadcrumbStore(diagnosticsDir = tempDir)
        val fakeHash = "0123456789abcdef0123456789abcdef01234567"
        store.log(
            step = "test_privacy",
            detail = "magnet:?xt=urn:btih:$fakeHash&tr=udp://tracker.example.com:80 https://secret.example/file.torrent $fakeHash",
        )

        val text = store.readCurrentText()
        assertFalse("Must never contain magnet URI", text.contains("magnet:?", ignoreCase = true))
        assertFalse("Must never contain infohash", text.contains(fakeHash, ignoreCase = true))
        assertFalse("Must never contain HTTP URL", text.contains("https://", ignoreCase = true))
        assertFalse("Must never contain UDP tracker", text.contains("udp://", ignoreCase = true))
        assertTrue("Should mark redacted content", text.contains("[redacted]"))
    }

    // --- 2. Exit-Reason Mapping & Native Trace Extraction ---

    @Test
    fun exitReasonMapping_mapsAllExpectedAndroidExitReasons() {
        assertEquals(
            "REASON_CRASH_NATIVE",
            CrashDiagnosticsReporter.mapExitReason(CrashDiagnosticsReporter.REASON_CRASH_NATIVE),
        )
        assertEquals(
            "REASON_CRASH",
            CrashDiagnosticsReporter.mapExitReason(CrashDiagnosticsReporter.REASON_CRASH),
        )
        assertEquals(
            "REASON_LOW_MEMORY",
            CrashDiagnosticsReporter.mapExitReason(CrashDiagnosticsReporter.REASON_LOW_MEMORY),
        )
        assertEquals(
            "REASON_SIGNALED",
            CrashDiagnosticsReporter.mapExitReason(CrashDiagnosticsReporter.REASON_SIGNALED),
        )
        assertEquals(
            "REASON_ANR",
            CrashDiagnosticsReporter.mapExitReason(CrashDiagnosticsReporter.REASON_ANR),
        )
        assertEquals(
            "REASON_EXCESSIVE_RESOURCE_USAGE",
            CrashDiagnosticsReporter.mapExitReason(CrashDiagnosticsReporter.REASON_EXCESSIVE_RESOURCE_USAGE),
        )
        assertEquals(
            "REASON_USER_REQUESTED",
            CrashDiagnosticsReporter.mapExitReason(CrashDiagnosticsReporter.REASON_USER_REQUESTED),
        )
        assertEquals(
            "REASON_UNKNOWN(999)",
            CrashDiagnosticsReporter.mapExitReason(999),
        )
    }

    @Test
    fun isCrashExitReason_distinguishesCrashesFromNormalUserExits() {
        assertTrue(CrashDiagnosticsReporter.isCrashExitReason(CrashDiagnosticsReporter.REASON_CRASH_NATIVE))
        assertTrue(CrashDiagnosticsReporter.isCrashExitReason(CrashDiagnosticsReporter.REASON_CRASH))
        assertTrue(CrashDiagnosticsReporter.isCrashExitReason(CrashDiagnosticsReporter.REASON_LOW_MEMORY))
        assertTrue(CrashDiagnosticsReporter.isCrashExitReason(CrashDiagnosticsReporter.REASON_SIGNALED))
        assertTrue(CrashDiagnosticsReporter.isCrashExitReason(CrashDiagnosticsReporter.REASON_ANR))
        assertTrue(CrashDiagnosticsReporter.isCrashExitReason(CrashDiagnosticsReporter.REASON_EXCESSIVE_RESOURCE_USAGE))

        assertFalse(CrashDiagnosticsReporter.isCrashExitReason(CrashDiagnosticsReporter.REASON_USER_REQUESTED))
        assertFalse(CrashDiagnosticsReporter.isCrashExitReason(CrashDiagnosticsReporter.REASON_EXIT_SELF))
        assertFalse(CrashDiagnosticsReporter.isCrashExitReason(CrashDiagnosticsReporter.REASON_USER_STOPPED))
    }

    @Test
    fun nativeTraceExtraction_limitsTo64KbAndExtractsReadableSymbolsFromBinaryTombstone() {
        val oversized = ByteArray(100_000) { 'A'.code.toByte() }
        val read = CrashDiagnosticsReporter.readLimitedBytes(
            ByteArrayInputStream(oversized),
            CrashDiagnosticsReporter.MAX_NATIVE_TRACE_BYTES,
        )
        assertEquals(64 * 1024, read.size)

        val binaryPayload = byteArrayOf(0x0A, 0x00, 0xFF.toByte(), 0x12, 0x08) +
            "SIGABRT".toByteArray(StandardCharsets.US_ASCII) +
            byteArrayOf(0x00, 0x01, 0x02, 0xFE.toByte()) +
            "libtorrent4j.so".toByteArray(StandardCharsets.US_ASCII) +
            byteArrayOf(0x00, 0x00, 0x1A, 0x10) +
            "lt_mmap_disk_io_abort".toByteArray(StandardCharsets.US_ASCII)

        val extracted = CrashDiagnosticsReporter.extractReadableNativeTrace(binaryPayload)
        assertTrue(extracted.contains("SIGABRT"))
        assertTrue(extracted.contains("libtorrent4j.so"))
        assertTrue(extracted.contains("lt_mmap_disk_io_abort"))
    }

    // --- 3. Unfinished Breadcrumb Sequence Detection ---

    @Test
    fun unfinishedSequenceDetection_detectsCrashBeforeStopOk() {
        val store = BreadcrumbStore(diagnosticsDir = tempDir)
        store.beginNewTorrentAttempt(BreadcrumbStore.STEP_USER_PICKED_TORRENT)
        store.log("native_lib_load_begin")
        store.log("native_lib_load_ok")
        store.log("session_create_begin")

        val marker = store.findUnfinishedTorrentAttemptMarker()
        assertNotNull("Expected unfinished torrent attempt marker", marker)
        assertTrue(BreadcrumbStore.hasUnfinishedTorrentAttempt(store.readCurrentLines()))
    }

    @Test
    fun unfinishedSequenceDetection_returnsNullWhenStopOkReached() {
        val store = BreadcrumbStore(diagnosticsDir = tempDir)
        store.beginNewTorrentAttempt(BreadcrumbStore.STEP_USER_PICKED_TORRENT)
        store.log("engine_start_begin")
        store.log("session_create_ok")
        store.log("stop_begin")
        store.log(BreadcrumbStore.STEP_STOP_OK)

        assertNull("Cleanly stopped attempt must not be flagged", store.findUnfinishedTorrentAttemptMarker())
        assertFalse(BreadcrumbStore.hasUnfinishedTorrentAttempt(store.readCurrentLines()))
    }

    @Test
    fun unfinishedSequenceDetection_detectsSecondAttemptCrashAfterFirstCompleted() {
        val store = BreadcrumbStore(diagnosticsDir = tempDir)
        store.log(BreadcrumbStore.STEP_USER_PICKED_TORRENT)
        store.log(BreadcrumbStore.STEP_STOP_OK)
        store.log(BreadcrumbStore.STEP_ENGINE_START_BEGIN)
        store.log("lt_session_start_begin")

        val marker = store.findUnfinishedTorrentAttemptMarker()
        assertNotNull(marker)
        assertTrue(marker!!.contains(BreadcrumbStore.STEP_ENGINE_START_BEGIN))
    }

    @Test
    fun unfinishedSequenceDetection_handlesSelfTestLifecycle() {
        val store = BreadcrumbStore(diagnosticsDir = tempDir)
        store.beginNewTorrentAttempt(BreadcrumbStore.STEP_SELFTEST_BEGIN)
        store.log("selftest_session_create_begin")
        assertNotNull(store.findUnfinishedTorrentAttemptMarker())

        store.log(BreadcrumbStore.STEP_SELFTEST_STOP_OK)
        store.log(BreadcrumbStore.STEP_SELFTEST_DONE)
        assertNull(store.findUnfinishedTorrentAttemptMarker())
    }
}
