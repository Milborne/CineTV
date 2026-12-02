package com.example.ui.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException
import com.example.data.diagnostics.BreadcrumbLogger
import com.example.data.player.DeviceVideoCapabilitiesProvider
import com.example.data.torrent.TorrentErrorMapper
import com.example.data.torrent.TorrentErrorType
import com.example.data.torrent.TorrentSeekTimeoutException
import java.io.EOFException
import java.util.Locale

enum class DolbyVisionFallbackStatus {
    NONE,
    FALLBACK_TO_HEVC,
    NO_COMPATIBLE_BASE_LAYER,
}

@Immutable
data class MediaDiagnosticsSnapshot(
    val containerMimeType: String? = null,
    val containerExtensionHint: String? = null,
    val videoMimeType: String? = null,
    val videoCodecs: String? = null,
    val videoProfileLevel: String? = null,
    val videoWidth: Int = Format.NO_VALUE,
    val videoHeight: Int = Format.NO_VALUE,
    val bitDepth: Int = Format.NO_VALUE,
    val hdrType: String? = null,
    val audioMimeType: String? = null,
    val videoDecoderName: String? = null,
    val audioDecoderName: String? = null,
    val dolbyVisionFallbackStatus: DolbyVisionFallbackStatus = DolbyVisionFallbackStatus.NONE,
) {
    val isDolbyVisionProfile5: Boolean
        get() {
            val c = videoCodecs?.lowercase(Locale.ROOT).orEmpty()
            return c.startsWith("dvhe.05") || c.startsWith("dvh1.05") || c.contains("dvhe.05") || c.contains("dvh1.05")
        }
}

@Immutable
data class PlaybackErrorInfo(
    val userMessage: String,
    val technicalDetails: String? = null,
    val errorCodeName: String? = null,
    val isCapabilityError: Boolean = false,
    val canRetry: Boolean = true,
    val isVideoDecoderFailure: Boolean = false,
    val isAudioDecoderFailure: Boolean = false,
    val failingDecoderName: String? = null,
    val canTryFallbackDecoder: Boolean = false,
)

/**
 * Listener de diagnóstico de video/medios (complementa a [AudioDiagnosticsListener]):
 * - Registra formato de video seleccionado, contenedor, perfil/nivel, resolución, profundidad de bits/HDR,
 *   MIME de audio y nombre del decodificador en Logcat y en [BreadcrumbLogger].
 * - NUNCA registra URLs, magnets, infohashes, rutas completas ni cabeceras HTTP.
 */
