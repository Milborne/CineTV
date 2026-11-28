package com.example.data.catalog

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.settings.CacheCleaner
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CatalogCacheAndProviderTest {

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = File(
            System.getProperty("java.io.tmpdir"),
            "cinetv_catalog_cache_test_${System.nanoTime()}",
        ).apply { mkdirs() }
    }

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
    }

    @Test
    fun `enforces 6h TTL for catalog and 24h TTL for meta`() {
        var nowMs = 1_000_000L
        val cache = CatalogCache(
            cacheRootDir = tempRoot,
            clock = { nowMs },
        )

        cache.put(CatalogCacheKind.CATALOG, "cat_key", """{"metas":[]}""")
        cache.put(CatalogCacheKind.META, "meta_key", """{"meta":{"id":"tt1"}}""")

        // At +5h59m both are valid
        nowMs += (6L * 60L * 60L * 1000L) - 1_000L
        assertNotNull(cache.get(CatalogCacheKind.CATALOG, "cat_key"))
        assertNotNull(cache.get(CatalogCacheKind.META, "meta_key"))

        // At +6h01m catalog expires, meta still valid
        nowMs += 2_000L
        assertNull(cache.get(CatalogCacheKind.CATALOG, "cat_key"))
        assertNotNull(cache.get(CatalogCacheKind.META, "meta_key"))

        // Clear memory and confirm disk still serves meta at +20h
        cache.clearMemory()
        nowMs = 1_000_000L + (20L * 60L * 60L * 1000L)
        assertNotNull(cache.get(CatalogCacheKind.META, "meta_key"))

        // At +24h01m meta expires from disk as well
        nowMs = 1_000_000L + (24L * 60L * 60L * 1000L) + 1_000L
        assertNull(cache.get(CatalogCacheKind.META, "meta_key"))
    }

    @Test
    fun `evicts oldest disk files first when disk size cap is exceeded`() {
        var nowMs = 10_000L
        val cache = CatalogCache(
            cacheRootDir = tempRoot,
            maxDiskBytes = 120L,
            maxMemoryCatalogEntries = 1,
            clock = { nowMs },
        )

        val payload50 = "x".repeat(50)
        cache.put(CatalogCacheKind.CATALOG, "oldest", payload50)
        nowMs += 5_000L
        cache.put(CatalogCacheKind.CATALOG, "middle", payload50)
        nowMs += 5_000L
        cache.put(CatalogCacheKind.CATALOG, "newest", payload50)

        // Total written = 150 bytes > 120 byte cap -> oldest must be evicted
        assertTrue(cache.currentDiskBytes() <= 120L)
        cache.clearMemory()

        assertNull(cache.get(CatalogCacheKind.CATALOG, "oldest"))
        assertEquals(payload50, cache.get(CatalogCacheKind.CATALOG, "middle"))
        assertEquals(payload50, cache.get(CatalogCacheKind.CATALOG, "newest"))
    }

    @Test
    fun `CacheCleaner clears both disk and active in-memory catalog caches`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = CatalogCache(cacheRootDir = context.cacheDir)
        cache.put(CatalogCacheKind.CATALOG, "test_clear_key", """{"metas":[]}""")
        assertNotNull(cache.get(CatalogCacheKind.CATALOG, "test_clear_key"))

        val result = CacheCleaner.clearAppCache(context, ioDispatcher = Dispatchers.Unconfined)
        assertTrue(result.deletedFiles >= 1)
        assertNull(cache.get(CatalogCacheKind.CATALOG, "test_clear_key"))
    }

    @Test
    fun `provider caches manifest genres for 24h and falls back when manifest fails`() = runTest {
        var nowMs = 1_000_000L
        val cache = CatalogCache(cacheRootDir = tempRoot, clock = { nowMs })
        var fetchCalls = 0

        val provider = CinemetaCatalogProvider(
            cache = cache,
            ioDispatcher = Dispatchers.Unconfined,
            httpFetcher = {
                fetchCalls += 1
                CinemetaCatalogProvider.HttpFetchResult.Success(
                    """
                    {
                      "catalogs": [
                        {
                          "type": "movie",
                          "id": "top",
                          "extra": [{"name": "genre", "options": ["Action", "Horror"]}]
                        }
                      ]
                    }
                    """.trimIndent(),
                )
            },
        )

        val first = provider.getGenres(CatalogMediaType.MOVIE)
        val second = provider.getGenres(CatalogMediaType.MOVIE)
        assertEquals(1, fetchCalls)
        assertEquals(
            listOf(CatalogGenre("Action", "Acción"), CatalogGenre("Horror", "Terror")),
            first,
        )
        assertEquals(first, second)

        // When manifest fails, falls back gracefully to hardcoded Spanish-mapped list
        val failingProvider = CinemetaCatalogProvider(
            cache = CatalogCache(cacheRootDir = File(tempRoot, "fail_cache")),
            ioDispatcher = Dispatchers.Unconfined,
            httpFetcher = {
                CinemetaCatalogProvider.HttpFetchResult.Error(
                    CatalogErrorType.NO_NETWORK,
                    CinemetaCatalogProvider.MSG_NO_NETWORK,
                )
            },
        )
        val fallback = failingProvider.getGenres(CatalogMediaType.MOVIE)
        assertTrue(fallback.isNotEmpty())
        assertTrue(fallback.any { it.slug == "Action" && it.displayName == "Acción" })
    }
}
