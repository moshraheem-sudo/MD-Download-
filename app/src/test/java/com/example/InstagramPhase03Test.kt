package com.example

import com.example.data.model.ExtractionStatus
import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaIntentType
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.extractor.instagram.InstagramUnifiedMediaEngine
import com.example.engine.extractor.multi.ExtractionResultValidator
import com.example.engine.extractor.multi.MediaIntentClassifier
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
class InstagramPhase03Test {

    @Test
    fun regression_instagramReelCoverOnlyIsNeverSuccessVideo() {
        val reelUrl = "https://www.instagram.com/reel/Df83SljuefB/"
        val coverOnlyHtml = """
            <html><head>
            <meta property="og:title" content="Sample Reel" />
            <meta property="og:image" content="https://scontent.cdninstagram.com/v/cover_123.jpg" />
            </head><body></body></html>
        """.trimIndent()

        val formatsOut = mutableListOf<MediaFormatOption>()
        val satisfied = InstagramUnifiedMediaEngine.parseEmbedHtmlForTest(
            html = coverOnlyHtml,
            formatsOut = formatsOut,
            expectedIntent = MediaIntentType.VIDEO
        )
        // Critical: parseEmbedHtml MUST return false when a Reel only yields a cover image
        assertFalse(satisfied)

        val rawMeta = MediaMetadata(
            url = reelUrl,
            title = "Sample Reel",
            author = "Instagram",
            durationSeconds = 0L,
            thumbnailUrl = "https://scontent.cdninstagram.com/v/cover_123.jpg",
            formats = formatsOut
        )
        val validated = ExtractionResultValidator.validate(rawMeta, MediaIntentType.VIDEO, reelUrl)
        assertEquals(ExtractionStatus.VIDEO_NOT_RESOLVED, validated.extractionStatus)
        assertFalse(ExtractionResultValidator.isCompleteSuccess(validated))
        assertTrue(validated.formats.isEmpty())
        assertNotNull(validated.coverFormat)
        assertTrue(validated.coverFormat?.isCoverOnly == true)
    }

    @Test
    fun instagramReelWithVideoVersionsAndDashManifestResolvesVideoAndAudio() {
        val reelUrl = "https://www.instagram.com/reel/Df83SljuefB/"
        val htmlWithVideoVersions = """
            <html><head>
            <meta property="og:title" content="Real Reel Video" />
            <meta property="og:image" content="https://scontent.cdninstagram.com/v/cover_real.jpg" />
            </head><body>
            <script>
            {"is_video":true,"video_versions":[{"width":1080,"height":1920,"url":"https://scontent.cdninstagram.com/v/reel_1080p.mp4"}]}
            </script></body></html>
        """.trimIndent()

        val formatsOut = mutableListOf<MediaFormatOption>()
        val satisfied = InstagramUnifiedMediaEngine.parseEmbedHtmlForTest(
            html = htmlWithVideoVersions,
            formatsOut = formatsOut,
            expectedIntent = MediaIntentType.VIDEO
        )
        assertTrue(satisfied)

        val rawMeta = MediaMetadata(
            url = reelUrl,
            title = "Real Reel Video",
            author = "Instagram",
            durationSeconds = 20L,
            thumbnailUrl = "https://scontent.cdninstagram.com/v/cover_real.jpg",
            formats = formatsOut
        )
        val validated = ExtractionResultValidator.validate(rawMeta, MediaIntentType.VIDEO, reelUrl)
        assertEquals(ExtractionStatus.SUCCESS, validated.extractionStatus)
        assertTrue(validated.formats.any { it.mediaType == MediaType.VIDEO && it.streamUrl.contains("reel_1080p.mp4") })
        assertTrue(validated.formats.any { it.mediaType == MediaType.AUDIO })
        assertNotNull(validated.coverFormat)
    }

    @Test
    fun mediaIntentClassifierHandlesReelsCarouselPlaylistAndShortLinks() {
        assertEquals(MediaIntentType.VIDEO, MediaIntentClassifier.classify("https://www.instagram.com/reel/Df83SljuefB/"))
        assertEquals(MediaIntentType.VIDEO, MediaIntentClassifier.classify("https://www.instagram.com/share/reel/abc123/"))
        assertEquals(MediaIntentType.CAROUSEL, MediaIntentClassifier.classify("https://www.instagram.com/p/C9xyz/"))
        assertEquals(MediaIntentType.VIDEO, MediaIntentClassifier.classify("https://vt.tiktok.com/ZSsCnepfo/"))
        assertEquals(MediaIntentType.GALLERY, MediaIntentClassifier.classify("https://www.tiktok.com/@user/photo/123"))
        assertEquals(MediaIntentType.PLAYLIST, MediaIntentClassifier.classify("https://www.youtube.com/watch?v=123&list=PL999"))
        assertEquals(MediaIntentType.AUDIO, MediaIntentClassifier.classify("https://soundcloud.com/artist/track"))
        assertEquals(MediaIntentType.IMAGE, MediaIntentClassifier.classify("https://www.pinterest.com/pin/123456/"))
    }
}
