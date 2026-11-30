package com.example.data.diagnostics

import com.example.data.torrent.TorrentMemoryProfile
import com.example.data.torrent.TorrentNativeStatus
import com.example.data.torrent.TorrentNativeSupport
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.libtorrent4j.SessionManager

enum class SelfTestStepId {
    LOAD_NATIVE_LIBRARY,
    CREATE_SESSION,
    APPLY_SETTINGS,
    STOP_SESSION,
}

enum class SelfTestStepStatus {
    PENDING,
    RUNNING,
    PASSED,
    FAILED,
}

data class SelfTestStepResult(
    val id: SelfTestStepId,
    val status: SelfTestStepStatus = SelfTestStepStatus.PENDING,
    val detail: String = "",
)

/**
 * Autoprueba aislada del motor torrent (sin descargar ni añadir ningún torrent):
 *  (a) cargar librería nativa
 *  (b) crear sesión
 *  (c) aplicar los ajustes
 *  (d) detener sesión
 *
 * Cada paso se ejecuta en un hilo dedicado en segundo plano, escribe breadcrumbs antes y después
 * de cada llamada nativa y actualiza el estado en vivo en pantalla.
 */
object TorrentEngineSelfTest {

    private const val STEP_VISUAL_PAUSE_MS = 120L

    fun initialSteps(): List<SelfTestStepResult> = listOf(
        SelfTestStepResult(SelfTestStepId.LOAD_NATIVE_LIBRARY),
        SelfTestStepResult(SelfTestStepId.CREATE_SESSION),
        SelfTestStepResult(SelfTestStepId.APPLY_SETTINGS),
        SelfTestStepResult(SelfTestStepId.STOP_SESSION),
    )

    suspend fun run(
        useLowMemoryProfile: Boolean,
        downloadLimitBytesPerSec: Int,
        uploadLimitBytesPerSec: Int,
        disableUpload: Boolean,
        onProgress: (List<SelfTestStepResult>) -> Unit,
    ) {
        val steps = initialSteps().toMutableList()
        onProgress(steps.toList())

        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "CineTV-TorrentSelfTest").apply { isDaemon = true }
        }
        val dispatcher = executor.asCoroutineDispatcher()

        try {
            withContext(dispatcher) {
                BreadcrumbLogger.beginNewTorrentAttempt(
                    initialStep = BreadcrumbStore.STEP_SELFTEST_BEGIN,
                    detail = "lowMem=$useLowMemoryProfile",
                )

                var manager: SessionManager? = null
                try {
                    // (a) Cargar librería nativa
                    updateStep(steps, 0, SelfTestStepStatus.RUNNING, "", onProgress)
                    BreadcrumbLogger.log("selftest_native_load_begin")
                    val nativeStatus = TorrentNativeSupport.checkAvailability()
                    if (nativeStatus is TorrentNativeStatus.Unavailable) {
                        BreadcrumbLogger.log("selftest_native_load_fail", "reason=unavailable")
                        updateStep(steps, 0, SelfTestStepStatus.FAILED, nativeStatus.shortReason, onProgress)
                        return@withContext
                    }
                    BreadcrumbLogger.log("selftest_native_load_ok")
                    updateStep(steps, 0, SelfTestStepStatus.PASSED, "libtorrent4j.so", onProgress)
                    delay(STEP_VISUAL_PAUSE_MS)

                    // (b) Crear sesión (iniciando con parámetros por defecto de libtorrent)
                    updateStep(steps, 1, SelfTestStepStatus.RUNNING, "", onProgress)
                    try {
                        BreadcrumbLogger.log("selftest_session_create_begin")
                        val created = SessionManager()
                        manager = created
                        BreadcrumbLogger.log("selftest_session_create_ok")

                        BreadcrumbLogger.log("selftest_session_start_begin")
                        created.start()
                        BreadcrumbLogger.log("selftest_session_start_ok")
                        updateStep(steps, 1, SelfTestStepStatus.PASSED, "SessionManager", onProgress)
                    } catch (error: Throwable) {
                        BreadcrumbLogger.log(
                            "selftest_session_create_fail",
                            "class=${error::class.java.simpleName}",
                        )
                        updateStep(
                            steps,
                            1,
                            SelfTestStepStatus.FAILED,
                            "${error::class.java.simpleName}: ${error.message.orEmpty()}",
                            onProgress,
                        )
                        return@withContext
                    }
                    delay(STEP_VISUAL_PAUSE_MS)

                    // (c) Aplicar los ajustes del perfil activo
                    updateStep(steps, 2, SelfTestStepStatus.RUNNING, "", onProgress)
                    try {
                        val profile = TorrentMemoryProfile.forDevice(useLowMemoryProfile)
                        BreadcrumbLogger.log(
                            "selftest_apply_settings_begin",
                            "conn=${profile.connectionsLimit} aio=${profile.aioThreads}",
                        )
                        val pack = profile.toSettingsPack(
                            downloadLimitBytesPerSec = downloadLimitBytesPerSec,
                            uploadLimitBytesPerSec = uploadLimitBytesPerSec,
                            disableUpload = disableUpload,
                        )
                        BreadcrumbLogger.log("selftest_session_apply_settings_call_begin")
                        manager?.applySettings(pack)
                        BreadcrumbLogger.log("selftest_session_apply_settings_call_ok")
                        updateStep(
                            steps,
                            2,
                            SelfTestStepStatus.PASSED,
                            "conn=${profile.connectionsLimit}, aio=${profile.aioThreads}",
                            onProgress,
                        )
                    } catch (error: Throwable) {
                        BreadcrumbLogger.log(
                            "selftest_apply_settings_fail",
                            "class=${error::class.java.simpleName}",
                        )
                        updateStep(
                            steps,
                            2,
                            SelfTestStepStatus.FAILED,
                            "${error::class.java.simpleName}: ${error.message.orEmpty()}",
                            onProgress,
                        )
                        return@withContext
                    }
                    delay(STEP_VISUAL_PAUSE_MS)

                    // (d) Detener sesión
                    updateStep(steps, 3, SelfTestStepStatus.RUNNING, "", onProgress)
                    try {
                        BreadcrumbLogger.log("selftest_stop_session_begin")
                        manager?.stop()
                        manager = null
                        BreadcrumbLogger.log(BreadcrumbStore.STEP_SELFTEST_STOP_OK)
                        updateStep(steps, 3, SelfTestStepStatus.PASSED, "OK", onProgress)
                    } catch (error: Throwable) {
                        BreadcrumbLogger.log(
                            "selftest_stop_session_fail",
                            "class=${error::class.java.simpleName}",
                        )
                        updateStep(
                            steps,
                            3,
                            SelfTestStepStatus.FAILED,
                            "${error::class.java.simpleName}: ${error.message.orEmpty()}",
                            onProgress,
                        )
                        return@withContext
                    }
                } finally {
                    val remainingManager = manager
                    if (remainingManager != null) {
                        runCatching {
                            BreadcrumbLogger.log("selftest_cleanup_stop_begin")
                            remainingManager.stop()
                            BreadcrumbLogger.log("selftest_cleanup_stop_ok")
                        }
                    }
                    BreadcrumbLogger.log(BreadcrumbStore.STEP_SELFTEST_DONE)
                }
            }
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    private fun updateStep(
        steps: MutableList<SelfTestStepResult>,
        index: Int,
        status: SelfTestStepStatus,
        detail: String,
        onProgress: (List<SelfTestStepResult>) -> Unit,
    ) {
        steps[index] = steps[index].copy(status = status, detail = detail)
        onProgress(steps.toList())
    }
}
