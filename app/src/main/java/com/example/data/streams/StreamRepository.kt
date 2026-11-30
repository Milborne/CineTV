package com.example.data.streams

import com.example.data.local.dao.AddonDao
import com.example.data.local.entity.Addon
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Resuelve fuentes de streaming en paralelo contra los addons Stremio habilitados en Room.
 *
 * - Máximo 4 consultas concurrentes sobre `Dispatchers.IO`, con timeout de 10 s cada una.
 * - Emite resultados progresivamente conforme responde cada addon; si uno falla, los demás continúan.
 * - Mantiene los resultados ÚNICAMENTE en memoria con TTL de 10 minutos (nunca persiste en Room ni disco).
 * - Tope estricto de ~200 fuentes acumuladas para cuidar 1 GB de RAM.
 */
class StreamRepository(
    private val addonDao: AddonDao,
    private val manifestCache: AddonManifestCache,
    private val streamClient: StremioStreamClient = StremioStreamClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val perAddonTimeoutMs: Long = PER_ADDON_TIMEOUT_MS,
    private val cacheTtlMs: Long = MEMORY_CACHE_TTL_MS,
) {
    private data class CachedResolution(
        val state: StreamResolutionState,
        val savedAtMs: Long,
    )

    private val cacheLock = Any()
    private val memoryCache = object : LinkedHashMap<String, CachedResolution>(
        MAX_CACHED_TARGETS + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedResolution>?): Boolean {
            return size > MAX_CACHED_TARGETS
        }
    }

    init {
        registerInstance(this)
    }

    fun observeEnabledAddons(): Flow<List<Addon>> =
        addonDao.observeAll().map { addons -> addons.filter { it.enabled } }

    fun resolveStreams(
        target: StreamTarget,
        forceRefresh: Boolean = false,
        excludedAddonIds: Set<Long> = emptySet(),
    ): Flow<StreamResolutionState> = channelFlow {
        val enabledAddons = withContext(ioDispatcher) {
            addonDao.observeAll().first().filter { it.enabled }
        }

        if (enabledAddons.isEmpty()) {
            send(
                StreamResolutionState(
                    hasEnabledAddons = false,
                    hasEligibleStreamAddons = false,
                    allAddonsExcluded = false,
                    addonStatuses = emptyList(),
                    sources = emptyList(),
                    isLoading = false,
                ),
            )
            return@channelFlow
        }

        val selectedAddons = enabledAddons.filter { it.id !in excludedAddonIds }
        if (selectedAddons.isEmpty()) {
            send(
                StreamResolutionState(
                    hasEnabledAddons = true,
                    hasEligibleStreamAddons = true,
                    allAddonsExcluded = true,
                    addonStatuses = emptyList(),
                    sources = emptyList(),
                    isLoading = false,
                ),
            )
            return@channelFlow
        }

        val cacheKey = buildCacheKey(target, selectedAddons)
        if (!forceRefresh) {
            getCached(cacheKey)?.let { cached ->
                send(cached)
                return@channelFlow
            }
        }

        val stremioId = target.stremioStreamId()
        val concurrencyGate = Semaphore(MAX_CONCURRENT_REQUESTS)

        // Paso 1: Filtrar addons seleccionados según su manifest.json (caché 24 h en disco/memoria).
        val eligibleAddons: List<Addon> = withContext(ioDispatcher) {
            supervisorScope {
                selectedAddons.map { addon ->
                    async {
                        concurrencyGate.withPermit {
                            val capabilities = runCatching {
                                withTimeout(perAddonTimeoutMs) {
                                    manifestCache.getCapabilities(
                                        manifestUrl = addon.url,
                                        forceRefresh = false,
                                    )
                                }
                            }.getOrNull()
                            if (capabilities != null && capabilities.supportsStream(target.mediaType, stremioId)) {
                                addon
                            } else {
                                null
                            }
                        }
                    }
                }.awaitAll().filterNotNull()
            }
        }

        if (eligibleAddons.isEmpty()) {
            send(
                StreamResolutionState(
                    hasEnabledAddons = true,
                    hasEligibleStreamAddons = false,
                    addonStatuses = emptyList(),
                    sources = emptyList(),
                    isLoading = false,
                ),
            )
            return@channelFlow
        }

        val statusByAddonId = LinkedHashMap<Long, AddonQueryStatus>(eligibleAddons.size).apply {
            for (addon in eligibleAddons) {
                put(
                    addon.id,
                    AddonQueryStatus(
                        addonId = addon.id,
                        addonName = addon.name,
                        state = AddonQueryState.Loading,
                    ),
                )
            }
        }
        val mergedSources = ArrayList<StreamSource>()
        val stateMutex = Mutex()
        var succeededAddonCount = 0

        send(
            StreamResolutionState(
                hasEnabledAddons = true,
                hasEligibleStreamAddons = true,
                addonStatuses = statusByAddonId.values.toList(),
                sources = emptyList(),
                isLoading = true,
            ),
        )

        // Paso 2: Consultar streams en paralelo (máx. 4 simultáneos), emitiendo resultados conforme llegan.
        withContext(ioDispatcher) {
            supervisorScope {
                for (addon in eligibleAddons) {
                    launch {
                        val addonResult = concurrencyGate.withPermit {
                            runCatching {
                                withTimeout(perAddonTimeoutMs) {
                                    streamClient.fetchStreams(
                                        addonBaseUrl = addon.baseUrl,
                                        addonName = addon.name,
                                        addonKey = addon.id.toString(),
                                        mediaType = target.mediaType,
                                        stremioId = stremioId,
                                        addonId = addon.id,
                                    )
                                }
                            }
                        }

                        val snapshotToEmit = stateMutex.withLock {
                            if (addonResult.isSuccess) {
                                succeededAddonCount += 1
                                val fetched = addonResult.getOrNull().orEmpty()
                                val remainingCapacity =
                                    (StreamSourceParser.MAX_TOTAL_STREAMS - mergedSources.size).coerceAtLeast(0)
                                val accepted = if (remainingCapacity > 0) {
                                    fetched.take(remainingCapacity)
                                } else {
                                    emptyList()
                                }
                                if (accepted.isNotEmpty()) {
                                    mergedSources.addAll(accepted)
                                }
                                statusByAddonId[addon.id] = AddonQueryStatus(
                                    addonId = addon.id,
                                    addonName = addon.name,
                                    state = if (fetched.isEmpty()) {
                                        AddonQueryState.Empty
                                    } else {
                                        AddonQueryState.Success(fetched.size)
                                    },
                                )
                            } else {
                                statusByAddonId[addon.id] = AddonQueryStatus(
                                    addonId = addon.id,
                                    addonName = addon.name,
                                    state = classifyAddonError(addonResult.exceptionOrNull()),
                                )
                            }

                            val stillLoading = statusByAddonId.values.any { it.state is AddonQueryState.Loading }
                            StreamResolutionState(
                                hasEnabledAddons = true,
                                hasEligibleStreamAddons = true,
                                addonStatuses = statusByAddonId.values.toList(),
                                sources = mergedSources.toList(),
                                isLoading = stillLoading,
                            )
                        }

                        send(snapshotToEmit)
                    }
                }
            }
        }

        val finalState = stateMutex.withLock {
            StreamResolutionState(
                hasEnabledAddons = true,
                hasEligibleStreamAddons = true,
                addonStatuses = statusByAddonId.values.toList(),
                sources = mergedSources.toList(),
                isLoading = false,
            )
        }
        // Guardar en caché solo en memoria (TTL 10 min) si al menos un addon respondió correctamente.
        if (succeededAddonCount > 0) {
            putCached(cacheKey, finalState)
        }
        send(finalState)
    }

    fun clearMemoryCache() {
        synchronized(cacheLock) {
            memoryCache.clear()
        }
    }

    private fun getCached(key: String): StreamResolutionState? {
        val now = clock()
        synchronized(cacheLock) {
            val entry = memoryCache[key] ?: return null
            if (now - entry.savedAtMs <= cacheTtlMs) {
                return entry.state
            }
            memoryCache.remove(key)
            return null
        }
    }

    private fun putCached(key: String, state: StreamResolutionState) {
        synchronized(cacheLock) {
            memoryCache[key] = CachedResolution(state = state, savedAtMs = clock())
        }
    }

    private fun buildCacheKey(target: StreamTarget, selectedAddons: List<Addon>): String {
        val addonSignature = selectedAddons
            .map { "${it.id}:${it.version}" }
            .sorted()
            .joinToString(",")
        return "${target.cacheKey()}|$addonSignature"
    }

    internal fun classifyAddonError(throwable: Throwable?): AddonQueryState.Error {
        if (throwable == null) return AddonQueryState.Error(AddonErrorReason.GENERIC)
        if (throwable is TimeoutCancellationException || throwable is SocketTimeoutException) {
            return AddonQueryState.Error(AddonErrorReason.TIMEOUT)
        }
        val msg = throwable.message.orEmpty()
        val httpMatch = REGEX_HTTP_CODE.find(msg)
        if (httpMatch != null) {
            val code = httpMatch.groupValues.getOrNull(1)?.toIntOrNull()
            return AddonQueryState.Error(AddonErrorReason.HTTP_ERROR, httpCode = code)
        }
        if (throwable is IOException) {
            return AddonQueryState.Error(AddonErrorReason.NETWORK)
        }
        return AddonQueryState.Error(AddonErrorReason.GENERIC)
    }

    companion object {
        private val REGEX_HTTP_CODE = Regex("""(?i)\bHTTP\s+(\d{3})\b""")
        const val MAX_CONCURRENT_REQUESTS: Int = 4
        const val PER_ADDON_TIMEOUT_MS: Long = 10_000L
        const val MEMORY_CACHE_TTL_MS: Long = 10L * 60L * 1000L // 10 minutos
        private const val MAX_CACHED_TARGETS: Int = 12

        private val activeInstances =
            Collections.synchronizedMap(WeakHashMap<StreamRepository, Boolean>())

        private fun registerInstance(repo: StreamRepository) {
            activeInstances[repo] = true
        }

        fun clearAllActiveMemoryCaches() {
            val snapshot = synchronized(activeInstances) { activeInstances.keys.toList() }
            snapshot.forEach { it.clearMemoryCache() }
        }
    }
}
