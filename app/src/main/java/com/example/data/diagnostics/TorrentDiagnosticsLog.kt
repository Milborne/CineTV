package com.example.data.diagnostics

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Almacén persistente en buffer circular (últimas [maxLines] líneas) para diagnóstico del motor torrent.
 *
 * Diseñado para cajas Android TV sin acceso a ADB:
 * - Persiste en `cacheDir/torrent_diagnostics.log` para sobrevivir reinicios y cierres inesperados.
 * - Mantiene en memoria las últimas 300 líneas en un `ArrayDeque` acotado (bajo impacto en 1 GB RAM).
 * - Usa una marca de cierre limpio en `filesDir/diagnostics/session_clean_shutdown.flag` para detectar
 *   si el proceso fue terminado abruptamente por el sistema (LMK / crash nativo / OOM).
 */
class TorrentDiagnosticsStore(
    val logFile: File,
    val shutdownFlagFile: File,
    val maxLines: Int = DEFAULT_MAX_LINES,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val lines = ArrayDeque<String>(maxLines + 1)
    private var writesSinceCompaction: Int = 0

    init {
        loadExistingLinesLocked()
    }

    fun checkAndMarkSessionStart(exitInfoSummary: String? = null): Boolean {
        synchronized(lock) {
            val previousUnexpected = runCatching {
                if (!shutdownFlagFile.exists()) {
                    false
                } else {
                    val content = shutdownFlagFile.readText(StandardCharsets.UTF_8).trim()
                    content.startsWith(FLAG_RUNNING_PREFIX)
                }
            }.getOrDefault(false)

            if (previousUnexpected) {
                val suffix = exitInfoSummary?.takeIf { it.isNotBlank() }?.let { " | $it" }.orEmpty()
                appendLineLocked("APP", "previous session ended unexpectedly$suffix")
            } else if (!exitInfoSummary.isNullOrBlank()) {
                appendLineLocked("APP", "startup exit_info=$exitInfoSummary")
            }

            writeShutdownFlagLocked("$FLAG_RUNNING_PREFIX|${clockMs()}")
            return previousUnexpected
        }
    }

    fun markCleanShutdown(reason: String = "normal") {
        synchronized(lock) {
            appendLineLocked("APP", "clean_shutdown reason=$reason")
            writeShutdownFlagLocked("$FLAG_CLEAN_PREFIX|${clockMs()}")
        }
    }

    fun append(tag: String, message: String) {
        synchronized(lock) {
            appendLineLocked(tag, message)
        }
    }

    fun readLastLines(count: Int = 25): List<String> {
        synchronized(lock) {
            if (count <= 0 || lines.isEmpty()) return emptyList()
            val all = lines.toList()
            return if (all.size <= count) all else all.subList(all.size - count, all.size)
        }
    }

    fun readAllLines(): List<String> {
        synchronized(lock) {
            return lines.toList()
        }
    }

    fun readFullText(): String {
        synchronized(lock) {
            return lines.joinToString("\n")
        }
    }

    fun clear() {
        synchronized(lock) {
            lines.clear()
            writesSinceCompaction = 0
            runCatching {
                if (logFile.exists()) {
                    logFile.delete()
                }
            }
        }
    }

    private fun loadExistingLinesLocked() {
        runCatching {
            if (!logFile.exists()) return
            val existing = logFile.readLines(StandardCharsets.UTF_8)
                .filter { it.isNotBlank() }
            val start = (existing.size - maxLines).coerceAtLeast(0)
            for (i in start until existing.size) {
                lines.addLast(existing[i])
            }
        }
    }

    private fun appendLineLocked(tag: String, message: String) {
        val cleanTag = tag.trim().uppercase(Locale.ROOT).ifEmpty { "TORRENT" }
        val cleanMsg = message.replace('\n', ' ').replace('\r', ' ').trim()
        val entry = "${formatClock(clockMs())} [$cleanTag] $cleanMsg"

        lines.addLast(entry)
        val overflowed = lines.size > maxLines
        while (lines.size > maxLines) {
            lines.removeFirst()
        }

        writesSinceCompaction++
        runCatching {
            val parent = logFile.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            if (overflowed || writesSinceCompaction >= COMPACT_EVERY_N_WRITES || !logFile.exists()) {
                rewriteFileLocked()
                writesSinceCompaction = 0
            } else {
                FileOutputStream(logFile, true).use { fos ->
                    fos.write((entry + "\n").toByteArray(StandardCharsets.UTF_8))
                    fos.flush()
                }
            }
        }
    }

    private fun rewriteFileLocked() {
        val text = if (lines.isEmpty()) "" else lines.joinToString("\n") + "\n"
        FileOutputStream(logFile, false).use { fos ->
            fos.write(text.toByteArray(StandardCharsets.UTF_8))
            fos.flush()
        }
    }

    private fun writeShutdownFlagLocked(value: String) {
        runCatching {
            val parent = shutdownFlagFile.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            FileOutputStream(shutdownFlagFile, false).use { fos ->
                fos.write(value.toByteArray(StandardCharsets.UTF_8))
                fos.flush()
                runCatching { fos.fd.sync() }
            }
        }
    }

    private fun formatClock(epochMs: Long): String {
        val formatter = SimpleDateFormat("HH:mm:ss", Locale.US)
        return formatter.format(Date(epochMs))
    }

    companion object {
        const val DEFAULT_MAX_LINES: Int = 300
        const val LOG_FILE_NAME: String = "torrent_diagnostics.log"
        const val SHUTDOWN_FLAG_FILE_NAME: String = "session_clean_shutdown.flag"
        private const val FLAG_RUNNING_PREFIX = "RUNNING"
        private const val FLAG_CLEAN_PREFIX = "CLEAN"
        private const val COMPACT_EVERY_N_WRITES = 40
    }
}

