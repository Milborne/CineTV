package com.example.data.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.example.BuildConfig
import com.example.data.player.DeviceVideoCapabilitiesProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.concurrent.atomic.AtomicBoolean

data class CrashDiagnosticsSnapshot(
    val lastCrashText: String,
    val exitReasonsText: String,
    val currentBreadcrumbsText: String,
    val previousBreadcrumbsText: String,
    val deviceSummary: String,
    val videoCapabilitiesSummary: String = "",
    val torrentDiagnosticsText: String = "",
) {
    val isEmpty: Boolean
        get() = lastCrashText.isBlank() &&
            exitReasonsText.isBlank() &&
            currentBreadcrumbsText.isBlank() &&
            previousBreadcrumbsText.isBlank() &&
            torrentDiagnosticsText.isBlank()
}

data class PendingCrashIncident(
    val crashSignature: String?,
    val latestCrashExitTimestamp: Long,
    val unfinishedAttemptMarker: String?,
    val summaryReason: String,
)

/**
 * Registra cierres JVM (`Thread.setDefaultUncaughtExceptionHandler`) y razones históricas de salida
 * del proceso (`ActivityManager.getHistoricalProcessExitReasons` en API 30+), incluyendo trazas
 * nativas best-effort limitadas a 64 KB para `REASON_CRASH_NATIVE`.
 */
object CrashDiagnosticsReporter {

    const val LAST_CRASH_FILE_NAME = "last_crash.txt"
    const val EXIT_REASONS_FILE_NAME = "exit_reasons.txt"
    const val ACK_STATE_FILE_NAME = "incident_ack.properties"
    const val MAX_NATIVE_TRACE_BYTES = 64 * 1024
    private const val MAX_EXIT_REASONS = 5

    private val uncaughtHandlerInstalled = AtomicBoolean(false)

    @Volatile
    private var latestCrashExitTimestampCaptured: Long = 0L

    @Volatile
    private var latestCrashExitReasonName: String? = null

    fun diagnosticsDir(context: Context): File =
        File(context.applicationContext.filesDir, BreadcrumbStore.DIAGNOSTICS_DIR_NAME)

    fun lastCrashFile(context: Context): File =
        File(diagnosticsDir(context), LAST_CRASH_FILE_NAME)

    fun exitReasonsFile(context: Context): File =
        File(diagnosticsDir(context), EXIT_REASONS_FILE_NAME)

    private fun ackStateFile(context: Context): File =
        File(diagnosticsDir(context), ACK_STATE_FILE_NAME)

