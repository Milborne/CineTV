package com.example.ui.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.SubtitleView
import androidx.test.core.app.ApplicationProvider
import com.example.data.catalog.CatalogMediaType
import com.example.data.settings.AppSettings
import com.example.data.settings.MediaLanguage
import com.example.data.settings.SeriesTrackChoice
import com.example.data.settings.SubtitleBackground
import com.example.data.settings.SubtitleEdge
import com.example.data.settings.SubtitleSize
import com.example.data.settings.SubtitleTextColor
import com.example.data.settings.SubtitleVerticalPosition
import com.example.data.subtitles.SideloadedSubtitle
import com.example.data.subtitles.StremioSubtitleItem
import com.example.data.subtitles.SubtitleAddonSearchState
import com.example.data.subtitles.SubtitleEncodingFixer
import com.example.data.subtitles.SubtitleFileDownloader
import com.example.data.torrent.TorrentPieceAccess
import com.example.ui.theme.CineTvTheme
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlayerAudioSubtitlesTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `language normalizer maps ISO 639-1 639-2 BCP-47 and Latino hints to Spanish names`() {
        assertEquals("es", LanguageNormalizer.normalizeCode("spa"))
        assertEquals("es", LanguageNormalizer.normalizeCode("es"))
        assertEquals("es-419", LanguageNormalizer.normalizeCode("es-419"))
        assertEquals("es-419", LanguageNormalizer.normalizeCode("es_MX"))
        assertEquals("es-419", LanguageNormalizer.normalizeCode("spa", labelHint = "Español Latino"))
        assertEquals("es", LanguageNormalizer.normalizeCode("spa", labelHint = "Castellano"))
        assertEquals("en", LanguageNormalizer.normalizeCode("eng"))
        assertEquals("en", LanguageNormalizer.normalizeCode("en-US"))
        assertEquals("pt-BR", LanguageNormalizer.normalizeCode("pob"))
        assertEquals("fr", LanguageNormalizer.normalizeCode("fre"))
        assertNull(LanguageNormalizer.normalizeCode("und"))

        assertEquals("Español", LanguageNormalizer.spanishNameFor("spa"))
        assertEquals("Español (Latino)", LanguageNormalizer.spanishNameFor("es-419"))
        assertEquals("Inglés", LanguageNormalizer.spanishNameFor("eng"))
        assertEquals("Portugués (Brasil)", LanguageNormalizer.spanishNameFor("pt-BR"))
        assertTrue(LanguageNormalizer.areCompatible("es-419", "es"))
        assertTrue(LanguageNormalizer.areCompatible("spa", "es"))
        assertFalse(LanguageNormalizer.areCompatible("eng", "es"))
    }

    @Test
    fun `track inspector builds readable audio and subtitle labels with codec channels flags and support`() {
        val audioGroup1 = Tracks.Group(
            TrackGroup(
                "audio_0",
                Format.Builder()
                    .setSampleMimeType(MimeTypes.AUDIO_E_AC3)
                    .setLanguage("es-419")
                    .setChannelCount(6)
                    .setLabel("Dolby Digital Plus")
                    .build(),
            ),
            false,
            intArrayOf(C.FORMAT_HANDLED),
            booleanArrayOf(true),
        )
        val audioGroup2 = Tracks.Group(
            TrackGroup(
                "audio_1",
                Format.Builder()
                    .setSampleMimeType(MimeTypes.AUDIO_AC4)
                    .setLanguage("eng")
                    .setChannelCount(8)
                    .build(),
            ),
            false,
            intArrayOf(C.FORMAT_UNSUPPORTED_SUBTYPE),
            booleanArrayOf(false),
        )
        val audioGroup3 = Tracks.Group(
            TrackGroup(
                "audio_2",
                Format.Builder()
                    .setSampleMimeType(MimeTypes.AUDIO_MPEG_L2)
                    .setChannelCount(2)
                    .build(),
            ),
            false,
            intArrayOf(C.FORMAT_HANDLED),
            booleanArrayOf(false),
        )

        val textGroupForced = Tracks.Group(
            TrackGroup(
                "sub_0",
                Format.Builder()
                    .setSampleMimeType(MimeTypes.APPLICATION_SUBRIP)
                    .setLanguage("spa")
                    .setSelectionFlags(C.SELECTION_FLAG_FORCED)
                    .build(),
            ),
            false,
            intArrayOf(C.FORMAT_HANDLED),
            booleanArrayOf(false),
        )
        val textGroupSdh = Tracks.Group(
            TrackGroup(
                "sub_1",
                Format.Builder()
                    .setSampleMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage("eng")
                    .setRoleFlags(C.ROLE_FLAG_CAPTION)
                    .build(),
            ),
            false,
            intArrayOf(C.FORMAT_HANDLED),
            booleanArrayOf(true),
        )
        val textGroupPgsUnsupported = Tracks.Group(
            TrackGroup(
                "sub_2",
                Format.Builder()
                    .setSampleMimeType(MimeTypes.APPLICATION_PGS)
                    .setLanguage("spa")
                    .build(),
            ),
            false,
            intArrayOf(C.FORMAT_UNSUPPORTED_SUBTYPE),
            booleanArrayOf(false),
        )
        val textGroupExternal = Tracks.Group(
            TrackGroup(
                "sub_3",
                Format.Builder()
                    .setId("${PlayerTrackInspector.EXTERNAL_SUBTITLE_ID_PREFIX}1_abc")
                    .setSampleMimeType(MimeTypes.APPLICATION_SUBRIP)
                    .setLanguage("es")
                    .setLabel("OpenSubtitles")
                    .build(),
            ),
            false,
            intArrayOf(C.FORMAT_HANDLED),
            booleanArrayOf(false),
        )

        val tracks = Tracks(
            listOf(
                audioGroup1,
                audioGroup2,
                audioGroup3,
                textGroupForced,
                textGroupSdh,
                textGroupPgsUnsupported,
                textGroupExternal,
            ),
        )
        val snapshot = PlayerTrackInspector.inspect(tracks, isTextDisabled = false)

        assertTrue(snapshot.hasLoadedTracks)
        assertEquals("es-419", snapshot.selectedAudioLanguage)
        assertTrue(snapshot.isSubtitlesEnabled)

        assertEquals(3, snapshot.audioTracks.size)
        assertEquals("Español (Latino) • E-AC3 • 5.1 • Dolby Digital Plus", snapshot.audioTracks[0].label)
        assertTrue(snapshot.audioTracks[0].isSelected)
        assertTrue(snapshot.audioTracks[0].isSupported)

        assertEquals("Inglés • AC-4 • 7.1", snapshot.audioTracks[1].label)
        assertFalse(snapshot.audioTracks[1].isSupported)

        assertEquals("Pista 3 • MP2 • 2.0", snapshot.audioTracks[2].label)
        assertTrue(snapshot.audioTracks[2].isSupported)

        assertEquals(4, snapshot.subtitleTracks.size)
        assertTrue(snapshot.subtitleTracks[0].isForced)
        assertTrue("Forzados" in snapshot.subtitleTracks[0].tags)
        assertTrue(snapshot.subtitleTracks[1].isSdh)
        assertTrue("SDH" in snapshot.subtitleTracks[1].tags)
        assertTrue(snapshot.subtitleTracks[1].isSelected)
        assertTrue(snapshot.subtitleTracks[2].isImageBased)
        assertTrue("PGS" in snapshot.subtitleTracks[2].tags)
        assertFalse(snapshot.subtitleTracks[2].isSupported)
        assertTrue(snapshot.subtitleTracks[3].isExternal)

        // Verificar capacidades reales compiladas en FFmpeg
        assertTrue(FfmpegAudioCapabilities.isCoveredByBundledFfmpeg(MimeTypes.AUDIO_AC3))
        assertTrue(FfmpegAudioCapabilities.isCoveredByBundledFfmpeg(MimeTypes.AUDIO_E_AC3))
        assertTrue(FfmpegAudioCapabilities.isCoveredByBundledFfmpeg(MimeTypes.AUDIO_DTS))
        assertTrue(FfmpegAudioCapabilities.isCoveredByBundledFfmpeg(MimeTypes.AUDIO_TRUEHD))
        assertFalse(FfmpegAudioCapabilities.isCoveredByBundledFfmpeg(MimeTypes.AUDIO_AC4))
        assertFalse(FfmpegAudioCapabilities.isCoveredByBundledFfmpeg(MimeTypes.AUDIO_DTS_X))
    }

    @Test
    fun `subtitle encoding fixer preserves UTF-8 strips BOM and fixes Windows-1252 Spanish SRT`() {
        val original = "1\n00:00:01,000 --> 00:00:03,000\n¿Qué pasa, niño? ¡10 € y canción!\n"

        // UTF-8 válido sin cambios
        val utf8Bytes = original.toByteArray(StandardCharsets.UTF_8)
        assertEquals(original, String(SubtitleEncodingFixer.normalizeToUtf8Bytes(utf8Bytes), StandardCharsets.UTF_8))

        // UTF-8 con BOM -> sin BOM
        val withBom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + utf8Bytes
        val stripped = SubtitleEncodingFixer.normalizeToUtf8Bytes(withBom)
        assertEquals(original, String(stripped, StandardCharsets.UTF_8))

        // Windows-1252 / ISO-8859-1 -> convertido a UTF-8 válido sin caracteres rotos
        val cp1252Bytes = original.toByteArray(Charset.forName("windows-1252"))
        val fixedBytes = SubtitleEncodingFixer.normalizeToUtf8Bytes(cp1252Bytes)
        assertEquals(original, String(fixedBytes, StandardCharsets.UTF_8))
    }

    @Test
    fun `subtitle downloader writes UTF-8 SRT into cacheDir subtitles and wraps torrent and HTTP sources`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheSandbox = File(context.cacheDir, "sub_dl_test_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val cp1252Srt = "1\n00:00:01,000 --> 00:00:04,000\n¡Hola, España!\n"
                .toByteArray(Charset.forName("windows-1252"))
            val downloader = SubtitleFileDownloader(
                cacheRootDir = cacheSandbox,
                ioDispatcher = UnconfinedTestDispatcher(testScheduler),
                rawBytesDownloader = {
                    SubtitleFileDownloader.DownloadedSubtitlePayload(
                        bytes = cp1252Srt,
                        contentType = "application/x-subrip",
                    )
                },
            )
            val item = StremioSubtitleItem(
                id = "os_123",
                url = "https://subs.example.com/file.srt",
                rawLang = "spa",
                normalizedLanguage = "es",
                languageLabel = "Español",
                addonId = 5L,
                addonName = "OpenSubtitles",
            )
            val sideloaded = downloader.downloadAndPrepare(item)
            assertEquals(MimeTypes.APPLICATION_SUBRIP, sideloaded.mimeType)
            assertEquals("es", sideloaded.languageCode)

            val savedFile = File(sideloaded.fileUri.path!!)
            assertTrue(savedFile.exists())
            assertEquals(SubtitleFileDownloader.SUBTITLES_CACHE_SUBDIR, savedFile.parentFile?.name)
            assertEquals("1\n00:00:01,000 --> 00:00:04,000\n¡Hola, España!\n", savedFile.readText(StandardCharsets.UTF_8))

            // Verificar sideload tanto en HTTP directo como en Torrent (sin recrear motor torrent)
            val httpSource = ExoPlayerFactory.buildHttpMediaSource(
                context = context,
                streamUrl = "https://cdn.example.com/movie.mp4",
                sideloadedSubtitle = sideloaded,
            )
            assertTrue(httpSource is MergingMediaSource)

            val fakeVideoFile = File(cacheSandbox, "movie.mkv").apply { writeBytes(ByteArray(32)) }
            val fakePieceAccess = object : TorrentPieceAccess {
                override val file: File = fakeVideoFile
                override val fileSizeBytes: Long = 32L
                override val fileOffsetBytes: Long = 0L
                override val pieceLengthBytes: Int = 16
                override val firstPieceIndex: Int = 0
                override val lastPieceIndex: Int = 1
                override fun hasPiece(pieceIndex: Int): Boolean = true
                override fun prioritizeForByteOffset(byteOffsetInFile: Long) = Unit
                override fun awaitPiece(
                    pieceIndex: Int,
                    timeoutMs: Long,
                    isCancelled: () -> Boolean,
                ): Boolean = true
            }
            val torrentSource = ExoPlayerFactory.buildTorrentMediaSourceWithSubtitle(
                context = context,
                pieceAccess = fakePieceAccess,
                sideloadedSubtitle = sideloaded,
            )
            assertTrue(torrentSource is MergingMediaSource)

            // Verificar applySubtitleStyle con los nuevos ajustes de apariencia
            val subtitleView = SubtitleView(context)
            ExoPlayerFactory.applySubtitleStyle(
                subtitleView,
                AppSettings(
                    subtitleSize = SubtitleSize.LARGE,
                    subtitleTextColor = SubtitleTextColor.YELLOW,
                    subtitleBackground = SubtitleBackground.SOLID,
                    subtitleEdge = SubtitleEdge.OUTLINE,
                    subtitleVerticalPosition = SubtitleVerticalPosition.HIGH,
                ),
            )
        } finally {
            cacheSandbox.deleteRecursively()
        }
    }

    @Test
    fun `series id resolver and initial track defaults handle autoEnableSubtitles and series memory`() {
        assertEquals(
            "tt0903747",
            SeriesIdResolver.resolveSeriesId(CatalogMediaType.SERIES, "tt0903747:1:2", null),
        )
        assertEquals(
            "tt0903747",
            SeriesIdResolver.resolveSeriesId(null, null, "cinemeta:series:tt0903747:3:7"),
        )
        assertNull(SeriesIdResolver.resolveSeriesId(CatalogMediaType.MOVIE, "tt0133093", null))
        assertNull(SeriesIdResolver.resolveSeriesId(null, null, null))

        val enAudio = PlayerAudioTrack("a0", 0, 0, "Inglés • AAC • 2.0", null, "en", "AAC", "2.0", true, true)
        val esAudio = PlayerAudioTrack("a1", 1, 0, "Español • AAC • 2.0", null, "es", "AAC", "2.0", false, true)
        val esForcedSub = PlayerSubtitleTrack("s0", 2, 0, "Español", listOf("Forzados"), "es", isForced = true, isSelected = false, isSupported = true)
        val esFullSub = PlayerSubtitleTrack("s1", 3, 0, "Español", emptyList(), "es", isForced = false, isSelected = false, isSupported = true)
        val enSub = PlayerSubtitleTrack("s2", 4, 0, "Inglés", emptyList(), "en", isForced = false, isSelected = false, isSupported = true)

        val snapshotEnAudio = PlayerTracksSnapshot(
            hasLoadedTracks = true,
            audioTracks = listOf(enAudio, esAudio),
            subtitleTracks = listOf(esForcedSub, esFullSub, enSub),
            selectedAudioLanguage = "en",
            isSubtitlesEnabled = false,
        )

        // autoEnableSubtitles=ON + audio en inglés + preferido español -> activa subtítulo español completo (no forzado)
        val settingsAutoEs = AppSettings(
            audioLanguage = MediaLanguage.ES,
            subtitleLanguage = MediaLanguage.ES,
            autoEnableSubtitles = true,
        )
        val autoAction = PlaybackTrackDefaultsPlanner.planInitialTrackAction(
            snapshot = snapshotEnAudio,
            settings = settingsAutoEs,
            seriesChoice = null,
        )
        assertEquals(TrackDefaultAction.SelectSubtitle(esFullSub), autoAction)

        // Si el audio ya coincide con el idioma preferido -> no habilita subtítulos (y apaga si estaba encendido)
        val snapshotEsAudioWithSub = snapshotEnAudio.copy(
            audioTracks = listOf(enAudio.copy(isSelected = false), esAudio.copy(isSelected = true)),
            selectedAudioLanguage = "es",
            isSubtitlesEnabled = true,
        )
        val matchAction = PlaybackTrackDefaultsPlanner.planInitialTrackAction(
            snapshot = snapshotEsAudioWithSub,
            settings = settingsAutoEs,
            seriesChoice = null,
        )
        assertTrue(matchAction is TrackDefaultAction.SelectAudioAndSubtitle && matchAction.disableSubtitles)

        // Memoria de serie con subtítulos "off" prevalece sobre autoEnableSubtitles=ON
        val seriesOffAction = PlaybackTrackDefaultsPlanner.planInitialTrackAction(
            snapshot = snapshotEnAudio,
            settings = settingsAutoEs,
            seriesChoice = SeriesTrackChoice(
                seriesId = "tt0903747",
                audioLanguage = null,
                subtitleChoice = SeriesTrackChoice.SUBTITLE_OFF_VALUE,
            ),
        )
        assertEquals(TrackDefaultAction.DisableSubtitles, seriesOffAction)

        // Memoria de serie con audio español + subtítulo inglés selecciona ambos
        val seriesBothAction = PlaybackTrackDefaultsPlanner.planInitialTrackAction(
            snapshot = snapshotEnAudio,
            settings = settingsAutoEs,
            seriesChoice = SeriesTrackChoice(
                seriesId = "tt0903747",
                audioLanguage = "es",
                subtitleChoice = "en",
            ),
        )
        assertEquals(
            TrackDefaultAction.SelectAudioAndSubtitle(
                audioTrack = esAudio,
                subtitleTrack = enSub,
                disableSubtitles = false,
            ),
            seriesBothAction,
        )
    }

    @Test
    fun `panel handles loading live updates live TV tab rules unsupported rows and appearance controls`() {
        var snapshot by mutableStateOf(PlayerTracksSnapshot(hasLoadedTracks = false))
        var activeTab by mutableStateOf(TrackPanelTab.AUDIO)
        var isLive by mutableStateOf(false)
        var settings by mutableStateOf(AppSettings())
        var selectedAudioCount = 0
        var lastColor: SubtitleTextColor? = null

        composeRule.setContent {
            CineTvTheme {
                PlayerAudioSubtitlesPanel(
                    tracksSnapshot = snapshot,
                    activeTab = activeTab,
                    isLiveChannel = isLive,
                    settings = settings,
                    addonSearchExpanded = false,
                    addonSearchState = SubtitleAddonSearchState.Idle,
                    downloadingSubtitleId = null,
                    activeExternalSubtitleId = null,
                    subtitleDownloadError = null,
                    onSelectTab = { activeTab = it },
                    onSelectAudioTrack = { selectedAudioCount += 1 },
                    onDisableSubtitles = {},
                    onSelectSubtitleTrack = {},
                    onToggleAddonSearch = {},
                    onRetryAddonSearch = {},
                    onSelectAddonSubtitle = {},
                    onUpdateSubtitleSize = { settings = settings.copy(subtitleSize = it) },
                    onUpdateSubtitleTextColor = {
                        lastColor = it
                        settings = settings.copy(subtitleTextColor = it)
                    },
                    onUpdateSubtitleBackground = { settings = settings.copy(subtitleBackground = it) },
                    onUpdateSubtitleEdge = { settings = settings.copy(subtitleEdge = it) },
                    onUpdateSubtitleVerticalPosition = { settings = settings.copy(subtitleVerticalPosition = it) },
                    onDismiss = {},
                )
            }
        }

        // Mientras no hay pistas -> "Cargando pistas…"
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracks_loading_indicator").assertIsDisplayed()

        // Actualización en vivo de pistas con una pista no compatible
        snapshot = PlayerTracksSnapshot(
            hasLoadedTracks = true,
            audioTracks = listOf(
                PlayerAudioTrack("a0", 0, 0, "Español • AAC • 2.0", null, "es", "AAC", "2.0", true, true),
                PlayerAudioTrack("a1", 1, 0, "Inglés • AC-4 • 5.1", null, "en", "AC-4", "5.1", false, false),
            ),
            subtitleTracks = listOf(
                PlayerSubtitleTrack("s0", 2, 0, "Español", listOf("PGS"), "es", isImageBased = true, isSelected = false, isSupported = false),
            ),
            selectedAudioLanguage = "es",
            isSubtitlesEnabled = false,
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Español • AAC • 2.0").assertIsDisplayed()
        composeRule.onNodeWithText("No compatible con este dispositivo").assertIsDisplayed()
        // Clic en pista no compatible no debe disparar selección
        composeRule.onNodeWithTag("track_audio_row_1").performClick()
        assertEquals(0, selectedAudioCount)
        composeRule.onNodeWithTag("track_audio_row_0").performClick()
        assertEquals(1, selectedAudioCount)

        // Cambiar a TV en vivo con 1 sola pista de audio: oculta pestaña Audio y oculta Buscar en addons
        isLive = true
        snapshot = snapshot.copy(audioTracks = listOf(snapshot.audioTracks.first()))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("player_tab_audio").assertDoesNotExist()
        composeRule.onNodeWithTag("subtitle_addon_search_button").assertDoesNotExist()
        composeRule.onNodeWithTag("track_subtitle_off_row").assertIsDisplayed()

        // En TV en vivo con 2 pistas de audio, la pestaña Audio sí reaparece
        snapshot = snapshot.copy(
            audioTracks = listOf(
                PlayerAudioTrack("a0", 0, 0, "Español • AAC • 2.0", null, "es", "AAC", "2.0", true, true),
                PlayerAudioTrack("a1", 1, 0, "Inglés • AAC • 2.0", null, "en", "AAC", "2.0", false, true),
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("player_tab_audio").assertIsDisplayed()

        // Pestaña Apariencia: vista previa + cambio de color en vivo
        composeRule.onNodeWithTag("player_tab_appearance").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("subtitle_appearance_preview").assertIsDisplayed()
        composeRule.onNodeWithTag("player_appearance_list")
            .performScrollToNode(hasTestTag("appearance_color_yellow"))
        composeRule.onNodeWithTag("appearance_color_yellow").performClick()
        composeRule.waitForIdle()
        assertEquals(SubtitleTextColor.YELLOW, lastColor)
    }
}
