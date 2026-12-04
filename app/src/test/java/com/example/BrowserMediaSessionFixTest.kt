package com.example

import android.content.Context
import android.webkit.CookieManager
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.MediaType
import com.example.engine.extractor.multi.BrowserMediaCandidate
import com.example.engine.extractor.multi.BrowserMediaSnifferStore as Store
import com.example.ui.browser.BrowserWebViewEngine
import com.example.util.BrowserSessionManager
import com.example.util.BrowserAuthState
import org.junit.After
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrowserMediaSessionFixTest {
    private val page = "https://www.youtube.com/watch?v=One"
    private fun candidate(url: String = "https://cdn.example.org/video.mp4", group: String = "one") = BrowserMediaCandidate(
        id = url, pageUrl = page, streamUrl = url, title = "Video", mediaType = MediaType.VIDEO,
        mimeType = "video/mp4", containerFormat = "mp4", qualityLabel = "720p",
        verified = true, navigationId = Store.navigationId, contentId = group)
    @After fun cleanup() { Store.clearAll() }
    @Test fun emptyYoutubeAndUnverifiedRequestsHaveNoBadge() {
        Store.beginPage(page)
        assertFalse(Store.recordCandidate(candidate().copy(verified = false)))
        assertTrue(Store.media.value.isEmpty())
    }
    @Test fun qualitiesAndAudioCountAsOneAndDuplicatesDoNotGrow() {
        Store.beginPage(page)
        val first = candidate()
        assertTrue(Store.recordCandidate(first)); assertTrue(Store.recordCandidate(first))
        Store.recordCandidate(candidate("https://cdn.example.org/1080.mp4"))
        Store.recordCandidate(candidate("https://cdn.example.org/audio.m4a").copy(mediaType = MediaType.AUDIO))
        assertEquals(3, Store.media.value.size)
        assertEquals(1, Store.media.value.distinctBy { Store.contentKey(it) }.size)
        Store.recordCandidate(candidate("https://cdn.example.org/other.mp4", "two"))
        assertEquals(2, Store.media.value.distinctBy { Store.contentKey(it) }.size)
    }
    @Test fun redirectedPageFormatsStayVisibleForObservedNavigation() {
        val observedPage = "https://m.youtube.com/watch?v=BaW_jenozKc"
        val token = Store.beginPage(observedPage)
        val format = candidate().copy(pageUrl = observedPage, navigationId = token)
        assertTrue(Store.recordCandidate(format))
        assertEquals(listOf(format), Store.visibleForNavigation(Store.media.value, token))
        assertTrue(Store.visibleForNavigation(Store.media.value, token - 1).isEmpty())
    }
    @Test fun navigationAndSameUrlReloadRejectLateResults() {
        Store.beginPage(page)
        val old = candidate()
        Store.recordCandidate(old)
        Store.beginPage("https://www.youtube.com/watch?v=Two")
        assertTrue(Store.media.value.isEmpty()); assertFalse(Store.recordCandidate(old))
        Store.beginPage(page)
        assertFalse(Store.recordCandidate(old))
        val beforeReload = candidate()
        Store.beginPage(page, force = true)
        assertFalse(Store.recordCandidate(beforeReload))
    }
    @Test fun spaTikTokPagesDoNotAccumulate() {
        for (i in 1..20) {
            val url = "https://www.tiktok.com/@user/video/$i"
            val token = Store.beginPage(url)
            Store.recordCandidate(candidate().copy(pageUrl = url, navigationId = token))
            assertEquals(1, Store.media.value.size)
        }
    }
    @Test fun fragmentsCoversAdsAndBlobNeverCount() {
        Store.beginPage(page)
        for (url in listOf("https://cdn.example.org/chunk.ts", "https://cdn.example.org/chunk.m4s?range=1", "blob:https://site/id", "https://doubleclick.net/ads/video.mp4")) {
            assertFalse(Store.recordCandidate(candidate(url)))
        }
        Store.recordCandidate(candidate().copy(isCoverOrThumbnail = true))
        assertTrue(Store.media.value.isEmpty())
    }
    @Test fun drmRemovesAlreadyDetectedMedia() {
        Store.beginPage(page); Store.recordCandidate(candidate()); Store.markDrmDetected(page)
        assertTrue(Store.media.value.isEmpty()); assertFalse(Store.recordCandidate(candidate()))
    }
    @Test fun intentFallbackRequiresSafeHttps() {
        assertNull(BrowserWebViewEngine.safeFallback("aweme://video/1"))
        assertNull(BrowserWebViewEngine.safeFallback("intent://x#Intent;scheme=aweme;S.browser_fallback_url=http%3A%2F%2F127.0.0.1;end"))
        assertNull(BrowserWebViewEngine.safeFallback("intent://x#Intent;scheme=aweme;S.browser_fallback_url=javascript%3Aalert(1);end"))
        assertEquals("https://www.tiktok.com/", BrowserWebViewEngine.safeFallback("intent://x#Intent;scheme=aweme;S.browser_fallback_url=https%3A%2F%2Fwww.tiktok.com%2F;end"))
    }
    @Test fun cookiesDoNotProveAuthenticationOrLeakToLookalikeHosts() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        BrowserSessionManager.init(ctx)
        CookieManager.getInstance().setCookie("https://www.tiktok.com/", "sid_tt=real-cookie; Secure; Path=/")
        assertFalse(BrowserSessionManager.syncFromWebKitCookieManager(ctx, "https://www.tiktok.com/"))
        assertEquals(BrowserAuthState.UNKNOWN, BrowserSessionManager.getSupportedPlatformStates().first { it.id == "tiktok" }.status)
        assertNull(BrowserSessionManager.getCookieHeaderForUrl("https://tiktok.com.evil.org/"))
        BrowserSessionManager.markAuthenticated("https://www.tiktok.com/")
        assertTrue(BrowserSessionManager.isDomainLoggedIn("tiktok.com"))
        BrowserSessionManager.markDomainSessionExpired(ctx, "tiktok.com")
        assertTrue(BrowserSessionManager.isDomainSessionExpired("tiktok.com"))
        BrowserSessionManager.logoutPlatformSession(ctx, "tiktok.com")
        assertFalse(BrowserSessionManager.isDomainLoggedIn("tiktok.com"))
        assertFalse(BrowserSessionManager.getCookieHeaderForUrl("https://www.tiktok.com/").orEmpty().contains("real-cookie"))
    }
}
