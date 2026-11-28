package com.example.data.torrent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentSourceParserTest {

    private val sampleHexHash = "0123456789abcdef0123456789abcdef01234567"
    // "0123456789abcdef0123456789abcdef01234567" en Base32 RFC4648 (32 caracteres)
    private val sampleBase32Hash = "AERUKZ4JVPG66AJDIVTYTK6N54ASGRLH"

    @Test
    fun parse_validHexMagnet_extractsHashNameTrackersAndFileIndex() {
        val uri =
            "magnet:?xt=urn:btih:${sampleHexHash.uppercase()}" +
                "&dn=Big+Buck+Bunny+1080p" +
                "&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce" +
                "&tr=https%3A%2F%2Ftracker.example.com%2Fannounce" +
                "&so=2"

        val result = TorrentSourceParser.parse(uri)
        assertTrue(result is TorrentParseResult.Valid)
        val magnet = (result as TorrentParseResult.Valid).input as TorrentInput.Magnet
        assertEquals(sampleHexHash, magnet.infoHashHex)
        assertEquals("Big Buck Bunny 1080p", magnet.displayName)
        assertEquals(2, magnet.trackers.size)
        assertEquals("udp://tracker.opentrackr.org:1337/announce", magnet.trackers[0])
        assertEquals(2, magnet.preferredFileIndex)
    }

    @Test
    fun parse_validBase32Magnet_normalizesInfoHashTo40CharHex() {
        val uri = "magnet:?xt=urn:btih:$sampleBase32Hash&dn=Sintel"
        val result = TorrentSourceParser.parse(uri)
        assertTrue(result is TorrentParseResult.Valid)
        val magnet = (result as TorrentParseResult.Valid).input as TorrentInput.Magnet
        assertEquals(sampleHexHash, magnet.infoHashHex)
        assertEquals("Sintel", magnet.displayName)
    }

    @Test
    fun parse_rawInfoHash_convertsToValidMagnetInput() {
        val result = TorrentSourceParser.parse(sampleHexHash.uppercase())
        assertTrue(result is TorrentParseResult.Valid)
        val magnet = (result as TorrentParseResult.Valid).input as TorrentInput.Magnet
        assertEquals(sampleHexHash, magnet.infoHashHex)
        assertTrue(magnet.rawUri.startsWith("magnet:?xt=urn:btih:$sampleHexHash"))
    }

    @Test
    fun buildMagnetFromInfoHash_generatesCanonicalMagnetForAddonStreams() {
        val built = TorrentSourceParser.buildMagnetFromInfoHash(
            infoHash = sampleHexHash.uppercase(),
            displayName = "Tears of Steel",
            trackers = listOf("udp://tracker.example.org:80/announce"),
            fileIndex = 1,
        )
        assertTrue(built != null)
        val reparsed = TorrentSourceParser.parse(built!!) as TorrentParseResult.Valid
        val magnet = reparsed.input as TorrentInput.Magnet
        assertEquals(sampleHexHash, magnet.infoHashHex)
        assertEquals("Tears of Steel", magnet.displayName)
        assertEquals(1, magnet.preferredFileIndex)
        assertEquals(listOf("udp://tracker.example.org:80/announce"), magnet.trackers)
    }

    @Test
    fun parse_validHttpAndHttpsTorrentUrls_succeedsAndExtractsDisplayName() {
        val httpsResult = TorrentSourceParser.parse("https://cdn.example.com/files/Sintel%204K.torrent?token=1")
        assertTrue(httpsResult is TorrentParseResult.Valid)
        val httpsInput = (httpsResult as TorrentParseResult.Valid).input as TorrentInput.TorrentUrl
        assertEquals("Sintel 4K", httpsInput.displayName)

        val httpResult = TorrentSourceParser.parse("http://box.local/movie.torrent")
        assertTrue(httpResult is TorrentParseResult.Valid)
        val httpInput = (httpResult as TorrentParseResult.Valid).input as TorrentInput.TorrentUrl
        assertEquals("movie", httpInput.displayName)
    }

    @Test
    fun parse_invalidInputs_returnClearSpanishErrors() {
        val blank = TorrentSourceParser.parse("   ")
        assertTrue(blank is TorrentParseResult.Invalid)

        val missingHash = TorrentSourceParser.parse("magnet:?dn=NoHash")
        assertTrue(missingHash is TorrentParseResult.Invalid)
        assertTrue((missingHash as TorrentParseResult.Invalid).errorMessage.contains("infoHash"))

        val shortHash = TorrentSourceParser.parse("magnet:?xt=urn:btih:12345")
        assertTrue(shortHash is TorrentParseResult.Invalid)

        val badScheme = TorrentSourceParser.parse("ftp://example.com/movie.torrent")
        assertTrue(badScheme is TorrentParseResult.Invalid)

        val urlWithSpaces = TorrentSourceParser.parse("https://example.com/my movie.torrent")
        assertTrue(urlWithSpaces is TorrentParseResult.Invalid)
    }

    @Test
    fun isTorrentSource_distinguishesTorrentsFromRegularStreams() {
        assertTrue(TorrentSourceParser.isTorrentSource("magnet:?xt=urn:btih:$sampleHexHash"))
        assertTrue(TorrentSourceParser.isTorrentSource("https://example.com/file.torrent?dl=1"))
        assertTrue(TorrentSourceParser.isTorrentSource("http://example.com/FILE.TORRENT"))
        assertTrue(TorrentSourceParser.isTorrentSource("torrent://$sampleHexHash/0"))

        assertFalse(TorrentSourceParser.isTorrentSource("https://example.com/live/channel.m3u8"))
        assertFalse(TorrentSourceParser.isTorrentSource("https://example.com/video.mp4"))
        assertFalse(TorrentSourceParser.isTorrentSource(""))
        assertFalse(TorrentSourceParser.isTorrentSource(null))
    }

    @Test
    fun canonicalProgressKey_isStableLowercase() {
        assertEquals(
            "torrent://$sampleHexHash/3",
            TorrentSourceParser.canonicalProgressKey(sampleHexHash.uppercase(), 3),
        )
    }
}
