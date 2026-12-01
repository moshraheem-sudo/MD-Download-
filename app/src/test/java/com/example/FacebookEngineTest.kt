package com.example

import com.example.engine.downloader.MediaMuxerHelper
import com.example.engine.extractor.facebook.FacebookContentKind
import com.example.engine.extractor.facebook.FacebookDashAndMetadataParser
import com.example.engine.extractor.facebook.FacebookDashTrack
import com.example.engine.extractor.facebook.FacebookErrorType
import com.example.engine.extractor.facebook.FacebookMediaExtractionEngine
import com.example.engine.extractor.facebook.FacebookUrlResolver
import com.example.util.FeatureFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FacebookEngineTest {

    @Test
    fun testFacebookUrlRecognitionAndIdSeparation() {
        assertTrue(FacebookUrlResolver.isFacebookUrl("https://www.facebook.com/watch/?v=10153231379946729"))
        assertTrue(FacebookUrlResolver.isFacebookUrl("https://fb.watch/abcXYZ123/"))
        assertTrue(FacebookUrlResolver.isFacebookUrl("https://www.facebook.com/share/r/1A2b3C4d5E/"))
        assertTrue(FacebookUrlResolver.isFacebookUrl("https://m.facebook.com/reel/9876543210123456"))
        assertFalse(FacebookUrlResolver.isFacebookUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))

        // Full 17-digit numeric ID preserved without truncation
        val watchInfo = FacebookUrlResolver.parseUrlInfo("https://www.facebook.com/watch/?v=10153231379946729")
        assertEquals("10153231379946729", watchInfo.videoId)
        assertEquals("", watchInfo.shareToken)
        assertEquals(FacebookContentKind.WATCH, watchInfo.kind)

        // Share link token is NOT confused with numeric videoId
        val shareReelInfo = FacebookUrlResolver.parseUrlInfo("https://www.facebook.com/share/r/1A2b3C4d5E/")
        assertEquals("", shareReelInfo.videoId)
        assertEquals("1A2b3C4d5E", shareReelInfo.shareToken)
        assertEquals(FacebookContentKind.SHARE_R, shareReelInfo.kind)

        // fb.watch short token is NOT confused with numeric videoId
        val fbWatchInfo = FacebookUrlResolver.parseUrlInfo("https://fb.watch/sH0rTc0dE/")
        assertEquals("", fbWatchInfo.videoId)
        assertEquals("sH0rTc0dE", fbWatchInfo.shareToken)
        assertEquals(FacebookContentKind.FB_WATCH, fbWatchInfo.kind)

        // Unwrap login?next=...
        val unwrapped = FacebookUrlResolver.unwrapWrapperUrl(
            "https://www.facebook.com/login/?next=https%3A%2F%2Fwww.facebook.com%2Freel%2F123456789012345"
        )
        assertEquals("https://www.facebook.com/reel/123456789012345", unwrapped)
    }

    @Test
    fun testDashManifestAndJsonLdParsing() {
        val sampleHtml = """
            <html>
            <head>
                <meta property="og:title" content="Sample Tech Demo | Facebook" />
                <meta property="og:image" content="https://scontent.xx.fbcdn.net/thumb.jpg" />
                <script type="application/ld+json">
                {
                    "name": "Sample Tech Demo",
                    "duration": "PT2M15S",
                    "author": { "name": "IRQ Tech Page", "identifier": "100012345678901" }
                }
                </script>
            </head>
            <body>
                <script>
                    var data = {
                        "video_id": "9988776655443322",
                        "browser_native_hd_url": "https:\/\/video.xx.fbcdn.net\/hd.mp4?oe=7FFFFFFF",
                        "browser_native_sd_url": "https:\/\/video.xx.fbcdn.net\/sd.mp4?oe=7FFFFFFF",
                        "dash_manifest": "<MPD><Period><AdaptationSet mimeType=\"video/mp4\"><Representation width=\"3840\" height=\"2160\" bandwidth=\"8000000\" codecs=\"avc1\"><BaseURL>https://video.xx.fbcdn.net/4k.mp4</BaseURL></Representation><Representation width=\"1920\" height=\"1080\" bandwidth=\"4000000\" codecs=\"avc1\"><BaseURL>https://video.xx.fbcdn.net/1080p.mp4</BaseURL></Representation></AdaptationSet><AdaptationSet mimeType=\"audio/mp4\"><Representation bandwidth=\"128000\" codecs=\"mp4a.40.2\"><BaseURL>https://video.xx.fbcdn.net/audio.m4a</BaseURL></Representation></AdaptationSet></Period></MPD>"
                    };
                </script>
            </body>
            </html>
        """.trimIndent()

        val parsed = FacebookDashAndMetadataParser.parseHtml(sampleHtml)
        assertEquals("Sample Tech Demo", parsed.title)
        assertEquals("IRQ Tech Page", parsed.publisherName)
        assertEquals("100012345678901", parsed.publisherId)
        assertEquals(135L, parsed.durationSeconds)
        assertEquals("9988776655443322", parsed.extractedVideoId)
        assertTrue(parsed.hdUrls.any { it.contains("hd.mp4") })
        assertTrue(parsed.sdUrls.any { it.contains("sd.mp4") })
        assertEquals(2, parsed.dashVideoTracks.size)
        assertEquals(2160, parsed.dashVideoTracks[0].height)
        assertEquals(1080, parsed.dashVideoTracks[1].height)
        assertEquals(1, parsed.dashAudioTracks.size)
        assertTrue(parsed.dashAudioTracks[0].url.contains("audio.m4a"))
    }

    @Test
    fun testArabicHexEntityDecodingAndWebpageStreamRejection() {
        val decoded = FacebookDashAndMetadataParser.decodeHtmlEntities("&#x627;&#x644;&#x634;&#x627;&#x634;&#x629;")
        assertEquals("الشاشة", decoded)

        val htmlWithFakeOgVideo = """
            <html>
            <head>
                <meta property="og:title" content="&#x627;&#x644;&#x634;&#x627;&#x634;&#x629; | Facebook" />
                <meta property="og:video" content="https://www.facebook.com/plugins/video.php?href=123" />
            </head>
            <body></body>
            </html>
        """.trimIndent()
        val parsed = FacebookDashAndMetadataParser.parseHtml(htmlWithFakeOgVideo)
        assertEquals("الشاشة", parsed.title)
        assertTrue("Webpage URL in og:video must be rejected", parsed.sdUrls.isEmpty() && parsed.hdUrls.isEmpty())
    }

    @Test
    fun testErrorClassificationAccuracy() {
        assertEquals(
            FacebookErrorType.RATE_LIMITED,
            FacebookDashAndMetadataParser.classifyFailure(429, "", "https://www.facebook.com/watch/?v=1")
        )
        assertEquals(
            FacebookErrorType.CONTENT_UNAVAILABLE,
            FacebookDashAndMetadataParser.classifyFailure(404, "", "https://www.facebook.com/watch/?v=1")
        )
        assertEquals(
            FacebookErrorType.LOGIN_REQUIRED_OR_PRIVATE,
            FacebookDashAndMetadataParser.classifyFailure(
                200,
                "<form id=\"login_form\">Log in to continue</form>",
                "https://www.facebook.com/login.php"
            )
        )
        assertEquals(
            FacebookErrorType.NO_PUBLIC_MEDIA_FOUND,
            FacebookDashAndMetadataParser.classifyFailure(
                200,
                "<html><body><div>Normal public text post</div></body></html>",
                "https://www.facebook.com/page/posts/123"
            )
        )
    }

    @Test
    fun testFbCdnExpirationAndFileVerification() {
        // Past timestamp (oe=1000 -> 1970)
        assertTrue(FacebookMediaExtractionEngine.isFbCdnUrlExpired("https://video.fbcdn.net/v/test.mp4?oe=000003E8"))
        // Far future timestamp (oe=7FFFFFFF -> 2038)
        assertFalse(FacebookMediaExtractionEngine.isFbCdnUrlExpired("https://video.fbcdn.net/v/test.mp4?oe=7FFFFFFF"))

        // FeatureFlag toggle
        FeatureFlags.setFacebookEngineEnabled(null, false)
        assertFalse(FeatureFlags.isFacebookEngineEnabled(null))
        FeatureFlags.setFacebookEngineEnabled(null, true)
        assertTrue(FeatureFlags.isFacebookEngineEnabled(null))

        // Verify HTML error file is rejected by MediaMuxerHelper
        val htmlFile = File.createTempFile("bad_media", ".mp4")
        htmlFile.writeText("<!DOCTYPE html><html><body>Error 403</body></html>".repeat(40))
        assertFalse(MediaMuxerHelper.verifyMediaFilePlayable(htmlFile, false))
        htmlFile.delete()

        // Verify valid MP4 ftyp header is accepted
        val mp4File = File.createTempFile("good_media", ".mp4")
        val bytes = ByteArray(2048)
        bytes[4] = 'f'.code.toByte()
        bytes[5] = 't'.code.toByte()
        bytes[6] = 'y'.code.toByte()
        bytes[7] = 'p'.code.toByte()
        mp4File.writeBytes(bytes)
        assertTrue(MediaMuxerHelper.hasValidContainerSignature(bytes, bytes.size))
        assertTrue(MediaMuxerHelper.verifyMediaFilePlayable(mp4File, false))
        mp4File.delete()

        // Verify valid JPEG image header is accepted and HTML is rejected
        val jpgFile = File.createTempFile("good_photo", ".jpg")
        val jpgBytes = ByteArray(1024)
        jpgBytes[0] = 0xFF.toByte()
        jpgBytes[1] = 0xD8.toByte()
        jpgBytes[2] = 0xFF.toByte()
        jpgFile.writeBytes(jpgBytes)
        assertTrue(MediaMuxerHelper.verifyMediaFilePlayable(jpgFile, isAudio = false, isImage = true))
        jpgFile.delete()
    }

    @Test
    fun testLiveFacebookPhotoSharePost() = kotlinx.coroutines.runBlocking {
        val result = com.example.engine.extractor.MediaExtractor.extract("https://www.facebook.com/share/p/1HfSmQPGYF/")
        assertTrue("Expected Facebook photo share extraction success, got: ${result.exceptionOrNull()?.message}", result.isSuccess)
        val meta = result.getOrNull()!!
        val photo = meta.formats.firstOrNull { it.mediaType == com.example.data.model.MediaType.IMAGE }
        assertNotNull("Expected IMAGE format for Facebook photo post", photo)
        assertTrue("Photo URL must be fbcdn/scontent", photo!!.streamUrl.contains("fbcdn.net", true) || photo.streamUrl.contains("scontent", true))
    }
}
