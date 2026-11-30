package com.example.data.player

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import com.example.data.streams.StreamQuality
import com.example.data.streams.StreamSource
import com.example.data.streams.StreamTechTag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

@Immutable
data class VideoCodecCapability(
    val displayName: String,
    val mimeType: String,
    val hasHardwareDecoder: Boolean = false,
    val hasSoftwareDecoder: Boolean = false,
    val maxHardwareWidth: Int = 0,
    val maxHardwareHeight: Int = 0,
    val maxAnyWidth: Int = 0,
    val maxAnyHeight: Int = 0,
    val supportsMain10Hardware: Boolean = false,
    val supportsMain10Software: Boolean = false,
    val hardwareDecoderName: String? = null,
    val softwareDecoderName: String? = null,
    val supports4k24FpsHardware: Boolean = maxHardwareWidth >= 3840 && maxHardwareHeight >= 2160,
    val supportsHevcLevel51Hardware: Boolean = supportsMain10Hardware && maxHardwareWidth >= 3840 && maxHardwareHeight >= 2160,
    val supportsHevcHighTierLevel51Hardware: Boolean = supportsHevcLevel51Hardware,
) {
    val isSupported: Boolean
        get() = hasHardwareDecoder || hasSoftwareDecoder

    val supportsMain10: Boolean
        get() = supportsMain10Hardware || supportsMain10Software

    fun supportsHardwareResolution(width: Int, height: Int): Boolean {
        if (!hasHardwareDecoder) return false
        if (maxHardwareWidth <= 0 || maxHardwareHeight <= 0) return true
        return maxHardwareWidth >= width && maxHardwareHeight >= height
    }

    fun supportsAnyResolution(width: Int, height: Int): Boolean {
        if (!isSupported) return false
        if (maxAnyWidth <= 0 || maxAnyHeight <= 0) return true
        return maxAnyWidth >= width && maxAnyHeight >= height
    }

    fun formatCompactSummary(): String {
        if (!isSupported) return "No compatible"
        val res = if (hasHardwareDecoder) {
            formatResolutionLabel(maxHardwareWidth, maxHardwareHeight)
        } else {
            formatResolutionLabel(maxAnyWidth, maxAnyHeight)
        }
        val mode = if (hasHardwareDecoder) "HW" else "SW"
        val main10Suffix = when {
            mimeType != MimeTypes.VIDEO_H265 -> ""
            supportsMain10Hardware && supportsHevcHighTierLevel51Hardware -> " • Main10 HW (L5.1 High)"
            supportsMain10Hardware && supportsHevcLevel51Hardware -> " • Main10 HW (L5.1)"
            supportsMain10Hardware -> " • Main10 HW"
            supportsMain10Software -> " • Main10 SW"
            else -> " • solo 8-bit"
        }
        return "$mode hasta $res$main10Suffix"
    }

    companion object {
        fun formatResolutionLabel(width: Int, height: Int): String = when {
            width >= 3840 && height >= 2160 -> "4K (${width}×${height})"
            width >= 2560 && height >= 1440 -> "1440p (${width}×${height})"
            width >= 1920 && height >= 1080 -> "1080p (${width}×${height})"
            width >= 1280 && height >= 720 -> "720p (${width}×${height})"
            width > 0 && height > 0 -> "${width}×${height}"
            else -> "Sí"
        }
    }
}

@Immutable
data class RuntimeVideoFailure(
    val mimeType: String,
    val is10Bit: Boolean,
    val minWidth: Int,
    val minHeight: Int,
) {
    fun toStorageKey(): String =
        "${mimeType.lowercase(Locale.ROOT)}|${if (is10Bit) 1 else 0}|$minWidth|$minHeight"

    companion object {
        fun fromStorageKey(raw: String): RuntimeVideoFailure? {
            val parts = raw.trim().split('|')
            if (parts.size != 4) return null
            val mime = parts[0].trim().lowercase(Locale.ROOT)
            if (!mime.startsWith("video/")) return null
            val is10 = when (parts[1].trim()) {
                "1", "true" -> true
                "0", "false" -> false
                else -> return null
            }
            val w = parts[2].trim().toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val h = parts[3].trim().toIntOrNull()?.takeIf { it >= 0 } ?: return null
            return RuntimeVideoFailure(
                mimeType = mime,
                is10Bit = is10,
                minWidth = w,
                minHeight = h,
            )
        }
    }
}

