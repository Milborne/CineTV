package com.example.data.streams

import com.example.data.addons.StremioAddonValidator
import com.example.data.catalog.CatalogMediaType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class AddonStreamResourceSpec(
    val types: Set<String>,
    val idPrefixes: List<String>,
)

data class AddonManifestCapabilities(
    val streamResources: List<AddonStreamResourceSpec>,
    val subtitleResources: List<AddonStreamResourceSpec> = emptyList(),
) {
    fun supportsStream(
        mediaType: CatalogMediaType,
        contentId: String,
    ): Boolean = supportsResource(streamResources, mediaType, contentId)

    fun supportsSubtitles(
        mediaType: CatalogMediaType,
        contentId: String,
    ): Boolean = supportsResource(subtitleResources, mediaType, contentId)

    private fun supportsResource(
        specs: List<AddonStreamResourceSpec>,
        mediaType: CatalogMediaType,
        contentId: String,
    ): Boolean {
        val targetType = mediaType.apiValue.lowercase(Locale.ROOT)
        val cleanId = contentId.trim()
        if (cleanId.isEmpty()) return false
        return specs.any { spec ->
            val typeMatch = spec.types.any { it.equals(targetType, ignoreCase = true) }
            if (!typeMatch) return@any false
            // Si el manifiesto declara idPrefixes, el ID de contenido debe coincidir con alguno (p. ej. "tt").
            if (spec.idPrefixes.isEmpty()) {
                true
            } else {
                spec.idPrefixes.any { prefix -> cleanId.startsWith(prefix, ignoreCase = false) }
            }
        }
    }
}

/**
 * Caché de 24 h (memoria + disco en `cacheDir`) para leer los `manifest.json` de los addons
 * habilitados sin cambiar el esquema de Room (v3).
 *
 * Privacidad: nunca registra en log la URL del manifiesto porque puede contener credenciales/tokens
 * embebidos en la ruta de configuración del addon.
 */
