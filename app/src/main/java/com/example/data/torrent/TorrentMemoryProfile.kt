package com.example.data.torrent

import org.libtorrent4j.SettingsPack
import org.libtorrent4j.swig.settings_pack

/**
 * Perfil de límites estrictos de memoria, hilos y conexiones de libtorrent4j diseñado para
 * TV Boxes Android de 1 GB de RAM (incluyendo arquitectura 32-bit armeabi-v7a).
 */
data class TorrentMemoryProfile(
    val connectionsLimit: Int,
    val maxConnectionsPerTorrent: Int,
    val maxPeerlistSize: Int,
    val maxPausedPeerlistSize: Int,
    val aioThreads: Int,
    val hashingThreads: Int,
    val maxQueuedDiskBytes: Int,
    val checkingMemUsageBlocks: Int,
    val sendBufferWatermarkBytes: Int,
    val sendBufferLowWatermarkBytes: Int,
    val maxOutRequestQueue: Int,
    val alertQueueSize: Int,
    val uploadRateLimitBytesPerSec: Int,
    val readAheadWindowBytes: Long,
    val initialBufferTargetBytes: Long,
    val headPriorityTargetBytes: Long,
) {
    fun toSettingsPack(): SettingsPack {
        val pack = SettingsPack()
        pack.connectionsLimit(connectionsLimit)
        pack.activeDownloads(1)
        pack.activeSeeds(0)
        pack.activeLimit(1)
        pack.maxPeerlistSize(maxPeerlistSize)
        pack.setInteger(settings_pack.int_types.max_paused_peerlist_size.swigValue(), maxPausedPeerlistSize)
        pack.setInteger(settings_pack.int_types.aio_threads.swigValue(), aioThreads)
        pack.setInteger(settings_pack.int_types.hashing_threads.swigValue(), hashingThreads)
        pack.setInteger(settings_pack.int_types.max_queued_disk_bytes.swigValue(), maxQueuedDiskBytes)
        pack.setInteger(settings_pack.int_types.checking_mem_usage.swigValue(), checkingMemUsageBlocks)
        pack.setInteger(settings_pack.int_types.send_buffer_watermark.swigValue(), sendBufferWatermarkBytes)
        pack.setInteger(settings_pack.int_types.send_buffer_low_watermark.swigValue(), sendBufferLowWatermarkBytes)
        pack.setInteger(settings_pack.int_types.max_out_request_queue.swigValue(), maxOutRequestQueue)
        pack.setInteger(settings_pack.int_types.alert_queue_size.swigValue(), alertQueueSize)
        pack.uploadRateLimit(uploadRateLimitBytesPerSec)

        // Mantener DHT y UPnP activos; desactivar subsistemas innecesarios para ahorrar RAM/CPU
        pack.setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
        pack.setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), false)
        pack.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
        pack.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), false)
        pack.setBoolean(settings_pack.bool_types.seeding_outgoing_connections.swigValue(), false)
        pack.setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), false)
        return pack
    }

    companion object {
        val STANDARD_TV = TorrentMemoryProfile(
            connectionsLimit = 40,
            maxConnectionsPerTorrent = 35,
            maxPeerlistSize = 150,
            maxPausedPeerlistSize = 20,
            aioThreads = 2,
            hashingThreads = 1,
            maxQueuedDiskBytes = 2 * 1024 * 1024, // 2 MB
            checkingMemUsageBlocks = 64, // ~1 MB
            sendBufferWatermarkBytes = 128 * 1024, // 128 KB
            sendBufferLowWatermarkBytes = 32 * 1024, // 32 KB
            maxOutRequestQueue = 150,
            alertQueueSize = 256,
            uploadRateLimitBytesPerSec = 64 * 1024, // 64 KB/s
            readAheadWindowBytes = 24L * 1024L * 1024L, // 24 MB
            initialBufferTargetBytes = 4L * 1024L * 1024L, // 4 MB
            headPriorityTargetBytes = 8L * 1024L * 1024L, // 8 MB
        )

        val LOW_MEMORY_TV = TorrentMemoryProfile(
            connectionsLimit = 25,
            maxConnectionsPerTorrent = 20,
            maxPeerlistSize = 80,
            maxPausedPeerlistSize = 15,
            aioThreads = 1,
            hashingThreads = 1,
            maxQueuedDiskBytes = 1 * 1024 * 1024, // 1 MB
            checkingMemUsageBlocks = 32, // ~512 KB
            sendBufferWatermarkBytes = 64 * 1024, // 64 KB
            sendBufferLowWatermarkBytes = 16 * 1024, // 16 KB
            maxOutRequestQueue = 80,
            alertQueueSize = 128,
            uploadRateLimitBytesPerSec = 32 * 1024, // 32 KB/s
            readAheadWindowBytes = 16L * 1024L * 1024L, // 16 MB
            initialBufferTargetBytes = 4L * 1024L * 1024L, // 4 MB
            headPriorityTargetBytes = 6L * 1024L * 1024L, // 6 MB
        )

        fun forDevice(useLowMemory: Boolean): TorrentMemoryProfile =
            if (useLowMemory) LOW_MEMORY_TV else STANDARD_TV
    }
}
