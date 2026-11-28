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
    }
}
