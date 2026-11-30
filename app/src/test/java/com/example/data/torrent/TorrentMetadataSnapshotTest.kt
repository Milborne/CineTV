package com.example.data.torrent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentMetadataSnapshotTest {

    @Test
    fun lookupKey_parsesAndNormalizesValidSha1V1Hex() {
        val raw = "  ABCDEF0123456789ABCDEF0123456789ABCDEF01  "
        val key = TorrentLookupKey.fromHex(raw)
        assertEquals(TorrentInfoHashKind.SHA1_V1, key?.kind)
        assertEquals("abcdef0123456789abcdef0123456789abcdef01", key?.hex)
    }

    @Test
    fun lookupKey_parsesAndNormalizesValidSha256V2Hex() {
        val raw = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF"
        val key = TorrentLookupKey.fromHex(raw)
        assertEquals(TorrentInfoHashKind.SHA256_V2, key?.kind)
        assertEquals(raw.lowercase(), key?.hex)
    }

    @Test
    fun lookupKey_rejectsAllZeroAndMalformedHashes() {
        assertNull(TorrentLookupKey.fromHex(null))
        assertNull(TorrentLookupKey.fromHex(""))
        assertNull(TorrentLookupKey.fromHex("   "))
        assertNull(TorrentLookupKey.fromHex("0".repeat(40)))
        assertNull(TorrentLookupKey.fromHex("0".repeat(64)))
        assertNull(TorrentLookupKey.fromHex("abcdef12345"))
        assertNull(TorrentLookupKey.fromHex("z".repeat(40)))
        assertNull(TorrentLookupKey.fromHex("g".repeat(64)))
    }

    @Test
    fun metadataSnapshot_isValidOnlyWhenCountsAndFileListMatch() {
        val file = TorrentVideoFile(
            index = 0,
            name = "movie.mkv",
            path = "movie.mkv",
            sizeBytes = 1024L * 1024L,
            offsetBytes = 0L,
            firstPiece = 0,
            lastPiece = 3,
        )
        val valid = TorrentMetadataSnapshot(
            name = "Movie",
            infoHashHex = "abcdef0123456789abcdef0123456789abcdef01",
            numFiles = 1,
            numPieces = 4,
            pieceLengthBytes = 262_144,
            files = listOf(file),
        )
        assertTrue(valid.isValid)

        assertFalse(valid.copy(numFiles = 0).isValid)
        assertFalse(valid.copy(numPieces = 0).isValid)
        assertFalse(valid.copy(pieceLengthBytes = 0).isValid)
        assertFalse(valid.copy(numFiles = 2).isValid)
        assertFalse(valid.copy(files = emptyList()).isValid)
    }

    @Test
    fun addTorrentAlertEvent_classifiesStorageInvalidSourceAndUnknownErrors() {
        val noSpace = AddTorrentAlertEvent(
            infoHashHex = null,
            hasError = true,
            errorCodeValue = 28,
            errorMessage = "No space left on device (ENOSPC)",
        )
        assertEquals(TorrentErrorType.INSUFFICIENT_STORAGE, noSpace.classifyErrorType())

        val invalidMagnet = AddTorrentAlertEvent(
            infoHashHex = null,
            hasError = true,
            errorCodeValue = 12,
            errorMessage = "Invalid magnet URI metadata",
        )
        assertEquals(TorrentErrorType.INVALID_SOURCE, invalidMagnet.classifyErrorType())

        val unknown = AddTorrentAlertEvent(
            infoHashHex = null,
            hasError = true,
            errorCodeValue = 99,
            errorMessage = "Operation aborted",
        )
        assertEquals(TorrentErrorType.UNKNOWN, unknown.classifyErrorType())
    }
}
