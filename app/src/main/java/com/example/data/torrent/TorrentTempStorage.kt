package com.example.data.torrent

import java.io.File

/**
 * Gestiona el almacenamiento temporal exclusivo de sesiones torrent dentro de `cacheDir/torrent_stream/`.
 * Nunca toca Room (`databases/`) ni DataStore (`files/datastore/`).
 */
object TorrentTempStorage {

    const val ROOT_DIR_NAME: String = "torrent_stream"

    fun rootDir(cacheDir: File): File = File(cacheDir, ROOT_DIR_NAME)

    fun createSessionDir(cacheDir: File, sessionToken: String): File {
        val safeToken = sessionToken.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val dir = File(rootDir(cacheDir), "session_$safeToken")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    /**
     * Elimina recursivamente el directorio temporal de una sesión torrent sin lanzar excepciones.
     */
    fun deleteSessionDir(sessionDir: File?): Boolean {
        if (sessionDir == null || !sessionDir.exists()) return true
        return runCatching {
            deleteRecursivelySafe(sessionDir)
        }.getOrDefault(false)
    }

    /**
     * Limpia sesiones huérfanas que pudieran quedar tras un cierre inesperado o corte de energía
     * del TV Box. Se invoca en frío al iniciar la aplicación.
     */
    fun sweepOrphanedSessions(cacheDir: File): Int {
        val root = rootDir(cacheDir)
        if (!root.exists() || !root.isDirectory) return 0
        var removedCount = 0
        val children = root.listFiles().orEmpty()
        for (child in children) {
            if (deleteRecursivelySafe(child)) {
                removedCount++
            }
        }
        return removedCount
    }

    private fun deleteRecursivelySafe(entry: File): Boolean {
        if (!entry.exists()) return true
        if (entry.isDirectory) {
            val children = entry.listFiles().orEmpty()
            for (child in children) {
                deleteRecursivelySafe(child)
            }
        }
        return entry.delete()
    }
}
