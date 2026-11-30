package com.example.ui.player

import android.content.Context
import android.graphics.Color
import android.net.Uri
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.example.R
import com.example.data.settings.AppSettings
import com.example.data.settings.BufferSize
import com.example.data.settings.SeriesTrackChoice
import com.example.data.settings.SubtitleEdge
import com.example.data.settings.SubtitleSize
import com.example.data.subtitles.SideloadedSubtitle
import com.example.data.torrent.TorrentDataSource
import com.example.data.torrent.TorrentErrorMapper
import com.example.data.torrent.TorrentErrorType
import com.example.data.torrent.TorrentPieceAccess
import com.example.data.torrent.TorrentSeekTimeoutException
import com.example.data.torrent.TorrentSourceParser
import java.util.Locale

enum class StreamFormat {
    HLS,
    MPEG_TS,
    MP4,
    TORRENT,
    OTHER,
}

enum class VideoResizeMode(
    @StringRes val labelRes: Int,
) {
    FIT(R.string.player_resize_fit),
    FILL(R.string.player_resize_fill),
    ZOOM(R.string.player_resize_zoom),
    FIXED_WIDTH(R.string.player_resize_fixed_width);

    fun next(): VideoResizeMode {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }

    @OptIn(UnstableApi::class)
    fun toMedia3ResizeMode(): Int = when (this) {
        FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        FIXED_WIDTH -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
    }
}

data class BufferProfile(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val backBufferDurationMs: Int,
    val targetBufferBytes: Int,
)

object ExoPlayerFactory {

    // Perfil "Medio" conserva exactamente los valores ya validados para 1 GB de RAM (~12 MB).
    private val SMALL_BUFFER_PROFILE = BufferProfile(
        minBufferMs = 8_000,
        maxBufferMs = 15_000,
        bufferForPlaybackMs = 1_000,
        bufferForPlaybackAfterRebufferMs = 2_000,
        backBufferDurationMs = 2_000,
        targetBufferBytes = 6 * 1024 * 1024, // 6 MB
    )

    private val MEDIUM_BUFFER_PROFILE = BufferProfile(
        minBufferMs = 15_000,
        maxBufferMs = 30_000,
        bufferForPlaybackMs = 1_500,
        bufferForPlaybackAfterRebufferMs = 3_000,
        backBufferDurationMs = 5_000,
        targetBufferBytes = 12 * 1024 * 1024, // 12 MB
    )

    private val LARGE_BUFFER_PROFILE = BufferProfile(
        minBufferMs = 25_000,
        maxBufferMs = 50_000,
        bufferForPlaybackMs = 2_000,
        bufferForPlaybackAfterRebufferMs = 4_000,
        backBufferDurationMs = 8_000,
        targetBufferBytes = 20 * 1024 * 1024, // 20 MB
    )

    private const val ALLOCATOR_SEGMENT_BYTES = 64 * 1024 // 64 KB
    private const val USER_AGENT = "CineTV/1.0 (AndroidTV)"
    const val HTTP_CONNECT_TIMEOUT_MS = 15_000
    const val HTTP_READ_TIMEOUT_MS = 30_000

    fun bufferProfileFor(bufferSize: BufferSize): BufferProfile = when (bufferSize) {
        BufferSize.SMALL -> SMALL_BUFFER_PROFILE
        BufferSize.MEDIUM -> MEDIUM_BUFFER_PROFILE
        BufferSize.LARGE -> LARGE_BUFFER_PROFILE
    }

    /**
     * Construye los TrackSelectionParameters iniciales una sola vez al crear el reproductor:
     * - Aplica idioma preferido de audio.
     * - Aplica idioma y activación automática de subtítulos SIN usar setTrackTypeDisabled(TEXT, true),
     *   de modo que una selección manual de subtítulos siempre funcione aunque el ajuste esté apagado.
     *
     * TODO: Aplicar settings.preferredQuality (Auto/1080p/720p) y settings.autoPlayNextEpisode en pasos futuros.
     */
    fun buildInitialTrackSelectionParameters(
        context: Context,
        settings: AppSettings,
        seriesChoice: SeriesTrackChoice? = null,
    ): TrackSelectionParameters {
        val preferredAudio = PlaybackTrackDefaultsPlanner.effectivePreferredAudioIso(
            settings = settings,
            seriesChoice = seriesChoice,
        )
        val seriesSubChoice = seriesChoice?.subtitleChoice?.trim()?.takeIf { it.isNotEmpty() }

        val builder = TrackSelectionParameters.Builder(context.applicationContext)
            .setPreferredAudioLanguage(preferredAudio)

        when {
            seriesSubChoice == SeriesTrackChoice.SUBTITLE_OFF_VALUE -> {
                builder
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .setPreferredTextLanguage(null)
                    .setSelectUndeterminedTextLanguage(false)
                    .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            }

            seriesSubChoice != null -> {
                builder
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setPreferredTextLanguage(seriesSubChoice)
                    .setSelectUndeterminedTextLanguage(true)
                    .setIgnoredTextSelectionFlags(0)
            }

            settings.autoEnableSubtitles -> {
                builder
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setPreferredTextLanguage(settings.subtitleLanguage.isoCode)
                    .setSelectUndeterminedTextLanguage(true)
                    .setIgnoredTextSelectionFlags(0)
            }

            else -> {
                // No bloquea TRACK_TYPE_TEXT; únicamente evita la auto-selección inicial de pistas por defecto.
                builder
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setPreferredTextLanguage(null)
                    .setSelectUndeterminedTextLanguage(false)
                    .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            }
        }

        return builder.build()
    }

