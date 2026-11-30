package com.example.data.torrent

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import java.io.File

data class TorrentResourceSnapshot(
    val isNetworkAvailable: Boolean,
    val availableStorageBytes: Long,
    val availableRamBytes: Long,
    val isLowMemory: Boolean,
    val isWifiOrEthernet: Boolean = true,
)

sealed interface TorrentPreflightResult {
    data class Ok(val forceLowMemoryProfile: Boolean) : TorrentPreflightResult
    data class Blocked(val errorType: TorrentErrorType, val message: String) : TorrentPreflightResult
}

object TorrentPreflightChecker {

    const val MIN_INITIAL_STORAGE_BYTES: Long = 150L * 1024L * 1024L // 150 MB
    const val FILE_STORAGE_CAP_BYTES: Long = 300L * 1024L * 1024L // 300 MB sliding ceiling
    const val FILE_STORAGE_SAFETY_MARGIN_BYTES: Long = 100L * 1024L * 1024L // 100 MB safety margin
    const val CRITICAL_RAM_BYTES: Long = 60L * 1024L * 1024L // 60 MB
    const val LOW_RAM_THRESHOLD_BYTES: Long = 120L * 1024L * 1024L // 120 MB

    fun checkBeforeStart(
        snapshot: TorrentResourceSnapshot,
        userLowMemoryMode: Boolean,
        wifiOnly: Boolean = false,
    ): TorrentPreflightResult {
        if (!snapshot.isNetworkAvailable) {
            return TorrentPreflightResult.Blocked(
                errorType = TorrentErrorType.NO_NETWORK,
                message = TorrentErrorMapper.messageFor(TorrentErrorType.NO_NETWORK),
            )
        }

        if (wifiOnly && !snapshot.isWifiOrEthernet) {
            return TorrentPreflightResult.Blocked(
                errorType = TorrentErrorType.WIFI_ONLY_BLOCKED,
                message = TorrentErrorMapper.messageFor(TorrentErrorType.WIFI_ONLY_BLOCKED),
            )
        }

        if (snapshot.isLowMemory && snapshot.availableRamBytes < CRITICAL_RAM_BYTES) {
            return TorrentPreflightResult.Blocked(
                errorType = TorrentErrorType.LOW_MEMORY,
                message = TorrentErrorMapper.messageFor(TorrentErrorType.LOW_MEMORY),
            )
        }

        if (snapshot.availableStorageBytes < MIN_INITIAL_STORAGE_BYTES) {
            return TorrentPreflightResult.Blocked(
                errorType = TorrentErrorType.INSUFFICIENT_STORAGE,
                message = TorrentErrorMapper.messageFor(TorrentErrorType.INSUFFICIENT_STORAGE),
            )
        }

        val forceLowMemory = userLowMemoryMode ||
            snapshot.isLowMemory ||
            snapshot.availableRamBytes < LOW_RAM_THRESHOLD_BYTES

        return TorrentPreflightResult.Ok(forceLowMemoryProfile = forceLowMemory)
    }

    fun checkStorageForSelectedFile(
        availableStorageBytes: Long,
        selectedFileSizeBytes: Long,
    ): TorrentPreflightResult {
        val safeFileSize = selectedFileSizeBytes.coerceAtLeast(0L)
        val requiredBytes = minOf(safeFileSize, FILE_STORAGE_CAP_BYTES) + FILE_STORAGE_SAFETY_MARGIN_BYTES
        return if (availableStorageBytes < requiredBytes) {
            TorrentPreflightResult.Blocked(
                errorType = TorrentErrorType.INSUFFICIENT_STORAGE,
                message = TorrentErrorMapper.messageFor(TorrentErrorType.INSUFFICIENT_STORAGE),
            )
        } else {
            TorrentPreflightResult.Ok(forceLowMemoryProfile = false)
        }
    }

    fun readDeviceSnapshot(
        context: Context,
        storageDir: File = context.applicationContext.cacheDir,
    ): TorrentResourceSnapshot {
        val appContext = context.applicationContext
        val hasNetwork = isNetworkConnected(appContext)
        val wifiOrEthernet = isWifiOrEthernetAvailable(appContext)
        val availableStorage = readAvailableStorageBytes(storageDir)
        val (availableRam, isLowMemory) = readMemoryInfo(appContext)
        return TorrentResourceSnapshot(
            isNetworkAvailable = hasNetwork,
            availableStorageBytes = availableStorage,
            availableRamBytes = availableRam,
            isLowMemory = isLowMemory,
            isWifiOrEthernet = wifiOrEthernet,
        )
    }

    /**
     * Política "Solo Wi-Fi": permite Wi-Fi y cable Ethernet (habitual en TV Box) y bloquea
     * únicamente conexiones de datos móviles/celulares.
     */
    fun isWifiOrEthernetAvailable(context: Context): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val activeNetwork = cm.activeNetwork ?: return false
            val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
            when {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> true
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> true
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> false
                else -> capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }
        }.getOrDefault(true)
    }

    fun readAvailableStorageBytes(directory: File): Long {
        return runCatching {
            if (!directory.exists()) {
                directory.mkdirs()
            }
            StatFs(directory.absolutePath).availableBytes
        }.getOrDefault(Long.MAX_VALUE)
    }

    private fun isNetworkConnected(context: Context): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val activeNetwork = cm.activeNetwork ?: return false
            val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    private fun readMemoryInfo(context: Context): Pair<Long, Boolean> {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return Pair(Long.MAX_VALUE, false)
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            Pair(memInfo.availMem, memInfo.lowMemory)
        }.getOrDefault(Pair(Long.MAX_VALUE, false))
    }
}
