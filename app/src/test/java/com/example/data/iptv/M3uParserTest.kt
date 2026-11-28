package com.example.data.iptv

import com.example.data.local.entity.Channel
import com.example.data.local.entity.DEFAULT_CHANNEL_GROUP
import java.io.BufferedReader
import java.io.Reader
import java.io.StringReader
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class M3uParserTest {

    @Test
    fun `parses well-formed M3U playlist with all attributes and preserves order`() = runTest {
        val m3u = """
            #EXTM3U url-tvg="https://example.com/epg.xml"
            #EXTINF:-1 tvg-id="espn.ar" tvg-name="ESPN AR" tvg-logo="https://img.example.com/espn.png" group-title="Deportes",ESPN HD
            https://stream.example.com/live/espn.m3u8
            #EXTINF:0 tvg-id="cnn.es" tvg-name="CNN Español" tvg-logo="http://img.example.com/cnn.png" group-title="Noticias",CNN en Español
            http://stream.example.com/live/cnn.ts
        """.trimIndent()

        val parsed = mutableListOf<Channel>()
        val total = M3uParser.parseStream(
            reader = BufferedReader(StringReader(m3u)),
            listId = 7L,
        ) { batch, _ ->
            parsed.addAll(batch)
        }

        assertEquals(2, total)
        assertEquals(2, parsed.size)

        val first = parsed[0]
        assertEquals(7L, first.listId)
        assertEquals("ESPN HD", first.name)
        assertEquals("Deportes", first.groupTitle)
        assertEquals("https://img.example.com/espn.png", first.logoUrl)
        assertEquals("https://stream.example.com/live/espn.m3u8", first.streamUrl)
        assertEquals("espn.ar", first.tvgId)
        assertEquals(0, first.position)

        val second = parsed[1]
        assertEquals("CNN en Español", second.name)
        assertEquals("Noticias", second.groupTitle)
        assertEquals("http://img.example.com/cnn.png", second.logoUrl)
        assertEquals("http://stream.example.com/live/cnn.ts", second.streamUrl)
        assertEquals("cnn.es", second.tvgId)
        assertEquals(1, second.position)
    }

    @Test
    fun `handles malformed lines, unknown tags, blank lines, and invalid URLs safely`() = runTest {
        val m3u = "\uFEFF" + """
            #EXTM3U

            # Comentario arbitrario
            https://orphan.example.com/should_be_ignored.m3u8

            #EXTINF:-1 group-title="SinURL",Canal Roto Sin Enlace
            #EXTINF:-1 group-title="MalProtocolo",Canal RTMP
            rtmp://stream.example.com/live/rtmp
            #EXTINF:-1 group-title="MalProtocolo",Canal UDP
            udp://239.0.0.1:1234
            #EXTINF:-1 group-title="Espacios",Canal Con Espacios
            https://stream.example.com/bad url.m3u8

            #EXTINF:-1 tvg-logo="not-a-url" group-title="Valido",Canal Bueno
            #EXTVLCOPT:http-user-agent=CustomAgent
            #KODIPROP:inputstream=inputstream.adaptive

            HTTPS://stream.example.com/good/channel.m3u8
        """.trimIndent()

        val parsed = mutableListOf<Channel>()
        val total = M3uParser.parseStream(
            reader = BufferedReader(StringReader(m3u)),
            listId = 3L,
        ) { batch, _ ->
            parsed.addAll(batch)
        }

        assertEquals(1, total)
        val good = parsed.single()
        assertEquals("Canal Bueno", good.name)
        assertEquals("Valido", good.groupTitle)
        assertNull(good.logoUrl)
        assertEquals("https://stream.example.com/good/channel.m3u8", good.streamUrl)
        assertEquals(0, good.position)
    }

    @Test
    fun `handles missing attributes using defaults and tvg-name fallback`() = runTest {
        val m3u = """
            #EXTM3U
            #EXTINF:-1,Canal Simple
            https://stream.example.com/simple.m3u8
            #EXTINF:-1 tvg-name="Respaldo TV" group-title="",
            https://stream.example.com/fallback.m3u8
            #EXTINF:-1
            #EXTGRP:Documentales
            https://stream.example.com/unnamed.ts
        """.trimIndent()

        val parsed = mutableListOf<Channel>()
        val total = M3uParser.parseStream(
            reader = BufferedReader(StringReader(m3u)),
            listId = 5L,
        ) { batch, _ ->
            parsed.addAll(batch)
        }

        assertEquals(3, total)

        assertEquals("Canal Simple", parsed[0].name)
        assertEquals(DEFAULT_CHANNEL_GROUP, parsed[0].groupTitle)
        assertNull(parsed[0].logoUrl)
        assertNull(parsed[0].tvgId)

        assertEquals("Respaldo TV", parsed[1].name)
        assertEquals(DEFAULT_CHANNEL_GROUP, parsed[1].groupTitle)

        assertEquals("Canal 3", parsed[2].name)
        assertEquals("Documentales", parsed[2].groupTitle)
    }

    @Test
    fun `preserves commas inside quoted attributes and inside channel display names`() = runTest {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="c1" tvg-name="Cine, Acción" group-title="Cine, Series y Más",Canal Uno, HD, Latino
            https://stream.example.com/ch1.m3u8
            #EXTINF:-1 tvg-name='Música, Pop' group-title='Entretenimiento, Varios',Hits 80s, 90s & 2000s
            https://stream.example.com/ch2.m3u8
        """.trimIndent()

        val parsed = mutableListOf<Channel>()
        val total = M3uParser.parseStream(
            reader = BufferedReader(StringReader(m3u)),
            listId = 9L,
        ) { batch, _ ->
            parsed.addAll(batch)
        }

        assertEquals(2, total)
        assertEquals("Canal Uno, HD, Latino", parsed[0].name)
        assertEquals("Cine, Series y Más", parsed[0].groupTitle)
        assertEquals("Hits 80s, 90s & 2000s", parsed[1].name)
        assertEquals("Entretenimiento, Varios", parsed[1].groupTitle)
    }

    @Test
    fun `streams 50000 synthetic M3U entries in fixed batches without holding whole file in memory`() = runTest {
        val entryCount = 50_000
        val batchSize = 500
        val syntheticReader = BufferedReader(SyntheticM3uReader(entryCount = entryCount), 16 * 1024)

        var batchCount = 0
        var maxBatchSeen = 0
        var firstChannel: Channel? = null
        var middleChannel: Channel? = null
        var lastChannel: Channel? = null
        var lastProgress = 0

        val total = M3uParser.parseStream(
            reader = syntheticReader,
            listId = 99L,
            batchSize = batchSize,
            onProgress = { progress -> lastProgress = progress },
        ) { batch, _ ->
            batchCount += 1
            if (batch.size > maxBatchSeen) maxBatchSeen = batch.size
            if (firstChannel == null && batch.isNotEmpty()) {
                firstChannel = batch.first()
            }
            for (ch in batch) {
                if (ch.position == 25_000) middleChannel = ch
            }
            lastChannel = batch.last()
        }

        assertEquals(entryCount, total)
        assertEquals(entryCount, lastProgress)
        assertEquals(100, batchCount)
        assertTrue("Batch size must never exceed $batchSize", maxBatchSeen <= batchSize)

        assertEquals("Canal 1", firstChannel?.name)
        assertEquals(0, firstChannel?.position)
        assertEquals("Categoria 0", firstChannel?.groupTitle)

        assertEquals("Canal 25001", middleChannel?.name)
        assertEquals(25_000, middleChannel?.position)

        assertEquals("Canal 50000", lastChannel?.name)
        assertEquals(49_999, lastChannel?.position)
        assertEquals("https://stream.example.com/live/50000.m3u8", lastChannel?.streamUrl)
    }

    /**
     * [Reader] generador en streaming que produce N entradas M3U al vuelo sin alojar el texto completo.
     */
    private class SyntheticM3uReader(
        private val entryCount: Int,
    ) : Reader() {
        private var currentIndex: Int = -1 // -1 emite #EXTM3U
        private var currentChunk: String = ""
        private var chunkOffset: Int = 0

        override fun read(cbuf: CharArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            var totalCopied = 0

            while (totalCopied < len) {
                if (chunkOffset >= currentChunk.length) {
                    if (!advanceChunk()) {
                        return if (totalCopied == 0) -1 else totalCopied
                    }
                }
                val available = currentChunk.length - chunkOffset
                val toCopy = minOf(available, len - totalCopied)
                currentChunk.toCharArray(cbuf, off + totalCopied, chunkOffset, chunkOffset + toCopy)
                chunkOffset += toCopy
                totalCopied += toCopy
            }

            return totalCopied
        }

        private fun advanceChunk(): Boolean {
            if (currentIndex == -1) {
                currentIndex = 0
                currentChunk = "#EXTM3U\n"
                chunkOffset = 0
                return true
            }
            if (currentIndex >= entryCount) {
                return false
            }
            val number = currentIndex + 1
            val category = currentIndex % 20
            currentChunk =
                "#EXTINF:-1 tvg-id=\"ch$number\" tvg-logo=\"https://img.example.com/$number.png\" " +
                "group-title=\"Categoria $category\",Canal $number\n" +
                "https://stream.example.com/live/$number.m3u8\n"
            chunkOffset = 0
            currentIndex += 1
            return true
        }

        override fun close() = Unit
    }
}
