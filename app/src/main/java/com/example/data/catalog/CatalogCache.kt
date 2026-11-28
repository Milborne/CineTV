package com.example.data.catalog

import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Collections
import java.util.WeakHashMap

enum class CatalogCacheKind(
    val filePrefix: String,
    val ttlMs: Long,
) {
    CATALOG(filePrefix = "cat_", ttlMs = CatalogCache.CATALOG_TTL_MS),
    META(filePrefix = "meta_", ttlMs = CatalogCache.META_TTL_MS),
    MANIFEST(filePrefix = "man_", ttlMs = CatalogCache.MANIFEST_TTL_MS),
}

/**
 * Caché liviano fuera de Room para respuestas JSON de catálogo, metadatos y manifiesto:
 * - Memoria: LRU acotado a unas pocas páginas recientes para cuidar 1 GB de RAM.
 * - Disco: archivos JSON en `cacheDir/catalog_cache/` con TTL de 6 h (catálogo) y 24 h (meta/manifiesto).
 * - Tope en disco: ~10 MB eliminando siempre los archivos más antiguos primero.
 */
class CatalogCache(
    cacheRootDir: File,
    private val maxDiskBytes: Long = DEFAULT_MAX_DISK_CACHE_BYTES,
    private val maxMemoryCatalogEntries: Int = DEFAULT_MAX_MEMORY_CATALOG_ENTRIES,
    private val maxMemoryMetaEntries: Int = DEFAULT_MAX_MEMORY_META_ENTRIES,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    private data class MemoryEntry(
        val payload: String,
        val savedAtMs: Long,
    )

    private val diskDir = File(cacheRootDir, CACHE_SUBDIR_NAME)
    private val lock = Any()

    private val catalogMemoryLru = createLruMap(maxMemoryCatalogEntries)
    private val metaMemoryLru = createLruMap(maxMemoryMetaEntries)
    private val manifestMemoryLru = createLruMap(MAX_MEMORY_MANIFEST_ENTRIES)

    init {
        registerInstance(this)
    }

    fun get(kind: CatalogCacheKind, key: String): String? {
        val now = clock()
        synchronized(lock) {
            val memMap = memoryMapFor(kind)
            val memEntry = memMap[key]
            if (memEntry != null) {
                if (now - memEntry.savedAtMs <= kind.ttlMs) {
                    return memEntry.payload
                } else {
                    memMap.remove(key)
                }
            }
        }

        val file = cacheFileFor(kind, key)
        if (!file.exists() || !file.isFile) return null

        val ageMs = now - file.lastModified()
        if (ageMs < 0L || ageMs > kind.ttlMs) {
            runCatching { file.delete() }
            return null
        }

        val content = runCatching {
            file.readText(StandardCharsets.UTF_8)
        }.getOrNull() ?: return null

        if (content.isBlank()) {
            runCatching { file.delete() }
            return null
        }

        synchronized(lock) {
            memoryMapFor(kind)[key] = MemoryEntry(
                payload = content,
                savedAtMs = file.lastModified(),
            )
        }
        return content
    }

    fun put(kind: CatalogCacheKind, key: String, payload: String) {
        if (payload.isBlank()) return
        val now = clock()
        val payloadBytes = payload.toByteArray(StandardCharsets.UTF_8)
        if (payloadBytes.size.toLong() > maxDiskBytes) {
            synchronized(lock) {
                memoryMapFor(kind)[key] = MemoryEntry(payload = payload, savedAtMs = now)
            }
            return
        }

        synchronized(lock) {
            memoryMapFor(kind)[key] = MemoryEntry(payload = payload, savedAtMs = now)
        }

        synchronized(lock) {
            if (!diskDir.exists()) {
                diskDir.mkdirs()
            }
            val target = cacheFileFor(kind, key)
            val temp = File(diskDir, "${target.name}.tmp")
            val written = runCatching {
                temp.writeBytes(payloadBytes)
                temp.setLastModified(now)
                if (target.exists()) {
                    target.delete()
                }
                if (!temp.renameTo(target)) {
                    target.writeBytes(payloadBytes)
                    temp.delete()
                }
                target.setLastModified(now)
                true
            }.getOrDefault(false)

            if (!written) {
                runCatching { temp.delete() }
                return
            }

            enforceDiskLimitLocked()
        }
    }

    fun clearMemory() {
        synchronized(lock) {
            catalogMemoryLru.clear()
            metaMemoryLru.clear()
            manifestMemoryLru.clear()
        }
    }

    fun clearAll() {
        clearMemory()
        synchronized(lock) {
            if (diskDir.exists() && diskDir.isDirectory) {
                diskDir.listFiles().orEmpty().forEach { file ->
                    runCatching { file.delete() }
                }
            }
        }
    }

    fun currentDiskBytes(): Long {
        synchronized(lock) {
            if (!diskDir.exists() || !diskDir.isDirectory) return 0L
            return diskDir.listFiles()
                .orEmpty()
                .filter { it.isFile }
                .sumOf { it.length().coerceAtLeast(0L) }
        }
    }

    private fun enforceDiskLimitLocked() {
        val files = diskDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") }
            ?: return

        var totalBytes = files.sumOf { it.length().coerceAtLeast(0L) }
        if (totalBytes <= maxDiskBytes) return

        // Eliminar los archivos más antiguos primero hasta quedar dentro del límite (~10 MB)
        val sortedOldestFirst = files.sortedWith(
            compareBy<File> { it.lastModified() }.thenBy { it.name },
        )
        for (file in sortedOldestFirst) {
            if (totalBytes <= maxDiskBytes) break
            val fileSize = file.length().coerceAtLeast(0L)
            if (file.delete()) {
                totalBytes = (totalBytes - fileSize).coerceAtLeast(0L)
            }
        }
    }

    private fun memoryMapFor(kind: CatalogCacheKind): LinkedHashMap<String, MemoryEntry> {
        return when (kind) {
            CatalogCacheKind.CATALOG -> catalogMemoryLru
            CatalogCacheKind.META -> metaMemoryLru
            CatalogCacheKind.MANIFEST -> manifestMemoryLru
        }
    }

    private fun cacheFileFor(kind: CatalogCacheKind, key: String): File {
        return File(diskDir, "${kind.filePrefix}${sha256Hex(key)}.json")
    }

    private fun createLruMap(maxEntries: Int): LinkedHashMap<String, MemoryEntry> {
        val safeMax = maxEntries.coerceAtLeast(1)
        return object : LinkedHashMap<String, MemoryEntry>(safeMax + 1, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MemoryEntry>?): Boolean {
                return size > safeMax
            }
        }
    }

    companion object {
        const val CACHE_SUBDIR_NAME = "catalog_cache"
        const val CATALOG_TTL_MS: Long = 6L * 60L * 60L * 1000L // 6 horas
        const val META_TTL_MS: Long = 24L * 60L * 60L * 1000L // 24 horas
        const val MANIFEST_TTL_MS: Long = 24L * 60L * 60L * 1000L // 24 horas
        const val DEFAULT_MAX_DISK_CACHE_BYTES: Long = 10L * 1024L * 1024L // 10 MB
        const val DEFAULT_MAX_MEMORY_CATALOG_ENTRIES: Int = 6
        const val DEFAULT_MAX_MEMORY_META_ENTRIES: Int = 12
        private const val MAX_MEMORY_MANIFEST_ENTRIES: Int = 2

        private val activeInstances = Collections.synchronizedMap(WeakHashMap<CatalogCache, Boolean>())

        private fun registerInstance(cache: CatalogCache) {
            activeInstances[cache] = true
        }

        fun clearAllActiveMemoryCaches() {
            val snapshot = synchronized(activeInstances) {
                activeInstances.keys.toList()
            }
            snapshot.forEach { it.clearMemory() }
        }

        internal fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(StandardCharsets.UTF_8))
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(String.format("%02x", b))
            }
            return sb.toString()
        }
    }
}