    /**
     * Instala el manejador global de excepciones no capturadas. Escribe y vacía de forma síncrona
     * en `filesDir/diagnostics/last_crash.txt` y delega siempre al manejador anterior.
     */
    fun installUncaughtExceptionHandler(context: Context) {
        if (!uncaughtHandlerInstalled.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                runCatching {
                    BreadcrumbLogger.log(
                        step = "uncaught_exception",
                        detail = "class=${throwable::class.java.simpleName}",
                    )
                }
                val report = formatUncaughtExceptionReport(
                    threadName = thread.name,
                    throwable = throwable,
                    epochMs = System.currentTimeMillis(),
                )
                writeTextSynced(lastCrashFile(appContext), report)
            } catch (_: Throwable) {
                // Nunca bloquear la delegación al manejador anterior.
            } finally {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    /**
     * En cada inicio de la app (API 30+), consulta `getHistoricalProcessExitReasons` (últimos 5)
     * y persiste todos los metadatos y trazas nativas legibles en `exit_reasons.txt`.
     */
    fun captureHistoricalExitReasons(context: Context) {
        try {
            val appContext = context.applicationContext
            val targetFile = exitReasonsFile(appContext)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                val note = "Razones de salida del sistema no disponibles en Android API ${Build.VERSION.SDK_INT} (requiere API 30+)."
                writeTextSynced(targetFile, note)
                return
            }

            val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (activityManager == null) {
                writeTextSynced(targetFile, "ActivityManager no disponible.")
                return
            }

            val reasons = activityManager.getHistoricalProcessExitReasons(
                appContext.packageName,
                0,
                MAX_EXIT_REASONS,
            )

            if (reasons.isEmpty()) {
                writeTextSynced(targetFile, "Sin salidas previas registradas por Android.")
                return
            }

            var newestCrashTs = 0L
            var newestCrashReason: String? = null

            val report = buildString {
                appendLine("Capturado: ${formatTimestamp(System.currentTimeMillis())}")
                appendLine("Dispositivo: ${buildDeviceHeaderLine()}")
                appendLine()

                reasons.forEachIndexed { index, info ->
                    val reasonName = mapExitReason(info.reason)
                    val importanceName = mapImportance(info.importance)
                    val formattedTime = formatTimestamp(info.timestamp)

                    if (isCrashExitReason(info.reason) && info.timestamp > newestCrashTs) {
                        newestCrashTs = info.timestamp
                        newestCrashReason = reasonName
                    }

                    appendLine("--- Salida #${index + 1} ---")
                    appendLine("Fecha: $formattedTime (epoch=${info.timestamp})")
                    appendLine("Motivo: $reasonName (code=${info.reason})")
                    appendLine("Status/Señal: ${info.status}")
                    appendLine("Importancia: $importanceName (${info.importance})")
                    val desc = info.description?.let { BreadcrumbStore.sanitizeText(it) }
                    if (!desc.isNullOrBlank()) {
                        appendLine("Descripción: $desc")
                    }
                    if (info.pss > 0L || info.rss > 0L) {
                        appendLine("Memoria: PSS=${formatKb(info.pss)}, RSS=${formatKb(info.rss)}")
                    }

                    if (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                        val nativeTrace = runCatching {
                            info.traceInputStream?.use { stream ->
                                val rawBytes = readLimitedBytes(stream, MAX_NATIVE_TRACE_BYTES)
                                extractReadableNativeTrace(rawBytes, MAX_NATIVE_TRACE_BYTES)
                            }
                        }.getOrNull()

                        if (!nativeTrace.isNullOrBlank()) {
                            appendLine("Traza nativa (máx 64 KB):")
                            appendLine(nativeTrace)
                        } else {
                            appendLine("Traza nativa: no disponible")
                        }
                    }
                    appendLine()
                }
            }

            latestCrashExitTimestampCaptured = newestCrashTs
            latestCrashExitReasonName = newestCrashReason
            writeTextSynced(targetFile, report)
        } catch (_: Throwable) {
            // Protección total: nunca provocar fallos al iniciar la app.
        }
    }

    /**
     * Detecta si al arrancar existe un incidente nuevo (aún no confirmado por el usuario):
     * - nuevo `last_crash.txt`,
     * - nueva salida nativa o crash en `getHistoricalProcessExitReasons`, o
     * - secuencia inconclusa en breadcrumbs (inició sin llegar a `stop_ok`).
     */
    fun detectUnacknowledgedIncident(context: Context): PendingCrashIncident? {
        return try {
            val appContext = context.applicationContext
            val ack = loadAckProperties(appContext)

            val crashFile = lastCrashFile(appContext)
            val currentCrashSig = if (crashFile.exists() && crashFile.length() > 0L) {
                "${crashFile.lastModified()}_${crashFile.length()}"
            } else {
                null
            }
            val ackedCrashSig = ack.getProperty(KEY_ACK_CRASH_SIG, "")
            val hasNewCrashFile = currentCrashSig != null && currentCrashSig != ackedCrashSig

            val ackedExitTs = ack.getProperty(KEY_ACK_EXIT_TS, "0").toLongOrNull() ?: 0L
            val latestExitTs = latestCrashExitTimestampCaptured
            val hasNewCrashExit = latestExitTs > 0L && latestExitTs > ackedExitTs

            val unfinishedMarker = BreadcrumbLogger.findUnfinishedTorrentAttemptMarker()
            val ackedAttemptMarker = ack.getProperty(KEY_ACK_BREADCRUMB_MARKER, "")
            val hasNewUnfinishedAttempt = !unfinishedMarker.isNullOrBlank() &&
                unfinishedMarker != ackedAttemptMarker

            if (!hasNewCrashFile && !hasNewCrashExit && !hasNewUnfinishedAttempt) {
                return null
            }

            val reasonSummary = when {
                hasNewCrashFile -> "Excepción JVM registrada"
                hasNewCrashExit -> latestCrashExitReasonName ?: "Cierre nativo del proceso"
                else -> "Intento torrent interrumpido inesperadamente"
            }

            PendingCrashIncident(
                crashSignature = currentCrashSig,
                latestCrashExitTimestamp = latestExitTs,
                unfinishedAttemptMarker = unfinishedMarker,
                summaryReason = reasonSummary,
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun acknowledgeCurrentIncidents(context: Context) {
        try {
            val appContext = context.applicationContext
            val crashFile = lastCrashFile(appContext)
            val currentCrashSig = if (crashFile.exists() && crashFile.length() > 0L) {
                "${crashFile.lastModified()}_${crashFile.length()}"
            } else {
                ""
            }
            val unfinishedMarker = BreadcrumbLogger.findUnfinishedTorrentAttemptMarker().orEmpty()
            val props = loadAckProperties(appContext)
            if (currentCrashSig.isNotEmpty()) {
                props.setProperty(KEY_ACK_CRASH_SIG, currentCrashSig)
            }
            if (latestCrashExitTimestampCaptured > 0L) {
                val prevTs = props.getProperty(KEY_ACK_EXIT_TS, "0").toLongOrNull() ?: 0L
                props.setProperty(
                    KEY_ACK_EXIT_TS,
                    maxOf(prevTs, latestCrashExitTimestampCaptured).toString(),
                )
            }
            if (unfinishedMarker.isNotEmpty()) {
                props.setProperty(KEY_ACK_BREADCRUMB_MARKER, unfinishedMarker)
            }
            saveAckProperties(appContext, props)
        } catch (_: Throwable) {
            // Ignorar errores de disco al confirmar aviso.
        }
    }

    fun readSnapshot(context: Context): CrashDiagnosticsSnapshot {
        val appContext = context.applicationContext
        val lastCrash = runCatching {
            val f = lastCrashFile(appContext)
            if (f.exists()) f.readText(StandardCharsets.UTF_8).trim() else ""
        }.getOrDefault("")
        val exitReasons = runCatching {
            val f = exitReasonsFile(appContext)
            if (f.exists()) f.readText(StandardCharsets.UTF_8).trim() else ""
        }.getOrDefault("")
        val currentBreadcrumbs = BreadcrumbLogger.readCurrentText().trim()
        val previousBreadcrumbs = BreadcrumbLogger.readPreviousText().trim()

        return CrashDiagnosticsSnapshot(
            lastCrashText = lastCrash,
            exitReasonsText = exitReasons,
            currentBreadcrumbsText = currentBreadcrumbs,
            previousBreadcrumbsText = previousBreadcrumbs,
            deviceSummary = buildDeviceHeaderLine(),
            videoCapabilitiesSummary = runCatching {
                DeviceVideoCapabilitiesProvider.getProfile().formatForDiagnostics()
            }.getOrDefault(""),
            torrentDiagnosticsText = TorrentDiagnosticsLog.readFullText().trim(),
        )
    }

    fun buildExportText(snapshot: CrashDiagnosticsSnapshot): String = buildString {
        appendLine("=== CineTV Diagnóstico de Cierres ===")
        appendLine("Dispositivo: ${snapshot.deviceSummary}")
        if (snapshot.videoCapabilitiesSummary.isNotBlank()) {
            appendLine()
            appendLine("=== CAPACIDADES DE VIDEO ===")
            appendLine(snapshot.videoCapabilitiesSummary)
        }
        appendLine()
        appendLine("=== 1. REGISTRO DEL MOTOR TORRENT (torrent_diagnostics.log) ===")
        appendLine(snapshot.torrentDiagnosticsText.ifBlank { "(Sin registros)" })
        appendLine()
        appendLine("=== 2. ÚLTIMO CRASH JVM (last_crash.txt) ===")
        appendLine(snapshot.lastCrashText.ifBlank { "(Sin registros)" })
        appendLine()
        appendLine("=== 3. RAZONES DE SALIDA DEL SISTEMA (exit_reasons.txt) ===")
        appendLine(snapshot.exitReasonsText.ifBlank { "(Sin registros)" })
        appendLine()
        appendLine("=== 4. BREADCRUMBS — ÚLTIMO INTENTO (breadcrumbs.log) ===")
        appendLine(snapshot.currentBreadcrumbsText.ifBlank { "(Sin registros)" })
        appendLine()
        appendLine("=== 5. BREADCRUMBS — INTENTO ANTERIOR (breadcrumbs_prev.log) ===")
        appendLine(snapshot.previousBreadcrumbsText.ifBlank { "(Sin registros)" })
    }

    fun clearAll(context: Context) {
        val appContext = context.applicationContext
        // Confirmar primero la marca de salida del SO para que no reaparezca el aviso al reiniciar.
        acknowledgeCurrentIncidents(appContext)
        runCatching { lastCrashFile(appContext).delete() }
        runCatching { exitReasonsFile(appContext).delete() }
        BreadcrumbLogger.clear()
        TorrentDiagnosticsLog.clear()
    }

    // --- Helpers puros y testeables ---

    fun mapExitReason(reasonCode: Int): String = when (reasonCode) {
        REASON_EXIT_SELF -> "REASON_EXIT_SELF"
        REASON_SIGNALED -> "REASON_SIGNALED"
        REASON_LOW_MEMORY -> "REASON_LOW_MEMORY"
        REASON_CRASH -> "REASON_CRASH"
        REASON_CRASH_NATIVE -> "REASON_CRASH_NATIVE"
        REASON_ANR -> "REASON_ANR"
        REASON_INITIALIZATION_FAILURE -> "REASON_INITIALIZATION_FAILURE"
        REASON_PERMISSION_CHANGE -> "REASON_PERMISSION_CHANGE"
        REASON_EXCESSIVE_RESOURCE_USAGE -> "REASON_EXCESSIVE_RESOURCE_USAGE"
        REASON_USER_REQUESTED -> "REASON_USER_REQUESTED"
        REASON_USER_STOPPED -> "REASON_USER_STOPPED"
        REASON_DEPENDENCY_DIED -> "REASON_DEPENDENCY_DIED"
        REASON_OTHER -> "REASON_OTHER"
        REASON_FREEZER -> "REASON_FREEZER"
        REASON_PACKAGE_STATE_CHANGE -> "REASON_PACKAGE_STATE_CHANGE"
        REASON_PACKAGE_UPDATED -> "REASON_PACKAGE_UPDATED"
        else -> "REASON_UNKNOWN($reasonCode)"
    }

    fun isCrashExitReason(reasonCode: Int): Boolean = when (reasonCode) {
        REASON_CRASH_NATIVE,
        REASON_CRASH,
        REASON_LOW_MEMORY,
        REASON_SIGNALED,
        REASON_ANR,
        REASON_EXCESSIVE_RESOURCE_USAGE,
        -> true
        else -> false
    }

    fun mapImportance(importance: Int): String = when (importance) {
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "FOREGROUND"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "FOREGROUND_SERVICE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "VISIBLE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "PERCEPTIBLE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "SERVICE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "CACHED"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE -> "GONE"
        else -> "IMPORTANCE_$importance"
    }

    /**
     * Lee como máximo [maxBytes] de un flujo (p. ej. tombstone protobuf o texto plano).
     */
    fun readLimitedBytes(input: InputStream, maxBytes: Int = MAX_NATIVE_TRACE_BYTES): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var remaining = maxBytes.coerceAtLeast(0)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read <= 0) break
            output.write(buffer, 0, read)
            remaining -= read
        }
        return output.toByteArray()
    }

    /**
     * Extrae texto legible (señal, abort message, símbolos de backtrace, nombres de librerías `.so`)
     * tanto de trazas en texto plano como de tombstones en formato binario/protobuf de Android 11+.
     */
    fun extractReadableNativeTrace(
        rawBytes: ByteArray,
        maxBytes: Int = MAX_NATIVE_TRACE_BYTES,
    ): String {
        if (rawBytes.isEmpty()) return ""
        val cappedLen = minOf(rawBytes.size, maxBytes.coerceAtLeast(0))

        // Detectar si es mayormente texto plano UTF-8 o binario (protobuf tombstone)
        var nonPrintableCount = 0
        val sampleLen = minOf(cappedLen, 512)
        for (i in 0 until sampleLen) {
            val b = rawBytes[i].toInt() and 0xFF
            val isTextByte = b == 0x09 || b == 0x0A || b == 0x0D || b in 0x20..0x7E
            if (!isTextByte) nonPrintableCount++
        }

        val isMostlyText = sampleLen > 0 && (nonPrintableCount * 100 / sampleLen) < 20
        val extracted = if (isMostlyText) {
            String(rawBytes, 0, cappedLen, StandardCharsets.UTF_8)
                .lineSequence()
                .map { BreadcrumbStore.sanitizeText(it) }
                .filter { it.isNotBlank() }
                .take(180)
                .joinToString("\n")
        } else {
            // Extraer secuencias ASCII imprimibles de >= 4 caracteres (símbolos, .so, SIG*, Abort)
            val segments = mutableListOf<String>()
            val current = StringBuilder()
            for (i in 0 until cappedLen) {
                val c = rawBytes[i].toInt() and 0xFF
                if (c in 0x20..0x7E) {
                    current.append(c.toChar())
                } else {
                    if (current.length >= 4) {
                        val token = current.toString().trim()
                        if (token.length >= 4 && isUsefulNativeToken(token)) {
                            segments.add(BreadcrumbStore.sanitizeText(token))
                        }
                    }
                    current.setLength(0)
                }
            }
            if (current.length >= 4) {
                val token = current.toString().trim()
                if (token.length >= 4 && isUsefulNativeToken(token)) {
                    segments.add(BreadcrumbStore.sanitizeText(token))
                }
            }
            segments.distinct().take(180).joinToString("\n")
        }

        return extracted.take(maxBytes)
    }

    private fun isUsefulNativeToken(token: String): Boolean {
        // Filtra cadenas de puntuación aleatoria y prioriza palabras/símbolos/rutas nativas
        val letterOrDigit = token.count { it.isLetterOrDigit() }
        return letterOrDigit >= 3
    }

    fun formatUncaughtExceptionReport(
        threadName: String,
        throwable: Throwable,
        epochMs: Long,
    ): String {
        val sw = StringWriter()
        val pw = PrintWriter(sw)
        throwable.printStackTrace(pw)
        pw.flush()

        return buildString {
            appendLine("Fecha: ${formatTimestamp(epochMs)} (epoch=$epochMs)")
            appendLine("Hilo: $threadName")
            appendLine("App: v${BuildConfig.VERSION_NAME} (code=${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})")
            appendLine("Dispositivo: ${buildDeviceHeaderLine()}")
            appendLine("Excepción: ${throwable::class.java.name}: ${BreadcrumbStore.sanitizeText(throwable.message.orEmpty())}")
            appendLine()
            appendLine("Stack trace:")
            append(sw.toString())
        }
    }

    private fun buildDeviceHeaderLine(): String {
        val manufacturer = runCatching { Build.MANUFACTURER.orEmpty() }.getOrDefault("")
        val model = runCatching { Build.MODEL.orEmpty() }.getOrDefault("")
        val api = runCatching { Build.VERSION.SDK_INT }.getOrDefault(0)
        val release = runCatching { Build.VERSION.RELEASE.orEmpty() }.getOrDefault("")
        val abis = runCatching { Build.SUPPORTED_ABIS?.joinToString(", ").orEmpty() }.getOrDefault("")
        return "$manufacturer $model | Android $release (API $api) | ABIs: $abis | App v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
    }

    private fun formatTimestamp(epochMs: Long): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        return formatter.format(Date(epochMs))
    }

