package com.example.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.addons.ManifestFetchResult
import com.example.data.addons.ParsedAddonManifest
import com.example.data.local.AppDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SourcesManagementTest {

    private lateinit var database: AppDatabase
    private var fetchCallCount: Int = 0
    private lateinit var repository: SourcesRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(
            context = context,
            klass = AppDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()
        fetchCallCount = 0
        repository = SourcesRepository(
            addonDao = database.addonDao(),
            iptvListDao = database.iptvListDao(),
            manifestFetcher = { _ ->
                fetchCallCount += 1
                ManifestFetchResult.Success(
                    ParsedAddonManifest(
                        id = "org.cinetv.sample",
                        name = "Cinemeta",
                        version = "3.0.1",
                        resourceCount = 3,
                    ),
                )
            },
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `prevents duplicate addons across stremio and https equivalents and persists toggle`() = runTest {
        val first = repository.addAddonFromUrl("stremio://v3-cinemeta.strem.io/cfg=1/manifest.json")
        assertTrue(first is AddAddonOutcome.Added)
        val saved = (first as AddAddonOutcome.Added).addon
        assertEquals("https://v3-cinemeta.strem.io/cfg=1/manifest.json", saved.url)
        assertEquals("https://v3-cinemeta.strem.io/cfg=1", saved.baseUrl)
        assertTrue(saved.enabled)
        assertEquals(1, fetchCallCount)

        // Intentar agregar exactamente el mismo addon con https:// o sin /manifest.json debe bloquearse sin volver a descargar.
        val dup1 = repository.addAddonFromUrl("https://v3-cinemeta.strem.io/cfg=1/manifest.json")
        assertTrue(dup1 is AddAddonOutcome.Error)
        assertEquals(1, fetchCallCount)

        val dup2 = repository.addAddonFromUrl("https://v3-cinemeta.strem.io/cfg=1")
        assertTrue(dup2 is AddAddonOutcome.Error)
        assertEquals(1, fetchCallCount)
        assertEquals(1, repository.observeAddonCount().first())

        // Persistir interruptor activar/desactivar
        repository.setAddonEnabled(saved.id, false)
        val updatedList = repository.observeAddons().first()
        assertEquals(1, updatedList.size)
        assertFalse(updatedList.first().enabled)

        // Eliminar addon
        repository.deleteAddon(updatedList.first())
        assertEquals(0, repository.observeAddonCount().first())
    }

    @Test
    fun `validates and performs add edit and delete for IPTV lists`() = runTest {
        val emptyName = repository.saveIptvList("   ", "https://example.com/list.m3u")
        assertTrue(emptyName is SaveIptvOutcome.Error)

        val badUrl = repository.saveIptvList("Mi Lista", "ftp://example.com/list.m3u")
        assertTrue(badUrl is SaveIptvOutcome.Error)

        val added = repository.saveIptvList("Canales HD", "https://example.com/hd.m3u")
        assertTrue(added is SaveIptvOutcome.Saved)
        val savedItem = (added as SaveIptvOutcome.Saved).iptvList
        assertFalse(added.wasEdit)
        assertEquals(1, repository.observeIptvListCount().first())

        // Editar reutilizando el mismo registro
        val edited = repository.saveIptvList(
            nameInput = "Canales HD España",
            urlInput = "http://192.168.1.20/spain.m3u",
            editingId = savedItem.id,
        )
        assertTrue(edited is SaveIptvOutcome.Saved)
        assertTrue((edited as SaveIptvOutcome.Saved).wasEdit)

        val allAfterEdit = repository.observeIptvLists().first()
        assertEquals(1, allAfterEdit.size)
        assertEquals("Canales HD España", allAfterEdit.first().name)
        assertEquals("http://192.168.1.20/spain.m3u", allAfterEdit.first().url)

        // Eliminar lista
        repository.deleteIptvList(allAfterEdit.first())
        assertEquals(0, repository.observeIptvListCount().first())
    }
}
