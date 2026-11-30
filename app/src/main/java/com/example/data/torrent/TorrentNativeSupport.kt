package com.example.data.torrent

import android.util.Log
import com.example.data.diagnostics.BreadcrumbLogger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface TorrentNativeStatus {
    data object Available : TorrentNativeStatus
    data class Unavailable(val shortReason: String) : TorrentNativeStatus
}

/**
 * Verifica de forma segura y en caché si la librería nativa `libtorrent4j` (`libtorrent4j.so`)
 * puede cargarse en la ABI actual del dispositivo sin cerrar la aplicación.
 */
object TorrentNativeSupport {

    private const val LOG_TAG = "CineTV_Torrent"
    private const val NATIVE_LIB_NAME = "torrent4j"

    @Volatile
    private var cachedStatus: TorrentNativeStatus? = null

    private val probeLock = Any()

    fun cachedStatusOrNull(): TorrentNativeStatus? = cachedStatus

    fun checkAvailability(
        loader: () -> Unit = { System.loadLibrary(NATIVE_LIB_NAME) },
    ): TorrentNativeStatus {
        cachedStatus?.let { return it }
        synchronized(probeLock) {
            cachedStatus?.let { return it }
            val result = probeInternal(loader)
            cachedStatus = result
            return result
        }
    }

    suspend fun checkAvailabilityAsync(
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): TorrentNativeStatus {
        cachedStatus?.let { return it }
        return withContext(dispatcher) {
            checkAvailability()
        }
    }

    internal fun probeWithCustomLoader(loader: () -> Unit): TorrentNativeStatus =
        probeInternal(loader)

    internal fun resetForTesting() {
        synchronized(probeLock) {
            cachedStatus = null
        }
    }

    private fun probeInternal(loader: () -> Unit): TorrentNativeStatus {
        BreadcrumbLogger.log("native_lib_load_begin")
        return try {
            loader()
            BreadcrumbLogger.log("native_lib_load_ok")
            TorrentNativeStatus.Available
        } catch (error: Throwable) {
            BreadcrumbLogger.log(
                "native_lib_load_fail",
                "class=${error::class.java.simpleName}",
            )
            runCatching {
                Log.e(LOG_TAG, "No se pudo cargar librería nativa torrent (${error::class.java.simpleName})")
            }
            TorrentNativeStatus.Unavailable(shortReasonFor(error))
        }
    }

    fun shortReasonFor(error: Throwable): String = when (error) {
        is UnsatisfiedLinkError -> "librería nativa no compatible con este dispositivo"
        is ExceptionInInitializerError -> "error al inicializar librería nativa"
        is LinkageError -> "error de enlace de la librería nativa"
        is SecurityException -> "permiso denegado al cargar librería nativa"
        else -> "motor nativo no disponible (${error::class.java.simpleName})"
    }
}