    @OptIn(UnstableApi::class)
    fun createLowMemoryPlayer(
        context: Context,
        settings: AppSettings = AppSettings(),
        seriesChoice: SeriesTrackChoice? = null,
        videoDiagnosticsListener: VideoDiagnosticsListener? = null,
        excludedVideoDecoderNames: Set<String> = emptySet(),
    ): ExoPlayer {
        val appContext = context.applicationContext
        val profile = bufferProfileFor(settings.effectiveBufferSize)
        val allocator = DefaultAllocator(true, ALLOCATOR_SEGMENT_BYTES)
        val loadControl = DefaultLoadControl.Builder()
            .setAllocator(allocator)
            .setBufferDurationsMs(
                profile.minBufferMs,
                profile.maxBufferMs,
                profile.bufferForPlaybackMs,
                profile.bufferForPlaybackAfterRebufferMs,
            )
            .setTargetBufferBytes(profile.targetBufferBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .setBackBuffer(profile.backBufferDurationMs, false)
            .build()

        val httpDataSourceFactory = createHttpDataSourceFactory()
        val mediaSourceFactory = DefaultMediaSourceFactory(
            DefaultDataSource.Factory(appContext, httpDataSourceFactory),
        )

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val renderersFactory = CineTvRenderersFactory(
            context = appContext,
            isNonFallbackDolbyVisionProvider = {
                videoDiagnosticsListener?.snapshot()?.isDolbyVisionProfile5 == true
            },
            onDolbyVisionFallback = { status ->
                videoDiagnosticsListener?.recordDolbyVisionFallback(status)
            },
            excludedVideoDecoderNames = excludedVideoDecoderNames,
        )

        return ExoPlayer.Builder(appContext, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(PlayerViewModel.SEEK_INCREMENT_MS)
            .setSeekForwardIncrementMs(PlayerViewModel.SEEK_INCREMENT_MS)
            .build()
            .apply {
                // Aplicado una sola vez al crear la instancia para no sobrescribir elecciones manuales.
                trackSelectionParameters = buildInitialTrackSelectionParameters(
                    context = appContext,
                    settings = settings,
                    seriesChoice = seriesChoice,
                )
            }
    }

    @OptIn(UnstableApi::class)
    fun createHttpDataSourceFactory(
        requestHeaders: Map<String, String> = emptyMap(),
    ): DefaultHttpDataSource.Factory {
        var resolvedUserAgent = USER_AGENT
        val sanitizedHeaders = LinkedHashMap<String, String>()
        for ((rawKey, rawValue) in requestHeaders) {
            val key = rawKey.trim()
            val value = rawValue.trim()
            if (key.isEmpty() || value.isEmpty()) continue
            if (key.any { it == '\r' || it == '\n' } || value.any { it == '\r' || it == '\n' }) continue
            if (key.equals("User-Agent", ignoreCase = true)) {
                resolvedUserAgent = value
            } else {
                sanitizedHeaders[key] = value
            }
        }
        return DefaultHttpDataSource.Factory()
            .setUserAgent(resolvedUserAgent)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(HTTP_CONNECT_TIMEOUT_MS)
            .setReadTimeoutMs(HTTP_READ_TIMEOUT_MS)
            .apply {
                if (sanitizedHeaders.isNotEmpty()) {
                    setDefaultRequestProperties(sanitizedHeaders)
                }
            }
    }

    @OptIn(UnstableApi::class)
    fun buildHttpMediaSource(
        context: Context,
        streamUrl: String,
        requestHeaders: Map<String, String> = emptyMap(),
        sideloadedSubtitle: SideloadedSubtitle? = null,
    ): MediaSource {
        val httpFactory = createHttpDataSourceFactory(requestHeaders = requestHeaders)
        val dataSourceFactory = DefaultDataSource.Factory(context.applicationContext, httpFactory)
        val baseSource = DefaultMediaSourceFactory(dataSourceFactory)
            .createMediaSource(buildMediaItem(streamUrl))
        return mergeWithSubtitleIfNeeded(
            context = context,
            baseSource = baseSource,
            sideloadedSubtitle = sideloadedSubtitle,
        )
    }

    @OptIn(UnstableApi::class)
    fun applySubtitleStyle(
        subtitleView: SubtitleView?,
        subtitleSize: SubtitleSize,
    ) {
        applySubtitleStyle(
            subtitleView = subtitleView,
            settings = AppSettings(subtitleSize = subtitleSize),
        )
    }

    @OptIn(UnstableApi::class)
    fun applySubtitleStyle(
        subtitleView: SubtitleView?,
        settings: AppSettings,
    ) {
        if (subtitleView == null) return
        val edgeType = when (settings.subtitleEdge) {
            SubtitleEdge.NONE -> CaptionStyleCompat.EDGE_TYPE_NONE
            SubtitleEdge.OUTLINE -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
            SubtitleEdge.SHADOW -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
        }
        subtitleView.setApplyEmbeddedStyles(false)
        subtitleView.setApplyEmbeddedFontSizes(false)
        subtitleView.setFractionalTextSize(settings.subtitleSize.fractionalTextSize)
        subtitleView.setBottomPaddingFraction(settings.subtitleVerticalPosition.bottomPaddingFraction)
        subtitleView.setStyle(
            CaptionStyleCompat(
                settings.subtitleTextColor.argbColor,
                settings.subtitleBackground.argbColor,
                Color.TRANSPARENT,
                edgeType,
                Color.BLACK,
                null,
            ),
        )
    }

    @OptIn(UnstableApi::class)
    fun buildTorrentMediaSource(
        pieceAccess: TorrentPieceAccess,
        onWaitingForPiecesChanged: (Boolean) -> Unit = {},
    ): ProgressiveMediaSource {
        val dataSourceFactory = TorrentDataSource.Factory(
            pieceAccess = pieceAccess,
            onWaitingForPiecesChanged = onWaitingForPiecesChanged,
        )
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.fromFile(pieceAccess.file))
            .build()
        return ProgressiveMediaSource.Factory(dataSourceFactory)
            .createMediaSource(mediaItem)
    }

    @OptIn(UnstableApi::class)
    fun buildTorrentMediaSourceWithSubtitle(
        context: Context,
        pieceAccess: TorrentPieceAccess,
        sideloadedSubtitle: SideloadedSubtitle? = null,
        onWaitingForPiecesChanged: (Boolean) -> Unit = {},
    ): MediaSource {
        val baseSource = buildTorrentMediaSource(
            pieceAccess = pieceAccess,
            onWaitingForPiecesChanged = onWaitingForPiecesChanged,
        )
        return mergeWithSubtitleIfNeeded(
            context = context,
            baseSource = baseSource,
            sideloadedSubtitle = sideloadedSubtitle,
        )
    }

    @OptIn(UnstableApi::class)
    private fun mergeWithSubtitleIfNeeded(
        context: Context,
        baseSource: MediaSource,
        sideloadedSubtitle: SideloadedSubtitle?,
    ): MediaSource {
        if (sideloadedSubtitle == null) return baseSource
        val subtitleConfig = MediaItem.SubtitleConfiguration.Builder(sideloadedSubtitle.fileUri)
            .setMimeType(sideloadedSubtitle.mimeType)
            .setLanguage(sideloadedSubtitle.languageCode)
            .setLabel(sideloadedSubtitle.label)
            .setId("${PlayerTrackInspector.EXTERNAL_SUBTITLE_ID_PREFIX}${sideloadedSubtitle.id}")
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
        val subtitleSource = SingleSampleMediaSource.Factory(
            DefaultDataSource.Factory(context.applicationContext),
        ).createMediaSource(subtitleConfig, C.TIME_UNSET)
        return MergingMediaSource(baseSource, subtitleSource)
    }

    fun buildMediaItem(streamUrl: String): MediaItem {
        val trimmedUrl = streamUrl.trim()
        val builder = MediaItem.Builder()
            .setUri(Uri.parse(trimmedUrl))

        if (detectStreamFormat(trimmedUrl) == StreamFormat.HLS) {
            builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        return builder.build()
    }

    fun detectStreamFormat(streamUrl: String): StreamFormat {
        val normalized = streamUrl.trim().lowercase(Locale.ROOT)
        if (TorrentSourceParser.isTorrentSource(normalized)) {
            return StreamFormat.TORRENT
        }
        val pathOnly = normalized.substringBefore('?').substringBefore('#')
        return when {
            pathOnly.endsWith(".m3u8") || normalized.contains(".m3u8") -> StreamFormat.HLS
            pathOnly.endsWith(".ts") || pathOnly.endsWith(".m2ts") -> StreamFormat.MPEG_TS
            pathOnly.endsWith(".mp4") || pathOnly.endsWith(".m4v") -> StreamFormat.MP4
            else -> StreamFormat.OTHER
        }
    }

    @OptIn(UnstableApi::class)
    fun mapPlaybackErrorToSpanish(
        error: androidx.media3.common.PlaybackException,
        isLiveChannel: Boolean,
        fallbackMessage: String,
        diagnostics: MediaDiagnosticsSnapshot = MediaDiagnosticsSnapshot(),
        isTorrent: Boolean = false,
    ): String {
        return PlaybackErrorMapper.map(
            error = error,
            diagnostics = diagnostics,
            isLiveChannel = isLiveChannel,
            isTorrent = isTorrent,
            fallbackMessage = fallbackMessage,
        ).userMessage
    }
}

fun formatTimeMs(timeMs: Long): String {
    val safeMs = timeMs.coerceAtLeast(0L)
    val totalSeconds = safeMs / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

fun resumeMinutesFromMs(positionMs: Long): Int {
    return (positionMs.coerceAtLeast(0L) / 60_000L).toInt()
}
