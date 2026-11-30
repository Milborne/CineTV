package com.example.data.diagnostics

import android.app.ActivityManager
import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Logger síncrono y ligero en anillo (máximo [DEFAULT_MAX_LINES] líneas) que escribe y vacía
 * (`flush` + `fd.sync`) cada línea de inmediato en `filesDir/diagnostics/breadcrumbs.log`.
 *
 * Regla estricta de privacidad: jamás registra enlaces magnet, infohashes, URLs, trackers,
 * cabeceras HTTP ni nombres de archivos de video. Solo nombres de paso, índices/contadores y
 * nombres de clases de excepción.
 */
class BreadcrumbStore(
    private val diagnosticsDir: File,
    private val maxLines: Int = DEFAULT_MAX_LINES,
    private val memorySnapshotProvider: () -> String = { defaultJvmMemorySnapshot() },
    private val clockProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val ring = ArrayDeque<String>(maxLines + 4)
    private var loadedFromDisk = false

    val currentLogFile: File
        get() = File(diagnosticsDir, CURRENT_LOG_FILE_NAME)

    val previousLogFile: File
        get() = File(diagnosticsDir, PREVIOUS_LOG_FILE_NAME)

    fun log(step: String, detail: String? = null) {
        val safeStep = sanitizeText(step).ifBlank { "unknown_step" }
        val safeDetail = detail?.let { sanitizeText(it) }?.takeIf { it.isNotBlank() }
        val threadName = sanitizeText(Thread.currentThread().name).ifBlank { "thread" }
        val timeText = formatTimestamp(clockProvider())
        val memText = runCatching { memorySnapshotProvider() }.getOrDefault("jvm=? sys=?")
        val body = if (safeDetail != null) "$safeStep $safeDetail" else safeStep
        val line = "$timeText [$threadName] $body | $memText"

        synchronized(lock) {
            ensureLoadedLocked()
            ring.addLast(line)
            if (ring.size > maxLines) {
                while (ring.size > maxLines) {
                    ring.removeFirst()
                }
                rewriteAllLinesLocked(currentLogFile, ring)
            } else {
                appendSingleLineLocked(currentLogFile, line)
            }
        }
    }

    /**
     * Rota `breadcrumbs.log` hacia `breadcrumbs_prev.log`, limpia el registro activo e inicia un
     * nuevo intento de reproducción torrent.
     */
    fun beginNewTorrentAttempt(initialStep: String = STEP_USER_PICKED_TORRENT, detail: String? = null) {
        synchronized(lock) {
            ensureDirLocked()
            if (currentLogFile.exists() && currentLogFile.length() > 0L) {
                runCatching {
                    val content = currentLogFile.readBytes()
                    writeBytesSyncedLocked(previousLogFile, content)
                }
            }
            ring.clear()
            loadedFromDisk = true
            writeBytesSyncedLocked(currentLogFile, ByteArray(0))
        }
        log(initialStep, detail)
    }

    fun readCurrentText(): String = synchronized(lock) {
        runCatching {
            if (currentLogFile.exists()) currentLogFile.readText(StandardCharsets.UTF_8) else ""
        }.getOrDefault("")
    }

    fun readPreviousText(): String = synchronized(lock) {
        runCatching {
            if (previousLogFile.exists()) previousLogFile.readText(StandardCharsets.UTF_8) else ""
        }.getOrDefault("")
    }

    fun readCurrentLines(): List<String> = readCurrentText()
        .lineSequence()
        .filter { it.isNotBlank() }
        .toList()

    fun readPreviousLines(): List<String> = readPreviousText()
        .lineSequence()
        .filter { it.isNotBlank() }
        .toList()

    fun clear() {
        synchronized(lock) {
            ring.clear()
            loadedFromDisk = true
            runCatching { currentLogFile.delete() }
            runCatching { previousLogFile.delete() }
        }
    }

    /**
     * Devuelve la línea de inicio del último intento inconcluso (inició pero no llegó a `stop_ok`),
     * o `null` si el último intento terminó limpiamente o nunca se inició ninguno.
     */
    fun findUnfinishedTorrentAttemptMarker(): String? {
        val currentLines = readCurrentLines()
        if (currentLines.isNotEmpty()) {
            return findUnfinishedAttemptMarker(currentLines)
        }
        return findUnfinishedAttemptMarker(readPreviousLines())
    }

    private fun ensureLoadedLocked() {
        if (loadedFromDisk) return
        loadedFromDisk = true
        runCatching {
            if (currentLogFile.exists()) {
                val existing = currentLogFile.readLines(StandardCharsets.UTF_8)
                    .filter { it.isNotBlank() }
                val tail = if (existing.size > maxLines) {
                    existing.subList(existing.size - maxLines, existing.size)
                } else {
                    existing
                }
                ring.clear()
                ring.addAll(tail)
            }
        }
    }

    private fun ensureDirLocked() {
        if (!diagnosticsDir.exists()) {
            diagnosticsDir.mkdirs()
        }
    }

    private fun appendSingleLineLocked(file: File, line: String) {
        runCatching {
            ensureDirLocked()
            FileOutputStream(file, true).use { fos ->
                fos.write((line + "\n").toByteArray(StandardCharsets.UTF_8))
                fos.flush()
                runCatching { fos.fd.sync() }
            }
        }
    }

    private fun rewriteAllLinesLocked(file: File, lines: Collection<String>) {
        val payload = buildString {
            for (entry in lines) {
                append(entry)
                append('\n')
            }
        }.toByteArray(StandardCharsets.UTF_8)
        writeBytesSyncedLocked(file, payload)
    }

    private fun writeBytesSyncedLocked(file: File, bytes: ByteArray) {
        runCatching {
            ensureDirLocked()
            FileOutputStream(file, false).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
        }
    }

    companion object {
        const val DIAGNOSTICS_DIR_NAME = "diagnostics"
        const val CURRENT_LOG_FILE_NAME = "breadcrumbs.log"
        const val PREVIOUS_LOG_FILE_NAME = "breadcrumbs_prev.log"
        const val DEFAULT_MAX_LINES = 300

        const val STEP_USER_PICKED_TORRENT = "user_picked_torrent"
        const val STEP_ENGINE_START_BEGIN = "engine_start_begin"
        const val STEP_STOP_OK = "stop_ok"
        const val STEP_SELFTEST_BEGIN = "selftest_begin"
        const val STEP_SELFTEST_STOP_OK = "selftest_stop_session_ok"
        const val STEP_SELFTEST_DONE = "selftest_done"

        private val MAGNET_REGEX = Regex("""magnet:\?[^\s]+""", RegexOption.IGNORE_CASE)
        private val URL_REGEX = Regex("""(?:https?|udp|wss?|ftp)://[^\s]+""", RegexOption.IGNORE_CASE)
        private val BTIH_REGEX = Regex("""urn:btih:[a-zA-Z0-9]+""", RegexOption.IGNORE_CASE)
        private val HEX_HASH_REGEX = Regex("""\b[a-fA-F0-9]{40}\b""")
        private val BASE32_HASH_REGEX = Regex("""\b[A-Z2-7]{32}\b""")

        fun sanitizeText(raw: String): String {
            var cleaned = raw
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replace('\t', ' ')
                .trim()
            cleaned = MAGNET_REGEX.replace(cleaned, "[redacted]")
            cleaned = URL_REGEX.replace(cleaned, "[redacted]")
            cleaned = BTIH_REGEX.replace(cleaned, "[redacted]")
            cleaned = HEX_HASH_REGEX.replace(cleaned, "[redacted]")
            cleaned = BASE32_HASH_REGEX.replace(cleaned, "[redacted]")
            return cleaned.take(180)
        }

        fun formatTimestamp(epochMs: Long): String {
            val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            return formatter.format(Date(epochMs))
        }

        fun defaultJvmMemorySnapshot(): String {
            val rt = Runtime.getRuntime()
            val freeMb = rt.freeMemory() / (1024L * 1024L)
            val totalMb = rt.totalMemory() / (1024L * 1024L)
            return "jvmFree=${freeMb}MB/${totalMb}MB"
        }

        /**
         * Detecta si las líneas contienen un intento torrent (o autoprueba del motor) que comenzó
         * y nunca llegó a `stop_ok` (o `selftest_done` / `selftest_stop_session_ok`).
         */
        fun hasUnfinishedTorrentAttempt(lines: List<String>): Boolean =
            findUnfinishedAttemptMarker(lines) != null

        fun findUnfinishedAttemptMarker(lines: List<String>): String? {
            if (lines.isEmpty()) return null
            var lastAttemptStartIndex = -1
            var lastAttemptStartLine: String? = null
            var isSelfTestStart = false

            for (i in lines.indices) {
                val line = lines[i]
                val step = extractStepToken(line)
                when (step) {
                    STEP_USER_PICKED_TORRENT,
                    STEP_ENGINE_START_BEGIN,
                    -> {
                        lastAttemptStartIndex = i
                        lastAttemptStartLine = line
                        isSelfTestStart = false
                    }
                    STEP_SELFTEST_BEGIN -> {
                        lastAttemptStartIndex = i
                        lastAttemptStartLine = line
                        isSelfTestStart = true
                    }
                }
            }

            if (lastAttemptStartIndex < 0) return null

            for (i in (lastAttemptStartIndex + 1) until lines.size) {
                val step = extractStepToken(lines[i])
                if (!isSelfTestStart && step == STEP_STOP_OK) {
                    return null
                }
                if (isSelfTestStart && (step == STEP_SELFTEST_STOP_OK || step == STEP_SELFTEST_DONE)) {
                    return null
                }
            }
            return lastAttemptStartLine
        }

        internal fun extractStepToken(line: String): String {
            val afterThread = line.substringAfter("] ", "")
            if (afterThread.isEmpty()) return ""
            return afterThread.substringBefore(' ').substringBefore('|').trim()
        }
    }
}

