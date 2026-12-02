package com.dagai.ytdownloader

import com.dagai.ytdownloader.model.AudioQuality
import com.dagai.ytdownloader.model.MediaFormat
import com.dagai.ytdownloader.model.VideoQuality
import com.dagai.ytdownloader.model.YouTubeUrlParser
import com.dagai.ytdownloader.model.YtDlpOptionsBuilder
import com.dagai.ytdownloader.model.YtDlpVersionUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DownloadModelsTest {

    @Test
    fun extractsYouTubeUrlFromShareText() {
        val shared = "Посмотри классное видео https://youtu.be/Xhqv3ggdRqc?si=12345!"
        val extracted = YouTubeUrlParser.extractValidYouTubeUrl(shared)
        assertEquals("https://youtu.be/Xhqv3ggdRqc?si=12345", extracted)

        assertEquals(
            "https://www.youtube.com/watch?v=Xhqv3ggdRqc",
            YouTubeUrlParser.extractValidYouTubeUrl("https://www.youtube.com/watch?v=Xhqv3ggdRqc")
        )
        assertEquals(
            "https://music.youtube.com/watch?v=abc",
            YouTubeUrlParser.extractValidYouTubeUrl("https://music.youtube.com/watch?v=abc")
        )
        assertNull(YouTubeUrlParser.extractValidYouTubeUrl("https://vimeo.com/12345"))
        assertNull(YouTubeUrlParser.extractValidYouTubeUrl("not a link"))
    }

    @Test
    fun buildsMp3OptionsCorrectly() {
        val opts = YtDlpOptionsBuilder.buildOptions(
            format = MediaFormat.MP3,
            videoQuality = VideoQuality.BEST,
            audioQuality = AudioQuality.K320,
            outputTemplatePath = "/tmp/%(title)s.%(ext)s"
        )

        assertTrue(opts.contains("-x" to null))
        assertTrue(opts.contains("--audio-format" to "mp3"))
        assertTrue(opts.contains("--audio-quality" to "320K"))
        assertTrue(opts.contains("--embed-metadata" to null))
        assertTrue(opts.contains("-o" to "/tmp/%(title)s.%(ext)s"))
    }

    @Test
    fun buildsMp4OptionsWithResolutionCap() {
        val opts = YtDlpOptionsBuilder.buildOptions(
            format = MediaFormat.MP4,
            videoQuality = VideoQuality.P1080,
            audioQuality = AudioQuality.BEST,
            outputTemplatePath = "/tmp/%(title)s.%(ext)s"
        )

        assertTrue(opts.contains("--merge-output-format" to "mp4"))
        val formatSelector = opts.first { it.first == "-f" }.second.orEmpty()
        assertTrue(formatSelector.contains("height<=1080"))
    }

    @Test
    fun detectsOutdatedYtDlpVersions() {
        val today = LocalDate.of(2026, 12, 2)
        assertTrue(YtDlpVersionUtils.isVersionOutdated("2025.11.12", today))
        assertTrue(YtDlpVersionUtils.isVersionOutdated(null, today))
        assertTrue(YtDlpVersionUtils.isVersionOutdated("invalid", today))
        assertFalse(YtDlpVersionUtils.isVersionOutdated("2026.11.23", today))
        assertFalse(YtDlpVersionUtils.isVersionOutdated("2026.11.23.1", today))
    }
}
