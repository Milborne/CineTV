package com.example.data.torrent

import java.io.File

/**
 * Gestiona el almacenamiento temporal exclusivo de sesiones torrent dentro de `cacheDir/torrents/`.
 * También barre restos heredados de `cacheDir/torrent_stream/`.
 * Nunca toca Room (`databases/`) ni DataStore (`files/datastore/`).
 */
object TorrentTempStorage {

    const val ROOT_DIR_NAME: String = "torrents"
    const val LEGACY_ROOT_DIR_NAME: String = "torrent_stream"

    fun rootDir(cacheDir: File): File = File(cacheDir, ROOT_DIR_NAME)

    fun legacyRootDir(cacheDir: File): File = File(cacheDir, LEGACY_ROOT_DIR_NAME)

    fun createSessionDir(cacheDir: File, sessionToken: String): File {
        val safeToken = sessionToken.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val dir = File(rootDir(cacheDir), "session_$safeToken")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    /**
     * Crea el directorio de sesión dentro de `cacheDir/torrents` y verifica con una prueba real
     * de escritura/borrado que el almacenamiento existe y es escribible antes de iniciar el motor.
     */
    fun ensureWritableSessionDir(cacheDir: File, sessionToken: String): Result<File> {
        return runCatching {
            val root = rootDir(cacheDir)
            if (!root.exists() && !root.mkdirs() && !root.exists()) {
                throw java.io.IOException("No se pudo crear el directorio de caché de torrents.")
            }
            if (!root.isDirectory) {
                throw java.io.IOException("La ruta de caché de torrents no es un directorio válido.")
            }
            val sessionDir = createSessionDir(cacheDir, sessionToken)
            if (!sessionDir.exists() || !sessionDir.isDirectory) {
                throw java.io.IOException("No se pudo crear la carpeta temporal de descarga.")
            }
            val probeFile = File(sessionDir, ".write_probe_${System.nanoTime()}")
            try {
                probeFile.outputStream().use { it.write(0) }
                if (!probeFile.exists()) {
                    throw java.io.IOException("El almacenamiento temporal no permite escribir archivos.")
                }
            } finally {
                runCatching { probeFile.delete() }
            }
            sessionDir
        }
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
     * Limpia sesiones huérfanas en `cacheDir/torrents` y en el directorio legado `torrent_stream`.
     */
    fun sweepOrphanedSessions(cacheDir: File): Int {
        var removedCount = 0
        for (dir in listOf(rootDir(cacheDir), legacyRootDir(cacheDir))) {
            if (!dir.exists() || !dir.isDirectory) continue
            val children = dir.listFiles().orEmpty()
            for (child in children) {
                if (deleteRecursivelySafe(child)) {
                    removedCount++
                }
            }
        }
        return removedCount
    }

    /**
     * Elimina toda la caché de torrents y devuelve la cantidad total de bytes liberados.
     */
    fun clearAllCache(cacheDir: File): Long {
        var freedBytes = 0L
        for (dir in listOf(rootDir(cacheDir), legacyRootDir(cacheDir))) {
            if (!dir.exists() || !dir.isDirectory) continue
            val children = dir.listFiles().orEmpty()
            for (child in children) {
                val size = directorySizeBytes(child)
                if (deleteRecursivelySafe(child)) {
                    freedBytes += size
                }
            }
        }
        return freedBytes
    }

    /**
     * Aplica el límite máximo de disco configurado en `cacheDir/torrents`, eliminando primero las
     * sesiones más antiguas (por última modificación) hasta quedar igual o por debajo de [maxBytes].
     * Nunca elimina [protectedDir] (la sesión activa).
     */
    fun enforceMaxCacheSize(
        cacheDir: File,
        maxBytes: Long,
        protectedDir: File? = null,
    ): Long {
        val safeCap = maxBytes.coerceAtLeast(0L)
        val root = rootDir(cacheDir)
        if (!root.exists() || !root.isDirectory) return 0L

        val protectedPath = protectedDir?.canonicalPath ?: protectedDir?.absolutePath
        val entries = root.listFiles().orEmpty().map { entry ->
            CacheEntryInfo(
                file = entry,
                sizeBytes = directorySizeBytes(entry),
                lastModifiedMs = latestModifiedMs(entry),
                isProtected = protectedPath != null &&
                    (entry.canonicalPath == protectedPath || entry.absolutePath == protectedPath),
            )
        }

        var totalBytes = entries.sumOf { it.sizeBytes }
        if (totalBytes <= safeCap) return 0L

        var freedBytes = 0L
        val evictableOldestFirst = entries
            .filterNot { it.isProtected }
            .sortedBy { it.lastModifiedMs }

        for (candidate in evictableOldestFirst) {
            if (totalBytes <= safeCap) break
            if (deleteRecursivelySafe(candidate.file)) {
                totalBytes = (totalBytes - candidate.sizeBytes).coerceAtLeast(0L)
                freedBytes += candidate.sizeBytes
            }
        }
        return freedBytes
    }

    fun directorySizeBytes(entry: File): Long {
        if (!entry.exists()) return 0L
        if (entry.isFile) return entry.length().coerceAtLeast(0L)
        var total = 0L
        val children = entry.listFiles().orEmpty()
        for (child in children) {
            total += directorySizeBytes(child)
        }
        return total
    }

    private fun latestModifiedMs(entry: File): Long {
        var latest = entry.lastModified()
        if (entry.isDirectory) {
            val children = entry.listFiles().orEmpty()
            for (child in children) {
                val childTime = latestModifiedMs(child)
                if (childTime > latest) {
                    latest = childTime
                }
            }
        }
        return latest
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

    private data class CacheEntryInfo(
        val file: File,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        val isProtected: Boolean,
    )
}