@Immutable
data class DeviceVideoCapabilityProfile(
    val h264: VideoCodecCapability = VideoCodecCapability(
        displayName = "H.264",
        mimeType = MimeTypes.VIDEO_H264,
    ),
    val hevc: VideoCodecCapability = VideoCodecCapability(
        displayName = "HEVC",
        mimeType = MimeTypes.VIDEO_H265,
    ),
    val vp9: VideoCodecCapability = VideoCodecCapability(
        displayName = "VP9",
        mimeType = MimeTypes.VIDEO_VP9,
    ),
    val av1: VideoCodecCapability = VideoCodecCapability(
        displayName = "AV1",
        mimeType = MimeTypes.VIDEO_AV1,
    ),
    val hasDolbyVisionDecoder: Boolean = false,
    val hasHardwareDolbyVisionDecoder: Boolean = false,
    val maxDolbyVisionWidth: Int = 0,
    val maxDolbyVisionHeight: Int = 0,
    val dolbyVisionDecoderName: String? = null,
) {
    val allCodecs: List<VideoCodecCapability>
        get() = listOf(h264, hevc, vp9, av1)

    fun formatDolbyVisionSummary(): String = when {
        hasHardwareDolbyVisionDecoder -> {
            val res = VideoCodecCapability.formatResolutionLabel(maxDolbyVisionWidth, maxDolbyVisionHeight)
            "HW hasta $res"
        }
        hasDolbyVisionDecoder -> "SW"
        hevc.supportsMain10Hardware -> "Sin DV (respaldo HEVC 10-bit HW)"
        else -> "No compatible"
    }

    fun formatForDiagnostics(): String = buildString {
        appendLine("H.264: ${h264.formatCompactSummary()}")
        appendLine("HEVC: ${hevc.formatCompactSummary()}")
        appendLine("VP9: ${vp9.formatCompactSummary()}")
        appendLine("AV1: ${av1.formatCompactSummary()}")
        append("Dolby Vision: ${formatDolbyVisionSummary()}")
    }
}

@Immutable
data class SourceCompatibilityResult(
    val isLikelyIncompatible: Boolean = false,
    val reason: String? = null,
)

/**
 * Evalúa la compatibilidad probable de una fuente Stremio contra el perfil de capacidades
 * de video del dispositivo usando únicamente las etiquetas ya extraídas del nombre/metadatos.
 *
 * Política: para 1080p y 4K se exigen decodificadores por HARDWARE (los decodificadores por
 * software como OMX.google / c2.android no suprimen la advertencia).
 */
object SourceCompatibilityEvaluator {

    private const val WIDTH_4K = 3840
    private const val HEIGHT_4K = 2160
    private const val WIDTH_1080P = 1920
    private const val HEIGHT_1080P = 1080
    private const val WIDTH_720P = 1280
    private const val HEIGHT_720P = 720
    private const val WIDTH_480P = 720
    private const val HEIGHT_480P = 480

