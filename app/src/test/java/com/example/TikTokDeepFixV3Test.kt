package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.MediaIntentType
import com.example.data.model.MediaType
import com.example.engine.extractor.MediaExtractor
import com.example.engine.extractor.multi.BrowserMediaCandidate
import com.example.engine.extractor.multi.BrowserMediaSnifferStore
import com.example.engine.extractor.multi.ClassifiedExtractionException
import com.example.engine.extractor.multi.ExtractionErrorClassifier
import com.example.engine.extractor.multi.ExtractionErrorCode
import com.example.engine.extractor.multi.MediaValidationEngine
import com.example.engine.extractor.tiktok.TikTokDiagnosticsReport
import com.example.engine.extractor.tiktok.TikTokDiagnosticsStore
import com.example.engine.extractor.tiktok.TikTokMultiStrategyExtractor
import com.example.engine.extractor.tiktok.TikTokSmartUrlResolver
import com.example.ui.browser.BrowserWebViewEngine
import com.example.util.BrowserSessionManager
import kotlinx.coroutines.runBlocking
import org.junit.After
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
@Config(sdk = [34])
class TikTokDeepFixV3Test {

    @After
    fun cleanup() {
        BrowserMediaSnifferStore.clearAll()
    }

    @Test
    fun testFailureClassifierCoversAll12StatesWithoutMislabeling() {
        assertEquals(
            ExtractionErrorCode.AUTHENTICATION_REQUIRED,
            ExtractionErrorClassifier.classify("https://www.tiktok.com/@u/video/1", platform = "TikTok", httpStatus = 401).errorCode
        )
        assertEquals(
            ExtractionErrorCode.SESSION_EXPIRED,
            ExtractionErrorClassifier.classify("https://www.tiktok.com/@u/video/1", platform = "TikTok", httpStatus = 401, isSessionExpired = true).errorCode
        )
        assertEquals(
            ExtractionErrorCode.ACCESS_DENIED,
            ExtractionErrorClassifier.classify("https://www.tiktok.com/@u/video/1", platform = "TikTok", httpStatus = 403, isLoggedIn = true).errorCode
        )
        assertEquals(
            ExtractionErrorCode.PRIVATE_CONTENT,
            ExtractionErrorClassifier.classify("https://www.tiktok.com/@u/video/1", platform = "TikTok", rawSignals = listOf("Account is private")).errorCode
        )
        assertEquals(
            ExtractionErrorCode.CONTENT_UNAVAILABLE,
            ExtractionErrorClassifier.classify("https://www.tiktok.com/@u/video/1", platform = "TikTok", httpStatus = 404).errorCode
        )
        assertEquals(
            ExtractionErrorCode.REGION_RESTRICTED,
            ExtractionErrorClassifier.classify("https://www.tiktok.com/@u/video/1", platform = "TikTok", rawSignals = listOf("Not available in your country")).errorCode
        )
        assertEquals(
            ExtractionErrorCode.DRM_PROTECTED,
            ExtractionErrorClassifier.classify("https://www.tiktok.com/@u/video/1", platform = "TikTok", drmDetected = true).errorCode
        )
        assertEquals(
            ExtractionErrorCode.EXPIRED_MEDIA_URL,
            ExtractionErrorClassifier.classify("https://www.tiktok.com/@u/video/1", platform = "TikTok", rawSignals = listOf("URL signature expired")).errorCode
        )
        assertEquals(
            ExtractionErrorCode.INVALID_MEDIA_URL,
            ExtractionErrorClassifier.classify("bad-url", platform = "TikTok", rawSignals = listOf("invalid url")).errorCode
        )
        assertEquals(
            ExtractionErrorCode.NETWORK_ERROR,
            ExtractionErrorClassifier.classify("https://www.tiktok.com/@u/video/1", platform = "TikTok", rawSignals = listOf("SocketTimeoutException")).errorCode
        )
        assertEquals(
            ExtractionErrorCode.NO_MEDIA_FOUND,
            ExtractionErrorClassifier.classify("https://www.tiktok.com/@u/video/1", platform = "TikTok", rawSignals = listOf("no_media")).errorCode
        )
        val generic = ExtractionErrorClassifier.classify(
            "https://www.tiktok.com/@u/video/1",
            platform = "TikTok",
            rawSignals = listOf("WAF/JS challenge (16 bytes)"),
            wafChallenge = true
        )
        assertEquals(ExtractionErrorCode.EXTRACTOR_FAILED, generic.errorCode)
        assertFalse(generic.loginRequired)
    }

    @Test
    fun testBrowserSessionIsolationExpirationAndLogout() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        BrowserSessionManager.clearAllSessions(ctx)

        BrowserSessionManager.savePlatformLoginSession(ctx, "https://www.tiktok.com", "tiktok_user", "sid_tt=secret123")
        assertFalse(BrowserSessionManager.isDomainLoggedIn("https://www.tiktok.com"))
        assertFalse(BrowserSessionManager.isDomainLoggedIn("https://www.instagram.com"))
        assertFalse(BrowserSessionManager.isDomainSessionExpired("https://www.tiktok.com"))

        BrowserSessionManager.markDomainSessionExpired(ctx, "https://www.tiktok.com")
        assertTrue(BrowserSessionManager.isDomainSessionExpired("https://www.tiktok.com"))
        assertFalse(BrowserSessionManager.isDomainLoggedIn("https://www.tiktok.com"))

