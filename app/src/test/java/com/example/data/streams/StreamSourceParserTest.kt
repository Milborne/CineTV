package com.example.data.streams

import com.example.data.catalog.CatalogMediaType
import com.example.data.settings.PreferredQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StreamSourceParserTest {

    @Test
    fun `parses direct stream with proxyHeaders filename videoSize and bingeGroup`() {
        val json = """
            {
              "streams": [
                {
                  "name": "DebridAddon\n1080p",
                  "title": "The.Matrix.1999.1080p.BluRay.x264.mkv\n👤 95 💾 8.5 GB",
                  "url": "https://cdn.example.com/stream/matrix.mkv",
                  "behaviorHints": {
                    "filename": "The.Matrix.1999.1080p.BluRay.x264.mkv",
                    "videoSize": 9126805504,
                    "bingeGroup": "debrid-1080p",
                    "proxyHeaders": {
                      "request": {
                        "Referer": "https://origin.example.com/",
                        "User-Agent": "CustomUA/2.0",
                        "X-Token": "secret-token-value"
                      }
                    }
                  }
                }
              ]
            }
        """.trimIndent()

        val parsed = StreamSourceParser.parseStreamsJson(json, addonName = "DebridAddon", addonKey = "1")
        assertEquals(1, parsed.size)
        val source = parsed.first()
        assertEquals("DebridAddon", source.addonName)
        assertEquals(StreamQuality.FHD_1080P, source.quality)
        assertEquals("The.Matrix.1999.1080p.BluRay.x264.mkv", source.title)
        assertEquals(9_126_805_504L, source.sizeBytes)
        assertEquals(95, source.seeders)
        assertEquals("debrid-1080p", source.bingeGroup)
        assertTrue(source.kind is StreamSourceKind.DirectUrl)
        val direct = source.kind as StreamSourceKind.DirectUrl
        assertEquals("https://cdn.example.com/stream/matrix.mkv", direct.url)
        assertEquals("https://origin.example.com/", direct.headers["Referer"])
        assertEquals("CustomUA/2.0", direct.headers["User-Agent"])
        assertEquals("secret-token-value", direct.headers["X-Token"])
    }

    @Test
    fun `parses Torrentio-style torrent stream with regex quality seeders size and magnet URI`() {
        val infoHash = "ABCDEF0123456789ABCDEF0123456789ABCDEF01"
        val json = """
            {
              "streams": [
                {
                  "name": "Torrentio\n4k HDR",
                  "title": "Dune.Part.Two.2024.2160p.WEB-DL.mkv\n👤 412 💾 18.5 GB ⚙️ YTS\nMulti Audio",
                  "infoHash": "$infoHash",
                  "fileIdx": 2,
                  "sources": [
                    "tracker:udp://tracker.opentrackr.org:1337/announce",
                    "tracker:https://tracker.example.org/announce",
                    "dht:$infoHash"
                  ],
                  "behaviorHints": {
                    "filename": "Dune.Part.Two.2024.2160p.WEB-DL.mkv"
                  }
                }
              ]
            }
        """.trimIndent()

        val parsed = StreamSourceParser.parseStreamsJson(json, addonName = "Torrentio", addonKey = "2")
        assertEquals(1, parsed.size)
        val source = parsed.first()
        assertEquals(StreamQuality.UHD_4K, source.quality)
        assertEquals(412, source.seeders)
        assertNotNull(source.sizeBytes)
        val expectedBytes = (18.5 * 1024.0 * 1024.0 * 1024.0).toLong()
        assertEquals(expectedBytes, source.sizeBytes)

        assertTrue(source.kind is StreamSourceKind.Torrent)
        val torrent = source.kind as StreamSourceKind.Torrent
        assertEquals(infoHash.lowercase(), torrent.infoHash)
        assertEquals(2, torrent.fileIdx)
        assertEquals(
            listOf(
                "udp://tracker.opentrackr.org:1337/announce",
                "https://tracker.example.org/announce",
            ),
            torrent.trackers,
        )

        val magnet = torrent.buildMagnetUri(displayNameFallback = source.title)
        assertTrue(magnet.startsWith("magnet:?xt=urn:btih:${infoHash.lowercase()}"))
        assertTrue(magnet.contains("&dn=Dune.Part.Two.2024.2160p.WEB-DL.mkv"))
        assertTrue(magnet.contains("&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce"))
        assertTrue(magnet.contains("&tr=https%3A%2F%2Ftracker.example.org%2Fannounce"))
    }

    @Test
    fun `ignores externalUrl-only and ytId-only streams and survives malformed entries`() {
        val json = """
            {
              "streams": [
                { "name": "External", "externalUrl": "https://netflix.com/watch/123" },
                { "name": "YouTube", "ytId": "dQw4w9WgXcQ" },
                { "name": "BadHash", "infoHash": "not-a-valid-hash" },
                { "title": "Valid 720p", "url": "https://cdn.example.com/ok.mp4" },
                { "description": "Valid 480p SD", "url": "http://cdn.example.com/sd.mp4" },
                { "url": "https://cdn.example.com/no-meta.mp4" }
              ]
            }
        """.trimIndent()

        val parsed = StreamSourceParser.parseStreamsJson(json, addonName = "MixAddon")
        assertEquals(3, parsed.size)
        assertEquals(StreamQuality.HD_720P, parsed[0].quality)
        assertEquals(StreamQuality.SD_480P, parsed[1].quality)
        assertEquals(StreamQuality.OTHER, parsed[2].quality)
        assertNull(parsed[2].seeders)
        assertNull(parsed[2].sizeBytes)
    }

    @Test
    fun `caps parsed streams at MAX_TOTAL_STREAMS`() {
        val entries = (1..260).joinToString(",") { i ->
            """{"title":"Stream $i 1080p","url":"https://cdn.example.com/$i.mp4"}"""
        }
        val json = """{"streams":[$entries]}"""
        val parsed = StreamSourceParser.parseStreamsJson(json, addonName = "BulkAddon")
        assertEquals(StreamSourceParser.MAX_TOTAL_STREAMS, parsed.size)
    }

    @Test
    fun `sorts by preferred quality tier then DirectUrl before Torrent then seeders then size`() {
        val torrent4kHighSeeds = StreamSource(
            id = "t4k",
            addonName = "Torrentio",
            quality = StreamQuality.UHD_4K,
            title = "Movie 4K Torrent",
            sizeBytes = 20_000_000_000L,
            seeders = 500,
            kind = StreamSourceKind.Torrent("0123456789abcdef0123456789abcdef01234567"),
        )
        val direct4kNoSeeds = StreamSource(
            id = "d4k",
            addonName = "Debrid",
            quality = StreamQuality.UHD_4K,
            title = "Movie 4K Direct",
            sizeBytes = 10_000_000_000L,
            seeders = null,
            kind = StreamSourceKind.DirectUrl("https://cdn.example.com/4k.mkv"),
        )
        val torrent1080HighSeeds = StreamSource(
            id = "t1080_hi",
            addonName = "Torrentio",
            quality = StreamQuality.FHD_1080P,
            title = "Movie 1080p Torrent High",
            sizeBytes = 4_000_000_000L,
            seeders = 300,
            kind = StreamSourceKind.Torrent("abcdef0123456789abcdef0123456789abcdef01"),
        )
        val torrent1080LowSeeds = StreamSource(
            id = "t1080_lo",
            addonName = "Torrentio",
            quality = StreamQuality.FHD_1080P,
            title = "Movie 1080p Torrent Low",
            sizeBytes = 6_000_000_000L,
            seeders = 50,
            kind = StreamSourceKind.Torrent("fedcba9876543210fedcba9876543210fedcba98"),
        )
        val direct1080Small = StreamSource(
            id = "d1080_sm",
            addonName = "Debrid",
            quality = StreamQuality.FHD_1080P,
            title = "Movie 1080p Direct Small",
            sizeBytes = 2_000_000_000L,
            seeders = null,
            kind = StreamSourceKind.DirectUrl("https://cdn.example.com/1080_sm.mkv"),
        )
        val direct1080Large = StreamSource(
            id = "d1080_lg",
            addonName = "Debrid",
            quality = StreamQuality.FHD_1080P,
            title = "Movie 1080p Direct Large",
            sizeBytes = 5_000_000_000L,
            seeders = null,
            kind = StreamSourceKind.DirectUrl("https://cdn.example.com/1080_lg.mkv"),
        )
        val direct720 = StreamSource(
            id = "d720",
            addonName = "Debrid",
            quality = StreamQuality.HD_720P,
            title = "Movie 720p Direct",
            sizeBytes = 1_500_000_000L,
            seeders = null,
            kind = StreamSourceKind.DirectUrl("https://cdn.example.com/720.mkv"),
        )

        val unsorted = listOf(
            torrent1080LowSeeds,
            direct720,
            torrent4kHighSeeds,
            direct1080Small,
            torrent1080HighSeeds,
            direct4kNoSeeds,
            direct1080Large,
        )

        // AUTO: 4K (Direct before Torrent), then 1080p (Direct larger before smaller, then Torrent high seeds before low), then 720p
        val sortedAuto = StreamSourceParser.sortSources(unsorted, PreferredQuality.AUTO)
        assertEquals(
            listOf("d4k", "t4k", "d1080_lg", "d1080_sm", "t1080_hi", "t1080_lo", "d720"),
            sortedAuto.map { it.id },
        )

        // P1080: 1080p tier first (Direct before Torrent), then 4K (Direct before Torrent), then 720p
        val sorted1080 = StreamSourceParser.sortSources(unsorted, PreferredQuality.P1080)
        assertEquals(
            listOf("d1080_lg", "d1080_sm", "t1080_hi", "t1080_lo", "d4k", "t4k", "d720"),
            sorted1080.map { it.id },
        )

        // P720: 720p tier first, then 1080p (Direct before Torrent), then 4K (Direct before Torrent)
        val sorted720 = StreamSourceParser.sortSources(unsorted, PreferredQuality.P720)
        assertEquals(
            listOf("d720", "d1080_lg", "d1080_sm", "t1080_hi", "t1080_lo", "d4k", "t4k"),
            sorted720.map { it.id },
        )
    }

    @Test
    fun `stream target builds stremio IDs progress keys and HUD titles for movies and series`() {
        val movie = StreamTarget(
            mediaType = CatalogMediaType.MOVIE,
            imdbId = "tt0133093",
            title = "The Matrix",
        )
        assertEquals("tt0133093", movie.stremioStreamId())
        assertEquals("cinemeta:movie:tt0133093", movie.progressKey())
        assertEquals("The Matrix", movie.playerHudTitle())
        assertNull(movie.episodeHeaderSubtitle())

        val seriesWithCinemetaEpisodeId = StreamTarget(
            mediaType = CatalogMediaType.SERIES,
            imdbId = "tt0903747",
            title = "Breaking Bad",
            season = 1,
            episode = 2,
            episodeTitle = "Cat's in the Bag...",
            episodeId = "tt0903747:1:2",
        )
        assertEquals("tt0903747:1:2", seriesWithCinemetaEpisodeId.stremioStreamId())
        assertEquals("cinemeta:series:tt0903747:1:2", seriesWithCinemetaEpisodeId.progressKey())
        assertEquals("Breaking Bad - S1E2 - Cat's in the Bag...", seriesWithCinemetaEpisodeId.playerHudTitle())
        assertEquals("S1E2 • Cat's in the Bag...", seriesWithCinemetaEpisodeId.episodeHeaderSubtitle())

        val seriesWithoutEpisodeId = StreamTarget(
            mediaType = CatalogMediaType.SERIES,
            imdbId = "tt0903747",
            title = "Breaking Bad",
            season = 2,
            episode = 5,
            episodeTitle = null,
            episodeId = null,
        )
        assertEquals("tt0903747:2:5", seriesWithoutEpisodeId.stremioStreamId())
        assertEquals("cinemeta:series:tt0903747:2:5", seriesWithoutEpisodeId.progressKey())
        assertEquals("Breaking Bad - S2E5", seriesWithoutEpisodeId.playerHudTitle())
    }
}
