package com.example.data.player

import androidx.media3.common.MimeTypes
import com.example.data.settings.PreferredQuality
import com.example.data.streams.StreamMetadataExtractor
import com.example.data.streams.StreamQuality
import com.example.data.streams.StreamSource
import com.example.data.streams.StreamSourceKind
import com.example.data.streams.StreamSourceParser
import com.example.data.streams.StreamTechTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceVideoCapabilitiesTest {

    /**
     * Perfil típico de Android TV Box económico:
     * - H.264 HW hasta 1080p
     * - HEVC 8-bit HW hasta 1080p, Main10 solo SW (`OMX.google.hevc.decoder`)
     * - VP9 HW hasta 1080p
     * - AV1 solo SW (`c2.android.av1.decoder`)
     * - Sin decodificador Dolby Vision
     */
    private val midRange1080pProfile = DeviceVideoCapabilityProfile(
        h264 = VideoCodecCapability(
            displayName = "H.264",
            mimeType = MimeTypes.VIDEO_H264,
            hasHardwareDecoder = true,
            hasSoftwareDecoder = true,
            maxHardwareWidth = 1920,
            maxHardwareHeight = 1080,
            maxAnyWidth = 1920,
            maxAnyHeight = 1080,
            hardwareDecoderName = "OMX.amlogic.avc.decoder",
            softwareDecoderName = "c2.android.avc.decoder",
        ),
        hevc = VideoCodecCapability(
            displayName = "HEVC",
            mimeType = MimeTypes.VIDEO_H265,
            hasHardwareDecoder = true,
            hasSoftwareDecoder = true,
            maxHardwareWidth = 1920,
            maxHardwareHeight = 1080,
            maxAnyWidth = 3840,
            maxAnyHeight = 2160,
            supportsMain10Hardware = false,
            supportsMain10Software = true,
            hardwareDecoderName = "OMX.amlogic.hevc.decoder",
            softwareDecoderName = "OMX.google.hevc.decoder",
        ),
        vp9 = VideoCodecCapability(
            displayName = "VP9",
            mimeType = MimeTypes.VIDEO_VP9,
            hasHardwareDecoder = true,
            maxHardwareWidth = 1920,
            maxHardwareHeight = 1080,
            maxAnyWidth = 1920,
            maxAnyHeight = 1080,
        ),
        av1 = VideoCodecCapability(
            displayName = "AV1",
            mimeType = MimeTypes.VIDEO_AV1,
            hasHardwareDecoder = false,
            hasSoftwareDecoder = true,
            maxHardwareWidth = 0,
            maxHardwareHeight = 0,
            maxAnyWidth = 1920,
            maxAnyHeight = 1080,
            softwareDecoderName = "c2.android.av1.decoder",
        ),
        hasDolbyVisionDecoder = false,
        hasHardwareDolbyVisionDecoder = false,
    )

    private val flagship4kProfile = DeviceVideoCapabilityProfile(
        h264 = VideoCodecCapability(
            displayName = "H.264",
            mimeType = MimeTypes.VIDEO_H264,
            hasHardwareDecoder = true,
            maxHardwareWidth = 3840,
            maxHardwareHeight = 2160,
            maxAnyWidth = 3840,
            maxAnyHeight = 2160,
        ),
        hevc = VideoCodecCapability(
            displayName = "HEVC",
            mimeType = MimeTypes.VIDEO_H265,
            hasHardwareDecoder = true,
            maxHardwareWidth = 3840,
            maxHardwareHeight = 2160,
            maxAnyWidth = 3840,
            maxAnyHeight = 2160,
            supportsMain10Hardware = true,
        ),
        vp9 = VideoCodecCapability(
            displayName = "VP9",
            mimeType = MimeTypes.VIDEO_VP9,
            hasHardwareDecoder = true,
            maxHardwareWidth = 3840,
            maxHardwareHeight = 2160,
            maxAnyWidth = 3840,
            maxAnyHeight = 2160,
        ),
        av1 = VideoCodecCapability(
            displayName = "AV1",
            mimeType = MimeTypes.VIDEO_AV1,
            hasHardwareDecoder = true,
            maxHardwareWidth = 3840,
            maxHardwareHeight = 2160,
            maxAnyWidth = 3840,
            maxAnyHeight = 2160,
            supportsMain10Hardware = true,
        ),
        hasDolbyVisionDecoder = false,
        hasHardwareDolbyVisionDecoder = false,
    )

    private fun torrentSource(
        id: String,
        quality: StreamQuality,
        tags: List<StreamTechTag> = emptyList(),
        seeders: Int = 50,
        sizeBytes: Long = 2_000_000_000L,
        isDirect: Boolean = false,
    ): StreamSource = StreamSource(
        id = id,
        addonName = "Torrentio",
        quality = quality,
        title = "Movie $id",
        sizeBytes = sizeBytes,
        seeders = seeders,
        kind = if (isDirect) {
            StreamSourceKind.DirectUrl("https://cdn.example.com/$id.mp4")
        } else {
            StreamSourceKind.Torrent(infoHash = id.padEnd(40, 'a').take(40))
        },
        techTags = tags,
    )

    @Test
    fun evaluate_requiresHardwareDecodersFor1080pAnd4kWarnings() {
        // 1080p H.264 -> compatible
        val h264Ok = SourceCompatibilityEvaluator.evaluate(
            torrentSource("h264", StreamQuality.FHD_1080P),
            midRange1080pProfile,
        )
        assertFalse(h264Ok.isLikelyIncompatible)
        assertNull(h264Ok.reason)

        // 1080p HEVC 8-bit -> compatible
        val hevc8Ok = SourceCompatibilityEvaluator.evaluate(
            torrentSource("hevc8", StreamQuality.FHD_1080P, listOf(StreamTechTag.HEVC)),
            midRange1080pProfile,
        )
        assertFalse(hevc8Ok.isLikelyIncompatible)

        // 1080p HEVC 10-bit -> advertencia porque Main10 es solo SW
        val hevc10Warn = SourceCompatibilityEvaluator.evaluate(
            torrentSource("hevc10", StreamQuality.FHD_1080P, listOf(StreamTechTag.HEVC, StreamTechTag.BIT_10)),
            midRange1080pProfile,
        )
        assertTrue(hevc10Warn.isLikelyIncompatible)
        assertNotNull(hevc10Warn.reason)

        // 1080p AV1 -> advertencia porque AV1 es solo SW (c2.android.av1.decoder)
        val av1Warn = SourceCompatibilityEvaluator.evaluate(
            torrentSource("av1", StreamQuality.FHD_1080P, listOf(StreamTechTag.AV1)),
            midRange1080pProfile,
        )
        assertTrue(av1Warn.isLikelyIncompatible)

        // 4K -> advertencia porque el hardware llega solo a 1080p
        val uhdWarn = SourceCompatibilityEvaluator.evaluate(
            torrentSource("4k", StreamQuality.UHD_4K, listOf(StreamTechTag.HEVC, StreamTechTag.HDR)),
            midRange1080pProfile,
        )
        assertTrue(uhdWarn.isLikelyIncompatible)

        // 720p AV1 -> permitido porque SW basta por debajo de 1080p
        val av1720Ok = SourceCompatibilityEvaluator.evaluate(
            torrentSource("av1_720", StreamQuality.HD_720P, listOf(StreamTechTag.AV1)),
            midRange1080pProfile,
        )
        assertFalse(av1720Ok.isLikelyIncompatible)
    }

    @Test
    fun evaluate_dolbyVisionFallsBackWhenHdrAndHevcMain10HwPresent() {
        // Sin DV decoder, DV puro sin etiqueta HDR -> advertencia
        val dvOnly = SourceCompatibilityEvaluator.evaluate(
            torrentSource("dv_only", StreamQuality.UHD_4K, listOf(StreamTechTag.DOLBY_VISION)),
            flagship4kProfile,
        )
        assertTrue(dvOnly.isLikelyIncompatible)

        // Sin DV decoder, pero con DV + HDR y HEVC Main10 HW 4K -> compatible por respaldo HEVC
        val dvWithHdr = SourceCompatibilityEvaluator.evaluate(
            torrentSource(
                "dv_hdr",
                StreamQuality.UHD_4K,
                listOf(StreamTechTag.DOLBY_VISION, StreamTechTag.HDR, StreamTechTag.HEVC),
            ),
            flagship4kProfile,
        )
        assertFalse(dvWithHdr.isLikelyIncompatible)

        // 4K AV1 en dispositivo con AV1 HW 4K -> compatible
        val av14k = SourceCompatibilityEvaluator.evaluate(
            torrentSource("av1_4k", StreamQuality.UHD_4K, listOf(StreamTechTag.AV1)),
            flagship4kProfile,
        )
        assertFalse(av14k.isLikelyIncompatible)
    }

    @Test
    fun sortSources_placesAllCompatibleBeforeIncompatibleAcrossQualityTiersWithoutHidingOrMutatingId() {
        val sources = listOf(
            // 1080p incompatible (AV1) con muchos seeders
            torrentSource("src_1080_av1", StreamQuality.FHD_1080P, listOf(StreamTechTag.AV1), seeders = 500),
            // 1080p compatible (H.264) con menos seeders
            torrentSource("src_1080_h264", StreamQuality.FHD_1080P, emptyList(), seeders = 40),
            // 1080p compatible directa
            torrentSource("src_1080_direct", StreamQuality.FHD_1080P, emptyList(), seeders = 0, isDirect = true),
            // 4K incompatible
            torrentSource("src_4k_hdr", StreamQuality.UHD_4K, listOf(StreamTechTag.HEVC, StreamTechTag.HDR), seeders = 300),
            // 720p compatible
            torrentSource("src_720_ok", StreamQuality.HD_720P, emptyList(), seeders = 20),
        )

        val evaluated = SourceCompatibilityEvaluator.applyToSources(sources, midRange1080pProfile)
        val sortedP1080 = StreamSourceParser.sortSources(evaluated, PreferredQuality.P1080)

        // Ninguna fuente se oculta y todas las compatibles quedan por encima de las incompatibles
        assertEquals(5, sortedP1080.size)
        assertEquals(
            listOf(
                "src_1080_direct", // 1080p compatible + directa
                "src_1080_h264",   // 1080p compatible + torrent
                "src_720_ok",      // 720p compatible -> por encima de fuentes incompatibles
                "src_1080_av1",    // 1080p incompatible -> primero entre incompatibles en P1080
                "src_4k_hdr",      // 4K incompatible -> segundo entre incompatibles en P1080
            ),
            sortedP1080.map { it.id },
        )
        assertTrue(sortedP1080.first { it.id == "src_1080_av1" }.isLikelyIncompatible)
        assertFalse(sortedP1080.first { it.id == "src_1080_h264" }.isLikelyIncompatible)

        // En calidad AUTO, 1080p compatible también queda por encima de 4K incompatible
        val sortedAuto = StreamSourceParser.sortSources(evaluated, PreferredQuality.AUTO)
        assertEquals(
            listOf(
                "src_1080_direct",
                "src_1080_h264",
                "src_720_ok",
                "src_4k_hdr",
                "src_1080_av1",
            ),
            sortedAuto.map { it.id },
        )
    }

    @Test
    fun streamMetadataExtractor_detectsAv1TagAndProfileFormatsDiagnostics() {
        val extracted = StreamMetadataExtractor.extractAll("Dune.Part.Two.2024.2160p.AV1.10bit.HDR10.mkv")
        assertTrue(StreamTechTag.AV1 in extracted.techTags)
        assertTrue(StreamTechTag.BIT_10 in extracted.techTags)
        assertTrue(StreamTechTag.HDR in extracted.techTags)

        val diagText = midRange1080pProfile.formatForDiagnostics()
        assertTrue(diagText.contains("H.264:"))
        assertTrue(diagText.contains("HEVC:"))
        assertTrue(diagText.contains("VP9:"))
        assertTrue(diagText.contains("AV1:"))
        assertTrue(diagText.contains("Dolby Vision:"))
        assertTrue(DeviceVideoCapabilitiesProvider.isSoftwareName("OMX.google.hevc.decoder"))
        assertTrue(DeviceVideoCapabilitiesProvider.isSoftwareName("c2.android.av1.decoder"))
        assertFalse(DeviceVideoCapabilitiesProvider.isSoftwareName("OMX.amlogic.hevc.decoder"))
    }

    @Test
    fun evaluate_mediaTekHevcDecoderWithoutHighTier51_warnsOn4k10BitWhileKeeping1080pCompatible() {
        val mediaTekPhoneProfile = DeviceVideoCapabilityProfile(
            h264 = VideoCodecCapability(
                displayName = "H.264",
                mimeType = MimeTypes.VIDEO_H264,
                hasHardwareDecoder = true,
                maxHardwareWidth = 1920,
                maxHardwareHeight = 1080,
                maxAnyWidth = 1920,
                maxAnyHeight = 1080,
                hardwareDecoderName = "c2.mtk.avc.decoder",
            ),
            hevc = VideoCodecCapability(
                displayName = "HEVC",
                mimeType = MimeTypes.VIDEO_H265,
                hasHardwareDecoder = true,
                hasSoftwareDecoder = true,
                maxHardwareWidth = 3840,
                maxHardwareHeight = 2160,
                maxAnyWidth = 3840,
                maxAnyHeight = 2160,
                supportsMain10Hardware = true,
                supportsMain10Software = true,
                hardwareDecoderName = "c2.mtk.hevc.decoder",
                softwareDecoderName = "c2.android.hevc.decoder",
                supports4k24FpsHardware = true,
                supportsHevcLevel51Hardware = true,
                supportsHevcHighTierLevel51Hardware = false,
            ),
        )

        val uhd10Bit = SourceCompatibilityEvaluator.evaluate(
            source = torrentSource(
                "mtk_4k_10bit",
                StreamQuality.UHD_4K,
                listOf(StreamTechTag.HEVC, StreamTechTag.BIT_10, StreamTechTag.HDR),
            ),
            profile = mediaTekPhoneProfile,
            runtimeFailures = emptySet(),
        )
        assertTrue(uhd10Bit.isLikelyIncompatible)
        assertNotNull(uhd10Bit.reason)

        // 1080p HEVC 10-bit sigue siendo compatible en este teléfono
        val fhd10Bit = SourceCompatibilityEvaluator.evaluate(
            source = torrentSource(
                "mtk_1080_10bit",
                StreamQuality.FHD_1080P,
                listOf(StreamTechTag.HEVC, StreamTechTag.BIT_10),
            ),
            profile = mediaTekPhoneProfile,
            runtimeFailures = emptySet(),
        )
        assertFalse(fhd10Bit.isLikelyIncompatible)

        // 1080p H.264 sigue siendo compatible
        val fhdH264 = SourceCompatibilityEvaluator.evaluate(
            source = torrentSource("mtk_1080_h264", StreamQuality.FHD_1080P),
            profile = mediaTekPhoneProfile,
            runtimeFailures = emptySet(),
        )
        assertFalse(fhdH264.isLikelyIncompatible)
    }

    @Test
    fun runtimeVideoFailureRegistry_immediatelyFlagsMatchingSourcesAndIncrementsRevision() {
        DeviceVideoCapabilitiesProvider.clearRuntimeFailuresForTesting()
        try {
            assertEquals(0, DeviceVideoCapabilitiesProvider.runtimeFailureRevision.value)

            val source4kHevc10 = torrentSource(
                "flagship_4k_10",
                StreamQuality.UHD_4K,
                listOf(StreamTechTag.HEVC, StreamTechTag.BIT_10),
            )
            val source1080Hevc10 = torrentSource(
                "flagship_1080_10",
                StreamQuality.FHD_1080P,
                listOf(StreamTechTag.HEVC, StreamTechTag.BIT_10),
            )

            // Antes del fallo en runtime, flagship4kProfile acepta 4K HEVC 10-bit
            assertFalse(SourceCompatibilityEvaluator.evaluate(source4kHevc10, flagship4kProfile).isLikelyIncompatible)

            // Registrar fallo real en runtime para 4K HEVC 10-bit
            DeviceVideoCapabilitiesProvider.recordRuntimeVideoFailure(
                mimeType = MimeTypes.VIDEO_H265,
                is10Bit = true,
                width = 3840,
                height = 2160,
            )
            assertEquals(1, DeviceVideoCapabilitiesProvider.runtimeFailureRevision.value)

            // Ahora 4K HEVC 10-bit queda marcado, mientras 1080p HEVC 10-bit sigue libre
            val after4k = SourceCompatibilityEvaluator.evaluate(source4kHevc10, flagship4kProfile)
            assertTrue(after4k.isLikelyIncompatible)
            assertNotNull(after4k.reason)

            val after1080 = SourceCompatibilityEvaluator.evaluate(source1080Hevc10, flagship4kProfile)
            assertFalse(after1080.isLikelyIncompatible)

            // También marca torrents 4K x265/HEVC que omitieron la etiqueta explícita 10bit/HDR
            val untagged4kHevc = torrentSource(
                "flagship_4k_untagged",
                StreamQuality.UHD_4K,
                listOf(StreamTechTag.HEVC),
            )
            assertTrue(SourceCompatibilityEvaluator.evaluate(untagged4kHevc, flagship4kProfile).isLikelyIncompatible)
        } finally {
            DeviceVideoCapabilitiesProvider.clearRuntimeFailuresForTesting()
        }
    }

    @Test
    fun runtimeVideoFailure_persistsAndHydratesCleanlyViaStorageKeys() {
        DeviceVideoCapabilitiesProvider.clearRuntimeFailuresForTesting()
        try {
            val savedSets = mutableListOf<Set<String>>()
            val initialFailure = RuntimeVideoFailure(
                mimeType = MimeTypes.VIDEO_H265,
                is10Bit = true,
                minWidth = 3840,
                minHeight = 2160,
            )
            DeviceVideoCapabilitiesProvider.initializePersistence(
                initialKeys = setOf(initialFailure.toStorageKey(), "invalid|key"),
                writer = { keys -> savedSets.add(keys) },
            )
            assertTrue(initialFailure in DeviceVideoCapabilitiesProvider.getRuntimeFailures())

            DeviceVideoCapabilitiesProvider.recordRuntimeVideoFailure(
                mimeType = MimeTypes.VIDEO_AV1,
                is10Bit = false,
                width = 1920,
                height = 1080,
            )
            assertEquals(1, savedSets.size)
            assertEquals(2, savedSets.first().size)
            assertTrue(savedSets.first().all { RuntimeVideoFailure.fromStorageKey(it) != null })
        } finally {
            DeviceVideoCapabilitiesProvider.clearRuntimeFailuresForTesting()
        }
    }
}