    fun evaluate(
        source: StreamSource,
        profile: DeviceVideoCapabilityProfile,
        runtimeFailures: Set<RuntimeVideoFailure> = DeviceVideoCapabilitiesProvider.getRuntimeFailures(),
    ): SourceCompatibilityResult {
        val tags = source.techTags
        val is4k = source.quality == StreamQuality.UHD_4K
        val is1080p = source.quality == StreamQuality.FHD_1080P
        val is720p = source.quality == StreamQuality.HD_720P
        val isHighRes = is4k || is1080p
        val (targetWidth, targetHeight) = targetResolutionFor(source.quality)

        val hasAv1 = StreamTechTag.AV1 in tags
        val hasHevc = StreamTechTag.HEVC in tags
        val hasBit10 = StreamTechTag.BIT_10 in tags
        val hasHdr = StreamTechTag.HDR in tags
        val hasDolbyVision = StreamTechTag.DOLBY_VISION in tags
        val hasRemux = StreamTechTag.REMUX in tags

        val impliesHevc = hasHevc || (is4k && (hasHdr || hasBit10 || hasRemux))
        val implies10Bit = hasBit10 || hasHdr || (is4k && hasRemux)

        // 0. Fallos reales aprendidos (p. ej. HW decoder que anunció 4K Main10 pero falló al decodificar).
        // Muchos torrents 4K HEVC/x265 omiten la etiqueta explícita "10bit" o "HDR" aunque sean Main10.
        if (runtimeFailures.isNotEmpty()) {
            val candidateMime = when {
                hasAv1 -> MimeTypes.VIDEO_AV1
                hasDolbyVision && profile.hasHardwareDolbyVisionDecoder -> MimeTypes.VIDEO_DOLBY_VISION
                impliesHevc || hasDolbyVision -> MimeTypes.VIDEO_H265
                else -> MimeTypes.VIDEO_H264
            }
            val assumes10BitForRuntimeMatch = implies10Bit || hasDolbyVision || (is4k && hasHevc)
            if (matchesRuntimeFailure(
                    failures = runtimeFailures,
                    mimeType = candidateMime,
                    is10Bit = assumes10BitForRuntimeMatch,
                    targetWidth = targetWidth,
                    targetHeight = targetHeight,
                )
            ) {
                return incompatible("El decodificador del dispositivo falló con este formato")
            }
        }

        // 1. AV1
        if (hasAv1) {
            if (isHighRes || source.quality == StreamQuality.OTHER) {
                if (!profile.av1.hasHardwareDecoder) {
                    return incompatible("AV1 sin decodificador por hardware")
                }
                if (targetWidth > 0 && !profile.av1.supportsHardwareResolution(targetWidth, targetHeight)) {
                    return incompatible("AV1 ${source.quality.badgeLabel} supera la resolución por hardware")
                }
            } else {
                if (!profile.av1.isSupported) {
                    return incompatible("AV1 no compatible en este dispositivo")
                }
                if (targetWidth > 0 && !profile.av1.supportsAnyResolution(targetWidth, targetHeight)) {
                    return incompatible("AV1 supera la resolución admitida")
                }
            }
        }

        // 2. Dolby Vision
        if (hasDolbyVision) {
            val dvHardwareReady = profile.hasHardwareDolbyVisionDecoder &&
                (targetWidth <= 0 ||
                    (profile.maxDolbyVisionWidth <= 0 && profile.maxDolbyVisionHeight <= 0) ||
                    (profile.maxDolbyVisionWidth >= targetWidth && profile.maxDolbyVisionHeight >= targetHeight))
            val dvAnyReady = profile.hasDolbyVisionDecoder &&
                (!isHighRes || profile.hasHardwareDolbyVisionDecoder)

            if (!dvHardwareReady && !dvAnyReady) {
                // Sin decodificador Dolby Vision: solo puede reproducirse con respaldo HEVC 10-bit
                // cuando además hay capa HDR/HDR10 compatible y el hardware soporta HEVC Main10 a esa resolución.
                val hevc4kSafe = !is4k || (
                    profile.hevc.supports4k24FpsHardware &&
                        profile.hevc.supportsHevcLevel51Hardware &&
                        profile.hevc.supportsHevcHighTierLevel51Hardware &&
                        !isFragile4kHevcDecoder(profile.hevc.hardwareDecoderName)
                    )
                val canFallbackToHevc = hasHdr &&
                    profile.hevc.supportsMain10Hardware &&
                    hevc4kSafe &&
                    (targetWidth <= 0 || profile.hevc.supportsHardwareResolution(targetWidth, targetHeight))
                if (!canFallbackToHevc) {
                    return if (!profile.hasDolbyVisionDecoder && !hasHdr) {
                        incompatible("Sin decodificador Dolby Vision en este dispositivo")
                    } else {
                        incompatible("Dolby Vision / HEVC 10-bit sin soporte por hardware")
                    }
                }
            }
        }

        // 3. HEVC / 10-bit / HDR / REMUX 4K
        if (impliesHevc) {
            if (isHighRes || source.quality == StreamQuality.OTHER) {
                if (!profile.hevc.hasHardwareDecoder) {
                    return incompatible("HEVC sin decodificador por hardware")
                }
                if (implies10Bit && !profile.hevc.supportsMain10Hardware) {
                    return incompatible("HEVC 10-bit / HDR sin soporte por hardware")
                }
                if (targetWidth > 0 && !profile.hevc.supportsHardwareResolution(targetWidth, targetHeight)) {
                    return incompatible("HEVC ${source.quality.badgeLabel} supera la resolución por hardware")
                }
                if (is4k && !profile.hevc.supports4k24FpsHardware) {
                    return incompatible("HEVC 4K supera el rendimiento por hardware de este dispositivo")
                }
                if (is4k && implies10Bit) {
                    if (!profile.hevc.supportsHevcLevel51Hardware) {
                        return incompatible("HEVC 4K 10-bit (Nivel 5.1) sin soporte por hardware")
                    }
                    if (!profile.hevc.supportsHevcHighTierLevel51Hardware) {
                        return incompatible("HEVC 4K 10-bit (High Tier) puede fallar en este dispositivo")
                    }
                    if (isFragile4kHevcDecoder(profile.hevc.hardwareDecoderName)) {
                        return incompatible("HEVC 4K 10-bit puede fallar en el decodificador de este dispositivo")
                    }
                }
            } else {
                if (!profile.hevc.isSupported) {
                    return incompatible("HEVC no compatible en este dispositivo")
                }
                if (implies10Bit && !profile.hevc.supportsMain10) {
                    return incompatible("HEVC 10-bit no compatible en este dispositivo")
                }
                if (targetWidth > 0 && !profile.hevc.supportsAnyResolution(targetWidth, targetHeight)) {
                    return incompatible("HEVC supera la resolución admitida")
                }
            }
        } else if (hasBit10 && !hasAv1) {
            // H.264 Hi10P (10-bit sin HEVC/AV1) casi nunca cuenta con soporte por hardware en TV Box
            if (!profile.h264.supportsMain10Hardware && (isHighRes || is720p || source.quality == StreamQuality.OTHER)) {
                return incompatible("Video 10-bit sin soporte por hardware")
            }
        }

        // 4. Comprobación de resolución 4K cuando no se especificó códec (p. ej. "Pelicula 2160p WEB-DL")
        if (is4k && !hasAv1 && !impliesHevc) {
            val any4kHardware = (profile.h264.supportsHardwareResolution(WIDTH_4K, HEIGHT_4K) &&
                profile.h264.supports4k24FpsHardware) ||
                (profile.hevc.supportsHardwareResolution(WIDTH_4K, HEIGHT_4K) &&
                    profile.hevc.supports4k24FpsHardware)
            if (!any4kHardware) {
                return incompatible("4K supera la resolución máxima por hardware")
            }
        }

        // 5. Comprobación 1080p sin códec explícito (asume H.264)
        if (is1080p && !hasAv1 && !impliesHevc) {
            val any1080Hardware = profile.h264.supportsHardwareResolution(WIDTH_1080P, HEIGHT_1080P) ||
                profile.hevc.supportsHardwareResolution(WIDTH_1080P, HEIGHT_1080P)
            if (!any1080Hardware) {
                return incompatible("1080p sin decodificador por hardware")
            }
        }

        return SourceCompatibilityResult(isLikelyIncompatible = false, reason = null)
    }