@OptIn(UnstableApi::class)
class VideoDiagnosticsListener(
    private val labelProvider: () -> String,
    private val logger: (level: Int, tag: String, message: String) -> Unit = { level, tag, msg ->
        Log.println(level, tag, msg)
    },
    private val breadcrumbWriter: (step: String, detail: String?) -> Unit = { step, detail ->
        BreadcrumbLogger.log(step, detail)
    },
) : AnalyticsListener {

    @Volatile
    private var currentSnapshot: MediaDiagnosticsSnapshot = MediaDiagnosticsSnapshot()

    private var lastLoggedVideoSignature: String? = null
    private var lastLoggedDecoderName: String? = null

    fun snapshot(): MediaDiagnosticsSnapshot = currentSnapshot

    fun resetForNewStream(containerExtensionHint: String? = null) {
        val safeExt = sanitizeExtension(containerExtensionHint)
        currentSnapshot = MediaDiagnosticsSnapshot(containerExtensionHint = safeExt)
        lastLoggedVideoSignature = null
        lastLoggedDecoderName = null
    }

    fun setContainerExtensionHint(extension: String?) {
        val safeExt = sanitizeExtension(extension) ?: return
        currentSnapshot = currentSnapshot.copy(containerExtensionHint = safeExt)
    }

    fun recordDolbyVisionFallback(status: DolbyVisionFallbackStatus) {
        if (currentSnapshot.dolbyVisionFallbackStatus == status) return
        currentSnapshot = currentSnapshot.copy(dolbyVisionFallbackStatus = status)
        breadcrumbWriter("dv_fallback", "status=${status.name}")
        logger(
            Log.INFO,
            LOG_TAG,
            "Dolby Vision fallback [${safeLabel()}]: status=${status.name} codecs=${currentSnapshot.videoCodecs ?: "unknown"}",
        )
    }

    override fun onMediaItemTransition(
        eventTime: AnalyticsListener.EventTime,
        mediaItem: MediaItem?,
        reason: Int,
    ) {
        resetForNewStream(currentSnapshot.containerExtensionHint)
    }

    override fun onTracksChanged(
        eventTime: AnalyticsListener.EventTime,
        tracks: Tracks,
    ) {
        var bestVideoFormat: Format? = null
        var bestAudioFormat: Format? = null

        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_VIDEO && group.length > 0) {
                for (i in 0 until group.length) {
                    val fmt = group.getTrackFormat(i)
                    if (bestVideoFormat == null || group.isTrackSelected(i)) {
                        bestVideoFormat = fmt
                        if (group.isTrackSelected(i)) break
                    }
                }
            } else if (group.type == C.TRACK_TYPE_AUDIO && group.length > 0) {
                for (i in 0 until group.length) {
                    val fmt = group.getTrackFormat(i)
                    if (bestAudioFormat == null || group.isTrackSelected(i)) {
                        bestAudioFormat = fmt
                        if (group.isTrackSelected(i)) break
                    }
                }
            }
        }

        if (bestVideoFormat != null) {
            updateVideoFormat(bestVideoFormat)
        }
        if (bestAudioFormat != null) {
            val audioMime = bestAudioFormat.sampleMimeType
            if (!audioMime.isNullOrBlank()) {
                currentSnapshot = currentSnapshot.copy(audioMimeType = audioMime)
            }
        }
    }

    override fun onVideoInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        updateVideoFormat(format)
    }

    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        val cleanName = decoderName.trim().take(64).ifBlank { null }
        currentSnapshot = currentSnapshot.copy(videoDecoderName = cleanName)
        if (cleanName != null && cleanName != lastLoggedDecoderName) {
            lastLoggedDecoderName = cleanName
            val detail = "decoder=$cleanName mime=${currentSnapshot.videoMimeType ?: "unknown"} initMs=$initializationDurationMs"
            logger(Log.INFO, LOG_TAG, "Video decoder [${safeLabel()}]: $detail")
            breadcrumbWriter("video_decoder", detail)
        }
    }

    override fun onAudioInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        val mime = format.sampleMimeType?.takeIf { it.isNotBlank() } ?: return
        currentSnapshot = currentSnapshot.copy(audioMimeType = mime)
    }

    override fun onAudioDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        val cleanName = decoderName.trim().take(64).ifBlank { null }
        currentSnapshot = currentSnapshot.copy(audioDecoderName = cleanName)
    }

    override fun onVideoCodecError(
        eventTime: AnalyticsListener.EventTime,
        videoCodecError: Exception,
    ) {
        val errorClass = videoCodecError::class.java.simpleName
        val detail = "mime=${currentSnapshot.videoMimeType ?: "unknown"} decoder=${currentSnapshot.videoDecoderName ?: "sin_decodificador"} err=$errorClass"
        logger(Log.WARN, LOG_TAG, "Video codec error [${safeLabel()}]: $detail")
        breadcrumbWriter("video_codec_error", detail)
    }

    private fun updateVideoFormat(format: Format) {
        val container = format.containerMimeType?.takeIf { it.isNotBlank() }
            ?: currentSnapshot.containerMimeType
        val mime = format.sampleMimeType?.takeIf { it.isNotBlank() }
            ?: currentSnapshot.videoMimeType
        val codecs = format.codecs?.takeIf { it.isNotBlank() }
            ?: currentSnapshot.videoCodecs
        val width = if (format.width > 0) format.width else currentSnapshot.videoWidth
        val height = if (format.height > 0) format.height else currentSnapshot.videoHeight
        val bitDepth = inferBitDepth(format, codecs)
            .takeIf { it > 0 } ?: currentSnapshot.bitDepth
        val hdrType = inferHdrType(format, mime, codecs) ?: currentSnapshot.hdrType
        val profileLevel = inferProfileLevelLabel(mime, codecs) ?: currentSnapshot.videoProfileLevel

        var dvFallback = currentSnapshot.dolbyVisionFallbackStatus
        if (mime == MimeTypes.VIDEO_DOLBY_VISION && isDolbyVisionProfile5Codec(codecs)) {
            dvFallback = DolbyVisionFallbackStatus.NO_COMPATIBLE_BASE_LAYER
        }

        currentSnapshot = currentSnapshot.copy(
            containerMimeType = container,
            videoMimeType = mime,
            videoCodecs = codecs,
            videoProfileLevel = profileLevel,
            videoWidth = width,
            videoHeight = height,
            bitDepth = bitDepth,
            hdrType = hdrType,
            dolbyVisionFallbackStatus = dvFallback,
        )

        val sig = "$container|$mime|$codecs|${width}x${height}|$bitDepth|$hdrType"
        if (sig != lastLoggedVideoSignature) {
            lastLoggedVideoSignature = sig
            val resPart = if (width > 0 && height > 0) "${width}x${height}" else "unknown"
            val bitPart = if (bitDepth > 0) "${bitDepth}bit" else "?"
            val detail = "container=${container ?: "?"} mime=${mime ?: "?"} profile=${profileLevel ?: codecs ?: "?"} res=$resPart depth=$bitPart hdr=${hdrType ?: "SDR"}"
            logger(Log.INFO, LOG_TAG, "Video format [${safeLabel()}]: $detail")
            breadcrumbWriter("video_format", detail)
        }
    }

    private fun safeLabel(): String {
        val raw = runCatching { labelProvider() }.getOrDefault("").trim()
        if (raw.isEmpty()) return "stream"
        val lower = raw.lowercase(Locale.ROOT)
        if (lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("magnet:") ||
            lower.startsWith("torrent://")
        ) {
            return "stream"
        }
        return raw.take(48)
    }

    companion object {
        private const val LOG_TAG = "CineTV_Video"

        internal fun sanitizeExtension(raw: String?): String? {
            val clean = raw?.trim()?.substringAfterLast('.')?.lowercase(Locale.ROOT).orEmpty()
            return if (clean.length in 2..6 && clean.all { it.isLetterOrDigit() }) clean else null
        }

        internal fun isDolbyVisionProfile5Codec(codecs: String?): Boolean {
            val c = codecs?.lowercase(Locale.ROOT).orEmpty()
            return c.startsWith("dvhe.05") || c.startsWith("dvh1.05")
        }

        internal fun inferBitDepth(format: Format, codecs: String?): Int {
            val lumaBits = format.colorInfo?.lumaBitdepth ?: Format.NO_VALUE
            if (lumaBits > 0) return lumaBits
            val c = codecs?.lowercase(Locale.ROOT).orEmpty()
            return when {
                c.startsWith("hev1.2") || c.startsWith("hvc1.2") -> 10
                c.startsWith("hev1.1") || c.startsWith("hvc1.1") -> 8
                c.startsWith("avc1.6e") || c.startsWith("avc1.7a") -> 10
                c.startsWith("av01.") && c.contains(".10") -> 10
                c.startsWith("av01.") && c.contains(".12") -> 12
                c.startsWith("av01.") && c.contains(".08") -> 8
                c.startsWith("vp09.02") || c.startsWith("vp09.03") -> 10
                c.startsWith("vp09.00") -> 8
                c.startsWith("dvhe.") || c.startsWith("dvh1.") -> 10
                else -> Format.NO_VALUE
            }
        }

        internal fun inferHdrType(format: Format, mime: String?, codecs: String?): String? {
            if (mime == MimeTypes.VIDEO_DOLBY_VISION ||
                codecs?.startsWith("dvhe.", ignoreCase = true) == true ||
                codecs?.startsWith("dvh1.", ignoreCase = true) == true
            ) {
                return "Dolby Vision"
            }
            val colorInfo: ColorInfo = format.colorInfo ?: return null
            return when (colorInfo.colorTransfer) {
                C.COLOR_TRANSFER_ST2084 -> "HDR10"
                C.COLOR_TRANSFER_HLG -> "HLG"
                C.COLOR_TRANSFER_SDR -> "SDR"
                else -> null
            }
        }

        internal fun inferProfileLevelLabel(mime: String?, codecs: String?): String? {
            val c = codecs?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val lower = c.lowercase(Locale.ROOT)
            return when {
                lower.startsWith("hev1.2") || lower.startsWith("hvc1.2") -> "Main10 ($c)"
                lower.startsWith("hev1.1") || lower.startsWith("hvc1.1") -> "Main ($c)"
                lower.startsWith("dvhe.05") || lower.startsWith("dvh1.05") -> "DV Profile 5 ($c)"
                lower.startsWith("dvhe.07") || lower.startsWith("dvh1.07") -> "DV Profile 7 ($c)"
                lower.startsWith("dvhe.08") || lower.startsWith("dvh1.08") -> "DV Profile 8 ($c)"
                lower.startsWith("avc1.6e") -> "High 10 ($c)"
                lower.startsWith("avc1.64") -> "High ($c)"
                lower.startsWith("avc1.4d") -> "Main ($c)"
                lower.startsWith("avc1.42") -> "Baseline ($c)"
                else -> c.take(28)
            }
        }
    }
}

