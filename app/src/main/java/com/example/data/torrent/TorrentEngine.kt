package com.example.data.torrent

import androidx.compose.runtime.Immutable
import com.example.data.settings.AppSettings
import com.example.data.settings.BufferSize
import kotlinx.coroutines.flow.StateFlow

enum class TorrentEngineStatus {
    IDLE,
    CHECKING_RESOURCES,
    CONNECTING,
    DOWNLOADING_METADATA,
    BUFFERING,
    READY,
    ERROR,
}

enum class TorrentWatchdogPhase {
    IDLE,
    METADATA,
    BUFFERING,
    READY,
}

/**
 * Estados explícitos de la máquina de estados del motor torrent y detección de estancamiento.
 */
enum class TorrentPlaybackPhase {
    IDLE,
    CONNECTING_DHT,
    FETCHING_METADATA,
    SEARCHING_PEERS,
    BUFFERING,
    PLAYING,
    STALLED,
    NETWORK_LOST,
    ERROR,
}

@Immutable
data class TorrentStartConfig(
    val lowMemoryMode: Boolean = false,
    val bufferSize: BufferSize = BufferSize.MEDIUM,
    val maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES,
    val downloadLimitBytesPerSec: Int = 0,
    val uploadLimitBytesPerSec: Int = DEFAULT_UPLOAD_LIMIT_BYTES_PER_SEC,
    val disableUpload: Boolean = false,
    val wifiOnly: Boolean = true,
    val deleteOnExit: Boolean = true,
    val startupTimeoutMs: Long = DEFAULT_METADATA_TIMEOUT_MS,
    val metadataTimeoutMs: Long = startupTimeoutMs,
    val peersGraceWindowMs: Long = DEFAULT_PEERS_GRACE_WINDOW_MS,
    val reannounceIntervalMs: Long = DEFAULT_REANNOUNCE_INTERVAL_MS,
    val bufferingStallTimeoutMs: Long = DEFAULT_BUFFERING_STALL_TIMEOUT_MS,
    val midPlaybackStallTimeoutMs: Long = DEFAULT_MID_PLAYBACK_STALL_TIMEOUT_MS,
    val autoRestartBeforeError: Boolean = true,
    val slowDownloadThresholdBytesPerSec: Long = DEFAULT_SLOW_DOWNLOAD_THRESHOLD_BYTES_PER_SEC,
    val slowDownloadPromptDelayMs: Long = DEFAULT_SLOW_DOWNLOAD_PROMPT_DELAY_MS,
    val backgroundGraceMs: Long = DEFAULT_BACKGROUND_GRACE_MS,
) {
    companion object {
        const val DEFAULT_MAX_CACHE_BYTES: Long = 1024L * 1024L * 1024L // 1 GB
        const val DEFAULT_UPLOAD_LIMIT_BYTES_PER_SEC: Int = 100 * 1024 // 100 KB/s
        const val DEFAULT_METADATA_TIMEOUT_MS: Long = 90_000L
        const val DEFAULT_PEERS_GRACE_WINDOW_MS: Long = 60_000L
        const val DEFAULT_REANNOUNCE_INTERVAL_MS: Long = 15_000L
        const val DEFAULT_BUFFERING_STALL_TIMEOUT_MS: Long = 90_000L
        const val DEFAULT_MID_PLAYBACK_STALL_TIMEOUT_MS: Long = 90_000L
        const val DEFAULT_SLOW_DOWNLOAD_THRESHOLD_BYTES_PER_SEC: Long = 300L * 1024L // ~300 KB/s
        const val DEFAULT_SLOW_DOWNLOAD_PROMPT_DELAY_MS: Long = 15_000L
        const val DEFAULT_STARTUP_TIMEOUT_MS: Long = DEFAULT_METADATA_TIMEOUT_MS
        const val DEFAULT_BACKGROUND_GRACE_MS: Long = 15_000L

        fun fromSettings(settings: AppSettings): TorrentStartConfig = TorrentStartConfig(
            lowMemoryMode = settings.lowMemoryMode,
            bufferSize = settings.effectiveBufferSize,
            maxCacheBytes = settings.torrentMaxCacheSize.maxBytes,
            downloadLimitBytesPerSec = settings.torrentDownloadLimit.bytesPerSec,
            uploadLimitBytesPerSec = settings.torrentUploadLimit.bytesPerSec,
            disableUpload = settings.torrentUploadLimit.disableUpload,
            wifiOnly = settings.torrentWifiOnly,
            deleteOnExit = settings.torrentDeleteOnExit,
        )
    }
}

@Immutable
data class TorrentEngineState(
    val status: TorrentEngineStatus = TorrentEngineStatus.IDLE,
    val phase: TorrentPlaybackPhase = TorrentPlaybackPhase.IDLE,
    val title: String? = null,
    val selectedFileName: String? = null,
    val selectedFileIndex: Int? = null,
    val infoHashHex: String? = null,
    val progressPercent: Int = 0,
    val bufferedPercent: Int = 0,
    val downloadedBytes: Long = 0L,
    val wireDownloadedBytes: Long = 0L,
    val pieceLengthBytes: Int = 0,
    val completedPiecesCount: Int = 0,
    val downloadSpeedBytesPerSec: Long = 0L,
    val peers: Int = 0,
    val seeds: Int = 0,
    val dhtNodes: Int = 0,
    val trackersWorking: Int = 0,
    val trackersTotal: Int = 0,
    val trackersFailed: Int = 0,
    val searchGraceRemainingSec: Int = 0,
    val isNetworkLost: Boolean = false,
    val isMidPlaybackBuffering: Boolean = false,
    val autoRestartAttempted: Boolean = false,
    val isLowMemory: Boolean = false,
    val isSeekingBuffer: Boolean = false,
    val watchdogPhase: TorrentWatchdogPhase = TorrentWatchdogPhase.IDLE,
    val isSlowDownloadWarning: Boolean = false,
    val playableSource: TorrentPieceAccess? = null,
    val errorType: TorrentErrorType? = null,
    val errorMessage: String? = null,
    val canonicalProgressKey: String? = null,
) {
    val isReady: Boolean
        get() = status == TorrentEngineStatus.READY && playableSource != null
}

/**
 * Interfaz agnóstica del motor de streaming de torrents.
 *
 * El reproductor, los ViewModels y la interfaz de usuario interactúan únicamente con esta
 * abstracción y nunca directamente con la librería subyacente (`libtorrent4j`).
 */
interface TorrentEngine {
    val state: StateFlow<TorrentEngineState>

    fun start(
        magnet: String,
        fileIdx: Int? = null,
        config: TorrentStartConfig = TorrentStartConfig(),
    )

    /**
     * Reinicio limpio: elimina el handle actual sin reutilizarlo, vuelve a añadir el torrent
     * con la lista completa de trackers y fuerza re-anuncio a trackers y DHT.
     */
    fun restart(
        magnet: String,
        fileIdx: Int? = null,
        config: TorrentStartConfig = TorrentStartConfig(),
    ) {
        start(magnet, fileIdx, config)
    }

    /**
     * Fuerza re-anuncio inmediato a todos los trackers y a la red DHT en el handle activo.
     */
    fun forceReannounce() {}

    fun pause()

    fun resume()

    fun onPlaybackBufferingChanged(isWaitingForPieces: Boolean)

    fun stop(deleteData: Boolean = true)

    /**
     * Notificación de presión de memoria del sistema (`Application.onTrimMemory`).
     */
    fun onTrimMemory(level: Int) {}

    suspend fun clearCache(): Long
}