    fun applyToSources(
        sources: List<StreamSource>,
        profile: DeviceVideoCapabilityProfile,
        runtimeFailures: Set<RuntimeVideoFailure> = DeviceVideoCapabilitiesProvider.getRuntimeFailures(),
    ): List<StreamSource> {
        if (sources.isEmpty()) return sources
        return sources.map { source ->
            val result = evaluate(source, profile, runtimeFailures)
            if (source.isLikelyIncompatible == result.isLikelyIncompatible &&
                source.incompatibilityReason == result.reason
            ) {
                source
            } else {
                source.copy(
                    isLikelyIncompatible = result.isLikelyIncompatible,
                    incompatibilityReason = result.reason,
                )
            }
        }
    }

    private fun matchesRuntimeFailure(
        failures: Set<RuntimeVideoFailure>,
        mimeType: String,
        is10Bit: Boolean,
        targetWidth: Int,
        targetHeight: Int,
    ): Boolean {
        val normalizedMime = mimeType.lowercase(Locale.ROOT)
        return failures.any { failure ->
            if (!failure.mimeType.equals(normalizedMime, ignoreCase = true)) return@any false
            if (failure.is10Bit && !is10Bit) return@any false
            val matchesWidth = failure.minWidth <= 0 || targetWidth >= failure.minWidth
            val matchesHeight = failure.minHeight <= 0 || targetHeight >= failure.minHeight
            matchesWidth && matchesHeight
        }
    }