/**
 * Fachada global segura para toda la app. Si no ha sido inicializada (por ejemplo en pruebas
 * unitarias JVM puras), las llamadas son no-op silenciosas sin lanzar excepciones.
 */
object BreadcrumbLogger {

    @Volatile
    private var store: BreadcrumbStore? = null

    fun init(context: Context) {
        val appContext = context.applicationContext
        val dir = File(appContext.filesDir, BreadcrumbStore.DIAGNOSTICS_DIR_NAME)
        val activityManager = runCatching {
            appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()

        store = BreadcrumbStore(
            diagnosticsDir = dir,
            maxLines = BreadcrumbStore.DEFAULT_MAX_LINES,
            memorySnapshotProvider = { buildAndroidMemorySnapshot(activityManager) },
        )
    }

    fun isInitialized(): Boolean = store != null

    fun log(step: String, detail: String? = null) {
        store?.log(step, detail)
    }

    fun beginNewTorrentAttempt(
        initialStep: String = BreadcrumbStore.STEP_USER_PICKED_TORRENT,
        detail: String? = null,
    ) {
        store?.beginNewTorrentAttempt(initialStep, detail)
    }

    fun readCurrentText(): String = store?.readCurrentText().orEmpty()

    fun readPreviousText(): String = store?.readPreviousText().orEmpty()

    fun findUnfinishedTorrentAttemptMarker(): String? =
        store?.findUnfinishedTorrentAttemptMarker()

    fun clear() {
        store?.clear()
    }

    internal fun resetForTesting() {
        store = null
    }

    private fun buildAndroidMemorySnapshot(activityManager: ActivityManager?): String {
        val rt = Runtime.getRuntime()
        val jvmFreeMb = rt.freeMemory() / (1024L * 1024L)
        val jvmTotalMb = rt.totalMemory() / (1024L * 1024L)
        val sysAvailMb = runCatching {
            val am = activityManager ?: return@runCatching -1L
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info.availMem / (1024L * 1024L)
        }.getOrDefault(-1L)

        return if (sysAvailMb >= 0L) {
            "jvm=${jvmFreeMb}MB/${jvmTotalMb}MB sysAvail=${sysAvailMb}MB"
        } else {
            "jvm=${jvmFreeMb}MB/${jvmTotalMb}MB sysAvail=?"
        }
    }
}