/**
 * Fachada global del registro de diagnóstico del motor torrent.
 * Seguro de invocar incluso en pruebas JVM sin inicializar `Application` (no-op seguro).
 */
object TorrentDiagnosticsLog {

    @Volatile
    private var store: TorrentDiagnosticsStore? = null

    private val lastTrimMemoryLevel = AtomicInteger(NO_TRIM_LEVEL)

    const val NO_TRIM_LEVEL: Int = -1

    fun initAndCheckPreviousSession(context: Context) {
        val appContext = context.applicationContext
        val logFile = File(appContext.cacheDir, TorrentDiagnosticsStore.LOG_FILE_NAME)
        val flagFile = File(
            File(appContext.filesDir, BreadcrumbStore.DIAGNOSTICS_DIR_NAME),
            TorrentDiagnosticsStore.SHUTDOWN_FLAG_FILE_NAME,
        )
        val created = TorrentDiagnosticsStore(
            logFile = logFile,
            shutdownFlagFile = flagFile,
        )
        store = created
        val exitSummary = readLatestExitInfoSummary(appContext)
        created.checkAndMarkSessionStart(exitInfoSummary = exitSummary)
    }

    fun markCleanShutdown(context: Context, reason: String = "activity_finishing") {
        ensureStore(context)
        store?.markCleanShutdown(reason)
    }

    fun lastTrimLevelOrNull(): Int? {
        val level = lastTrimMemoryLevel.get()
        return if (level == NO_TRIM_LEVEL) null else level
    }

    fun recordTrimMemory(context: Context, level: Int) {
        lastTrimMemoryLevel.set(level)
        ensureStore(context)
        val memInfo = readMemorySnapshot(context)
        val levelName = trimLevelName(level)
        store?.append(
            "MEM",
            "onTrimMemory level=$levelName($level) avail=${memInfo.availMb}MB lowMem=${memInfo.lowMemory}",
        )
    }

    fun logSessionStart(restoredStateBytes: Int, dhtBootstrapCount: Int, listenInterfaces: String) {
        store?.append(
            "SESSION",
            "start restored=${restoredStateBytes}B dht_bootstrap=$dhtBootstrapCount listen=$listenInterfaces",
        )
    }

    fun logSessionStop(reason: String) {
        store?.append("SESSION", "stop reason=$reason")
    }

    fun logDhtNodes(nodes: Int) {
        store?.append("DHT", "nodes=$nodes")
    }

    fun logTrackerResult(trackerHost: String, status: String, detail: String = "") {
        val suffix = detail.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
        store?.append("TRACKER", "$trackerHost $status$suffix")
    }

    fun logMetadataReceived(files: Int, pieces: Int, pieceSizeBytes: Long, selectedFileIdx: Int) {
        val pieceMb = String.format(Locale.US, "%.1fMB", pieceSizeBytes / (1024.0 * 1024.0))
        store?.append(
            "META",
            "received files=$files pieces=$pieces piece=$pieceMb fileIdx=$selectedFileIdx",
        )
    }

