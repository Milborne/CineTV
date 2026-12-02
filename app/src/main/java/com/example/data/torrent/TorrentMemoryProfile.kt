package com.example.data.torrent

import com.example.data.diagnostics.BreadcrumbLogger
import com.example.data.diagnostics.TorrentDiagnosticsLog
import com.example.data.settings.BufferSize
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.swig.settings_pack

/**
 * Perfil conservador de límites de memoria, hilos y conexiones para libtorrent 2.1 diseñado para
 * TV Boxes Android de 1 GB de RAM (incluyendo arquitectura 32-bit armeabi-v7a).
 *
 * Garantías:
 * - Activa siempre DHT, LSD, UPnP y NAT-PMP, escucha en IPv4 + IPv6 y configura nodos bootstrap DHT.
 * - Impone un límite mínimo sano de subida (`50 KB/s`) para evitar que los pares bloqueen (choke)
 *   al cliente por subir a 0 o 1 B/s.
 * - Activa siempre POSIX Disk I/O en Android para evitar fallos de `mmap_disk_io`.
 * - Permite restaurar el estado persistido de la sesión (tabla de enrutamiento DHT) desde disco.
 */
data class TorrentMemoryProfile(
    val connectionsLimit: Int,
    val maxConnectionsPerTorrent: Int,
    val aioThreads: Int,
    val maxQueuedDiskBytes: Int,
    val defaultUploadRateLimitBytesPerSec: Int,
    val readAheadWindowBytes: Long,
    val maxReadAheadWindowBytes: Long,
    val initialBufferTargetBytes: Long,
    val headPriorityTargetBytes: Long,
) {
    /**
     * Calcula la ventana de lectura anticipada a partir del ajuste [BufferSize] del usuario,
     * respetando el tope máximo de ahorro de memoria del perfil activo.
     */
    fun resolveReadAheadWindowBytes(bufferSize: BufferSize): Long {
        val requestedBytes = when (bufferSize) {
            BufferSize.SMALL -> READ_AHEAD_SMALL_BYTES
            BufferSize.MEDIUM -> READ_AHEAD_MEDIUM_BYTES
            BufferSize.LARGE -> READ_AHEAD_LARGE_BYTES
        }
        return requestedBytes.coerceAtMost(maxReadAheadWindowBytes)
    }

    fun toSettingsPack(
        downloadLimitBytesPerSec: Int = 0,
        uploadLimitBytesPerSec: Int = defaultUploadRateLimitBytesPerSec,
        disableUpload: Boolean = false,
    ): SettingsPack {
        BreadcrumbLogger.log("lt_settings_pack_ctor_begin")
        val pack = SettingsPack()
        BreadcrumbLogger.log("lt_settings_pack_ctor_ok")

        BreadcrumbLogger.log("settings_group_connections_begin", "limit=$connectionsLimit")
        pack.connectionsLimit(connectionsLimit.coerceAtLeast(20))
        pack.activeDownloads(1)
        pack.activeSeeds(0)
        pack.activeLimit(2)
        BreadcrumbLogger.log("settings_group_connections_ok")

        BreadcrumbLogger.log(
            "settings_group_disk_aio_begin",
            "aio=$aioThreads queueBytes=$maxQueuedDiskBytes",
        )
        pack.setInteger(settings_pack.int_types.aio_threads.swigValue(), aioThreads.coerceAtLeast(1))
        pack.setInteger(
            settings_pack.int_types.max_queued_disk_bytes.swigValue(),
            maxQueuedDiskBytes.coerceAtLeast(512 * 1024),
        )
        BreadcrumbLogger.log("settings_group_disk_aio_ok")

        // Límite de bajada (0 en libtorrent = sin límite)
        val effectiveUpload = resolveEffectiveUploadLimit(
            uploadLimitBytesPerSec = uploadLimitBytesPerSec,
            disableUpload = disableUpload,
        )
        BreadcrumbLogger.log(
            "settings_group_rate_limits_begin",
            "down=$downloadLimitBytesPerSec up=$effectiveUpload disableUp=$disableUpload",
        )
        if (disableUpload || (uploadLimitBytesPerSec in 1 until MIN_UPLOAD_RATE_BYTES_PER_SEC)) {
            TorrentDiagnosticsLog.logEvent(
                "CFG",
                "upload_limit clamped to ${effectiveUpload / 1024}KB/s (requested=$uploadLimitBytesPerSec disableUp=$disableUpload) to avoid peer choking",
            )
        }
        pack.downloadRateLimit(downloadLimitBytesPerSec.coerceAtLeast(0))
        pack.uploadRateLimit(effectiveUpload)
        // Mantener ranuras de unchoke activas para evitar que los pares nos bloqueen por tit-for-tat.
        pack.setInteger(settings_pack.int_types.unchoke_slots_limit.swigValue(), MIN_UNCHOKE_SLOTS)
        BreadcrumbLogger.log("settings_group_rate_limits_ok")

        // Descubrimiento completo de pares: DHT + LSD + UPnP + NAT-PMP, IPv4 + IPv6 y bootstrap DHT.
        BreadcrumbLogger.log("settings_group_network_dht_begin")
        pack.setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
        pack.setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
        pack.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
        pack.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
        pack.setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
        pack.setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true)
        pack.setString(settings_pack.string_types.dht_bootstrap_nodes.swigValue(), DHT_BOOTSTRAP_NODES)
        pack.setString(settings_pack.string_types.listen_interfaces.swigValue(), LISTEN_INTERFACES_DUAL_STACK)
        BreadcrumbLogger.log("settings_group_network_dht_ok")
        return pack
    }

    /**
     * Construye [SessionParams] con POSIX Disk I/O explícito para Android y restauración opcional
     * del estado persistido de sesión (nodos DHT / tabla de enrutamiento).
     */
    fun createSessionParams(
        downloadLimitBytesPerSec: Int = 0,
        uploadLimitBytesPerSec: Int = defaultUploadRateLimitBytesPerSec,
        disableUpload: Boolean = false,
        savedSessionState: ByteArray? = null,
    ): SessionParams {
        val settingsPack = toSettingsPack(
            downloadLimitBytesPerSec = downloadLimitBytesPerSec,
            uploadLimitBytesPerSec = uploadLimitBytesPerSec,
            disableUpload = disableUpload,
        )
        BreadcrumbLogger.log("lt_session_params_ctor_begin")
        val params = if (savedSessionState != null && savedSessionState.isNotEmpty()) {
            runCatching {
                SessionParams(savedSessionState)
            }.getOrElse {
                TorrentDiagnosticsLog.logEvent("SESSION", "saved_state_corrupt fallback=fresh")
                SessionParams(settingsPack)
            }
        } else {
            SessionParams(settingsPack)
        }
        BreadcrumbLogger.log("lt_session_params_ctor_ok")

        BreadcrumbLogger.log("settings_group_posix_disk_io_begin")
        params.setPosixDiskIO()
        BreadcrumbLogger.log("settings_group_posix_disk_io_ok")
        return params
    }

    companion object {
        /** Mínimo sano de subida para evitar que los pares hagan choke a leechers (50 KB/s). */
        const val MIN_UPLOAD_RATE_BYTES_PER_SEC: Int = 50 * 1024
        const val MIN_UNCHOKE_SLOTS: Int = 4

        const val READ_AHEAD_SMALL_BYTES: Long = 16L * 1024L * 1024L
        const val READ_AHEAD_MEDIUM_BYTES: Long = 24L * 1024L * 1024L
        const val READ_AHEAD_LARGE_BYTES: Long = 32L * 1024L * 1024L

        val DHT_BOOTSTRAP_NODES_LIST: List<String> = listOf(
            "router.bittorrent.com:6881",
            "router.utorrent.com:6881",
            "dht.transmissionbt.com:6881",
            "dht.libtorrent.org:25401",
        )

        val DHT_BOOTSTRAP_NODES: String = DHT_BOOTSTRAP_NODES_LIST.joinToString(",")

        const val LISTEN_INTERFACES_DUAL_STACK: String = "0.0.0.0:6881,[::]:6881"

        /**
         * Nunca permite aplicar un límite de subida de 0/1 B/s (que hace que los pares nos hagan choke).
         * - Si [disableUpload] es true: aplica [MIN_UPLOAD_RATE_BYTES_PER_SEC] (50 KB/s).
         * - Si [uploadLimitBytesPerSec] <= 0 (ilimitado): devuelve 0 (sin límite en libtorrent).
         * - En otro caso: aplica al menos [MIN_UPLOAD_RATE_BYTES_PER_SEC].
         */
        fun resolveEffectiveUploadLimit(
            uploadLimitBytesPerSec: Int,
            disableUpload: Boolean,
        ): Int {
            if (disableUpload) return MIN_UPLOAD_RATE_BYTES_PER_SEC
            if (uploadLimitBytesPerSec <= 0) return 0
            return uploadLimitBytesPerSec.coerceAtLeast(MIN_UPLOAD_RATE_BYTES_PER_SEC)
        }

        val STANDARD_TV = TorrentMemoryProfile(
            connectionsLimit = 60,
            maxConnectionsPerTorrent = 50,
            aioThreads = 2,
            maxQueuedDiskBytes = 2 * 1024 * 1024, // 2 MB
            defaultUploadRateLimitBytesPerSec = 100 * 1024, // 100 KB/s
            readAheadWindowBytes = READ_AHEAD_MEDIUM_BYTES, // 24 MB
            maxReadAheadWindowBytes = READ_AHEAD_LARGE_BYTES, // 32 MB
            initialBufferTargetBytes = 4L * 1024L * 1024L, // 4 MB
            headPriorityTargetBytes = 8L * 1024L * 1024L, // 8 MB
        )

        val LOW_MEMORY_TV = TorrentMemoryProfile(
            connectionsLimit = 40,
            maxConnectionsPerTorrent = 32,
            aioThreads = 1,
            maxQueuedDiskBytes = 1 * 1024 * 1024, // 1 MB
            defaultUploadRateLimitBytesPerSec = 64 * 1024, // 64 KB/s
            readAheadWindowBytes = READ_AHEAD_SMALL_BYTES, // 16 MB
            maxReadAheadWindowBytes = READ_AHEAD_MEDIUM_BYTES, // 24 MB cap en 1 GB RAM
            initialBufferTargetBytes = 4L * 1024L * 1024L, // 4 MB
            headPriorityTargetBytes = 8L * 1024L * 1024L, // 8 MB (1 pieza típica)
        )

        fun forDevice(useLowMemory: Boolean): TorrentMemoryProfile =
            if (useLowMemory) LOW_MEMORY_TV else STANDARD_TV
    }
}
