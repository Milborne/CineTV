package com.example.data.torrent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentFileSelectorTest {

    private val mb = 1024L * 1024L

    @Test
    fun selectVideoFile_singleVideoWithSidecarFiles_autoSelectsVideo() {
        val files = listOf(
            TorrentVideoFile(0, "README.txt", "Movie/README.txt", 2_048L),
            TorrentVideoFile(1, "Movie.1080p.mkv", "Movie/Movie.1080p.mkv", 1_400 * mb),
            TorrentVideoFile(2, "Movie.es.srt", "Movie/Movie.es.srt", 85_000L),
        )

        val result = TorrentFileSelector.selectVideoFile(files)
        assertTrue(result is TorrentFileSelectionResult.AutoSelected)
        assertEquals(1, (result as TorrentFileSelectionResult.AutoSelected).file.index)
    }

    @Test
    fun selectVideoFile_mainMoviePlusSampleVideo_ignoresSampleAndAutoSelectsMain() {
        val files = listOf(
            TorrentVideoFile(0, "Sample.mkv", "Release/Sample/Sample.mkv", 35 * mb),
            TorrentVideoFile(1, "Main.Feature.2025.mp4", "Release/Main.Feature.2025.mp4", 1_800 * mb),
            TorrentVideoFile(2, "tiny_intro.mp4", "Release/tiny_intro.mp4", 2 * mb),
        )

        val result = TorrentFileSelector.selectVideoFile(files)
        assertTrue(result is TorrentFileSelectionResult.AutoSelected)
        assertEquals(1, (result as TorrentFileSelectionResult.AutoSelected).file.index)
    }

    @Test
    fun selectVideoFile_seasonPackWithMultipleEpisodes_requiresUserChoiceSorted() {
        val files = listOf(
            TorrentVideoFile(0, "Show.S01E03.mkv", "Show/Show.S01E03.mkv", 620 * mb),
            TorrentVideoFile(1, "Show.S01E01.mkv", "Show/Show.S01E01.mkv", 640 * mb),
            TorrentVideoFile(2, "Show.S01E02.mkv", "Show/Show.S01E02.mkv", 610 * mb),
            TorrentVideoFile(3, "poster.jpg", "Show/poster.jpg", 300_000L),
        )

        val result = TorrentFileSelector.selectVideoFile(files)
        assertTrue(result is TorrentFileSelectionResult.RequiresUserChoice)
        val candidates = (result as TorrentFileSelectionResult.RequiresUserChoice).candidates
        assertEquals(3, candidates.size)
        assertEquals("Show.S01E01.mkv", candidates[0].name)
        assertEquals("Show.S01E02.mkv", candidates[1].name)
        assertEquals("Show.S01E03.mkv", candidates[2].name)
    }

    @Test
    fun selectVideoFile_preferredFileIndex_selectsRequestedVideoDirectly() {
        val files = listOf(
            TorrentVideoFile(0, "Show.S01E01.mkv", "Show/Show.S01E01.mkv", 640 * mb),
            TorrentVideoFile(1, "Show.S01E02.mkv", "Show/Show.S01E02.mkv", 610 * mb),
        )

        val result = TorrentFileSelector.selectVideoFile(files, preferredFileIndex = 1)
        assertTrue(result is TorrentFileSelectionResult.AutoSelected)
        assertEquals(1, (result as TorrentFileSelectionResult.AutoSelected).file.index)
    }

    @Test
    fun selectVideoFile_noVideoFiles_returnsNoSupportedVideo() {
        val files = listOf(
            TorrentVideoFile(0, "archive.zip", "Pack/archive.zip", 900 * mb),
            TorrentVideoFile(1, "disc.iso", "Pack/disc.iso", 2_000 * mb),
            TorrentVideoFile(2, "notes.txt", "Pack/notes.txt", 1_024L),
        )

        val result = TorrentFileSelector.selectVideoFile(files)
        assertEquals(TorrentFileSelectionResult.NoSupportedVideo, result)
    }

    @Test
    fun isSupportedVideoFile_handlesCommonExtensionsCaseInsensitively() {
        assertTrue(TorrentFileSelector.isSupportedVideoFile("movie.MKV"))
        assertTrue(TorrentFileSelector.isSupportedVideoFile("clip.mp4"))
        assertTrue(TorrentFileSelector.isSupportedVideoFile("stream.webm"))
        assertTrue(TorrentFileSelector.isSupportedVideoFile("capture.m2ts"))
        assertFalse(TorrentFileSelector.isSupportedVideoFile("subtitles.srt"))
        assertFalse(TorrentFileSelector.isSupportedVideoFile("backup.rar"))
        assertFalse(TorrentFileSelector.isSupportedVideoFile("release.r00"))
        assertFalse(TorrentFileSelector.isSupportedVideoFile("release.7z"))
        assertFalse(TorrentFileSelector.isSupportedVideoFile("disc.iso"))
        assertFalse(TorrentFileSelector.isSupportedVideoFile("disc.img"))
        assertFalse(TorrentFileSelector.isSupportedVideoFile("installer.exe"))
        assertFalse(TorrentFileSelector.isSupportedVideoFile("cover.jpg"))
        assertFalse(TorrentFileSelector.isSupportedVideoFile("Movie/BDMV/STREAM/00001.m2ts"))
        assertFalse(TorrentFileSelector.isSupportedVideoFile("DVD/VIDEO_TS/VTS_01_1.VOB"))
    }

    @Test
    fun selectPlayableVideoOutcome_rejectsArchiveOnlyAndBdmvIsoTorrents() {
        val archiveOnly = listOf(
            TorrentVideoFile(0, "Movie.rar", "Release/Movie.rar", 700 * mb),
            TorrentVideoFile(1, "Movie.r00", "Release/Movie.r00", 700 * mb),
            TorrentVideoFile(2, "Movie.nfo", "Release/Movie.nfo", 2_048L),
            TorrentVideoFile(3, "sample.mkv", "Release/Sample/sample.mkv", 30 * mb),
        )
        val archiveOutcome = TorrentFileSelector.selectPlayableVideoOutcome(archiveOnly, preferredFileIndex = 3)
        assertTrue(archiveOutcome is TorrentPlayableSelectionOutcome.NoDirectVideo)
        assertTrue((archiveOutcome as TorrentPlayableSelectionOutcome.NoDirectVideo).hasArchivesOrDiscStructure)
        assertEquals(
            "Este torrent no contiene un video directo",
            TorrentErrorMapper.messageFor(TorrentErrorType.NO_DIRECT_VIDEO),
        )

        val bdmvDisc = listOf(
            TorrentVideoFile(0, "index.bdmv", "Movie/BDMV/index.bdmv", 4_096L),
            TorrentVideoFile(1, "00001.m2ts", "Movie/BDMV/STREAM/00001.m2ts", 30_000 * mb),
        )
        val bdmvOutcome = TorrentFileSelector.selectPlayableVideoOutcome(bdmvDisc, preferredFileIndex = 1)
        assertTrue(bdmvOutcome is TorrentPlayableSelectionOutcome.NoDirectVideo)
        assertTrue((bdmvOutcome as TorrentPlayableSelectionOutcome.NoDirectVideo).hasArchivesOrDiscStructure)
    }

    @Test
    fun selectPlayableVideoOutcome_ignoresPreferredIndexPointingToSampleOrArchive() {
        val files = listOf(
            TorrentVideoFile(0, "Movie.sample.mkv", "Release/Movie.sample.mkv", 40 * mb),
            TorrentVideoFile(1, "Extras.zip", "Release/Extras.zip", 500 * mb),
            TorrentVideoFile(2, "Movie.1080p.mkv", "Release/Movie.1080p.mkv", 2_200 * mb),
        )

        val fromSample = TorrentFileSelector.selectPlayableVideoOutcome(files, preferredFileIndex = 0)
        assertTrue(fromSample is TorrentPlayableSelectionOutcome.Selected)
        assertEquals(2, (fromSample as TorrentPlayableSelectionOutcome.Selected).file.index)

        val fromArchive = TorrentFileSelector.selectPlayableVideoOutcome(files, preferredFileIndex = 1)
        assertTrue(fromArchive is TorrentPlayableSelectionOutcome.Selected)
        assertEquals(2, (fromArchive as TorrentPlayableSelectionOutcome.Selected).file.index)
    }

    @Test
    fun piecePriorityPlanner_prioritizes8MbHeadAnd4MbTailOnStart_andUrgentPiecesOnSeek() {
        // 100 MB archivo con piezas de 1 MB -> piezas 0..99
        val startPlan = TorrentPiecePriorityPlanner.planForPlaybackPosition(
            firstPieceIndex = 0,
            lastPieceIndex = 99,
            pieceLengthBytes = 1024 * 1024,
            targetPieceIndex = 0,
            readAheadWindowBytes = 20L * 1024L * 1024L,
            includeInitialHeadAndTail = true,
        )
        // Cabecera: primeros 8 MB -> piezas 0..7
        assertEquals(0..7, startPlan.headPieces)
        // Cola: últimos 4 MB -> piezas 96..99
        assertEquals(96..99, startPlan.tailPieces)
        // Deadlines asignados tanto a cabecera como a cola
        assertEquals(0, startPlan.pieceDeadlinesMs[0])
        assertTrue(96 in startPlan.pieceDeadlinesMs)
        assertTrue(99 in startPlan.pieceDeadlinesMs)

        // Seek al minuto central (pieza 50)
        val seekPlan = TorrentPiecePriorityPlanner.planForPlaybackPosition(
            firstPieceIndex = 0,
            lastPieceIndex = 99,
            pieceLengthBytes = 1024 * 1024,
            targetPieceIndex = 50,
            readAheadWindowBytes = 20L * 1024L * 1024L,
            includeInitialHeadAndTail = false,
        )
        assertEquals(50..57, seekPlan.urgentPieces)
        assertEquals(50..69, seekPlan.windowPieces)
        assertEquals(0, seekPlan.pieceDeadlinesMs[50])
        assertEquals(TorrentPiecePriorityPlanner.DEADLINE_STEP_MS, seekPlan.pieceDeadlinesMs[51])
    }
}
