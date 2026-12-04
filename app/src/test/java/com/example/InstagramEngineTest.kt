package com.example

import com.example.data.model.MediaType
import com.example.engine.extractor.MediaExtractor
import com.example.engine.extractor.instagram.InstagramUnifiedMediaEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InstagramEngineTest {

    @Test
    fun testInstagramUrlAndSecurityValidation() {
        assertTrue(InstagramUnifiedMediaEngine.isInstagramUrl("https://www.instagram.com/reel/DOvzTywjPGN/"))
        assertTrue(InstagramUnifiedMediaEngine.isInstagramUrl("https://instagr.am/p/ABC123xyz/"))

        assertEquals("DOvzTywjPGN", InstagramUnifiedMediaEngine.extractShortcode("https://www.instagram.com/reel/DOvzTywjPGN/"))
        assertEquals("ABC123xyz", InstagramUnifiedMediaEngine.extractShortcode("https://www.instagram.com/share/reel/ABC123xyz/"))
        assertEquals("XYZ987", InstagramUnifiedMediaEngine.extractShortcode("https://www.instagram.com/p/XYZ987/"))

        // Reject untrusted / dead proxies & HTML page URLs
        assertFalse(InstagramUnifiedMediaEngine.isValidMediaCdnUrl("https://lto2.affadaffa.com/api/progress?id=1"))
        assertFalse(InstagramUnifiedMediaEngine.isValidMediaCdnUrl("https://loader.to/ajax/download.php?format=mp3"))
        assertFalse(InstagramUnifiedMediaEngine.isValidMediaCdnUrl("https://www.instagram.com/reel/DOvzTywjPGN/"))

        // Accept valid CDN URLs
        assertTrue(InstagramUnifiedMediaEngine.isValidMediaCdnUrl("https://scontent.cdninstagram.com/v/t50/video.mp4"))
        assertTrue(InstagramUnifiedMediaEngine.isValidMediaCdnUrl("https://scontent-iad3-1.fbcdn.net/v/photo.jpg"))
    }

    @Test
    fun imageCandidateSelectionPrefersOriginalAspectAndHighestMatchingResolution() {
        val candidates = JSONArray(
            """
            [
              {"url":"https://scontent.cdninstagram.com/square.jpg","width":1080,"height":1080},
              {"url":"https://scontent.cdninstagram.com/full.jpg","width":960,"height":1200},
              {"url":"https://scontent.cdninstagram.com/small.jpg","width":640,"height":800}
            ]
            """.trimIndent()
        )

        assertEquals(
            "https://scontent.cdninstagram.com/full.jpg",
            InstagramUnifiedMediaEngine.selectBestImageCandidateUrl(
                candidates = candidates,
                originalWidth = 1200,
                originalHeight = 1500
            )
        )
    }

    @Test
    fun testLiveInstagramExtractionHasNoUntrustedProxies() = runBlocking {
        // Verify embed parser handles double-escaped ServerJS JSON
        val escapedSample = """<script>var x = "{\"video_url\":\"https:\\\/\\\/instagram.fbsr7-2.fna.fbcdn.net\\\/o1\\\/v\\\/test.mp4?oe=6B10\",\"display_url\":\"https:\\\/\\\/scontent.cdninstagram.com\\\/v\\\/thumb.jpg\"}";</script>"""
        val tmpFormats = mutableListOf<com.example.data.model.MediaFormatOption>()
        assertTrue(InstagramUnifiedMediaEngine.parseEmbedHtmlForTest(escapedSample, tmpFormats))
        assertTrue(tmpFormats.any { it.mediaType == MediaType.VIDEO && it.streamUrl.startsWith("https://instagram.fbsr7-2") })

        val result = MediaExtractor.extract("https://www.instagram.com/reel/DOvzTywjPGN/")
        assertTrue("Expected success but got: ${result.exceptionOrNull()?.message}", result.isSuccess)
        val meta = result.getOrNull()
        assertNotNull(meta)
        assertTrue(meta!!.formats.isNotEmpty())
        assertTrue(meta.formats.any { it.mediaType == MediaType.VIDEO })
        assertTrue(meta.formats.none { it.streamUrl.contains("loader.to", true) })
        assertTrue(meta.formats.none { it.streamUrl.contains("affadaffa.com", true) })
    }

    @Test
    fun testLiveInstagramPhotoPostDgNXdkNCEkA() = runBlocking {
        val result = MediaExtractor.extract("https://www.instagram.com/p/DgNXdkNCEkA/?lqvp=MTlndW84OTF5OXljcg==")
        assertTrue("Expected photo post extraction success, got: ${result.exceptionOrNull()?.message}", result.isSuccess)
        val meta = result.getOrNull()!!
        val photo = meta.formats.firstOrNull { it.mediaType == MediaType.IMAGE }
        assertNotNull("Expected IMAGE format for photo post", photo)
        assertTrue("Photo URL must be valid CDN URL", InstagramUnifiedMediaEngine.isValidMediaCdnUrl(photo!!.streamUrl))
        assertFalse("Photo URL must not contain &amp;", photo.streamUrl.contains("&amp;"))
    }
}