/**
 * Mapea cada [PlaybackException] de Media3 a un mensaje claro en español + línea técnica
 * sanitizada ("Detalles") y determina si el botón "Reintentar" tiene sentido mostrarse.
 */
@OptIn(UnstableApi::class)
object PlaybackErrorMapper {

    fun map(
        error: PlaybackException,
        diagnostics: MediaDiagnosticsSnapshot = MediaDiagnosticsSnapshot(),
        isLiveChannel: Boolean = false,
        isTorrent: Boolean = false,
        fallbackMessage: String = "No se pudo reproducir el video.",
    ): PlaybackErrorInfo {
        val codeName = runCatching { error.errorCodeName }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "ERROR_CODE_${error.errorCode}"

        val exoError = error as? ExoPlaybackException
        val decoderInitCause = findCause<MediaCodecRenderer.DecoderInitializationException>(error)
        val codecDecoderCause = findCause<MediaCodecDecoderException>(error)
        val isAudioFailure = isAudioRendererError(
            error = error,
            exoError = exoError,
            decoderInitCause = decoderInitCause,
            codecDecoderCause = codecDecoderCause,
        )
        val isVideoFailure = !isAudioFailure && isVideoRendererError(
            error = error,
            exoError = exoError,
            decoderInitCause = decoderInitCause,
            codecDecoderCause = codecDecoderCause,
        )
        val mergedDiagnostics = mergeRendererException(
            base = diagnostics,
            exoError = exoError,
            decoderInitCause = decoderInitCause,
            codecDecoderCause = codecDecoderCause,
            isAudioFailure = isAudioFailure,
        )
        val failingDecoderName = resolveFailingDecoderName(
            diagnostics = mergedDiagnostics,
            exoError = exoError,
            decoderInitCause = decoderInitCause,
            codecDecoderCause = codecDecoderCause,
            isAudioFailure = isAudioFailure,
        )
        val canTryFallbackDecoder = isVideoFailure &&
            !failingDecoderName.isNullOrBlank() &&
            !DeviceVideoCapabilitiesProvider.isSoftwareName(failingDecoderName) &&
            error.errorCode in FALLBACK_ELIGIBLE_VIDEO_ERROR_CODES

        val codecShort = describeVideoCodecShort(mergedDiagnostics)
        val audioCodecShort = shortMimeLabel(mergedDiagnostics.audioMimeType)
        val resLabel = describeResolution(mergedDiagnostics)

        if (findCause<TorrentSeekTimeoutException>(error) != null) {
            val msg = TorrentErrorMapper.messageFor(TorrentErrorType.SEEK_TIMEOUT)
            return buildInfo(
                userMessage = msg,
                diagnostics = mergedDiagnostics,
                errorCodeName = "TORRENT_SEEK_TIMEOUT",
                isCapabilityError = false,
                canRetry = true,
            )
        }

        val httpCause = findCause<HttpDataSource.InvalidResponseCodeException>(error)
        val unrecognizedCause = findCause<UnrecognizedInputFormatException>(error)
        val eofCause = findCause<EOFException>(error)

        val is4kVideo = mergedDiagnostics.videoWidth >= 3000 || mergedDiagnostics.videoHeight >= 1800
        val isHevc10Bit = mergedDiagnostics.videoMimeType.equals(MimeTypes.VIDEO_H265, ignoreCase = true) &&
            (mergedDiagnostics.bitDepth >= 10 ||
                mergedDiagnostics.videoCodecs?.lowercase(Locale.ROOT)?.let {
                    it.startsWith("hvc1.2") || it.startsWith("hev1.2")
                } == true)
        val isSoftwareDecoderFailure = !failingDecoderName.isNullOrBlank() &&
            DeviceVideoCapabilitiesProvider.isSoftwareName(failingDecoderName)
        val hevc10HintSuffix = if (isHevc10Bit || is4kVideo) {
            " Prueba una fuente 1080p o H.264 (8-bit)."
        } else {
            ""
        }

        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> {
                val msg = when {
                    isAudioFailure && audioCodecShort != null ->
                        "Tu dispositivo no puede decodificar la pista de audio ($audioCodecShort)."
                    isAudioFailure ->
                        "Tu dispositivo no puede decodificar la pista de audio de este video."
                    mergedDiagnostics.dolbyVisionFallbackStatus == DolbyVisionFallbackStatus.NO_COMPATIBLE_BASE_LAYER ||
                        mergedDiagnostics.isDolbyVisionProfile5 ->
                        "Tu dispositivo no puede decodificar Dolby Vision (sin capa base HEVC compatible)."
                    codecShort != null ->
                        "Tu dispositivo no puede decodificar este video ($codecShort).$hevc10HintSuffix"
                    else ->
                        "Tu dispositivo no puede decodificar este formato de video."
                }
                buildInfo(
                    userMessage = msg,
                    diagnostics = mergedDiagnostics,
                    errorCodeName = codeName,
                    isCapabilityError = true,
                    canRetry = false,
                    isVideoDecoderFailure = isVideoFailure,
                    isAudioDecoderFailure = isAudioFailure,
                    failingDecoderName = failingDecoderName,
                    canTryFallbackDecoder = false,
                )
            }

            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> {
                val msg = when {
                    isAudioFailure && audioCodecShort != null ->
                        "El formato de audio supera las capacidades de este dispositivo ($audioCodecShort)."
                    resLabel != null && codecShort != null ->
                        "Resolución demasiado alta para este dispositivo ($resLabel • $codecShort).$hevc10HintSuffix"
                    resLabel != null ->
                        "Resolución demasiado alta para este dispositivo ($resLabel).$hevc10HintSuffix"
                    codecShort != null ->
                        "Perfil de video demasiado exigente para este dispositivo ($codecShort).$hevc10HintSuffix"
                    else ->
                        "Resolución demasiado alta para este dispositivo."
                }
                buildInfo(
                    userMessage = msg,
                    diagnostics = mergedDiagnostics,
                    errorCodeName = codeName,
                    isCapabilityError = true,
                    canRetry = false,
                    isVideoDecoderFailure = isVideoFailure,
                    isAudioDecoderFailure = isAudioFailure,
                    failingDecoderName = failingDecoderName,
                    canTryFallbackDecoder = canTryFallbackDecoder,
                )
            }

            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> {
                val msg = when {
                    isAudioFailure ->
                        "No se pudo iniciar el decodificador de audio (${audioCodecShort ?: "desconocido"})."
                    mergedDiagnostics.dolbyVisionFallbackStatus == DolbyVisionFallbackStatus.NO_COMPATIBLE_BASE_LAYER ||
                        mergedDiagnostics.isDolbyVisionProfile5 ->
                        "Tu dispositivo no puede decodificar Dolby Vision (sin capa base HEVC)."
                    codecShort != null ->
                        "Tu dispositivo no puede decodificar este video ($codecShort).$hevc10HintSuffix"
                    else ->
                        "No se pudo iniciar el decodificador de video en este dispositivo."
                }
                buildInfo(
                    userMessage = msg,
                    diagnostics = mergedDiagnostics,
                    errorCodeName = codeName,
                    isCapabilityError = true,
                    canRetry = false,
                    isVideoDecoderFailure = isVideoFailure,
                    isAudioDecoderFailure = isAudioFailure,
                    failingDecoderName = failingDecoderName,
                    canTryFallbackDecoder = canTryFallbackDecoder,
                )
            }

            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> {
                val msg = when {
                    isAudioFailure && audioCodecShort != null ->
                        "No hay decodificador de audio disponible en este dispositivo para $audioCodecShort."
                    codecShort != null ->
                        "No hay decodificador disponible en este dispositivo para $codecShort.$hevc10HintSuffix"
                    else ->
                        "No se encontró un decodificador compatible en este dispositivo."
                }
                buildInfo(
                    userMessage = msg,
                    diagnostics = mergedDiagnostics,
                    errorCodeName = codeName,
                    isCapabilityError = true,
                    canRetry = false,
                    isVideoDecoderFailure = isVideoFailure,
                    isAudioDecoderFailure = isAudioFailure,
                    failingDecoderName = failingDecoderName,
                    canTryFallbackDecoder = false,
                )
            }

            PlaybackException.ERROR_CODE_DECODING_FAILED -> {
                val msg = when {
                    isAudioFailure && audioCodecShort != null ->
                        "El decodificador de audio falló al reproducir la pista ($audioCodecShort)."
                    isAudioFailure ->
                        "El decodificador de audio falló al reproducir este video."
                    isHevc10Bit && is4kVideo && isSoftwareDecoderFailure ->
                        "Este dispositivo no tiene decodificador por hardware capaz de reproducir 4K HEVC 10-bit. Prueba una fuente 1080p o H.264 (8-bit)."
                    codecShort != null ->
                        "El decodificador del dispositivo falló al reproducir este video ($codecShort).$hevc10HintSuffix"
                    else ->
                        "El decodificador del dispositivo falló al reproducir este video."
                }
                buildInfo(
                    userMessage = msg,
                    diagnostics = mergedDiagnostics,
                    errorCodeName = codeName,
                    isCapabilityError = true,
                    canRetry = false,
                    isVideoDecoderFailure = isVideoFailure,
                    isAudioDecoderFailure = isAudioFailure,
                    failingDecoderName = failingDecoderName,
                    canTryFallbackDecoder = canTryFallbackDecoder,
                )
            }

            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> {
                val msg = when {
                    isLiveChannel -> "Formato de transmisión no compatible o señal temporalmente caída."
                    isTorrent -> "El torrent no contiene un video reproducible."
                    else -> "Formato de contenedor de video no compatible."
                }
                buildInfo(
                    userMessage = msg,
                    diagnostics = mergedDiagnostics,
                    errorCodeName = codeName,
                    isCapabilityError = !isLiveChannel,
                    canRetry = isLiveChannel,
                )
            }

            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> {
                val msg = if (isLiveChannel) {
                    "La señal del canal llegó incompleta o dañada."
                } else {
                    "El archivo está incompleto o dañado."
                }
                buildInfo(msg, mergedDiagnostics, codeName, isCapabilityError = false, canRetry = true)
            }

            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> {
                val msg = if (isLiveChannel) {
                    "La lista de transmisión del canal está dañada o incompleta."
                } else {
                    "El archivo de transmisión está incompleto o dañado."
                }
                buildInfo(msg, mergedDiagnostics, codeName, isCapabilityError = false, canRetry = true)
            }

            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> {
                val msg = if (isLiveChannel) {
                    "Formato de transmisión en vivo no compatible."
                } else {
                    "El tipo de transmisión no es compatible con este reproductor."
                }
                buildInfo(
                    userMessage = msg,
                    diagnostics = mergedDiagnostics,
                    errorCodeName = codeName,
                    isCapabilityError = !isLiveChannel,
                    canRetry = isLiveChannel,
                )
            }

            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> {
                val msg = if (isLiveChannel) {
                    "Sin conexión a internet o servidor del canal no disponible."
                } else {
                    "Sin conexión a internet o no se pudo conectar con el servidor."
                }
                buildInfo(msg, mergedDiagnostics, codeName, isCapabilityError = false, canRetry = true)
            }

            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_TIMEOUT,
            -> {
                val msg = if (isLiveChannel) {
                    "Tiempo de espera agotado al conectar con el canal. Intenta de nuevo o cambia de canal."
                } else {
                    "Tiempo de espera agotado al cargar el video."
                }
                buildInfo(msg, mergedDiagnostics, codeName, isCapabilityError = false, canRetry = true)
            }

            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> {
                val status = httpCause?.responseCode
                val msg = when {
                    status == 404 && isLiveChannel ->
                        "El canal no fue encontrado en el servidor (HTTP 404)."
                    status == 404 ->
                        "El video no fue encontrado en el servidor (HTTP 404)."
                    status != null && isLiveChannel ->
                        "El canal no está disponible en este momento (HTTP $status)."
                    status != null ->
                        "El servidor devolvió un error HTTP $status al cargar el video."
                    isLiveChannel ->
                        "El canal no está disponible en este momento."
                    else ->
                        "El servidor devolvió un error al cargar el video."
                }
                buildInfo(msg, mergedDiagnostics, codeName, isCapabilityError = false, canRetry = true)
            }

            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> {
                val msg = if (isTorrent) {
                    "El archivo del torrent no está disponible en disco."
                } else {
                    "El archivo de video no fue encontrado."
                }
                buildInfo(msg, mergedDiagnostics, codeName, isCapabilityError = false, canRetry = true)
            }

            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> {
                buildInfo(
                    userMessage = "El archivo está incompleto o dañado.",
                    diagnostics = mergedDiagnostics,
                    errorCodeName = codeName,
                    isCapabilityError = false,
                    canRetry = true,
                )
            }

            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED -> {
                buildInfo(
                    userMessage = fallbackMessage,
                    diagnostics = mergedDiagnostics,
                    errorCodeName = codeName,
                    isCapabilityError = false,
                    canRetry = true,
                )
            }

            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            -> {
                val msg = when {
                    eofCause != null -> "El archivo está incompleto o dañado."
                    isTorrent -> "Error al leer los datos del torrent desde disco."
                    isLiveChannel -> "Se perdió la señal del canal. Intenta de nuevo o cambia de canal."
                    else -> "Error de lectura al cargar el video."
                }
                buildInfo(msg, mergedDiagnostics, codeName, isCapabilityError = false, canRetry = true)
            }

            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                buildInfo(
                    userMessage = "La señal en vivo perdió sincronización. Intenta recargar el canal.",
                    diagnostics = mergedDiagnostics,
                    errorCodeName = codeName,
                    isCapabilityError = false,
                    canRetry = true,
                )
            }

            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            -> {
                buildInfo(
                    userMessage = "Error al inicializar la salida de audio del dispositivo.",
                    diagnostics = mergedDiagnostics,
                    errorCodeName = codeName,
                    isCapabilityError = false,
                    canRetry = true,
                )
            }

