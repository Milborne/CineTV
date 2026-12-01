package com.example.ui.player

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException
import com.example.data.local.dao.FavoriteDao
import com.example.data.local.dao.PlaybackProgressDao
import com.example.data.local.entity.Favorite
import com.example.data.local.entity.PlaybackProgress
import com.example.data.repository.MediaRepository
import com.example.data.torrent.TorrentErrorMapper
import com.example.data.torrent.TorrentErrorType
import com.example.data.torrent.TorrentSeekTimeoutException
import java.io.EOFException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlaybackErrorDiagnosticsTest {

    @Test
    fun map_decodingFormatUnsupported_hevc10Bit_givesSpecificMessageAndDisablesRetry() {
        val snapshot = MediaDiagnosticsSnapshot(
            containerMimeType = MimeTypes.VIDEO_MATROSKA,
            videoMimeType = MimeTypes.VIDEO_H265,
            videoCodecs = "hvc1.2.4.L150.B0",
            videoProfileLevel = "Main10 (hvc1.2.4.L150.B0)",
            videoWidth = 3840,
            videoHeight = 2160,
            bitDepth = 10,
            hdrType = "HDR10",
            audioMimeType = MimeTypes.AUDIO_E_AC3,
            videoDecoderName = null,
        )
        val error = PlaybackException(
            "Decoder unsupported",
            null,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        )

        val mapped = PlaybackErrorMapper.map(error = error, diagnostics = snapshot, isTorrent = true)

        assertTrue(mapped.userMessage.contains("HEVC 10-bit"))
        assertTrue(mapped.isCapabilityError)
        assertFalse(mapped.canRetry)
        val details = mapped.technicalDetails.orEmpty()
        assertTrue(details.contains("Contenedor: MKV"))
        assertTrue(details.contains("Video: video/hevc"))
        assertTrue(details.contains("Main10"))
        assertTrue(details.contains("3840×2160"))
        assertTrue(details.contains("10-bit HDR10"))
        assertTrue(details.contains("Audio: audio/eac3"))
        assertTrue(details.contains("sin decodificador"))
        assertTrue(details.contains("ERROR_CODE_DECODING_FORMAT_UNSUPPORTED"))
    }

    @Test
    fun map_decodingFormatUnsupported_dolbyVisionProfile5_mentionsNoBaseLayer() {
        val snapshot = MediaDiagnosticsSnapshot(
            containerMimeType = MimeTypes.VIDEO_MP4,
            videoMimeType = MimeTypes.VIDEO_DOLBY_VISION,
            videoCodecs = "dvhe.05.06",
            videoProfileLevel = "DV Profile 5 (dvhe.05.06)",
            videoWidth = 3840,
            videoHeight = 2160,
            bitDepth = 10,
            hdrType = "Dolby Vision",
            dolbyVisionFallbackStatus = DolbyVisionFallbackStatus.NO_COMPATIBLE_BASE_LAYER,
        )
        val error = PlaybackException(
            "No DV decoder",
            null,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        )

        val mapped = PlaybackErrorMapper.map(error = error, diagnostics = snapshot, isTorrent = true)

        assertTrue(mapped.userMessage.contains("Dolby Vision"))
        assertTrue(mapped.userMessage.contains("capa base HEVC"))
        assertTrue(mapped.technicalDetails.orEmpty().contains("DV sin respaldo HEVC"))
        assertFalse(mapped.canRetry)
        assertTrue(mapped.isCapabilityError)
    }

    @Test
    fun map_exceedsCapabilities_andDecoderInitAndQuery_mapAccurately() {
        val snapshot4k = MediaDiagnosticsSnapshot(
            videoMimeType = MimeTypes.VIDEO_H265,
            videoWidth = 3840,
            videoHeight = 2160,
            videoDecoderName = "OMX.amlogic.hevc.decoder.awesome",
        )
        val exceeds = PlaybackErrorMapper.map(
            error = PlaybackException("Exceeds", null, PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES),
            diagnostics = snapshot4k,
        )
        assertTrue(exceeds.userMessage.contains("Resolución demasiado alta"))
        assertTrue(exceeds.userMessage.contains("3840×2160"))
        assertFalse(exceeds.canRetry)
        assertTrue(exceeds.technicalDetails.orEmpty().contains("OMX.amlogic.hevc.decoder.awesome"))

        val audioFormat = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_TRUEHD)
            .build()
        val fakeAudioCodecInfo = MediaCodecInfo.newInstance(
            /* name = */ "OMX.google.truehd.decoder",
            /* mimeType = */ MimeTypes.AUDIO_TRUEHD,
            /* codecMimeType = */ MimeTypes.AUDIO_TRUEHD,
            /* capabilities = */ null,
            /* hardwareAccelerated = */ false,
            /* softwareOnly = */ true,
            /* vendor = */ false,
            /* forceDisableAdaptive = */ false,
            /* forceSecure = */ false,
        )
        val audioInitCause = MediaCodecRenderer.DecoderInitializationException(
            audioFormat,
            IllegalStateException("codec init fail"),
            /* secureDecoderRequired = */ false,
            fakeAudioCodecInfo,
        )
        val audioInit = PlaybackErrorMapper.map(
            error = PlaybackException("Audio init", audioInitCause, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED),
            diagnostics = MediaDiagnosticsSnapshot(),
        )
        assertTrue(audioInit.userMessage.contains("audio"))
        assertTrue(audioInit.userMessage.contains("TrueHD"))
        assertFalse(audioInit.canRetry)

        val queryFailed = PlaybackErrorMapper.map(
            error = PlaybackException("Query failed", null, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED),
            diagnostics = MediaDiagnosticsSnapshot(videoMimeType = MimeTypes.VIDEO_AV1),
        )
        assertTrue(queryFailed.userMessage.contains("AV1"))
        assertFalse(queryFailed.canRetry)

        val decodingFailed = PlaybackErrorMapper.map(
            error = PlaybackException("Decode failed", null, PlaybackException.ERROR_CODE_DECODING_FAILED),
            diagnostics = MediaDiagnosticsSnapshot(videoMimeType = MimeTypes.VIDEO_H264),
        )
        assertTrue(decodingFailed.userMessage.contains("decodificador"))
        assertFalse(decodingFailed.canRetry)
    }

    @Test
    fun map_containerManifestIoAndTorrentErrors_distinguishRetryability() {
        val torrentContainer = PlaybackErrorMapper.map(
            error = PlaybackException("Unrecognized", null, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED),
            diagnostics = MediaDiagnosticsSnapshot(containerExtensionHint = "mkv"),
            isTorrent = true,
        )
        assertEquals("El torrent no contiene un video reproducible.", torrentContainer.userMessage)
        assertFalse(torrentContainer.canRetry)
        assertTrue(torrentContainer.isCapabilityError)

        val liveContainer = PlaybackErrorMapper.map(
            error = PlaybackException("Unrecognized", null, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED),
            isLiveChannel = true,
        )
        assertTrue(liveContainer.canRetry)

        val malformed = PlaybackErrorMapper.map(
            error = PlaybackException("Malformed", null, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED),
        )
        assertEquals("El archivo está incompleto o dañado.", malformed.userMessage)
        assertTrue(malformed.canRetry)

        val manifestMalformed = PlaybackErrorMapper.map(
            error = PlaybackException("Manifest", null, PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED),
            isLiveChannel = true,
        )
        assertTrue(manifestMalformed.userMessage.contains("dañada o incompleta"))
        assertTrue(manifestMalformed.canRetry)

        val netFail = PlaybackErrorMapper.map(
            error = PlaybackException("Net", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED),
        )
        assertTrue(netFail.userMessage.contains("conexión"))
        assertTrue(netFail.canRetry)

        val http404 = HttpDataSource.InvalidResponseCodeException(
            404,
            "Not Found",
            null,
            emptyMap(),
            DataSpec(Uri.parse("https://secret.example.com/private/movie.mp4")),
            ByteArray(0),
        )
        val badHttp = PlaybackErrorMapper.map(
            error = PlaybackException("HTTP", http404, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS),
        )
        assertTrue(badHttp.userMessage.contains("HTTP 404"))
        assertFalse(badHttp.technicalDetails.orEmpty().contains("secret.example.com"))
        assertTrue(badHttp.canRetry)

        val eofError = PlaybackErrorMapper.map(
            error = PlaybackException("EOF", EOFException("Unexpected EOF"), PlaybackException.ERROR_CODE_IO_UNSPECIFIED),
            isTorrent = true,
        )
        assertEquals("El archivo está incompleto o dañado.", eofError.userMessage)
        assertTrue(eofError.canRetry)

        val unrecognized = UnrecognizedInputFormatException(
            "None of the available extractors could read the stream.",
            Uri.parse("file:///data/user/0/com.example/cache/torrents/secret.mkv"),
            emptyList(),
        )
        val unspecTorrent = PlaybackErrorMapper.map(
            error = PlaybackException("Unspecified", unrecognized, PlaybackException.ERROR_CODE_UNSPECIFIED),
            isTorrent = true,
        )
        assertEquals("El torrent no contiene un video reproducible.", unspecTorrent.userMessage)
        assertFalse(unspecTorrent.canRetry)

        val seekTimeout = PlaybackErrorMapper.map(
            error = PlaybackException("Seek", TorrentSeekTimeoutException(), PlaybackException.ERROR_CODE_IO_UNSPECIFIED),
            isTorrent = true,
        )
        assertEquals(TorrentErrorMapper.messageFor(TorrentErrorType.SEEK_TIMEOUT), seekTimeout.userMessage)
        assertEquals("TORRENT_SEEK_TIMEOUT", seekTimeout.errorCodeName)
        assertTrue(seekTimeout.canRetry)

        val noDirectVideo = PlaybackErrorMapper.fromTorrentError(
            type = TorrentErrorType.NO_DIRECT_VIDEO,
            message = TorrentErrorMapper.messageFor(TorrentErrorType.NO_DIRECT_VIDEO),
            containerExtensionHint = "rar",
        )
        assertEquals("Este torrent no contiene un video directo", noDirectVideo.userMessage)
        assertFalse(noDirectVideo.canRetry)
        assertTrue(noDirectVideo.isCapabilityError)
    }

    @Test
    fun sanitizeTechnicalLine_stripsUrlsMagnetsInfohashesPathsAndHeaders() {
        val raw = "Contenedor: MKV • url=https://user:pass@tracker.example.com/stream.m3u8?token=abc " +
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567 " +
            "hash=abcdef0123456789abcdef0123456789abcdef01 " +
            "Authorization: Bearer_Secret_Token Cookie: session=xyz " +
            "/data/user/0/com.aistudio.cinetv/cache/torrents/movie.mkv"

        val sanitized = PlaybackErrorMapper.sanitizeTechnicalLine(raw)

        assertFalse(sanitized.contains("tracker.example.com"))
        assertFalse(sanitized.contains("magnet:?"))
        assertFalse(sanitized.contains("0123456789abcdef0123456789abcdef01234567"))
        assertFalse(sanitized.contains("abcdef0123456789abcdef0123456789abcdef01"))
        assertFalse(sanitized.contains("Bearer_Secret_Token"))
        assertFalse(sanitized.contains("session=xyz"))
        assertFalse(sanitized.contains("/data/user/0"))
    }

    @Test
    fun dolbyVisionFallbackSelector_fallsBackToHevcWhenNoDvDecoder_andRejectsProfile5() {
        val fakeHevcInfo = MediaCodecInfo.newInstance(
            /* name = */ "OMX.amlogic.hevc.decoder",
            /* mimeType = */ MimeTypes.VIDEO_H265,
            /* codecMimeType = */ MimeTypes.VIDEO_H265,
            /* capabilities = */ null,
            /* hardwareAccelerated = */ true,
            /* softwareOnly = */ false,
            /* vendor = */ true,
            /* forceDisableAdaptive = */ false,
            /* forceSecure = */ false,
        )
        val delegate = MediaCodecSelector { mimeType, _, _ ->
            when (mimeType) {
                MimeTypes.VIDEO_DOLBY_VISION -> emptyList()
                MimeTypes.VIDEO_H265 -> listOf(fakeHevcInfo)
                else -> emptyList()
            }
        }

        val statuses = mutableListOf<DolbyVisionFallbackStatus>()
        val fallbackSelector = DolbyVisionFallbackMediaCodecSelector(
            delegate = delegate,
            isNonFallbackDolbyVisionProvider = { false },
            onFallbackStatusChanged = { statuses.add(it) },
        )
        val fallbackResult = fallbackSelector.getDecoderInfos(
            MimeTypes.VIDEO_DOLBY_VISION,
            /* requiresSecureDecoder = */ false,
            /* requiresTunnelingDecoder = */ false,
        )
        assertEquals(1, fallbackResult.size)
        assertEquals("OMX.amlogic.hevc.decoder", fallbackResult.first().name)
        assertEquals(listOf(DolbyVisionFallbackStatus.FALLBACK_TO_HEVC), statuses)

        val profile5Statuses = mutableListOf<DolbyVisionFallbackStatus>()
        val profile5Selector = DolbyVisionFallbackMediaCodecSelector(
            delegate = delegate,
            isNonFallbackDolbyVisionProvider = { true },
            onFallbackStatusChanged = { profile5Statuses.add(it) },
        )
        val profile5Result = profile5Selector.getDecoderInfos(
            MimeTypes.VIDEO_DOLBY_VISION,
            /* requiresSecureDecoder = */ false,
            /* requiresTunnelingDecoder = */ false,
        )
        assertTrue(profile5Result.isEmpty())
        assertEquals(listOf(DolbyVisionFallbackStatus.NO_COMPATIBLE_BASE_LAYER), profile5Statuses)
    }

    @Test
    fun videoDiagnosticsListener_capturesFormatAndDecoderWithoutLeakingMagnetLabel() {
        val logs = mutableListOf<String>()
        val crumbs = mutableListOf<Pair<String, String?>>()
        val listener = VideoDiagnosticsListener(
            labelProvider = { "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567" },
            logger = { _, _, msg -> logs.add(msg) },
            breadcrumbWriter = { step, detail -> crumbs.add(step to detail) },
        )
        listener.setContainerExtensionHint("mkv")

        val eventTime = AnalyticsListener.EventTime(
            /* realtimeMs = */ 0L,
            /* timeline = */ androidx.media3.common.Timeline.EMPTY,
            /* windowIndex = */ 0,
            /* mediaPeriodId = */ null,
            /* eventPlaybackPositionMs = */ 0L,
            /* currentTimeline = */ androidx.media3.common.Timeline.EMPTY,
            /* currentWindowIndex = */ 0,
            /* currentMediaPeriodId = */ null,
            /* currentPlaybackPositionMs = */ 0L,
            /* totalBufferedDurationMs = */ 0L,
        )
        val videoFormat = Format.Builder()
            .setContainerMimeType(MimeTypes.VIDEO_MATROSKA)
            .setSampleMimeType(MimeTypes.VIDEO_H265)
            .setCodecs("hvc1.2.4.L120.B0")
            .setWidth(1920)
            .setHeight(1080)
            .setColorInfo(
                ColorInfo.Builder()
                    .setColorSpace(C.COLOR_SPACE_BT2020)
                    .setColorTransfer(C.COLOR_TRANSFER_ST2084)
                    .setLumaBitdepth(10)
                    .build(),
            )
            .build()

        listener.onVideoInputFormatChanged(eventTime, videoFormat, null)
        listener.onVideoDecoderInitialized(eventTime, "c2.qti.hevc.decoder", 100L, 12L)

        val snap = listener.snapshot()
        assertEquals(MimeTypes.VIDEO_H265, snap.videoMimeType)
        assertEquals(1920, snap.videoWidth)
        assertEquals(1080, snap.videoHeight)
        assertEquals(10, snap.bitDepth)
        assertEquals("HDR10", snap.hdrType)
        assertEquals("c2.qti.hevc.decoder", snap.videoDecoderName)
        assertTrue(crumbs.any { it.first == "video_format" })
        assertTrue(crumbs.any { it.first == "video_decoder" })
        assertTrue(logs.none { it.contains("magnet:") || it.contains("0123456789abcdef") })
    }

    @Test
    fun playerViewModel_newAttemptIdWithSameUrl_clearsPreviousErrorCompletely() {
        val repo = MediaRepository(
            favoriteDao = object : FavoriteDao {
                override suspend fun insertFavorite(favorite: Favorite): Long = 1L
                override suspend fun deleteFavorite(favorite: Favorite) = Unit
                override suspend fun deleteFavoriteByStreamUrl(streamUrl: String, userId: String) = Unit
                override suspend fun getFavoritesByUser(userId: String): List<Favorite> = emptyList()
                override fun observeFavoritesByUser(userId: String): Flow<List<Favorite>> = flowOf(emptyList())
                override fun observeFavoritesByUserAndType(userId: String, mediaType: String, limit: Int): Flow<List<Favorite>> = flowOf(emptyList())
                override fun observeChannelFavoritesByList(userId: String, listId: Long, limit: Int): Flow<List<Favorite>> = flowOf(emptyList())
                override fun observeIsFavorite(streamUrl: String, userId: String): Flow<Boolean> = flowOf(false)
                override suspend fun isFavorite(streamUrl: String, userId: String): Boolean = false
                override suspend fun updatePosterUrl(streamUrl: String, posterUrl: String, userId: String) = Unit
            },
            playbackProgressDao = object : PlaybackProgressDao {
                override suspend fun upsertProgress(progress: PlaybackProgress) = Unit
                override suspend fun getProgressByStreamUrl(streamUrl: String): PlaybackProgress? = null
                override fun observeProgressByUser(userId: String): Flow<List<PlaybackProgress>> = flowOf(emptyList())
                override fun observeContinueWatching(
                    userId: String,
                    minAbsoluteFloorMs: Long,
                    minPositionMs: Long,
                    minPercent: Int,
                    maxPercent: Int,
                    limit: Int,
                ): Flow<List<PlaybackProgress>> = flowOf(emptyList())
                override suspend fun deleteProgressByStreamUrl(streamUrl: String) = Unit
                override suspend fun deleteProgressForSeries(seriesId: String, seriesKeyPrefix: String, userId: String) = Unit
                override suspend fun markAsWatched(
                    streamUrl: String,
                    watchedPositionMs: Long,
                    watchedDurationMs: Long,
                    lastUpdated: Long,
                    userId: String,
                ) = Unit
                override suspend fun updateMetadata(
                    streamUrl: String,
                    title: String?,
                    posterUrl: String?,
                    mediaType: String?,
                    seriesId: String?,
                    season: Int?,
                    episode: Int?,
                    episodeTitle: String?,
                ) = Unit
            },
        )
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
        val vm = PlayerViewModel(
            initialStreamUrl = magnet,
            initialTitle = "Dune",
            mediaRepository = repo,
            initialAttemptId = 1L,
        )

        vm.openStream(
            streamUrl = magnet,
            title = "Dune",
            sessionId = 10L,
            attemptId = 1L,
        )
        vm.onPlayerError(
            PlaybackErrorInfo(
                userMessage = "Tu dispositivo no puede decodificar este video (HEVC 10-bit).",
                technicalDetails = "Video: video/hevc • 10-bit",
                errorCodeName = "ERROR_CODE_DECODING_FORMAT_UNSUPPORTED",
                isCapabilityError = true,
                canRetry = false,
            ),
        )
        assertNotNull(vm.uiState.value.errorInfo)
        assertNotNull(vm.uiState.value.errorMessage)

        // Re-entrar o reintentar con la misma URL pero nuevo attemptId limpia el estado
        vm.openStream(
            streamUrl = magnet,
            title = "Dune",
            sessionId = 10L,
            attemptId = 2L,
        )
        assertEquals(2L, vm.uiState.value.attemptId)
        assertNull(vm.uiState.value.errorInfo)
        assertNull(vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.isBuffering)
    }

    @Test
    fun dolbyVisionFallbackSelector_excludesFailedHardwareDecoderAndSelectsFallback() {
        val mtkHw = MediaCodecInfo.newInstance(
            /* name = */ "c2.mtk.hevc.decoder",
            /* mimeType = */ MimeTypes.VIDEO_H265,
            /* codecMimeType = */ MimeTypes.VIDEO_H265,
            /* capabilities = */ null,
            /* hardwareAccelerated = */ true,
            /* softwareOnly = */ false,
            /* vendor = */ true,
            /* forceDisableAdaptive = */ false,
            /* forceSecure = */ false,
        )
        val androidSw = MediaCodecInfo.newInstance(
            /* name = */ "c2.android.hevc.decoder",
            /* mimeType = */ MimeTypes.VIDEO_H265,
            /* codecMimeType = */ MimeTypes.VIDEO_H265,
            /* capabilities = */ null,
            /* hardwareAccelerated = */ false,
            /* softwareOnly = */ true,
            /* vendor = */ false,
            /* forceDisableAdaptive = */ false,
            /* forceSecure = */ false,
        )
        val delegate = MediaCodecSelector { mimeType, _, _ ->
            if (mimeType == MimeTypes.VIDEO_H265) listOf(mtkHw, androidSw) else emptyList()
        }

        val selector = DolbyVisionFallbackMediaCodecSelector(
            delegate = delegate,
            excludedDecoderNames = setOf("c2.mtk.hevc.decoder"),
        )
        val decoders = selector.getDecoderInfos(
            MimeTypes.VIDEO_H265,
            /* requiresSecureDecoder = */ false,
            /* requiresTunnelingDecoder = */ false,
        )
        assertEquals(1, decoders.size)
        assertEquals("c2.android.hevc.decoder", decoders.first().name)
    }

    @Test
    fun map_exoPlaybackException_distinguishesVideoVsAudioFailureAndFallbackEligibility() {
        val mtkInfo = MediaCodecInfo.newInstance(
            /* name = */ "c2.mtk.hevc.decoder",
            /* mimeType = */ MimeTypes.VIDEO_H265,
            /* codecMimeType = */ MimeTypes.VIDEO_H265,
            /* capabilities = */ null,
            /* hardwareAccelerated = */ true,
            /* softwareOnly = */ false,
            /* vendor = */ true,
            /* forceDisableAdaptive = */ false,
            /* forceSecure = */ false,
        )
        val videoFormat = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_H265)
            .setCodecs("hvc1.2.4.H153.90")
            .setWidth(3840)
            .setHeight(2160)
            .build()
        val videoExoError = ExoPlaybackException.createForRenderer(
            MediaCodecDecoderException(IllegalStateException("codec failed"), mtkInfo),
            "MediaCodecVideoRenderer",
            /* rendererIndex = */ 0,
            videoFormat,
            C.FORMAT_HANDLED,
            /* isRecoverable = */ false,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
        )
        val snapshot = MediaDiagnosticsSnapshot(
            containerMimeType = MimeTypes.VIDEO_MATROSKA,
            videoMimeType = MimeTypes.VIDEO_H265,
            videoCodecs = "hvc1.2.4.H153.90",
            videoProfileLevel = "Main10 (hvc1.2.4.H153.90)",
            videoWidth = 3840,
            videoHeight = 2160,
            bitDepth = 10,
            audioMimeType = MimeTypes.AUDIO_DTS,
            videoDecoderName = "c2.mtk.hevc.decoder",
            audioDecoderName = "FfmpegAudioRenderer",
        )

        val videoMapped = PlaybackErrorMapper.map(error = videoExoError, diagnostics = snapshot, isTorrent = true)
        assertTrue(videoMapped.isVideoDecoderFailure)
        assertFalse(videoMapped.isAudioDecoderFailure)
        assertEquals("c2.mtk.hevc.decoder", videoMapped.failingDecoderName)
        assertTrue(videoMapped.canTryFallbackDecoder)
        assertTrue(videoMapped.technicalDetails.orEmpty().contains("Decodificador: c2.mtk.hevc.decoder"))

        // Si ya falló en un decodificador por software, NO intentar otro fallback en bucle
        val swInfo = MediaCodecInfo.newInstance(
            /* name = */ "c2.android.hevc.decoder",
            /* mimeType = */ MimeTypes.VIDEO_H265,
            /* codecMimeType = */ MimeTypes.VIDEO_H265,
            /* capabilities = */ null,
            /* hardwareAccelerated = */ false,
            /* softwareOnly = */ true,
            /* vendor = */ false,
            /* forceDisableAdaptive = */ false,
            /* forceSecure = */ false,
        )
        val swExoError = ExoPlaybackException.createForRenderer(
            MediaCodecDecoderException(IllegalStateException("sw decode failed"), swInfo),
            "MediaCodecVideoRenderer",
            /* rendererIndex = */ 0,
            videoFormat,
            C.FORMAT_HANDLED,
            /* isRecoverable = */ false,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
        )
        val swMapped = PlaybackErrorMapper.map(
            error = swExoError,
            diagnostics = snapshot.copy(videoDecoderName = "c2.android.hevc.decoder"),
            isTorrent = true,
        )
        assertTrue(swMapped.isVideoDecoderFailure)
        assertFalse(swMapped.canTryFallbackDecoder)
        assertTrue(swMapped.userMessage.contains("4K HEVC 10-bit"))
        assertTrue(swMapped.userMessage.contains("1080p"))

        // Si el error proviene del renderer de audio DTS, atribuirlo al audio y NO culpar a c2.mtk.hevc.decoder
        val audioFormat = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_DTS)
            .build()
        val audioExoError = ExoPlaybackException.createForRenderer(
            IllegalStateException("dts decode failed"),
            "FfmpegAudioRenderer",
            /* rendererIndex = */ 1,
            audioFormat,
            C.FORMAT_HANDLED,
            /* isRecoverable = */ false,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
        )
        val audioMapped = PlaybackErrorMapper.map(error = audioExoError, diagnostics = snapshot, isTorrent = true)
        assertTrue(audioMapped.isAudioDecoderFailure)
        assertFalse(audioMapped.isVideoDecoderFailure)
        assertFalse(audioMapped.canTryFallbackDecoder)
        assertTrue(audioMapped.userMessage.contains("audio"))
        assertTrue(audioMapped.userMessage.contains("DTS"))
        assertTrue(audioMapped.technicalDetails.orEmpty().contains("Decodificador audio: FfmpegAudioRenderer"))
        assertFalse(audioMapped.technicalDetails.orEmpty().contains("Decodificador: c2.mtk.hevc.decoder"))
    }

    @Test
    fun fromTorrentError_includesSafePeersAndPieceSizeTelemetry() {
        val stalled = PlaybackErrorMapper.fromTorrentError(
            type = TorrentErrorType.DOWNLOAD_STALLED,
            message = "La descarga se detuvo",
            containerExtensionHint = "mkv",
            peers = 4,
            pieceLengthBytes = 8 * 1024 * 1024,
            downloadSpeedBytesPerSec = 0L,
        )
        val details = stalled.technicalDetails.orEmpty()
        assertTrue(details.contains("contenedor=mkv"))
        assertTrue(details.contains("pares=4"))
        assertTrue(details.contains("pieza=8 MB"))
        assertTrue(details.contains("código=DOWNLOAD_STALLED"))
        assertTrue(stalled.canRetry)
    }
}
