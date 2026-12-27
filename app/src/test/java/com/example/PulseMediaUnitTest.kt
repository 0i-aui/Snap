package com.example

import com.example.core.util.Formatters
import com.example.data.provider.PlatformDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PulseMediaUnitTest {

    @Test
    fun urlValidation_acceptsHttpsAndHttpPublicHostsOnly() {
        assertTrue(Formatters.isValidMediaUrl("https://archive.org/download/sample/video.mp4"))
        assertTrue(Formatters.isValidMediaUrl("http://example.com/audio.mp3"))
        assertFalse(Formatters.isValidMediaUrl("file:///etc/passwd"))
        assertFalse(Formatters.isValidMediaUrl("javascript:alert(1)"))
        assertFalse(Formatters.isValidMediaUrl("not a url"))
        assertFalse(Formatters.isValidMediaUrl(""))
    }

    @Test
    fun urlValidation_blocksLocalAndPrivateHosts() {
        assertFalse(Formatters.isValidMediaUrl("http://localhost:8080/video.mp4"))
        assertFalse(Formatters.isValidMediaUrl("https://127.0.0.1/secret"))
        assertFalse(Formatters.isValidMediaUrl("http://10.0.0.1/internal"))
        assertFalse(Formatters.isValidMediaUrl("http://169.254.169.254/latest/meta-data/"))
        assertFalse(Formatters.isValidMediaUrl("http://192.168.1.1/admin"))
        assertFalse(Formatters.isValidMediaUrl("http://service.local/stream"))
        assertFalse(Formatters.isValidMediaUrl("https://[::1]/test"))
    }

    @Test
    fun isHttpsUrl_acceptsOnlyHttps() {
        assertTrue(Formatters.isHttpsUrl("https://archive.org/details/nasa"))
        assertFalse(Formatters.isHttpsUrl("http://archive.org/details/nasa"))
        assertFalse(Formatters.isHttpsUrl("ftp://archive.org/file"))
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
    fun extractFirstUrl_findsAndTrimsEmbeddedLink() {
        val found = Formatters.extractFirstUrl("Check this out: https://archive.org/details/nasa_sample!")
        assertEquals("https://archive.org/details/nasa_sample", found)
        val arabic = Formatters.extractFirstUrl("شاهد هذا الفيديو https://www.tiktok.com/@user/video/123، رائع")
        assertEquals("https://www.tiktok.com/@user/video/123", arabic)
        assertNull(Formatters.extractFirstUrl("just plain text"))
    }

    @Test
    fun imageHelpers_detectExtensionsAndMimeTypes() {
        assertTrue(Formatters.isImageExtension("jpg"))
        assertTrue(Formatters.isImageExtension("WEBP"))
        assertTrue(Formatters.isImageExtension("png"))
        assertFalse(Formatters.isImageExtension("mp4"))
        assertEquals("image/jpeg", Formatters.guessMimeFromExtension("jpg"))
        assertEquals("image/webp", Formatters.guessMimeFromExtension("webp"))
    }

    @Test
    fun platformDetector_identifiesMajorPlatforms() {
        assertEquals("tiktok", PlatformDetector.detect("https://vm.tiktok.com/ZMabc123/").id)
        assertEquals("youtube", PlatformDetector.detect("https://youtu.be/dQw4w9WgXcQ").id)
        assertEquals("internet_archive", PlatformDetector.detect("https://archive.org/details/nasa").id)
        assertEquals("instagram", PlatformDetector.detect("https://www.instagram.com/reel/abc/").id)
        assertEquals("direct", PlatformDetector.detect("https://cdn.example.com/clip.mp4").id)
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
