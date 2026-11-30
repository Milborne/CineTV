package com.example.data.streams

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.catalog.CatalogMediaType
import com.example.data.local.AppDatabase
import com.example.data.local.entity.Addon
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AddonManifestAndRepositoryTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var database: AppDatabase
    private lateinit var tempCacheDir: File

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        tempCacheDir = File(context.cacheDir, "test_streams_${UUID.randomUUID()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        database.close()
        tempCacheDir.deleteRecursively()
    }

    @Test
    fun `manifest parser handles string and object stream resources plus idPrefixes`() {
        val stringResourceManifest = """
            {
              "id": "org.example.string",
              "name": "StringAddon",
              "version": "1.0.0",
              "resources": ["catalog", "stream"],
              "types": ["movie", "series"],
              "idPrefixes": ["tt"]
            }
        """.trimIndent()
        val stringCaps = AddonManifestCache.parseManifestCapabilities(stringResourceManifest)
        assertNotNull(stringCaps)
        assertTrue(stringCaps!!.supportsStream(CatalogMediaType.MOVIE, "tt0133093"))
        assertTrue(stringCaps.supportsStream(CatalogMediaType.SERIES, "tt0903747:1:1"))
        assertFalse(stringCaps.supportsStream(CatalogMediaType.MOVIE, "kitsu:1234"))

        val objectResourceManifest = """
            {
              "id": "org.example.object",
              "name": "ObjectAddon",
              "version": "1.0.0",
              "resources": [
                { "name": "catalog", "types": ["movie"] },
                { "name": "stream", "types": ["movie"], "idPrefixes": ["tt"] }
              ],
              "types": ["movie", "series"]
            }
        """.trimIndent()
        val objectCaps = AddonManifestCache.parseManifestCapabilities(objectResourceManifest)
        assertNotNull(objectCaps)
        assertTrue(objectCaps!!.supportsStream(CatalogMediaType.MOVIE, "tt0133093"))
        assertFalse(objectCaps.supportsStream(CatalogMediaType.SERIES, "tt0903747:1:1"))

        val catalogOnlyManifest = """
            {
              "id": "org.example.catalog",
              "name": "CatalogOnly",
              "version": "1.0.0",
              "resources": ["catalog", "meta"],
              "types": ["movie", "series"]
            }
        """.trimIndent()
        val catalogOnlyCaps = AddonManifestCache.parseManifestCapabilities(catalogOnlyManifest)
        assertNotNull(catalogOnlyCaps)
        assertFalse(catalogOnlyCaps!!.supportsStream(CatalogMediaType.MOVIE, "tt0133093"))
    }

    @Test
    fun `manifest cache serves from memory and disk within 24h and refreshes after expiry`() = runTest(testDispatcher) {
        var nowMs = 1_700_000_000_000L
        var networkCalls = 0
        val manifestJson = """
            {"id":"a","name":"A","version":"1.0","resources":["stream"],"types":["movie"],"idPrefixes":["tt"]}
        """.trimIndent()

        val cache = AddonManifestCache(
            cacheRootDir = tempCacheDir,
            ioDispatcher = testDispatcher,
            clock = { nowMs },
            fetcher = {
                networkCalls += 1
                manifestJson
            },
        )

        val url = "https://addon.example.com/manifest.json"
        assertNotNull(cache.getCapabilities(url))
        assertEquals(1, networkCalls)

        // Hit de memoria
        assertNotNull(cache.getCapabilities(url))
        assertEquals(1, networkCalls)

        // Limpiar memoria -> hit en disco dentro de 24 h
        cache.clearMemory()
        nowMs += 12L * 60L * 60L * 1000L
        assertNotNull(cache.getCapabilities(url))
        assertEquals(1, networkCalls)

        // Expirado (> 24 h) -> vuelve a consultar red
        cache.clearMemory()
        nowMs += 13L * 60L * 60L * 1000L
        assertNotNull(cache.getCapabilities(url))
        assertEquals(2, networkCalls)
    }

    @Test
    fun `repository queries eligible addons in parallel isolates failures and caches 10 minutes in memory`() = runTest(testDispatcher) {
        val dao = database.addonDao()
        dao.insert(
            Addon(
                url = "https://good.example.com/manifest.json",
                baseUrl = "https://good.example.com",
                name = "GoodAddon",
                version = "1.0.0",
                enabled = true,
            ),
        )
        dao.insert(
            Addon(
                url = "https://bad.example.com/manifest.json",
                baseUrl = "https://bad.example.com",
                name = "BadAddon",
                version = "1.0.0",
                enabled = true,
            ),
        )
        dao.insert(
            Addon(
                url = "https://disabled.example.com/manifest.json",
                baseUrl = "https://disabled.example.com",
                name = "DisabledAddon",
                version = "1.0.0",
                enabled = false,
            ),
        )
        dao.insert(
            Addon(
                url = "https://catalogonly.example.com/manifest.json",
                baseUrl = "https://catalogonly.example.com",
                name = "CatalogOnlyAddon",
                version = "1.0.0",
                enabled = true,
            ),
        )

        var nowMs = 1_700_000_000_000L
        val manifestCache = AddonManifestCache(
            cacheRootDir = tempCacheDir,
            ioDispatcher = testDispatcher,
            clock = { nowMs },
            fetcher = { manifestUrl ->
                if (manifestUrl.contains("catalogonly")) {
                    """{"id":"c","name":"CatalogOnly","version":"1","resources":["catalog"],"types":["movie"]}"""
                } else {
                    """{"id":"s","name":"Stream","version":"1","resources":["stream"],"types":["movie"],"idPrefixes":["tt"]}"""
                }
            },
        )

        var streamCalls = 0
        val streamClient = StremioStreamClient(
            ioDispatcher = testDispatcher,
            rawDownloader = { requestUrl ->
                streamCalls += 1
                if (requestUrl.contains("bad.example.com")) {
                    throw IOException("Simulated addon outage")
                }
                """
                {
                  "streams": [
                    { "name": "GoodAddon\n1080p", "title": "Movie.1080p.mkv", "url": "https://cdn.good.example.com/video.mkv" }
                  ]
                }
                """.trimIndent()
            },
        )

        val repo = StreamRepository(
            addonDao = dao,
            manifestCache = manifestCache,
            streamClient = streamClient,
            ioDispatcher = testDispatcher,
            clock = { nowMs },
        )

        val target = StreamTarget(
            mediaType = CatalogMediaType.MOVIE,
            imdbId = "tt0133093",
            title = "The Matrix",
        )

        val emissions = repo.resolveStreams(target).toList()
        assertTrue("Debe emitir estados progresivos", emissions.size >= 2)
        val finalState = emissions.last()
        assertFalse(finalState.isLoading)
        assertTrue(finalState.hasEnabledAddons)
        assertTrue(finalState.hasEligibleStreamAddons)
        assertEquals(2, finalState.addonStatuses.size)
        assertEquals(1, finalState.sources.size)
        assertEquals("GoodAddon", finalState.sources.first().addonName)

        val badStatus = finalState.addonStatuses.first { it.addonName == "BadAddon" }
        val goodStatus = finalState.addonStatuses.first { it.addonName == "GoodAddon" }
        assertEquals(AddonQueryState.Error(AddonErrorReason.NETWORK), badStatus.state)
        assertEquals(AddonQueryState.Success(1), goodStatus.state)
        assertEquals(2, streamCalls)

        // Segunda llamada dentro de 10 minutos debe salir del caché en memoria sin tocar red
        nowMs += 5L * 60L * 1000L
        val cachedEmissions = repo.resolveStreams(target).toList()
        assertEquals(1, cachedEmissions.size)
        assertEquals(1, cachedEmissions.first().sources.size)
        assertEquals(2, streamCalls)

        // Después de 10 minutos expira y vuelve a consultar
        nowMs += 6L * 60L * 1000L
        repo.resolveStreams(target).toList()
        assertEquals(4, streamCalls)
    }

    @Test
    fun `repository respects excludedAddonIds and classifies timeout and HTTP error reasons`() = runTest(testDispatcher) {
        val dao = database.addonDao()
        val id1 = dao.insert(
            Addon(
                url = "https://comet.example.com/manifest.json",
                baseUrl = "https://comet.example.com",
                name = "Comet",
                version = "1.0.0",
                enabled = true,
            ),
        )
        val id2 = dao.insert(
            Addon(
                url = "https://torrentio.example.com/manifest.json",
                baseUrl = "https://torrentio.example.com",
                name = "Torrentio",
                version = "1.0.0",
                enabled = true,
            ),
        )
        val id3 = dao.insert(
            Addon(
                url = "https://timeout.example.com/manifest.json",
                baseUrl = "https://timeout.example.com",
                name = "SlowAddon",
                version = "1.0.0",
                enabled = true,
            ),
        )

        val manifestCache = AddonManifestCache(
            cacheRootDir = tempCacheDir,
            ioDispatcher = testDispatcher,
            fetcher = {
                """{"id":"s","name":"Stream","version":"1","resources":["stream"],"types":["movie"],"idPrefixes":["tt"]}"""
            },
        )

        val queriedUrls = mutableListOf<String>()
        val streamClient = StremioStreamClient(
            ioDispatcher = testDispatcher,
            rawDownloader = { requestUrl ->
                queriedUrls.add(requestUrl)
                when {
                    requestUrl.contains("torrentio.example.com") -> throw IOException("HTTP 502")
                    requestUrl.contains("timeout.example.com") -> throw java.net.SocketTimeoutException("Read timed out")
                    else -> """{"streams":[{"name":"Comet\n1080p","title":"Film.1080p.ESP.mkv","url":"https://cdn.comet.example.com/1.mkv"}]}"""
                }
            },
        )

        val repo = StreamRepository(
            addonDao = dao,
            manifestCache = manifestCache,
            streamClient = streamClient,
            ioDispatcher = testDispatcher,
        )

        val target = StreamTarget(
            mediaType = CatalogMediaType.MOVIE,
            imdbId = "tt0133093",
            title = "The Matrix",
        )

        // Excluir id3: solo se deben consultar Comet (id1) y Torrentio (id2)
        val stateWithExclusion = repo.resolveStreams(target, excludedAddonIds = setOf(id3)).toList().last()
        assertFalse(stateWithExclusion.allAddonsExcluded)
        assertEquals(2, stateWithExclusion.addonStatuses.size)
        assertFalse(queriedUrls.any { it.contains("timeout.example.com") })
        assertEquals(
            AddonQueryState.Error(AddonErrorReason.HTTP_ERROR, httpCode = 502),
            stateWithExclusion.addonStatuses.first { it.addonId == id2 }.state,
        )
        assertEquals(id1, stateWithExclusion.sources.first().addonId)

        // Incluir id3 y verificar razón TIMEOUT
        val stateWithTimeout = repo.resolveStreams(target, forceRefresh = true, excludedAddonIds = setOf(id2)).toList().last()
        assertEquals(
            AddonQueryState.Error(AddonErrorReason.TIMEOUT),
            stateWithTimeout.addonStatuses.first { it.addonId == id3 }.state,
        )

        // Excluir todos los addons activos -> allAddonsExcluded = true
        val stateAllExcluded = repo.resolveStreams(target, excludedAddonIds = setOf(id1, id2, id3)).toList().last()
        assertTrue(stateAllExcluded.allAddonsExcluded)
        assertTrue(stateAllExcluded.sources.isEmpty())
    }
}
