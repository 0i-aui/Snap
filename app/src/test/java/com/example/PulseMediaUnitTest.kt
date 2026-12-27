package com.example

import com.example.core.util.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PulseMediaUnitTest {

    @Test
    fun urlValidation_acceptsHttpsAndHttpOnly() {
        assertTrue(Formatters.isValidMediaUrl("https://archive.org/download/sample/video.mp4"))
        assertTrue(Formatters.isValidMediaUrl("http://example.com/audio.mp3"))
        assertFalse(Formatters.isValidMediaUrl("file:///etc/passwd"))
        assertFalse(Formatters.isValidMediaUrl("javascript:alert(1)"))
        assertFalse(Formatters.isValidMediaUrl("not a url"))
        assertFalse(Formatters.isValidMediaUrl(""))
    }

    @Test
    fun sanitizeFileName_blocksPathTraversal() {
        val result = Formatters.sanitizeFileName("../../evil/video:name?.mp4", "mp4")
        assertFalse(result.contains(".."))
        assertFalse(result.contains("/"))
        assertFalse(result.contains(":"))
        assertTrue(result.endsWith(".mp4"))
    }

    @Test
    fun extractFirstUrl_findsEmbeddedLink() {
        val found = Formatters.extractFirstUrl("Check this out: https://archive.org/details/nasa_sample!")
        assertEquals("https://archive.org/details/nasa_sample!", found)
        assertNull(Formatters.extractFirstUrl("just plain text"))
    }

    @Test
    fun formatters_renderExpectedUnits() {
        assertEquals("0 B", Formatters.formatBytes(0))
        assertEquals("512 B", Formatters.formatBytes(512))
        assertEquals("1.0 KB", Formatters.formatBytes(1024))
        assertEquals("1.5 MB", Formatters.formatBytes(1536 * 1024))
        assertEquals("1:05", Formatters.formatDurationSec(65))
        assertEquals("1:01:02", Formatters.formatDurationSec(3662))
        assertEquals("2m 05s", Formatters.formatEta(125))
    }

    @Test
    fun parseSubtitles_parsesSrtBlocks() {
        val srt = """
            1
            00:00:01,000 --> 00:00:04,500
            Hello PulseMedia

            2
            00:00:05,000 --> 00:00:08,000
            Second line
        """.trimIndent()
        val cues = Formatters.parseSubtitles(srt)
        assertEquals(2, cues.size)
        assertEquals(1000L, cues[0].startMs)
        assertEquals(4500L, cues[0].endMs)
        assertEquals("Hello PulseMedia", cues[0].text)
    }
}