        BrowserSessionManager.logoutPlatformSession(ctx, "https://www.tiktok.com")
        assertFalse(BrowserSessionManager.isDomainSessionExpired("https://www.tiktok.com"))
        assertFalse(BrowserSessionManager.isDomainLoggedIn("https://www.tiktok.com"))
    }

    @Test
    fun testBrowserMediaDetectionFormatsAdFilteringAndTikTokBridge() = runBlocking {
        val pageUrl = "https://www.tiktok.com/@tiktok/video/7687903441758375188"
        // Ads & trackers must be rejected
        assertNull(
            BrowserWebViewEngine.classifyNetworkRequest(
                "https://doubleclick.net/ads/video.mp4",
                "video/mp4",
                pageUrl,
                "Test"
            )
        )
        // Valid formats must be detected
        val mp4 = BrowserWebViewEngine.classifyNetworkRequest("https://v16.tiktokcdn.com/video.mp4", "video/mp4", pageUrl, "TT Video")
        val hls = BrowserWebViewEngine.classifyNetworkRequest("https://cdn.example.com/stream/master.m3u8", "", pageUrl, "TT Stream")
        val dash = BrowserWebViewEngine.classifyNetworkRequest("https://cdn.example.com/stream/manifest.mpd", "", pageUrl, "TT Dash")
        val audio = BrowserWebViewEngine.classifyNetworkRequest("https://cdn.example.com/audio/track.m4a", "", pageUrl, "TT Audio")
        assertNotNull(mp4)
        assertNotNull(hls)
        assertNotNull(dash)
        assertNotNull(audio)
        assertTrue(hls!!.isManifest)
        assertTrue(dash!!.isManifest)
        assertEquals(MediaType.AUDIO, audio!!.mediaType)

        // When browser captures valid stream, TikTokMultiStrategyExtractor uses it seamlessly
        val token = BrowserMediaSnifferStore.beginPage(pageUrl)
        BrowserMediaSnifferStore.recordCandidate(mp4!!.copy(verified = true, navigationId = token))
        val res = MediaExtractor.extract(pageUrl)
        assertTrue(res.isSuccess)
        val meta = res.getOrThrow()
        assertEquals("https://v16.tiktokcdn.com/video.mp4", meta.formats.first().streamUrl)
        assertEquals("OK", TikTokDiagnosticsStore.lastReport?.finalErrorCode)
    }

    @Test
    fun testTikTokUrlResolverMobileHtmlAndPhotoMode() {
        val idFromMobile = TikTokSmartUrlResolver.extractMediaId("https://m.tiktok.com/v/7687903441758375188.html?_t=123")
        assertEquals("7687903441758375188", idFromMobile)

        val photoResolved = TikTokSmartUrlResolver.resolve("https://www.tiktok.com/@creator/photo/7711223344556677889")
        assertNotNull(photoResolved)
        assertEquals(MediaIntentType.GALLERY, photoResolved!!.expectedMediaType)
        assertEquals("7711223344556677889", photoResolved.mediaId)
    }

    @Test
    fun testZSsVGMAdUNeverFallsThroughToGenericOrPassesHtmlAsVideo() = runBlocking {
        val url = "https://vt.tiktok.com/ZSsVGMAdU/"
        val res = MediaExtractor.extract(url)
        if (res.isSuccess) {
            val meta = res.getOrThrow()
            assertTrue(meta.formats.isNotEmpty())
            assertFalse(MediaValidationEngine.isWebpageShareUrl(meta.formats.first().streamUrl, url))
        } else {
            val err = res.exceptionOrNull()
            assertTrue("Expected ClassifiedExtractionException, got $err", err is ClassifiedExtractionException)
            val report = TikTokDiagnosticsStore.lastReport
            assertNotNull(report)
            assertEquals("7687903441758375188", report!!.mediaId)
            val formatted = report.toFormattedReport()
            assertTrue(formatted.contains("yt-dlp Init Status:"))
            assertTrue(formatted.contains("Browser Extraction Attempted:"))
        }
    }

    @Test
    fun testDiagnosticsReportRedactsSensitiveTokens() {
        val report = TikTokDiagnosticsReport(
            sourceUrl = "https://vt.tiktok.com/ZSsVGMAdU/?token=secret_123",
            canonicalUrl = "https://www.tiktok.com/@tiktok/video/7687903441758375188?cookie=abc",
            mediaId = "7687903441758375188",
            httpStatus = 200,
            redirectCount = 2,
            nativeExtractorResult = "FAILED",
            ytDlpInitStatus = "INITIALIZED",
            ytDlpVersion = "0.18.1",
            fallbackResult = "EXTRACTOR_FAILED",
            validVideoCandidates = 0,
            validAudioCandidates = 0,
            validImageCandidates = 0,
            rejectedCandidates = listOf("https://example.com?sessionid=xyz"),
            finalErrorCode = "EXTRACTOR_FAILED",
            failureReason = "WAF",
            extractionDurationMs = 150L
        )
        val txt = report.toFormattedReport()
        assertFalse(txt.contains("secret_123"))
        assertFalse(txt.contains("sessionid=xyz"))
    }
}
