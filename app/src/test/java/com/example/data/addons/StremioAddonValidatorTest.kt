package com.example.data.addons

import java.io.ByteArrayInputStream
import java.net.SocketTimeoutException
import java.net.UnknownServiceException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StremioAddonValidatorTest {

    @Test
    fun `normalizes stremio scheme to https and strips trailing manifest suffix`() {
        val result = StremioAddonValidator.normalizeAddonUrl(
            "  stremio://v3-cinemeta.strem.io/manifest.json  ",
        )
        assertTrue(result is AddonUrlResult.Valid)
        val normalized = (result as AddonUrlResult.Valid).normalized
        assertEquals("https://v3-cinemeta.strem.io/manifest.json", normalized.manifestUrl)
        assertEquals("https://v3-cinemeta.strem.io", normalized.baseUrl)
    }

    @Test
    fun `preserves middle configuration segments in baseUrl`() {
        val result = StremioAddonValidator.normalizeAddonUrl(
            "STREMIO://torrentio.strem.fun/providers=yts,eztv|qualityfilter=480p/manifest.json",
        )
        assertTrue(result is AddonUrlResult.Valid)
        val normalized = (result as AddonUrlResult.Valid).normalized
        assertEquals(
            "https://torrentio.strem.fun/providers=yts,eztv|qualityfilter=480p/manifest.json",
            normalized.manifestUrl,
        )
        assertEquals(
            "https://torrentio.strem.fun/providers=yts,eztv|qualityfilter=480p",
            normalized.baseUrl,
        )
    }

    @Test
    fun `appends manifest suffix when omitted and keeps baseUrl clean`() {
        val result = StremioAddonValidator.normalizeAddonUrl(
            "https://addon.example.org/cfg/es/",
        )
        assertTrue(result is AddonUrlResult.Valid)
        val normalized = (result as AddonUrlResult.Valid).normalized
        assertEquals("https://addon.example.org/cfg/es/manifest.json", normalized.manifestUrl)
        assertEquals("https://addon.example.org/cfg/es", normalized.baseUrl)
    }

    @Test
    fun `rejects empty non-http schemes and missing hosts`() {
        assertTrue(StremioAddonValidator.normalizeAddonUrl("   ") is AddonUrlResult.Invalid)
        assertTrue(
            StremioAddonValidator.normalizeAddonUrl("ftp://example.com/manifest.json") is AddonUrlResult.Invalid,
        )
        assertTrue(
            StremioAddonValidator.normalizeAddonUrl("example.com/manifest.json") is AddonUrlResult.Invalid,
        )
        assertTrue(
            StremioAddonValidator.normalizeAddonUrl("https:///manifest.json") is AddonUrlResult.Invalid,
        )
    }

    @Test
    fun `accepts valid http url check and rejects invalid schemes`() {
        assertTrue(StremioAddonValidator.isValidHttpUrl("https://tv.example.com/list.m3u"))
        assertTrue(StremioAddonValidator.isValidHttpUrl("http://192.168.1.50:8080/channels.m3u8"))
        assertFalse(StremioAddonValidator.isValidHttpUrl("stremio://tv.example.com/list.m3u"))
        assertFalse(StremioAddonValidator.isValidHttpUrl("not-a-url"))
        assertFalse(StremioAddonValidator.isValidHttpUrl(""))
    }

    @Test
    fun `parses valid Stremio manifest JSON with string or object resources`() {
        val validJson = """
            {
              "id": "com.linvo.cinemeta",
              "name": "Cinemeta",
              "version": "3.0.13",
              "resources": ["catalog", {"name": "stream", "types": ["movie"]}]
            }
        """.trimIndent()

        val result = StremioAddonValidator.parseAndValidateManifest(validJson)
        assertTrue(result is ManifestParseResult.Valid)
        val manifest = (result as ManifestParseResult.Valid).manifest
        assertEquals("com.linvo.cinemeta", manifest.id)
        assertEquals("Cinemeta", manifest.name)
        assertEquals("3.0.13", manifest.version)
        assertEquals(2, manifest.resourceCount)
    }

    @Test
    fun `rejects manifest JSON with missing required fields or empty resources`() {
        val missingResources = """
            {"id": "test.addon", "name": "Test", "version": "1.0.0"}
        """.trimIndent()
        val res1 = StremioAddonValidator.parseAndValidateManifest(missingResources)
        assertTrue(res1 is ManifestParseResult.Invalid)
        assertTrue((res1 as ManifestParseResult.Invalid).errorMessage.contains("resources"))

        val emptyResources = """
            {"id": "test.addon", "name": "Test", "version": "1.0.0", "resources": []}
        """.trimIndent()
        assertTrue(
            StremioAddonValidator.parseAndValidateManifest(emptyResources) is ManifestParseResult.Invalid,
        )

        val missingNameAndVersion = """
            {"id": "test.addon", "name": "  ", "resources": ["stream"]}
        """.trimIndent()
        val res3 = StremioAddonValidator.parseAndValidateManifest(missingNameAndVersion)
        assertTrue(res3 is ManifestParseResult.Invalid)
        val msg = (res3 as ManifestParseResult.Invalid).errorMessage
        assertTrue(msg.contains("name"))
        assertTrue(msg.contains("version"))
    }

    @Test
    fun `rejects malformed or empty JSON`() {
        assertTrue(
            StremioAddonValidator.parseAndValidateManifest("{not-valid-json") is ManifestParseResult.Invalid,
        )
        assertTrue(
            StremioAddonValidator.parseAndValidateManifest("   ") is ManifestParseResult.Invalid,
        )
    }

    @Test
    fun `rejects oversized manifest stream above limit`() {
        val oversized = ByteArray(256) { 'a'.code.toByte() }
        var threw = false
        try {
            StremioAddonValidator.readUtf8Bounded(
                inputStream = ByteArrayInputStream(oversized),
                maxBytes = 128,
            )
        } catch (e: Throwable) {
            threw = true
            val mapped = StremioAddonValidator.mapNetworkException(e)
            assertTrue(mapped.contains("1 MB"))
        }
        assertTrue(threw)
    }

    @Test
    fun `accepts plain http addon urls and preserves http scheme`() {
        val result = StremioAddonValidator.normalizeAddonUrl("http://192.168.1.25:7000/manifest.json")
        assertTrue(result is AddonUrlResult.Valid)
        val normalized = (result as AddonUrlResult.Valid).normalized
        assertEquals("http://192.168.1.25:7000/manifest.json", normalized.manifestUrl)
        assertEquals("http://192.168.1.25:7000", normalized.baseUrl)
    }

    @Test
    fun `maps network errors to clear Spanish messages without blocked-cleartext warning`() {
        val serviceMsg = StremioAddonValidator.mapNetworkException(
            UnknownServiceException("connection failure"),
        )
        assertFalse(serviceMsg.contains("bloqueado", ignoreCase = true))
        assertTrue(serviceMsg.contains("conectar", ignoreCase = true))

        val timeoutMsg = StremioAddonValidator.mapNetworkException(SocketTimeoutException("timeout"))
        assertTrue(timeoutMsg.contains("8 s"))
    }
}