            PlaybackException.ERROR_CODE_UNSPECIFIED -> {
                val msg = when {
                    unrecognizedCause != null && isTorrent -> "El torrent no contiene un video reproducible."
                    unrecognizedCause != null -> "El formato de este archivo no es reproducible."
                    eofCause != null -> "El archivo está incompleto o dañado."
                    else -> fallbackMessage
                }
                val canRetry = !(unrecognizedCause != null && !isLiveChannel)
                buildInfo(msg, mergedDiagnostics, codeName, isCapabilityError = !canRetry, canRetry = canRetry)
            }

            else -> {
                val msg = when {
                    unrecognizedCause != null && isTorrent -> "El torrent no contiene un video reproducible."
                    eofCause != null -> "El archivo está incompleto o dañado."
                    else -> fallbackMessage
                }
                buildInfo(msg, mergedDiagnostics, codeName, isCapabilityError = false, canRetry = true)
            }
        }
    }

    fun fromTorrentError(
        type: TorrentErrorType?,
        message: String,
        containerExtensionHint: String? = null,
        peers: Int? = null,
        pieceLengthBytes: Int? = null,
        downloadSpeedBytesPerSec: Long? = null,
        dhtNodes: Int? = null,
        trackersWorking: Int? = null,
        trackersTotal: Int? = null,
    ): PlaybackErrorInfo {
        val isNonPlayableTorrent = type == TorrentErrorType.NO_DIRECT_VIDEO ||
            type == TorrentErrorType.UNSUPPORTED_FILE
        val codeName = type?.name ?: "TORRENT_ERROR"
        val details = buildList {
            if (!containerExtensionHint.isNullOrBlank()) {
                add("contenedor=$containerExtensionHint")
            }
            if (peers != null && peers >= 0) {
                add("pares=$peers")
            }
            if (dhtNodes != null && dhtNodes >= 0) {
                add("dht=$dhtNodes")
            }
            if (trackersTotal != null && trackersTotal > 0) {
                add("trackers=${(trackersWorking ?: 0).coerceAtLeast(0)}/$trackersTotal")
            }
            if (pieceLengthBytes != null && pieceLengthBytes > 0) {
                add("pieza=${formatPieceSizeLabel(pieceLengthBytes)}")
            }
            if (downloadSpeedBytesPerSec != null && downloadSpeedBytesPerSec > 0L) {
                add("vel=${TorrentErrorMapper.formatSpeedBytesPerSec(downloadSpeedBytesPerSec)}")
            }
            add("código=$codeName")
        }.joinToString(" • ")

        return PlaybackErrorInfo(
            userMessage = message,
            technicalDetails = sanitizeTechnicalLine(details),
            errorCodeName = codeName,
            isCapabilityError = isNonPlayableTorrent,
            canRetry = !isNonPlayableTorrent,
        )
    }

    fun formatTechnicalDetails(
        diagnostics: MediaDiagnosticsSnapshot,
        errorCodeName: String,
        isAudioFailure: Boolean = false,
    ): String {
        val parts = mutableListOf<String>()

        val container = shortContainerLabel(diagnostics.containerMimeType)
            ?: diagnostics.containerExtensionHint?.uppercase(Locale.ROOT)
        if (!container.isNullOrBlank()) {
            parts.add("Contenedor: $container")
        }

        val videoMime = diagnostics.videoMimeType?.takeIf { it.isNotBlank() }
        if (videoMime != null) {
            parts.add("Video: $videoMime")
        }

        val profile = diagnostics.videoProfileLevel?.takeIf { it.isNotBlank() }
            ?: diagnostics.videoCodecs?.takeIf { it.isNotBlank() }
        if (profile != null) {
            parts.add("Perfil: $profile")
        }

        val res = describeResolution(diagnostics)
        if (res != null) {
            parts.add(res)
        }

        val bitAndHdr = buildList {
            if (diagnostics.bitDepth > 0) add("${diagnostics.bitDepth}-bit")
            if (!diagnostics.hdrType.isNullOrBlank()) add(diagnostics.hdrType)
        }.joinToString(" ")
        if (bitAndHdr.isNotBlank()) {
            parts.add(bitAndHdr)
        }

        when (diagnostics.dolbyVisionFallbackStatus) {
            DolbyVisionFallbackStatus.NO_COMPATIBLE_BASE_LAYER ->
                parts.add("DV sin respaldo HEVC")
            DolbyVisionFallbackStatus.FALLBACK_TO_HEVC ->
                parts.add("respaldo HEVC aplicado")
            DolbyVisionFallbackStatus.NONE -> Unit
        }

        val audioMime = diagnostics.audioMimeType?.takeIf { it.isNotBlank() }
        if (audioMime != null) {
            parts.add("Audio: $audioMime")
        }

        if (isAudioFailure) {
            val audioDecoder = diagnostics.audioDecoderName?.takeIf { it.isNotBlank() } ?: "sin decodificador"
            parts.add("Decodificador audio: $audioDecoder")
        } else {
            val decoder = diagnostics.videoDecoderName?.takeIf { it.isNotBlank() } ?: "sin decodificador"
            parts.add("Decodificador: $decoder")
        }
        parts.add("Código: $errorCodeName")

        return sanitizeTechnicalLine(parts.joinToString(" • "))
    }

    fun sanitizeTechnicalLine(raw: String): String {
        var cleaned = raw
            .replace('\r', ' ')
            .replace('\n', ' ')
            .replace('\t', ' ')
            .trim()
        cleaned = HEADER_REGEX.replace(cleaned, "[redacted]")
        cleaned = MAGNET_REGEX.replace(cleaned, "[redacted]")
        cleaned = URL_REGEX.replace(cleaned, "[redacted]")
        cleaned = BTIH_REGEX.replace(cleaned, "[redacted]")
        cleaned = HEX_HASH_REGEX.replace(cleaned, "[redacted]")
        cleaned = BASE32_HASH_REGEX.replace(cleaned, "[redacted]")
        cleaned = FILE_PATH_REGEX.replace(cleaned, "[path]")
        return cleaned.take(360)
    }

    private fun buildInfo(
        userMessage: String,
        diagnostics: MediaDiagnosticsSnapshot,
        errorCodeName: String,
        isCapabilityError: Boolean,
        canRetry: Boolean,
        isVideoDecoderFailure: Boolean = false,
        isAudioDecoderFailure: Boolean = false,
        failingDecoderName: String? = null,
        canTryFallbackDecoder: Boolean = false,
    ): PlaybackErrorInfo {
        val details = formatTechnicalDetails(
            diagnostics = diagnostics,
            errorCodeName = errorCodeName,
            isAudioFailure = isAudioDecoderFailure,
        )
        return PlaybackErrorInfo(
            userMessage = userMessage,
            technicalDetails = details,
            errorCodeName = errorCodeName,
            isCapabilityError = isCapabilityError,
            canRetry = canRetry,
            isVideoDecoderFailure = isVideoDecoderFailure,
            isAudioDecoderFailure = isAudioDecoderFailure,
            failingDecoderName = failingDecoderName,
            canTryFallbackDecoder = canTryFallbackDecoder,
        )
    }

    private fun isAudioRendererError(
        error: PlaybackException,
        exoError: ExoPlaybackException?,
        decoderInitCause: MediaCodecRenderer.DecoderInitializationException?,
        codecDecoderCause: MediaCodecDecoderException?,
    ): Boolean {
        val causeMime = (decoderInitCause?.mimeType ?: codecDecoderCause?.codecInfo?.mimeType)
            ?.lowercase(Locale.ROOT)
        if (causeMime?.startsWith("audio/") == true) return true
        if (causeMime?.startsWith("video/") == true) return false

        val rendererMime = exoError?.rendererFormat?.sampleMimeType?.lowercase(Locale.ROOT)
        if (rendererMime?.startsWith("audio/") == true) return true
        if (rendererMime?.startsWith("video/") == true) return false

        val rendererName = exoError?.rendererName.orEmpty()
        if (rendererName.contains("Audio", ignoreCase = true)) return true

        return error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
    }

    private fun isVideoRendererError(
        error: PlaybackException,
        exoError: ExoPlaybackException?,
        decoderInitCause: MediaCodecRenderer.DecoderInitializationException?,
        codecDecoderCause: MediaCodecDecoderException?,
    ): Boolean {
        val causeMime = (decoderInitCause?.mimeType ?: codecDecoderCause?.codecInfo?.mimeType)
            ?.lowercase(Locale.ROOT)
        if (causeMime?.startsWith("video/") == true) return true
        val rendererMime = exoError?.rendererFormat?.sampleMimeType?.lowercase(Locale.ROOT)
        if (rendererMime?.startsWith("video/") == true) return true
        val rendererName = exoError?.rendererName.orEmpty()
        if (rendererName.contains("Video", ignoreCase = true)) return true
        return error.errorCode in VIDEO_DECODER_ERROR_CODES
    }

    private fun mergeRendererException(
        base: MediaDiagnosticsSnapshot,
        exoError: ExoPlaybackException?,
        decoderInitCause: MediaCodecRenderer.DecoderInitializationException?,
        codecDecoderCause: MediaCodecDecoderException?,
        isAudioFailure: Boolean,
    ): MediaDiagnosticsSnapshot {
        var merged = base

        val rendererFormat = exoError?.rendererFormat
        if (rendererFormat != null) {
            val rfMime = rendererFormat.sampleMimeType?.takeIf { it.isNotBlank() }
            if (isAudioFailure || rfMime?.startsWith("audio/") == true) {
                if (merged.audioMimeType.isNullOrBlank() && rfMime != null) {
                    merged = merged.copy(audioMimeType = rfMime)
                }
            } else if (rfMime?.startsWith("video/") == true) {
                val rfCodecs = rendererFormat.codecs?.takeIf { it.isNotBlank() }
                val inferredDepth = VideoDiagnosticsListener.inferBitDepth(rendererFormat, rfCodecs)
                val inferredHdr = VideoDiagnosticsListener.inferHdrType(rendererFormat, rfMime, rfCodecs)
                val inferredProfile = VideoDiagnosticsListener.inferProfileLevelLabel(rfMime, rfCodecs)
                merged = merged.copy(
                    containerMimeType = merged.containerMimeType ?: rendererFormat.containerMimeType?.takeIf { it.isNotBlank() },
                    videoMimeType = merged.videoMimeType ?: rfMime,
                    videoCodecs = merged.videoCodecs ?: rfCodecs,
                    videoProfileLevel = merged.videoProfileLevel ?: inferredProfile,
                    videoWidth = if (merged.videoWidth > 0) merged.videoWidth else rendererFormat.width,
                    videoHeight = if (merged.videoHeight > 0) merged.videoHeight else rendererFormat.height,
                    bitDepth = if (merged.bitDepth > 0) merged.bitDepth else inferredDepth,
                    hdrType = merged.hdrType ?: inferredHdr,
                )
            }
        }

        val initMime = decoderInitCause?.mimeType?.takeIf { it.isNotBlank() }
        val initDecoder = decoderInitCause?.codecInfo?.name?.takeIf { it.isNotBlank() }
        if (initMime != null || initDecoder != null) {
            val initIsAudio = initMime?.startsWith("audio/") == true || isAudioFailure
            merged = merged.copy(
                videoMimeType = if (!initIsAudio && merged.videoMimeType.isNullOrBlank()) initMime else merged.videoMimeType,
                audioMimeType = if (initIsAudio && merged.audioMimeType.isNullOrBlank()) initMime else merged.audioMimeType,
                videoDecoderName = if (!initIsAudio && initDecoder != null) initDecoder else merged.videoDecoderName,
                audioDecoderName = if (initIsAudio && initDecoder != null) initDecoder else merged.audioDecoderName,
            )
        }

        val codecMime = codecDecoderCause?.codecInfo?.mimeType?.takeIf { it.isNotBlank() }
        val codecDecoder = codecDecoderCause?.codecInfo?.name?.takeIf { it.isNotBlank() }
        if (codecMime != null || codecDecoder != null) {
            val codecIsAudio = codecMime?.startsWith("audio/") == true || isAudioFailure
            merged = merged.copy(
                videoMimeType = if (!codecIsAudio && merged.videoMimeType.isNullOrBlank()) codecMime else merged.videoMimeType,
                audioMimeType = if (codecIsAudio && merged.audioMimeType.isNullOrBlank()) codecMime else merged.audioMimeType,
                videoDecoderName = if (!codecIsAudio && codecDecoder != null) codecDecoder else merged.videoDecoderName,
                audioDecoderName = if (codecIsAudio && codecDecoder != null) codecDecoder else merged.audioDecoderName,
            )
        }

        val rendererName = exoError?.rendererName?.takeIf { it.isNotBlank() }
        if (isAudioFailure && merged.audioDecoderName.isNullOrBlank() && rendererName != null) {
            merged = merged.copy(audioDecoderName = rendererName)
        }

        return merged
    }

    private fun resolveFailingDecoderName(
        diagnostics: MediaDiagnosticsSnapshot,
        exoError: ExoPlaybackException?,
        decoderInitCause: MediaCodecRenderer.DecoderInitializationException?,
        codecDecoderCause: MediaCodecDecoderException?,
        isAudioFailure: Boolean,
    ): String? {
        return if (isAudioFailure) {
            decoderInitCause?.codecInfo?.name?.takeIf { it.isNotBlank() }
                ?: codecDecoderCause?.codecInfo?.name?.takeIf { it.isNotBlank() }
                ?: diagnostics.audioDecoderName?.takeIf { it.isNotBlank() }
                ?: exoError?.rendererName?.takeIf { it.isNotBlank() }
        } else {
            decoderInitCause?.codecInfo?.name?.takeIf { it.isNotBlank() }
                ?: codecDecoderCause?.codecInfo?.name?.takeIf { it.isNotBlank() }
                ?: diagnostics.videoDecoderName?.takeIf { it.isNotBlank() }
        }
    }

    private fun formatPieceSizeLabel(pieceLengthBytes: Int): String {
        val mb = pieceLengthBytes / (1024 * 1024)
        if (mb >= 1) return "$mb MB"
        val kb = (pieceLengthBytes / 1024).coerceAtLeast(1)
        return "$kb KB"
    }

    private val VIDEO_DECODER_ERROR_CODES = setOf(
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    )

    private val FALLBACK_ELIGIBLE_VIDEO_ERROR_CODES = setOf(
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    )

    private fun describeVideoCodecShort(d: MediaDiagnosticsSnapshot): String? {
        val baseCodec = shortMimeLabel(d.videoMimeType) ?: return null
        val extras = mutableListOf<String>()
        if (d.bitDepth == 10 && !baseCodec.contains("10-bit")) {
            extras.add("10-bit")
        } else if (d.bitDepth == 12) {
            extras.add("12-bit")
        }
        if (!d.hdrType.isNullOrBlank() &&
            !d.hdrType.equals("SDR", ignoreCase = true) &&
            !d.hdrType.equals(baseCodec, ignoreCase = true)
        ) {
            extras.add(d.hdrType)
        }
        return if (extras.isEmpty()) baseCodec else "$baseCodec ${extras.joinToString(" ")}"
    }

    private fun describeResolution(d: MediaDiagnosticsSnapshot): String? {
        return if (d.videoWidth > 0 && d.videoHeight > 0) {
            "${d.videoWidth}×${d.videoHeight}"
        } else {
            null
        }
    }

    private fun shortMimeLabel(mime: String?): String? = when (mime?.lowercase(Locale.ROOT)) {
        MimeTypes.VIDEO_H265 -> "HEVC"
        MimeTypes.VIDEO_H264 -> "H.264"
        MimeTypes.VIDEO_AV1 -> "AV1"
        MimeTypes.VIDEO_VP9 -> "VP9"
        MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
        MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
        MimeTypes.VIDEO_MP4V -> "MPEG-4"
        MimeTypes.AUDIO_AC3 -> "AC-3"
        MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "E-AC-3"
        MimeTypes.AUDIO_TRUEHD -> "TrueHD"
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD -> "DTS"
        MimeTypes.AUDIO_AAC -> "AAC"
        null -> null
        else -> mime.substringAfter('/').uppercase(Locale.ROOT)
    }

    private fun shortContainerLabel(containerMime: String?): String? = when (containerMime?.lowercase(Locale.ROOT)) {
        MimeTypes.VIDEO_MATROSKA, MimeTypes.AUDIO_MATROSKA -> "MKV"
        MimeTypes.VIDEO_MP4, MimeTypes.AUDIO_MP4 -> "MP4"
        MimeTypes.VIDEO_WEBM, MimeTypes.AUDIO_WEBM -> "WebM"
        MimeTypes.VIDEO_MP2T -> "MPEG-TS"
        MimeTypes.VIDEO_AVI -> "AVI"
        MimeTypes.VIDEO_FLV -> "FLV"
        MimeTypes.APPLICATION_M3U8 -> "HLS"
        MimeTypes.APPLICATION_MPD -> "DASH"
        null -> null
        else -> containerMime.substringAfter('/').uppercase(Locale.ROOT)
    }

    private inline fun <reified T : Throwable> findCause(error: Throwable?): T? {
        var current = error
        var depth = 0
        while (current != null && depth < 10) {
            if (current is T) return current
            current = current.cause
            depth++
        }
        return null
    }

    private val HEADER_REGEX = Regex(
        pattern = """(?i)\b(authorization|cookie|set-cookie|x-api-key|user-agent|referer)\s*:\s*[^\s,;•]+""",
    )
    private val MAGNET_REGEX = Regex("(?i)magnet:\\?[^\\s]+")
    private val URL_REGEX = Regex("(?i)(https?|udp|wss?)://[^\\s]+")
    private val BTIH_REGEX = Regex("(?i)urn:btih:[a-z0-9]+")
    private val HEX_HASH_REGEX = Regex("(?i)\\b[0-9a-f]{40,64}\\b")
    private val BASE32_HASH_REGEX = Regex("\\b[A-Z2-7]{32}\\b")
    private val FILE_PATH_REGEX = Regex(
        pattern = """/(?:data|storage|sdcard|mnt)/[^\s,;•]+""",
    )
}
