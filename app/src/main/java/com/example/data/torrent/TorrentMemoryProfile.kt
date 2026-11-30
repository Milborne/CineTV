package com.example.data.torrent

import com.example.data.diagnostics.BreadcrumbLogger
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.swig.settings_pack

/**
 * Perfil conservador de límites de memoria, hilos y conexiones para libtorrent 2.1 diseñado para
 * TV Boxes Android de 1 GB de RAM (incluyendo arquitectura 32-bit armeabi-v7a).
 *
 * Parte de los valores por defecto de libtorrent 2.1 y modifica únicamente los ajustes esenciales
 * validados (límite de conexiones, límites de velocidad, cola de disco y hilos AIO), activando
 * siempre POSIX Disk I/O en Android para evitar fallos de `mmap_disk_io`.
 */
data class TorrentMemoryProfile(
    val connectionsLimit: Int,
    val maxConnectionsPerTorrent: Int,
    val aioThreads: Int,
    val maxQueuedDiskBytes: Int,
    val defaultUploadRateLimitBytesPerSec: Int,
    val readAheadWindowBytes: Long,
    val initialBufferTargetBytes: Long,
    val headPriorityTargetBytes: Long,
) {
    fun toSettingsPack(
        downloadLimitBytesPerSec: Int = 0,
        uploadLimitBytesPerSec: Int = defaultUploadRateLimitBytesPerSec,
        disableUpload: Boolean = false,
    ): SettingsPack {
        BreadcrumbLogger.log("lt_settings_pack_ctor_begin")
        val pack = SettingsPack()
        BreadcrumbLogger.log("lt_settings_pack_ctor_ok")

        BreadcrumbLogger.log("settings_group_connections_begin", "limit=$connectionsLimit")
        pack.connectionsLimit(connectionsLimit.coerceAtLeast(10))
        pack.activeDownloads(1)
        pack.activeSeeds(0)
        pack.activeLimit(1)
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
        BreadcrumbLogger.log(
            "settings_group_rate_limits_begin",
            "down=$downloadLimitBytesPerSec up=$uploadLimitBytesPerSec disableUp=$disableUpload",
        )
        pack.downloadRateLimit(downloadLimitBytesPerSec.coerceAtLeast(0))

        // Límite de subida: en libtorrent 0 significa ilimitado; para "0 = no subir" fijamos 1 B/s y 0 unchoke slots.
        if (disableUpload) {
            pack.uploadRateLimit(1)
            pack.setInteger(settings_pack.int_types.unchoke_slots_limit.swigValue(), 0)
        } else {
            pack.uploadRateLimit(uploadLimitBytesPerSec.coerceAtLeast(0))
        }
        BreadcrumbLogger.log("settings_group_rate_limits_ok")

        // Mantener DHT y UPnP activos; desactivar LSD y NAT-PMP para reducir ruido de red y RAM
        BreadcrumbLogger.log("settings_group_network_dht_begin")
        pack.setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
        pack.setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), false)
        pack.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
        pack.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), false)
        BreadcrumbLogger.log("settings_group_network_dht_ok")
        return pack
    }

    /**
     * Construye [SessionParams] con POSIX Disk I/O explícito para Android (evita fallos nativos
     * de `mmap_disk_io` en dispositivos 32-bit, emuladores y sistemas de archivos con caché sparse).
     */
    fun createSessionParams(
        downloadLimitBytesPerSec: Int = 0,
        uploadLimitBytesPerSec: Int = defaultUploadRateLimitBytesPerSec,
        disableUpload: Boolean = false,
    ): SessionParams {
        val settingsPack = toSettingsPack(
            downloadLimitBytesPerSec = downloadLimitBytesPerSec,
            uploadLimitBytesPerSec = uploadLimitBytesPerSec,
            disableUpload = disableUpload,
        )
        BreadcrumbLogger.log("lt_session_params_ctor_begin")
        val params = SessionParams(settingsPack)
        BreadcrumbLogger.log("lt_session_params_ctor_ok")

        BreadcrumbLogger.log("settings_group_posix_disk_io_begin")
        params.setPosixDiskIO()
        BreadcrumbLogger.log("settings_group_posix_disk_io_ok")
        return params
    }

    companion object {
        val STANDARD_TV = TorrentMemoryProfile(
            connectionsLimit = 50,
            maxConnectionsPerTorrent = 45,
            aioThreads = 2,
            maxQueuedDiskBytes = 2 * 1024 * 1024, // 2 MB
            defaultUploadRateLimitBytesPerSec = 100 * 1024, // 100 KB/s
            readAheadWindowBytes = 24L * 1024L * 1024L, // 24 MB
            initialBufferTargetBytes = 4L * 1024L * 1024L, // 4 MB
            headPriorityTargetBytes = 8L * 1024L * 1024L, // 8 MB
        )

        val LOW_MEMORY_TV = TorrentMemoryProfile(
            connectionsLimit = 25,
            maxConnectionsPerTorrent = 20,
            aioThreads = 1,
            maxQueuedDiskBytes = 1 * 1024 * 1024, // 1 MB
            defaultUploadRateLimitBytesPerSec = 64 * 1024, // 64 KB/s
            readAheadWindowBytes = 16L * 1024L * 1024L, // 16 MB
            initialBufferTargetBytes = 4L * 1024L * 1024L, // 4 MB
            headPriorityTargetBytes = 6L * 1024L * 1024L, // 6 MB
        )

        fun forDevice(useLowMemory: Boolean): TorrentMemoryProfile =
            if (useLowMemory) LOW_MEMORY_TV else STANDARD_TV
    }
}