    internal fun isFragile4kHevcDecoder(decoderName: String?): Boolean {
        val lower = decoderName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (lower.isEmpty()) return false
        return lower == "c2.mtk.hevc.decoder" ||
            lower == "omx.mtk.video.decoder.hevc" ||
            lower.startsWith("c2.mtk.hevc.")
    }

    private fun targetResolutionFor(quality: StreamQuality): Pair<Int, Int> = when (quality) {
        StreamQuality.UHD_4K -> WIDTH_4K to HEIGHT_4K
        StreamQuality.FHD_1080P -> WIDTH_1080P to HEIGHT_1080P
        StreamQuality.HD_720P -> WIDTH_720P to HEIGHT_720P
        StreamQuality.SD_480P -> WIDTH_480P to HEIGHT_480P
        StreamQuality.OTHER -> 0 to 0
    }

    private fun incompatible(reason: String): SourceCompatibilityResult =
        SourceCompatibilityResult(isLikelyIncompatible = true, reason = reason)
}

/**
 * Proveedor con caché única (calculada una sola vez en el primer uso) del perfil de capacidades
 * de decodificación de video del dispositivo actual mediante [MediaCodecList] y Media3 [MediaCodecUtil].
 */
object DeviceVideoCapabilitiesProvider {

    @Volatile
    private var cachedProfile: DeviceVideoCapabilityProfile? = null

    private val runtimeFailures = CopyOnWriteArraySet<RuntimeVideoFailure>()
    private val _runtimeFailureRevision = MutableStateFlow(0)
    val runtimeFailureRevision: StateFlow<Int> = _runtimeFailureRevision.asStateFlow()

    @Volatile
    private var persistenceWriter: ((Set<String>) -> Unit)? = null

    fun getProfile(): DeviceVideoCapabilityProfile {
        cachedProfile?.let { return it }
        return synchronized(this) {
            cachedProfile ?: queryDeviceProfile().also { cachedProfile = it }
        }
    }

    fun getRuntimeFailures(): Set<RuntimeVideoFailure> =
        if (runtimeFailures.isEmpty()) emptySet() else runtimeFailures.toSet()

    fun initializePersistence(
        initialKeys: Set<String>,
        writer: (Set<String>) -> Unit,
    ) {
        persistenceWriter = writer
        var changed = false
        for (key in initialKeys) {
            val parsed = RuntimeVideoFailure.fromStorageKey(key) ?: continue
            if (runtimeFailures.add(parsed)) {
                changed = true
            }
        }
        if (changed) {
            _runtimeFailureRevision.value = _runtimeFailureRevision.value + 1
        }
    }

