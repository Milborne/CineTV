package com.example.data.subtitles

import com.example.data.catalog.CatalogMediaType
import com.example.data.local.dao.AddonDao
import com.example.data.local.entity.Addon
import com.example.data.streams.AddonManifestCache
import com.example.ui.player.LanguageNormalizer
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Consulta subtítulos externos bajo demanda contra addons Stremio habilitados que declaren
 * el recurso `"subtitles"` en su manifiesto.
 *
 * - Nunca se ejecuta al iniciar la reproducción; solo cuando el usuario abre "Buscar en addons".
 * - Caché únicamente en memoria por ID de contenido con TTL de 10 minutos (máx. 12 títulos).
 * - Tope de ~40 subtítulos ordenando primero el idioma preferido del usuario.
 */
class SubtitlesRepository(
    private val addonDao: AddonDao,
    private val manifestCache: AddonManifestCache,
    private val subtitlesClient: StremioSubtitlesClient = StremioSubtitlesClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val perAddonTimeoutMs: Long = PER_ADDON_TIMEOUT_MS,
    private val cacheTtlMs: Long = MEMORY_CACHE_TTL_MS,
) {
    private data class CachedSubtitles(
        val items: List<StremioSubtitleItem>,
        val savedAtMs: Long,
    )

    private val cacheLock = Any()
    private val memoryCache = object : LinkedHashMap<String, CachedSubtitles>(
        MAX_CACHED_TARGETS + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedSubtitles>?): Boolean {
            return size > MAX_CACHED_TARGETS
        }
    }

    init {
        registerInstance(this)
    }

    suspend fun searchSubtitles(
        mediaType: CatalogMediaType,
        stremioId: String,
        preferredLanguageIso: String?,
        forceRefresh: Boolean = false,
    ): SubtitleAddonSearchState = withContext(ioDispatcher) {
        val cleanId = stremioId.trim()
        if (cleanId.isEmpty()) {
            return@withContext SubtitleAddonSearchState.UnavailableForStream
        }

        val enabledAddons = addonDao.observeAll().first().filter { it.enabled }
        if (enabledAddons.isEmpty()) {
            return@withContext SubtitleAddonSearchState.NoEligibleAddons
        }

        val concurrencyGate = Semaphore(MAX_CONCURRENT_REQUESTS)
        val eligibleAddons: List<Addon> = supervisorScope {
            enabledAddons.map { addon ->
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
                        if (capabilities != null && capabilities.supportsSubtitles(mediaType, cleanId)) {
                            addon
                        } else {
                            null
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }

        if (eligibleAddons.isEmpty()) {
            return@withContext SubtitleAddonSearchState.NoEligibleAddons
        }

        val cacheKey = buildCacheKey(mediaType, cleanId, eligibleAddons)
        if (!forceRefresh) {
            getCached(cacheKey)?.let { cachedItems ->
                return@withContext buildSuccessOrEmptyState(cachedItems, preferredLanguageIso)
            }
        }

        val responses = supervisorScope {
            eligibleAddons.map { addon ->
                async {
                    concurrencyGate.withPermit {
                        runCatching {
                            withTimeout(perAddonTimeoutMs) {
                                subtitlesClient.fetchSubtitles(
                                    addonBaseUrl = addon.baseUrl,
                                    addonName = addon.name,
                                    addonId = addon.id,
                                    mediaType = mediaType,
                                    stremioId = cleanId,
                                )
                            }
                        }
                    }
                }
            }.awaitAll()
        }

        val succeededCount = responses.count { it.isSuccess }
        if (succeededCount == 0) {
            return@withContext SubtitleAddonSearchState.Error
        }

        val deduplicated = deduplicateSubtitles(responses.flatMap { it.getOrNull().orEmpty() })
        putCached(cacheKey, deduplicated)
        buildSuccessOrEmptyState(deduplicated, preferredLanguageIso)
    }

    fun clearMemoryCache() {
        synchronized(cacheLock) {
            memoryCache.clear()
        }
    }

    private fun buildSuccessOrEmptyState(
        rawItems: List<StremioSubtitleItem>,
        preferredLanguageIso: String?,
    ): SubtitleAddonSearchState {
        if (rawItems.isEmpty()) {
            return SubtitleAddonSearchState.Empty
        }
        val preferredBase = LanguageNormalizer.normalizeCode(preferredLanguageIso)
            ?.takeIf { it.isNotEmpty() }

        val sorted = rawItems.sortedWith(
            compareByDescending<StremioSubtitleItem> { item ->
                preferredBase != null &&
                    LanguageNormalizer.areCompatible(item.normalizedLanguage ?: item.rawLang, preferredBase)
            }
                .thenByDescending { item ->
                    preferredBase != null &&
                        item.normalizedLanguage?.equals(preferredBase, ignoreCase = true) == true
                }
                .thenBy { it.languageLabel.lowercase() }
                .thenBy { it.addonName.lowercase() }
                .thenBy { it.id },
        )

        val wasTruncated = sorted.size > MAX_TOTAL_SUBTITLES
        val capped = sorted.take(MAX_TOTAL_SUBTITLES)

        val groupedMap = LinkedHashMap<String, MutableList<StremioSubtitleItem>>()
        for (item in capped) {
            val groupKey = item.normalizedLanguage
                ?: item.languageLabel.lowercase()
            groupedMap.getOrPut(groupKey) { ArrayList() }.add(item)
        }

        val groups = groupedMap.entries.map { (key, items) ->
            val first = items.first()
            val isPref = preferredBase != null &&
                LanguageNormalizer.areCompatible(first.normalizedLanguage ?: first.rawLang, preferredBase)
            SubtitleLanguageGroup(
                languageKey = key,
                languageLabel = first.languageLabel,
                isPreferred = isPref,
                items = items.toList(),
            )
        }

        return SubtitleAddonSearchState.Success(
            groups = groups,
            totalCount = capped.size,
            wasTruncatedToCap = wasTruncated,
        )
    }

    private fun deduplicateSubtitles(items: List<StremioSubtitleItem>): List<StremioSubtitleItem> {
        if (items.isEmpty()) return emptyList()
        val seenUrls = HashSet<String>(items.size)
        val result = ArrayList<StremioSubtitleItem>(items.size)
        for (item in items) {
            if (seenUrls.add(item.url)) {
                result.add(item)
            }
        }
        return result
    }

    private fun getCached(key: String): List<StremioSubtitleItem>? {
        val now = clock()
        synchronized(cacheLock) {
            val entry = memoryCache[key] ?: return null
            if (now - entry.savedAtMs <= cacheTtlMs) {
                return entry.items
            }
            memoryCache.remove(key)
            return null
        }
    }

    private fun putCached(key: String, items: List<StremioSubtitleItem>) {
        synchronized(cacheLock) {
            memoryCache[key] = CachedSubtitles(items = items, savedAtMs = clock())
        }
    }

    private fun buildCacheKey(
        mediaType: CatalogMediaType,
        stremioId: String,
        eligibleAddons: List<Addon>,
    ): String {
        val addonSignature = eligibleAddons
            .map { "${it.id}:${it.version}" }
            .sorted()
            .joinToString(",")
        return "${mediaType.apiValue}:$stremioId|$addonSignature"
    }

    companion object {
        const val MAX_CONCURRENT_REQUESTS: Int = 4
        const val PER_ADDON_TIMEOUT_MS: Long = 10_000L
        const val MEMORY_CACHE_TTL_MS: Long = 10L * 60L * 1000L // 10 minutos
        const val MAX_TOTAL_SUBTITLES: Int = 40
        private const val MAX_CACHED_TARGETS: Int = 12

        private val activeInstances =
            Collections.synchronizedMap(WeakHashMap<SubtitlesRepository, Boolean>())

        private fun registerInstance(repo: SubtitlesRepository) {
            activeInstances[repo] = true
        }

        fun clearAllActiveMemoryCaches() {
            val snapshot = synchronized(activeInstances) { activeInstances.keys.toList() }
            snapshot.forEach { it.clearMemoryCache() }
        }
    }
}
