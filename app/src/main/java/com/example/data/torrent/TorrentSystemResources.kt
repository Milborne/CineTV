package com.example.data.torrent

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import com.example.data.diagnostics.TorrentDiagnosticsLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gestiona de forma segura los recursos de energía y red durante una sesión torrent activa:
 * - [WifiManager.WifiLock] de alto rendimiento / baja latencia para evitar que la caja TV
 *   duerma la radio Wi-Fi en mitad del streaming.
 * - [PowerManager.WakeLock] parcial (`PARTIAL_WAKE_LOCK`) solo mientras el torrent está activo.
 * - [ConnectivityManager.NetworkCallback] para detectar pérdida/recuperación de red real
 *   sin confundir una desconexión Wi-Fi con un estancamiento de pares.
 */
internal class TorrentSystemResources(
    context: Context,
    private val onNetworkLostChanged: (Boolean) -> Unit,
) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private val networkLostFlag = AtomicBoolean(false)

    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var acquired: Boolean = false

    fun acquire() {
        synchronized(lock) {
            if (acquired) return
            acquired = true
            acquireWifiLockLocked()
            acquireWakeLockLocked()
            registerNetworkCallbackLocked()
        }
    }

    fun release() {
        synchronized(lock) {
            if (!acquired) return
            acquired = false
            unregisterNetworkCallbackLocked()
            releaseWakeLockLocked()
            releaseWifiLockLocked()
            networkLostFlag.set(false)
        }
    }

    fun isNetworkCurrentlyLost(): Boolean = networkLostFlag.get()

    @Suppress("DEPRECATION")
    private fun acquireWifiLockLocked() {
        runCatching {
            val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            val created = wifiManager.createWifiLock(mode, WIFI_LOCK_TAG).apply {
                setReferenceCounted(false)
            }
            if (!created.isHeld) {
                created.acquire()
            }
            wifiLock = created
            TorrentDiagnosticsLog.logEvent("LOCK", "wifi_lock acquired mode=$mode")
        }.onFailure { err ->
            TorrentDiagnosticsLog.logEvent("LOCK", "wifi_lock unavailable (${err::class.java.simpleName})")
        }
    }

    private fun releaseWifiLockLocked() {
        val current = wifiLock ?: return
        wifiLock = null
        runCatching {
            if (current.isHeld) {
                current.release()
                TorrentDiagnosticsLog.logEvent("LOCK", "wifi_lock released")
            }
        }
    }

    private fun acquireWakeLockLocked() {
        runCatching {
            val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                ?: return
            val created = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
            }
            if (!created.isHeld) {
                created.acquire(WAKE_LOCK_SAFETY_TIMEOUT_MS)
            }
            wakeLock = created
            TorrentDiagnosticsLog.logEvent("LOCK", "wake_lock acquired")
        }.onFailure { err ->
            TorrentDiagnosticsLog.logEvent("LOCK", "wake_lock unavailable (${err::class.java.simpleName})")
        }
    }

    private fun releaseWakeLockLocked() {
        val current = wakeLock ?: return
        wakeLock = null
        runCatching {
            if (current.isHeld) {
                current.release()
                TorrentDiagnosticsLog.logEvent("LOCK", "wake_lock released")
            }
        }
    }

    private fun registerNetworkCallbackLocked() {
        runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    evaluateNetworkState(cm, event = "onAvailable")
                }

                override fun onLost(network: Network) {
                    evaluateNetworkState(cm, event = "onLost")
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities,
                ) {
                    evaluateNetworkState(cm, event = "onCapabilitiesChanged")
                }
            }
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
            val currentlyConnected = hasInternetConnection(cm)
            networkLostFlag.set(!currentlyConnected)
            TorrentDiagnosticsLog.logNetworkEvent("callback_registered connected=$currentlyConnected")
        }.onFailure { err ->
            TorrentDiagnosticsLog.logNetworkEvent("callback_register_failed (${err::class.java.simpleName})")
        }
    }

    private fun unregisterNetworkCallbackLocked() {
        val callback = networkCallback ?: return
        networkCallback = null
        runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(callback)
            TorrentDiagnosticsLog.logNetworkEvent("callback_unregistered")
        }
    }

    private fun evaluateNetworkState(cm: ConnectivityManager, event: String) {
        val connected = hasInternetConnection(cm)
        val isLost = !connected
        val previous = networkLostFlag.getAndSet(isLost)
        if (previous != isLost) {
            TorrentDiagnosticsLog.logNetworkEvent(
                if (isLost) "network_lost ($event)" else "network_regained ($event)",
            )
            onNetworkLostChanged(isLost)
        }
    }

    private fun hasInternetConnection(cm: ConnectivityManager): Boolean {
        return runCatching {
            val active = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(false)
    }

    companion object {
        private const val WIFI_LOCK_TAG = "CineTV:TorrentWifiLock"
        private const val WAKE_LOCK_TAG = "CineTV:TorrentWakeLock"
        private const val WAKE_LOCK_SAFETY_TIMEOUT_MS = 4L * 60L * 60L * 1000L // 4 h safety cap
    }
}