class AddonManifestCache(
    cacheRootDir: File,
    private val maxDiskBytes: Long = DEFAULT_MAX_DISK_BYTES,
    private val maxMemoryEntries: Int = DEFAULT_MAX_MEMORY_ENTRIES,
    private val ttlMs: Long = MANIFEST_TTL_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val fetcher: suspend (String) -> String = { manifestUrl ->
        downloadManifestJson(manifestUrl)
    },
) {
    private data class MemoryEntry(
        val capabilities: AddonManifestCapabilities,
        val savedAtMs: Long,
    )

    private val diskDir = File(cacheRootDir, CACHE_SUBDIR_NAME)
    private val lock = Any()
    private val memoryLru = object : LinkedHashMap<String, MemoryEntry>(
        maxMemoryEntries.coerceAtLeast(1) + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MemoryEntry>?): Boolean {
            return size > maxMemoryEntries.coerceAtLeast(1)
        }
    }

    init {
        registerInstance(this)
    }

    suspend fun getCapabilities(
        manifestUrl: String,
        forceRefresh: Boolean = false,
    ): AddonManifestCapabilities? = withContext(ioDispatcher) {
        val normalizedKey = manifestUrl.trim()
        if (normalizedKey.isEmpty()) return@withContext null

        if (!forceRefresh) {
            getFromMemory(normalizedKey)?.let { return@withContext it }
            getFromDisk(normalizedKey)?.let { cachedJson ->
                val parsed = parseManifestCapabilities(cachedJson)
                if (parsed != null) {
                    putInMemory(normalizedKey, parsed, clock())
                    return@withContext parsed
                }
            }
        }

        val fetchedJson = runCatching { fetcher(normalizedKey) }.getOrNull() ?: return@withContext null
        val parsed = parseManifestCapabilities(fetchedJson) ?: return@withContext null
        val now = clock()
        putInMemory(normalizedKey, parsed, now)
        putOnDisk(normalizedKey, fetchedJson, now)
        parsed
    }

    fun clearMemory() {
        synchronized(lock) {
            memoryLru.clear()
        }
    }

    private fun getFromMemory(key: String): AddonManifestCapabilities? {
        val now = clock()
        synchronized(lock) {
            val entry = memoryLru[key] ?: return null
            if (now - entry.savedAtMs <= ttlMs) {
                return entry.capabilities
            }
            memoryLru.remove(key)
            return null
        }
    }

    private fun putInMemory(
        key: String,
        capabilities: AddonManifestCapabilities,
        savedAtMs: Long,
    ) {
        synchronized(lock) {
            memoryLru[key] = MemoryEntry(capabilities = capabilities, savedAtMs = savedAtMs)
        }
    }

    private fun getFromDisk(key: String): String? {
        val file = cacheFileFor(key)
        if (!file.exists() || !file.isFile) return null
        val now = clock()
        val ageMs = now - file.lastModified()
        if (ageMs < 0L || ageMs > ttlMs) {
            runCatching { file.delete() }
            return null
        }
        return runCatching {
            file.readText(StandardCharsets.UTF_8)
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun putOnDisk(
        key: String,
        payload: String,
        nowMs: Long,
    ) {
        val bytes = payload.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > MAX_MANIFEST_BYTES || bytes.size.toLong() > maxDiskBytes) return

        synchronized(lock) {
            if (!diskDir.exists()) {
                diskDir.mkdirs()
            }
            val target = cacheFileFor(key)
            val temp = File(diskDir, "${target.name}.tmp")
            val written = runCatching {
                temp.writeBytes(bytes)
                temp.setLastModified(nowMs)
                if (target.exists()) {
                    target.delete()
                }
                if (!temp.renameTo(target)) {
                    target.writeBytes(bytes)
                    temp.delete()
                }
                target.setLastModified(nowMs)
                true
            }.getOrDefault(false)

            if (!written) {
                runCatching { temp.delete() }
                return
            }
            enforceDiskLimitLocked()
        }
    }

    private fun enforceDiskLimitLocked() {
        val files = diskDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") }
            ?: return
        var total = files.sumOf { it.length().coerceAtLeast(0L) }
        if (total <= maxDiskBytes) return

        val oldestFirst = files.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
        for (file in oldestFirst) {
            if (total <= maxDiskBytes) break
            val size = file.length().coerceAtLeast(0L)
            if (file.delete()) {
                total = (total - size).coerceAtLeast(0L)
            }
        }
    }

    private fun cacheFileFor(key: String): File = File(diskDir, "m_${sha256Hex(key)}.json")

    companion object {
        const val CACHE_SUBDIR_NAME: String = "addon_manifest_cache"
        const val MANIFEST_TTL_MS: Long = 24L * 60L * 60L * 1000L // 24 horas
        const val TIMEOUT_MS: Int = 10_000 // 10 segundos
        const val MAX_MANIFEST_BYTES: Int = 1_048_576 // 1 MB
        private const val DEFAULT_MAX_DISK_BYTES: Long = 4L * 1024L * 1024L // 4 MB
        private const val DEFAULT_MAX_MEMORY_ENTRIES: Int = 24
        private const val MAX_REDIRECTS: Int = 3
        private const val READ_BUFFER_BYTES: Int = 8_192

        private val activeInstances =
            Collections.synchronizedMap(WeakHashMap<AddonManifestCache, Boolean>())

        private fun registerInstance(cache: AddonManifestCache) {
            activeInstances[cache] = true
        }

        fun clearAllActiveMemoryCaches() {
            val snapshot = synchronized(activeInstances) { activeInstances.keys.toList() }
            snapshot.forEach { it.clearMemory() }
        }

        /**
         * Parsea los recursos `"stream"` y `"subtitles"` del manifiesto Stremio soportando tanto:
         * - cadenas simples (`"stream"`, `"subtitles"` que heredan `types` e `idPrefixes` de nivel raíz), como
         * - objetos (`{"name":"stream"|"subtitles", "types":[...], "idPrefixes":[...]}`).
         */
        fun parseManifestCapabilities(rawJson: String): AddonManifestCapabilities? {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) return null

            val root = try {
                JSONObject(trimmed)
            } catch (_: JSONException) {
                return null
            }

            val topLevelTypes = readStringSet(root.optJSONArray("types"))
            val topLevelPrefixes = readStringList(root.optJSONArray("idPrefixes"))
            val resourcesArray = root.optJSONArray("resources") ?: return AddonManifestCapabilities(
                streamResources = emptyList(),
                subtitleResources = emptyList(),
            )

            val streamSpecs = ArrayList<AddonStreamResourceSpec>()
            val subtitleSpecs = ArrayList<AddonStreamResourceSpec>()
            for (i in 0 until resourcesArray.length()) {
                val entry = resourcesArray.opt(i) ?: continue
                when (entry) {
                    is String -> {
                        val resourceName = entry.trim()
                        when {
                            resourceName.equals("stream", ignoreCase = true) -> streamSpecs.add(
                                AddonStreamResourceSpec(
                                    types = topLevelTypes,
                                    idPrefixes = topLevelPrefixes,
                                ),
                            )
                            resourceName.equals("subtitles", ignoreCase = true) -> subtitleSpecs.add(
                                AddonStreamResourceSpec(
                                    types = topLevelTypes,
                                    idPrefixes = topLevelPrefixes,
                                ),
                            )
                        }
                    }

                    is JSONObject -> {
                        val name = (entry.opt("name") as? String)?.trim().orEmpty()
                        val targetList = when {
                            name.equals("stream", ignoreCase = true) -> streamSpecs
                            name.equals("subtitles", ignoreCase = true) -> subtitleSpecs
                            else -> null
                        } ?: continue

                        val resourceTypes = if (entry.has("types") && !entry.isNull("types")) {
                            readStringSet(entry.optJSONArray("types"))
                        } else {
                            topLevelTypes
                        }
                        val resourcePrefixes = if (entry.has("idPrefixes") && !entry.isNull("idPrefixes")) {
                            readStringList(entry.optJSONArray("idPrefixes"))
                        } else {
                            topLevelPrefixes
                        }
                        targetList.add(
                            AddonStreamResourceSpec(
                                types = resourceTypes,
                                idPrefixes = resourcePrefixes,
                            ),
                        )
                    }
                }
            }
            return AddonManifestCapabilities(
                streamResources = streamSpecs,
                subtitleResources = subtitleSpecs,
            )
        }

        private fun readStringSet(array: JSONArray?): Set<String> {
            if (array == null) return emptySet()
            val set = LinkedHashSet<String>()
            for (i in 0 until array.length()) {
                val value = (array.opt(i) as? String)?.trim()?.lowercase(Locale.ROOT)
                if (!value.isNullOrEmpty()) {
                    set.add(value)
                }
            }
            return set
        }

        private fun readStringList(array: JSONArray?): List<String> {
            if (array == null) return emptyList()
            val list = ArrayList<String>()
            for (i in 0 until array.length()) {
                val value = (array.opt(i) as? String)?.trim()
                if (!value.isNullOrEmpty()) {
                    list.add(value)
                }
            }
            return list
        }

        internal fun downloadManifestJson(initialUrl: String): String {
            var currentUrl = initialUrl
            var redirectCount = 0

            while (true) {
                val connection = (URL(currentUrl).openConnection() as? HttpURLConnection)
                    ?: throw IOException("Unsupported protocol")
                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = TIMEOUT_MS
                    connection.readTimeout = TIMEOUT_MS
                    connection.instanceFollowRedirects = false
                    connection.setRequestProperty("Accept", "application/json")
                    connection.setRequestProperty("User-Agent", "CineTV/1.0")

                    val statusCode = connection.responseCode
                    if (statusCode in setOf(301, 302, 303, 307, 308)) {
                        val location = connection.getHeaderField("Location")
                        if (location.isNullOrBlank() || redirectCount >= MAX_REDIRECTS) {
                            throw IOException("HTTP $statusCode")
                        }
                        val resolved = URL(URL(currentUrl), location).toString()
                        if (!StremioAddonValidator.isValidHttpUrl(resolved)) {
                            throw IOException("Invalid redirect protocol")
                        }
                        currentUrl = resolved
                        redirectCount += 1
                        continue
                    }

                    if (statusCode !in 200..299) {
                        throw IOException("HTTP $statusCode")
                    }

                    val declaredLength = connection.contentLengthLong
                    if (declaredLength > MAX_MANIFEST_BYTES.toLong()) {
                        throw IOException("Manifest too large")
                    }

                    return connection.inputStream.use { input ->
                        readUtf8Bounded(input, MAX_MANIFEST_BYTES)
                    }
                } finally {
                    connection.disconnect()
                }
            }
        }

        private fun readUtf8Bounded(inputStream: InputStream, maxBytes: Int): String {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(READ_BUFFER_BYTES)
            var totalBytes = 0
            while (true) {
                val read = inputStream.read(buffer)
                if (read == -1) break
                totalBytes += read
                if (totalBytes > maxBytes) {
                    throw IOException("Manifest exceeds limit")
                }
                output.write(buffer, 0, read)
            }
            return output.toString(StandardCharsets.UTF_8.name())
        }

        private fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(StandardCharsets.UTF_8))
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(String.format(Locale.US, "%02x", b))
            }
            return sb.toString()
        }
    }
}