    fun logProgress(
        peers: Int,
        seeds: Int,
        rateBytesPerSec: Long,
        firstPiecePercent: Int,
        dhtNodes: Int,
        trackersWorking: Int,
        trackersTotal: Int,
    ) {
        val rateText = formatRate(rateBytesPerSec)
        store?.append(
            "PROG",
            "peers=$peers seeds=$seeds rate=$rateText p0=${firstPiecePercent}% dht=$dhtNodes trk=$trackersWorking/$trackersTotal",
        )
    }

    fun logStateChange(from: String, to: String, detail: String = "") {
        val suffix = detail.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        store?.append("STATE", "$from -> $to$suffix")
    }

    fun logStallDecision(decision: String, reason: String) {
        store?.append("STALL", "decision=$decision reason=$reason")
    }

    fun logPlayerClosed(reason: String, detail: String = "") {
        val suffix = detail.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
        store?.append("PLAYER", "closed reason=$reason$suffix")
    }

    fun logMemorySnapshot(context: Context): MemorySnapshot {
        ensureStore(context)
        val snapshot = readMemorySnapshot(context)
        val trim = lastTrimLevelOrNull()?.let { "${trimLevelName(it)}($it)" } ?: "none"
        store?.append(
            "MEM",
            "avail=${snapshot.availMb}MB total=${snapshot.totalMb}MB lowMem=${snapshot.lowMemory} trim=$trim",
        )
        return snapshot
    }

    fun logNetworkEvent(event: String) {
        store?.append("NET", event)
    }

    fun logEvent(tag: String, message: String) {
        store?.append(tag, message)
    }

    fun readLastLines(count: Int = 25): List<String> = store?.readLastLines(count).orEmpty()

    fun readAllLines(): List<String> = store?.readAllLines().orEmpty()

    fun readFullText(): String = store?.readFullText().orEmpty()

    fun clear() {
        store?.clear()
    }

    data class MemorySnapshot(
        val availBytes: Long,
        val totalBytes: Long,
        val lowMemory: Boolean,
    ) {
        val availMb: Long get() = (availBytes / (1024L * 1024L)).coerceAtLeast(0L)
        val totalMb: Long get() = (totalBytes / (1024L * 1024L)).coerceAtLeast(0L)
    }

    fun readMemorySnapshot(context: Context): MemorySnapshot {
        return runCatching {
            val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am == null) {
                MemorySnapshot(0L, 0L, false)
            } else {
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                MemorySnapshot(
                    availBytes = mi.availMem,
                    totalBytes = mi.totalMem,
                    lowMemory = mi.lowMemory,
                )
            }
        }.getOrDefault(MemorySnapshot(0L, 0L, false))
    }

    private fun readLatestExitInfoSummary(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
            val latest = am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
                ?: return null
            val reason = CrashDiagnosticsReporter.mapExitReason(latest.reason)
            val desc = latest.description?.trim()?.take(80)?.takeIf { it.isNotEmpty() }
            val pssMb = latest.pss / 1024L
            val rssMb = latest.rss / 1024L
            buildString {
                append("exit=$reason(status=${latest.status})")
                if (pssMb > 0L || rssMb > 0L) {
                    append(" pss=${pssMb}MB rss=${rssMb}MB")
                }
                if (desc != null) {
                    append(" desc=$desc")
                }
            }
        }.getOrNull()
    }

    private fun ensureStore(context: Context) {
        if (store == null) {
            val appContext = context.applicationContext
            store = TorrentDiagnosticsStore(
                logFile = File(appContext.cacheDir, TorrentDiagnosticsStore.LOG_FILE_NAME),
                shutdownFlagFile = File(
                    File(appContext.filesDir, BreadcrumbStore.DIAGNOSTICS_DIR_NAME),
                    TorrentDiagnosticsStore.SHUTDOWN_FLAG_FILE_NAME,
                ),
            )
        }
    }

    private fun formatRate(bytesPerSec: Long): String {
        val safe = bytesPerSec.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1fMB/s", safe / (1024.0 * 1024.0))
            safe >= 1024L -> "${safe / 1024L}KB/s"
            else -> "${safe}B/s"
        }
    }

    fun trimLevelName(level: Int): String = when (level) {
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> "RUNNING_MODERATE"
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> "RUNNING_LOW"
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> "RUNNING_CRITICAL"
        ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> "UI_HIDDEN"
        ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> "BACKGROUND"
        ComponentCallbacks2.TRIM_MEMORY_MODERATE -> "MODERATE"
        ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> "COMPLETE"
        else -> "LEVEL_$level"
    }
}