    private fun formatKb(kb: Long): String {
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB (%d KB)", mb, kb)
    }

    private fun writeTextSynced(file: File, text: String) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        FileOutputStream(file, false).use { fos ->
            fos.write(text.toByteArray(StandardCharsets.UTF_8))
            fos.flush()
            runCatching { fos.fd.sync() }
        }
    }

    private fun loadAckProperties(context: Context): Properties {
        val props = Properties()
        val file = ackStateFile(context)
        if (file.exists()) {
            runCatching {
                file.inputStream().use { props.load(it) }
            }
        }
        return props
    }

    private fun saveAckProperties(context: Context, props: Properties) {
        val file = ackStateFile(context)
        val parent = file.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        FileOutputStream(file, false).use { fos ->
            props.store(fos, "CineTV Crash Diagnostics Ack State")
            fos.flush()
            runCatching { fos.fd.sync() }
        }
    }

    // Constantes numéricas oficiales de android.app.ApplicationExitInfo (para pruebas JVM sin depender de API 30).
    const val REASON_EXIT_SELF = 1
    const val REASON_SIGNALED = 2
    const val REASON_LOW_MEMORY = 3
    const val REASON_CRASH = 4
    const val REASON_CRASH_NATIVE = 5
    const val REASON_ANR = 6
    const val REASON_INITIALIZATION_FAILURE = 7
    const val REASON_PERMISSION_CHANGE = 8
    const val REASON_EXCESSIVE_RESOURCE_USAGE = 9
    const val REASON_USER_REQUESTED = 10
    const val REASON_USER_STOPPED = 11
    const val REASON_DEPENDENCY_DIED = 12
    const val REASON_OTHER = 13
    const val REASON_FREEZER = 14
    const val REASON_PACKAGE_STATE_CHANGE = 15
    const val REASON_PACKAGE_UPDATED = 16

    private const val KEY_ACK_CRASH_SIG = "ack_crash_sig"
    private const val KEY_ACK_EXIT_TS = "ack_exit_ts"
    private const val KEY_ACK_BREADCRUMB_MARKER = "ack_breadcrumb_marker"
}
