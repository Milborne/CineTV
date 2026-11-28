package com.example.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.Channel
import com.example.data.local.entity.IptvList
import java.io.BufferedReader
import java.io.IOException
import java.io.Reader
import java.io.StringReader
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiveTvRepositoryTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(
            context = context,
            klass = AppDatabase::class.java,
        )
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `atomic refresh rolls back cleanly when stream fails mid-download preserving previous channels`() = runTest {
        val listId = database.iptvListDao().insert(
            IptvList(name = "Mi IPTV", url = "https://example.com/list.m3u"),
        )
        val iptvList = IptvList(id = listId, name = "Mi IPTV", url = "https://example.com/list.m3u")

        // Sembrar canales previos válidos
        database.channelDao().insertBatch(
            listOf(
                Channel(
                    listId = listId,
                    name = "Canal Previo 1",
                    groupTitle = "Original",
                    streamUrl = "https://example.com/old1.m3u8",
                    position = 0,
                ),
                Channel(
                    listId = listId,
                    name = "Canal Previo 2",
                    groupTitle = "Original",
                    streamUrl = "https://example.com/old2.m3u8",
                    position = 1,
                ),
            ),
        )

        // Simular un stream que entrega 600 canales (más de 1 lote de 500) y luego falla por red.
        val failingRepository = LiveTvRepository(
            database = database,
            ioDispatcher = testDispatcher,
            streamOpener = { _, block ->
                val failingReader = BufferedReader(FailingAfterEntriesReader(entriesBeforeFailure = 600))
                block(failingReader)
            },
        )

        val result = failingRepository.refreshList(iptvList = iptvList, batchSize = 500)
        assertTrue(result is M3uRefreshResult.Error)

        // La transacción debió revertirse por completo: los 2 canales previos deben seguir intactos.
        val categories = database.channelDao().observeCategories(listId).first()
        assertEquals(1, categories.size)
        assertEquals("Original", categories.first().groupTitle)
        assertEquals(2, categories.first().channelCount)

        val channels = database.channelDao().observeChannelsByCategory(listId, "Original").first()
        assertEquals(listOf("Canal Previo 1", "Canal Previo 2"), channels.map { it.name })
    }

    @Test
    fun `refresh replaces channels atomically and adjacent zapping wraps around within category`() = runTest {
        val listId = database.iptvListDao().insert(
            IptvList(name = "Principal", url = "https://example.com/ok.m3u"),
        )
        val iptvList = IptvList(id = listId, name = "Principal", url = "https://example.com/ok.m3u")

        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="Cine",Cine 1
            https://example.com/c1.m3u8
            #EXTINF:-1 group-title="Cine",Cine 2
            https://example.com/c2.m3u8
            #EXTINF:-1 group-title="Deportes",Deporte 1
            https://example.com/d1.ts
            #EXTINF:-1 group-title="Cine",Cine 3
            https://example.com/c3.m3u8
        """.trimIndent()

        val progressEvents = mutableListOf<Int>()
        val repository = LiveTvRepository(
            database = database,
            ioDispatcher = testDispatcher,
            streamOpener = { _, block ->
                block(BufferedReader(StringReader(m3u)))
            },
        )

        val result = repository.refreshList(iptvList = iptvList) { count ->
            progressEvents.add(count)
        }
        assertEquals(M3uRefreshResult.Success(loadedChannels = 4), result)
        assertTrue(progressEvents.isNotEmpty())
        assertEquals(4, progressEvents.last())

        val cineChannels = repository.observeChannelsByCategory(listId, "Cine").first()
        assertEquals(listOf("Cine 1", "Cine 2", "Cine 3"), cineChannels.map { it.name })

        // Siguiente desde el último canal de "Cine" envuelve al primero (sin saltar a "Deportes").
        val wrappedNext = repository.getAdjacentChannel(currentChannel = cineChannels[2], next = true)
        assertEquals("Cine 1", wrappedNext?.channel?.name)
        assertEquals(1, wrappedNext?.numberInCategory)
        assertEquals(3, wrappedNext?.totalInCategory)

        // Anterior desde el primero de "Cine" envuelve al último.
        val wrappedPrev = repository.getAdjacentChannel(currentChannel = cineChannels[0], next = false)
        assertEquals("Cine 3", wrappedPrev?.channel?.name)
        assertEquals(3, wrappedPrev?.numberInCategory)
        assertEquals(3, wrappedPrev?.totalInCategory)
    }

    private class FailingAfterEntriesReader(
        private val entriesBeforeFailure: Int,
    ) : Reader() {
        private var currentIndex = -1
        private var chunk = ""
        private var offset = 0

        override fun read(cbuf: CharArray, off: Int, len: Int): Int {
            var copied = 0
            while (copied < len) {
                if (offset >= chunk.length) {
                    if (currentIndex == -1) {
                        currentIndex = 0
                        chunk = "#EXTM3U\n"
                        offset = 0
                    } else if (currentIndex < entriesBeforeFailure) {
                        val n = currentIndex + 1
                        chunk = "#EXTINF:-1 group-title=\"Nuevo\",Canal $n\nhttps://example.com/$n.m3u8\n"
                        offset = 0
                        currentIndex += 1
                    } else {
                        throw IOException("Conexión interrumpida a mitad de descarga")
                    }
                }
                val toCopy = minOf(chunk.length - offset, len - copied)
                chunk.toCharArray(cbuf, off + copied, offset, offset + toCopy)
                offset += toCopy
                copied += toCopy
            }
            return copied
        }

        override fun close() = Unit
    }
}