    fun recordRuntimeVideoFailure(
        mimeType: String?,
        is10Bit: Boolean,
        width: Int,
        height: Int,
    ) {
        val cleanMime = mimeType?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.startsWith("video/") } ?: return
        val (tierW, tierH) = normalizeFailureResolutionTier(width, height)
        val entry = RuntimeVideoFailure(
            mimeType = cleanMime,
            is10Bit = is10Bit,
            minWidth = tierW,
            minHeight = tierH,
        )
        if (runtimeFailures.add(entry)) {
            _runtimeFailureRevision.value = _runtimeFailureRevision.value + 1
            val snapshotKeys = runtimeFailures.mapTo(LinkedHashSet()) { it.toStorageKey() }
            persistenceWriter?.invoke(snapshotKeys)
        }
    }

    /**
     * Determina si existe al menos otro decodificador viable antes de reconstruir ExoPlayer en un
     * intento de respaldo. Para 4K 10-bit exige un decodificador por hardware alternativo, evitando
     * caer en decodificadores por software (como `c2.android.hevc.decoder`) que fallan en 4K Main10.
     */
    @OptIn(UnstableApi::class)
    fun hasViableAlternativeVideoDecoder(
        mimeType: String?,
        excludedDecoderNames: Set<String>,
        is4k: Boolean,
        is10Bit: Boolean,
    ): Boolean {
        val cleanMime = mimeType?.trim()?.takeIf { it.startsWith("video/", ignoreCase = true) } ?: return true
        val candidates = runCatching {
            MediaCodecUtil.getDecoderInfos(cleanMime, /* secure = */ false, /* tunneling = */ false)
        }.getOrNull() ?: return true
        if (candidates.isEmpty()) return false

        val remaining = candidates.filterNot { info ->
            excludedDecoderNames.any { excluded -> excluded.equals(info.name, ignoreCase = true) }
        }
        if (remaining.isEmpty()) return false

        if (is4k && is10Bit) {
            return remaining.any { info ->
                !info.softwareOnly && (info.hardwareAccelerated || !isSoftwareName(info.name))
            }
        }
        return true
    }

    internal fun clearRuntimeFailuresForTesting() {
        persistenceWriter = null
        runtimeFailures.clear()
        _runtimeFailureRevision.value = 0
    }

    internal fun setProfileForTesting(profile: DeviceVideoCapabilityProfile?) {
        synchronized(this) {
            cachedProfile = profile
        }
    }

    private fun normalizeFailureResolutionTier(width: Int, height: Int): Pair<Int, Int> = when {
        width >= 3000 || height >= 1800 -> 3840 to 2160
        width >= 1800 || height >= 1000 -> 1920 to 1080
        width >= 1100 || height >= 680 -> 1280 to 720
        else -> 0 to 0
    }

    @OptIn(UnstableApi::class)
    private fun queryDeviceProfile(): DeviceVideoCapabilityProfile {
        val allInfos = runCatching {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos?.toList().orEmpty()
        }.getOrDefault(emptyList())

        val h264 = inspectCodec(
            displayName = "H.264",
            mimeType = MimeTypes.VIDEO_H264,
            allCodecInfos = allInfos,
        )
        val hevc = inspectCodec(
            displayName = "HEVC",
            mimeType = MimeTypes.VIDEO_H265,
            allCodecInfos = allInfos,
        )
        val vp9 = inspectCodec(
            displayName = "VP9",
            mimeType = MimeTypes.VIDEO_VP9,
            allCodecInfos = allInfos,
        )
        val av1 = inspectCodec(
            displayName = "AV1",
            mimeType = MimeTypes.VIDEO_AV1,
            allCodecInfos = allInfos,
        )
        val dv = inspectCodec(
            displayName = "Dolby Vision",
            mimeType = MimeTypes.VIDEO_DOLBY_VISION,
            allCodecInfos = allInfos,
        )

        return DeviceVideoCapabilityProfile(
            h264 = h264,
            hevc = hevc,
            vp9 = vp9,
            av1 = av1,
            hasDolbyVisionDecoder = dv.isSupported,
            hasHardwareDolbyVisionDecoder = dv.hasHardwareDecoder,
            maxDolbyVisionWidth = dv.maxHardwareWidth.takeIf { it > 0 } ?: dv.maxAnyWidth,
            maxDolbyVisionHeight = dv.maxHardwareHeight.takeIf { it > 0 } ?: dv.maxAnyHeight,
            dolbyVisionDecoderName = dv.hardwareDecoderName ?: dv.softwareDecoderName,
        )
    }

    @OptIn(UnstableApi::class)
    private fun inspectCodec(
        displayName: String,
        mimeType: String,
        allCodecInfos: List<MediaCodecInfo>,
    ): VideoCodecCapability {
        var hasHw = false
        var hasSw = false
        var maxHwWidth = 0
        var maxHwHeight = 0
        var maxAnyWidth = 0
        var maxAnyHeight = 0
        var main10Hw = false
        var main10Sw = false
        var hwName: String? = null
        var swName: String? = null
        var supports4k24FpsHw = false
        var supportsHevcL51Hw = false
        var supportsHevcHighTierL51Hw = false

        val matchingFromList = allCodecInfos.filter { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }
        }

        for (info in matchingFromList) {
            val name = runCatching { info.name }.getOrDefault("")
            val isSoftware = isSoftwareDecoder(info, name)
            val caps = runCatching { info.getCapabilitiesForType(mimeType) }.getOrNull()
            val videoCaps = caps?.videoCapabilities
            val (w, h) = extractMaxSupportedSize(videoCaps)
            val has10Bit = supports10BitProfile(mimeType, caps)
            val has4k24 = supports4k24Fps(videoCaps, w, h)
            val hasL51 = supportsHevcLevel51(mimeType, caps)
            val hasHighL51 = supportsHevcHighTierLevel51(mimeType, caps)

            if (isSoftware) {
                hasSw = true
                if (swName == null && name.isNotBlank()) swName = name
                if (has10Bit) main10Sw = true
            } else {
                hasHw = true
                if (hwName == null && name.isNotBlank()) hwName = name
                if (has10Bit) main10Hw = true
                if (has4k24) supports4k24FpsHw = true
                if (hasL51) supportsHevcL51Hw = true
                if (hasHighL51) supportsHevcHighTierL51Hw = true
                if (isLargerResolution(w, h, maxHwWidth, maxHwHeight)) {
                    maxHwWidth = w
                    maxHwHeight = h
                }
            }
            if (isLargerResolution(w, h, maxAnyWidth, maxAnyHeight)) {
                maxAnyWidth = w
                maxAnyHeight = h
            }
        }

        // Complementar con Media3 MediaCodecUtil (filtra bloqueados/defectuosos y puede revelar
        // perfiles adicionales en ROMs de TV).
        val media3Infos = runCatching {
            MediaCodecUtil.getDecoderInfos(mimeType, /* secure = */ false, /* tunneling = */ false)
        }.getOrDefault(emptyList())

        for (decoderInfo in media3Infos) {
            val name = decoderInfo.name
            val isSoftware = decoderInfo.softwareOnly || (!decoderInfo.hardwareAccelerated && isSoftwareName(name))
            val caps = decoderInfo.capabilities
            val videoCaps = caps?.videoCapabilities
            val (w, h) = extractMaxSupportedSize(videoCaps)
            val has10Bit = supports10BitProfile(mimeType, caps)
            val has4k24 = supports4k24Fps(videoCaps, w, h)
            val hasL51 = supportsHevcLevel51(mimeType, caps)
            val hasHighL51 = supportsHevcHighTierLevel51(mimeType, caps)

            if (isSoftware) {
                hasSw = true
                if (swName == null && name.isNotBlank()) swName = name
                if (has10Bit) main10Sw = true
            } else {
                hasHw = true
                if (hwName == null && name.isNotBlank()) hwName = name
                if (has10Bit) main10Hw = true
                if (has4k24) supports4k24FpsHw = true
                if (hasL51) supportsHevcL51Hw = true
                if (hasHighL51) supportsHevcHighTierL51Hw = true
                if (isLargerResolution(w, h, maxHwWidth, maxHwHeight)) {
                    maxHwWidth = w
                    maxHwHeight = h
                }
            }
            if (isLargerResolution(w, h, maxAnyWidth, maxAnyHeight)) {
                maxAnyWidth = w
                maxAnyHeight = h
            }
        }

        return VideoCodecCapability(
            displayName = displayName,
            mimeType = mimeType,
            hasHardwareDecoder = hasHw,
            hasSoftwareDecoder = hasSw,
            maxHardwareWidth = maxHwWidth,
            maxHardwareHeight = maxHwHeight,
            maxAnyWidth = maxAnyWidth,
            maxAnyHeight = maxAnyHeight,
            supportsMain10Hardware = main10Hw,
            supportsMain10Software = main10Sw,
            hardwareDecoderName = hwName,
            softwareDecoderName = swName,
            supports4k24FpsHardware = supports4k24FpsHw,
            supportsHevcLevel51Hardware = supportsHevcL51Hw,
            supportsHevcHighTierLevel51Hardware = supportsHevcHighTierL51Hw,
        )
    }

    internal fun isSoftwareName(decoderName: String): Boolean {
        val lower = decoderName.trim().lowercase(Locale.ROOT)
        return lower.startsWith("omx.google.") ||
            lower.startsWith("c2.android.") ||
            lower.startsWith("c2.google.") ||
            lower.startsWith("omx.ffmpeg.") ||
            lower.startsWith("omx.sec.avc.sw.") ||
            lower.contains(".sw.") ||
            lower.contains("software") ||
            lower.contains("dav1d") ||
            lower.contains("libgav1")
    }

    private fun isSoftwareDecoder(info: MediaCodecInfo, name: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val swOnly = runCatching { info.isSoftwareOnly }.getOrDefault(false)
            if (swOnly) return true
            val hwAccel = runCatching { info.isHardwareAccelerated }.getOrDefault(true)
            if (!hwAccel) return true
        }
        return isSoftwareName(name)
    }

    private fun supports4k24Fps(
        videoCaps: MediaCodecInfo.VideoCapabilities?,
        maxW: Int,
        maxH: Int,
    ): Boolean {
        if (videoCaps == null) return maxW >= 3840 && maxH >= 2160
        return runCatching { videoCaps.areSizeAndRateSupported(3840, 2160, 24.0) }.getOrDefault(false)
    }

    private fun isHevcMain10Profile(profile: Int): Boolean {
        return profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus)
    }

    private fun supportsHevcLevel51(
        mimeType: String,
        caps: MediaCodecInfo.CodecCapabilities?,
    ): Boolean {
        if (mimeType != MimeTypes.VIDEO_H265) return false
        val levels = caps?.profileLevels ?: return false
        return levels.any { pl ->
            isHevcMain10Profile(pl.profile) && pl.level in HEVC_LEVEL_51_OR_HIGHER
        }
    }

    private fun supportsHevcHighTierLevel51(
        mimeType: String,
        caps: MediaCodecInfo.CodecCapabilities?,
    ): Boolean {
        if (mimeType != MimeTypes.VIDEO_H265) return false
        val levels = caps?.profileLevels ?: return false
        return levels.any { pl ->
            isHevcMain10Profile(pl.profile) && pl.level in HEVC_HIGH_TIER_51_OR_HIGHER
        }
    }

    private fun extractMaxSupportedSize(
        videoCaps: MediaCodecInfo.VideoCapabilities?,
    ): Pair<Int, Int> {
        if (videoCaps == null) return 0 to 0
        val standardTiers = listOf(
            3840 to 2160,
            2560 to 1440,
            1920 to 1080,
            1280 to 720,
            720 to 480,
        )
        for ((w, h) in standardTiers) {
            val supported = runCatching { videoCaps.isSizeSupported(w, h) }.getOrDefault(false)
            if (supported) {
                return w to h
            }
        }
        val upperW = runCatching { videoCaps.supportedWidths?.upper ?: 0 }.getOrDefault(0)
        val upperH = runCatching { videoCaps.supportedHeights?.upper ?: 0 }.getOrDefault(0)
        return upperW.coerceAtLeast(0) to upperH.coerceAtLeast(0)
    }

    private fun supports10BitProfile(
        mimeType: String,
        caps: MediaCodecInfo.CodecCapabilities?,
    ): Boolean {
        val levels = caps?.profileLevels ?: return false
        return when (mimeType) {
            MimeTypes.VIDEO_H265 -> levels.any { pl -> isHevcMain10Profile(pl.profile) }

            MimeTypes.VIDEO_H264 -> levels.any { pl ->
                pl.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10
            }

            MimeTypes.VIDEO_VP9 -> levels.any { pl ->
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                    (pl.profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2 ||
                        pl.profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR ||
                        pl.profile == MediaCodecInfo.CodecProfileLevel.VP9Profile3 ||
                        pl.profile == MediaCodecInfo.CodecProfileLevel.VP9Profile3HDR)
            }

            MimeTypes.VIDEO_AV1 -> levels.any { pl ->
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    (pl.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10 ||
                        pl.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10 ||
                        pl.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus)
            }

            else -> false
        }
    }

    private fun isLargerResolution(w: Int, h: Int, currentW: Int, currentH: Int): Boolean {
        val area = w.toLong() * h.toLong()
        val currentArea = currentW.toLong() * currentH.toLong()
        return area > currentArea
    }

    private val HEVC_LEVEL_51_OR_HIGHER = setOf(
        MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel51,
        MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel51,
        MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel52,
        MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel52,
        MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel6,
        MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel6,
        MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel61,
        MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel61,
        MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel62,
        MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel62,
    )

    private val HEVC_HIGH_TIER_51_OR_HIGHER = setOf(
        MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel51,
        MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel52,
        MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel6,
        MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel61,
        MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel62,
    )
}
