package com.example.ui.player

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.VideoRendererEventListener

import com.example.data.diagnostics.BreadcrumbLogger
import com.example.data.player.DeviceVideoCapabilitiesProvider

/**
 * RenderersFactory de CineTV:
 * - Activa `setEnableDecoderFallback(true)` para recuperarse automáticamente si el decodificador
 *   principal falla al inicializarse o si la pantalla no admite HDR (permitiendo salida SDR).
 * - Permite excluir decodificadores de video que ya fallaron en tiempo de ejecución
 *   (`ERROR_CODE_DECODING_FAILED`, p. ej. `c2.mtk.hevc.decoder`) para intentar un decodificador
 *   alternativo sin reiniciar la descarga del torrent.
 * - Usa `EXTENSION_RENDERER_MODE_PREFER` para AUDIO (permitiendo que `FfmpegAudioRenderer` de
 *   `org.jellyfin.media3:media3-ffmpeg-decoder` decodifique MP2, MP3, AAC, AC3, E-AC3, DTS sin silencio).
 * - Mantiene `EXTENSION_RENDERER_MODE_OFF` para VIDEO para priorizar siempre el decodificador
 *   por hardware del dispositivo (`MediaCodecVideoRenderer`).
 * - Cuando el dispositivo no tiene decodificador Dolby Vision (`video/dolby-vision`), permite
 *   caer a la capa base HEVC (`video/hevc`) si el perfil es compatible (perfiles 4/7/8) e informa
 *   cuando no es posible (p. ej. Profile 5 sin capa base HEVC).
 */
@OptIn(UnstableApi::class)
class CineTvRenderersFactory(
    context: Context,
    private val isNonFallbackDolbyVisionProvider: () -> Boolean = { false },
    private val onDolbyVisionFallback: (DolbyVisionFallbackStatus) -> Unit = {},
    private val excludedVideoDecoderNames: Set<String> = emptySet(),
) : DefaultRenderersFactory(context.applicationContext) {

    init {
        setEnableDecoderFallback(true)
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_PREFER)
    }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        val dvAwareSelector = DolbyVisionFallbackMediaCodecSelector(
            delegate = mediaCodecSelector,
            isNonFallbackDolbyVisionProvider = isNonFallbackDolbyVisionProvider,
            onFallbackStatusChanged = onDolbyVisionFallback,
            excludedDecoderNames = excludedVideoDecoderNames,
        )
        // Mantener decodificación de video en hardware MediaCodec con fallback activo (SDR y HEVC).
        super.buildVideoRenderers(
            context,
            EXTENSION_RENDERER_MODE_OFF,
            dvAwareSelector,
            true,
            eventHandler,
            eventListener,
            allowedVideoJoiningTimeMs,
            out,
        )
    }
}

@OptIn(UnstableApi::class)
internal class DolbyVisionFallbackMediaCodecSelector(
    private val delegate: MediaCodecSelector,
    private val isNonFallbackDolbyVisionProvider: () -> Boolean = { false },
    private val onFallbackStatusChanged: (DolbyVisionFallbackStatus) -> Unit = {},
    private val excludedDecoderNames: Set<String> = emptySet(),
) : MediaCodecSelector {

    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean,
    ): MutableList<MediaCodecInfo> {
        val primaryRaw = delegate.getDecoderInfos(
            mimeType,
            requiresSecureDecoder,
            requiresTunnelingDecoder,
        )
        val primary = filterExcluded(primaryRaw)
        if (excludedDecoderNames.isNotEmpty() && primaryRaw.size != primary.size) {
            BreadcrumbLogger.log(
                "video_decoder_fallback_select",
                "mime=$mimeType selected=${primary.firstOrNull()?.name ?: "none"} excluded=${excludedDecoderNames.size}",
            )
        }
        if (mimeType != MimeTypes.VIDEO_DOLBY_VISION || primary.isNotEmpty()) {
            return primary
        }

        // Dispositivo sin decodificador Dolby Vision nativo:
        // Si es Profile 5 (sin capa base HEVC SDR/HDR10), informar que no existe respaldo posible.
        if (isNonFallbackDolbyVisionProvider()) {
            onFallbackStatusChanged(DolbyVisionFallbackStatus.NO_COMPATIBLE_BASE_LAYER)
            return mutableListOf()
        }

        val hevcFallback = filterExcluded(
            delegate.getDecoderInfos(
                MimeTypes.VIDEO_H265,
                requiresSecureDecoder,
                requiresTunnelingDecoder,
            ),
        )
        if (hevcFallback.isNotEmpty()) {
            onFallbackStatusChanged(DolbyVisionFallbackStatus.FALLBACK_TO_HEVC)
            return hevcFallback
        }

        onFallbackStatusChanged(DolbyVisionFallbackStatus.NO_COMPATIBLE_BASE_LAYER)
        return mutableListOf()
    }

    private fun filterExcluded(infos: List<MediaCodecInfo>): MutableList<MediaCodecInfo> {
        val filtered = if (excludedDecoderNames.isEmpty()) {
            infos
        } else {
            infos.filterNot { info ->
                excludedDecoderNames.any { excluded -> excluded.equals(info.name, ignoreCase = true) }
            }
        }
        return filtered.sortedBy { info ->
            val isSw = info.softwareOnly ||
                (!info.hardwareAccelerated && DeviceVideoCapabilitiesProvider.isSoftwareName(info.name))
            if (isSw) 1 else 0
        }.toMutableList()
    }
}
