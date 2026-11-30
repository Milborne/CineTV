package com.example.ui.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener

/**
 * Listener de diagnóstico de audio por canal/reproducción.
 *
 * - Registra únicamente metadatos técnicos seguros: etiqueta del canal/contenido, MIME de audio,
 *   nombre del decodificador activo y errores de inicialización/códec.
 * - NUNCA registra URLs de stream, cabeceras HTTP, enlaces magnet ni infohashes.
 * - Notifica a la UI cuando una pista de audio presente en el stream no puede reproducirse por
 *   ningún decodificador para mostrar un aviso no bloqueante ("Audio no compatible").
 */
@OptIn(UnstableApi::class)
class AudioDiagnosticsListener(
    private val channelLabelProvider: () -> String,
    private val onAudioCompatibilityChanged: (isIncompatible: Boolean) -> Unit,
    private val logger: (level: Int, tag: String, message: String) -> Unit = { level, tag, msg ->
        Log.println(level, tag, msg)
    },
) : AnalyticsListener {

    private var hasReportedIncompatible: Boolean = false
    private var lastLoggedAudioMime: String? = null
    private var lastLoggedDecoder: String? = null

    fun resetForNewStream() {
        lastLoggedAudioMime = null
        lastLoggedDecoder = null
        if (hasReportedIncompatible) {
            hasReportedIncompatible = false
            onAudioCompatibilityChanged(false)
        }
    }

    override fun onMediaItemTransition(
        eventTime: AnalyticsListener.EventTime,
        mediaItem: MediaItem?,
        reason: Int,
    ) {
        resetForNewStream()
    }

    override fun onTracksChanged(
        eventTime: AnalyticsListener.EventTime,
        tracks: Tracks,
    ) {
        val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (audioGroups.isEmpty()) {
            return
        }

        val mimes = buildList {
            for (group in audioGroups) {
                for (trackIndex in 0 until group.length) {
                    val mime = group.getTrackFormat(trackIndex).sampleMimeType
                    if (!mime.isNullOrBlank() && mime !in this) {
                        add(mime)
                    }
                }
            }
        }
        val anySupported = audioGroups.any { group ->
            (0 until group.length).any { trackIdx -> group.isTrackSupported(trackIdx) }
        }
        val anySelected = audioGroups.any { it.isSelected }

        val label = safeChannelLabel()
        val mimeSummary = mimes.ifEmpty { listOf("unknown") }.joinToString(",")
        if (!anySupported) {
            logger(
                Log.WARN,
                LOG_TAG,
                "Audio unsupported [$label]: mimes=$mimeSummary (no compatible decoder)",
            )
            updateIncompatibleState(true)
        } else {
            if (mimeSummary != lastLoggedAudioMime) {
                lastLoggedAudioMime = mimeSummary
                logger(
                    Log.INFO,
                    LOG_TAG,
                    "Audio tracks [$label]: mimes=$mimeSummary selected=$anySelected",
                )
            }
            if (anySelected) {
                updateIncompatibleState(false)
            }
        }
    }

    override fun onAudioInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        val mime = format.sampleMimeType ?: "unknown"
        val label = safeChannelLabel()
        lastLoggedAudioMime = mime
        logger(
            Log.INFO,
            LOG_TAG,
            "Audio input [$label]: mime=$mime channels=${format.channelCount} sampleRate=${format.sampleRate}",
        )
    }

    override fun onAudioDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        val label = safeChannelLabel()
        lastLoggedDecoder = decoderName
        logger(
            Log.INFO,
            LOG_TAG,
            "Audio decoder [$label]: decoder=$decoderName mime=${lastLoggedAudioMime ?: "unknown"} initMs=$initializationDurationMs",
        )
        updateIncompatibleState(false)
    }

    override fun onAudioCodecError(
        eventTime: AnalyticsListener.EventTime,
        audioCodecError: Exception,
    ) {
        val label = safeChannelLabel()
        val safeErrorName = audioCodecError::class.java.simpleName
        val safeReason = sanitizeErrorText(audioCodecError.message)
        logger(
            Log.WARN,
            LOG_TAG,
            "Audio codec error [$label]: mime=${lastLoggedAudioMime ?: "unknown"} decoder=${lastLoggedDecoder ?: "none"} error=$safeErrorName ($safeReason)",
        )
        updateIncompatibleState(true)
    }

    override fun onAudioSinkError(
        eventTime: AnalyticsListener.EventTime,
        audioSinkError: Exception,
    ) {
        val label = safeChannelLabel()
        val safeErrorName = audioSinkError::class.java.simpleName
        val safeReason = sanitizeErrorText(audioSinkError.message)
        logger(
            Log.WARN,
            LOG_TAG,
            "Audio sink error [$label]: mime=${lastLoggedAudioMime ?: "unknown"} decoder=${lastLoggedDecoder ?: "none"} error=$safeErrorName ($safeReason)",
        )
        updateIncompatibleState(true)
    }

    private fun updateIncompatibleState(incompatible: Boolean) {
        if (hasReportedIncompatible != incompatible) {
            hasReportedIncompatible = incompatible
            onAudioCompatibilityChanged(incompatible)
        }
    }

    private fun safeChannelLabel(): String {
        val raw = runCatching { channelLabelProvider() }.getOrDefault("").trim()
        if (raw.isEmpty()) return "stream"
        // Garantizar que nunca se registre una URL o enlace magnet si el título llegara sin limpiar
        val lower = raw.lowercase()
        if (lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("magnet:") ||
            lower.startsWith("torrent://")
        ) {
            return "stream"
        }
        return raw.take(48)
    }

    private fun sanitizeErrorText(raw: String?): String {
        if (raw.isNullOrBlank()) return "no-detail"
        return raw
            .replace(URL_OR_MAGNET_REGEX, "[redacted]")
            .take(120)
    }

    companion object {
        private const val LOG_TAG = "CineTV_Audio"
        private val URL_OR_MAGNET_REGEX = Regex(
            pattern = "(https?://\\S+|magnet:\\?\\S+|btih:[0-9a-fA-F]{20,})",
            option = RegexOption.IGNORE_CASE,
        )
    }
}
