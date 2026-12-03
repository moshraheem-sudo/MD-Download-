package com.example

import com.example.data.model.*
import com.example.engine.extractor.multi.*
import com.example.ui.browser.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrowserIntelligenceTest {
    private val url = "https://www.youtube.com/watch?v=BaW_jenozKc"
    private fun format(id: String, type: MediaType = MediaType.VIDEO, audio: Boolean = true, cover: Boolean = false) = MediaFormatOption(
        id, type, id, id, if (type == MediaType.IMAGE) "jpg" else "mp4", 0,
        "https://cdn.example.org/$id." + if (type == MediaType.IMAGE) "jpg" else "mp4",
        hasAudio = audio, hasVideo = type == MediaType.VIDEO, isCoverOnly = cover)
    private fun meta(vararg formats: MediaFormatOption) = MediaMetadata(url, "Fixture", "Author", 1, "https://cdn.example.org/cover.jpg", formats.toList())
    private val probe: suspend (String, String) -> MediaValidationResult = { stream, _ ->
        MediaValidationResult(true, contentType = if (stream.endsWith("jpg")) "image/jpeg" else "video/mp4", detectedType = if (stream.endsWith("jpg")) "JPEG" else "MP4")
    }
    @After fun cleanup() { BrowserMediaSnifferStore.clearAll() }
    @Test fun youtubeVariantsShareIdentityAndHomepageIsNotVideo() {
        for (u in listOf(url, "https://youtu.be/BaW_jenozKc", "https://m.youtube.com/shorts/BaW_jenozKc", "https://youtube.com/watch?feature=share&v=BaW_jenozKc")) {
            assertEquals("YouTube:BaW_jenozKc", BrowserNavigationObserver.describe(u).key)
            assertEquals(MediaIntentType.VIDEO, BrowserNavigationObserver.describe(u).expected)
        }
        assertFalse(BrowserNavigationObserver.describe("https://www.youtube.com/").isContent)
        assertEquals("Web", BrowserNavigationObserver.describe("https://youtube.com.evil.org/watch?v=BaW_jenozKc").platform)
    }
    @Test fun supportedPostRoutesAreRecognized() {
        listOf("https://www.tiktok.com/@u/video/123", "https://www.instagram.com/reel/abc/", "https://www.facebook.com/watch/?v=123", "https://x.com/u/status/123", "https://www.dailymotion.com/video/x123", "https://vimeo.com/123", "https://www.reddit.com/r/test/comments/abc/post", "https://www.pinterest.com/pin/123/", "https://ok.ru/video/123", "https://soundcloud.com/u/song").forEach {
            assertTrue(it, BrowserNavigationObserver.describe(it).isContent)
        }
    }
    @Test fun coverOnlyAutomaticallyFallsBackAndNeverCountsAsVideo() = runTest {
        var fallbacks = 0
        val engine = BrowserMediaIntelligenceEngine(this, native = { Result.success(meta(format("cover", MediaType.IMAGE))) },
            fallback = { _, _ -> fallbacks++; Result.success(meta(format("real"))) }, validate = probe)
        engine.navigate(url, BrowserMediaSnifferStore.beginPage(url))
        advanceUntilIdle()
        assertEquals(1, fallbacks); assertEquals("OK", engine.state.value.error)
        assertEquals(1, BrowserMediaSnifferStore.media.value.size)
        assertEquals(MediaType.VIDEO, BrowserMediaSnifferStore.media.value.single().mediaType)
        assertTrue(BrowserMediaSnifferStore.getAllForPage(url).any { it.isCoverOrThumbnail })
        engine.close()
    }
    @Test fun fifteenQualitiesAndTwoAudioTracksRepresentOneContent() = runTest {
        val formats = (1..15).map { format("video$it", audio = false) } + listOf(format("audio1", MediaType.AUDIO), format("audio2", MediaType.AUDIO))
        var fallbacks = 0
        val engine = BrowserMediaIntelligenceEngine(this, native = { Result.success(meta(*formats.toTypedArray())) },
            fallback = { _, _ -> fallbacks++; Result.failure(Exception()) }, validate = probe)
        engine.navigate(url, BrowserMediaSnifferStore.beginPage(url)); advanceUntilIdle()
        assertEquals(17, BrowserMediaSnifferStore.media.value.size)
        assertEquals(1, BrowserMediaSnifferStore.media.value.distinctBy { BrowserMediaSnifferStore.contentKey(it) }.size)
        assertEquals(0, fallbacks); engine.close()
    }
    @Test fun invalidVideoResponseTriggersFallback() = runTest {
        var fallback = 0
        val engine = BrowserMediaIntelligenceEngine(this, native = { Result.success(meta(format("html"))) },
            fallback = { _, _ -> fallback++; Result.success(meta(format("real"))) },
            validate = { stream, page -> if (stream.contains("html")) MediaValidationResult(false, detectedType = "HTML") else probe(stream, page) })
        engine.navigate(url, BrowserMediaSnifferStore.beginPage(url)); advanceUntilIdle()
        assertEquals(1, fallback); assertEquals("real", BrowserMediaSnifferStore.media.value.single().id); engine.close()
    }
    @Test fun rapidNavigationCancelsOldWorkAndDebouncesExtraction() = runTest {
        var calls = 0
        val engine = BrowserMediaIntelligenceEngine(this, native = { calls++; delay(500); Result.success(meta(format("real"))) }, fallback = { _, _ -> Result.failure(Exception()) }, validate = probe)
        engine.navigate(url, BrowserMediaSnifferStore.beginPage(url)); advanceTimeBy(100)
        val next = "https://www.youtube.com/shorts/abcdefghijk"
        engine.navigate(next, BrowserMediaSnifferStore.beginPage(next)); advanceUntilIdle()
        assertEquals(1, calls); assertTrue(BrowserMediaSnifferStore.media.value.all { it.pageUrl == next })
        engine.close()
    }
    @Test fun unresolvedCoverRemainsPartialAndDiagnosticsRedactSecrets() = runTest {
        val secretUrl = "$url&token=SECRET&sig=SIGNED"
        val engine = BrowserMediaIntelligenceEngine(this, native = { Result.success(meta(format("cover", MediaType.IMAGE))) }, fallback = { _, _ -> Result.failure(Exception("cookie=SECRET")) }, validate = probe)
        engine.navigate(secretUrl, BrowserMediaSnifferStore.beginPage(secretUrl)); advanceUntilIdle()
        assertEquals("VIDEO_NOT_RESOLVED", engine.state.value.error); assertTrue(BrowserMediaSnifferStore.media.value.isEmpty())
        assertFalse(engine.diagnostics().contains("SECRET")); assertFalse(engine.diagnostics().contains("SIGNED")); engine.close()
    }
    @Test fun drmCancelsAnalysisAndRemovesResults() = runTest {
        val engine = BrowserMediaIntelligenceEngine(this, native = { delay(2000); Result.success(meta(format("real"))) }, validate = probe)
        engine.navigate(url, BrowserMediaSnifferStore.beginPage(url)); advanceTimeBy(600); engine.drm(); advanceUntilIdle()
        assertTrue(BrowserMediaSnifferStore.media.value.isEmpty()); assertEquals("DRM_PROTECTED", engine.state.value.error); engine.close()
    }
    @Test fun mismatchedMediaIdentityIsRejected() = runTest {
        val engine = BrowserMediaIntelligenceEngine(this, native = { Result.success(meta(format("other")).copy(mediaId = "different")) }, fallback = { _, _ -> Result.failure(Exception()) }, validate = probe)
        engine.navigate(url, BrowserMediaSnifferStore.beginPage(url)); advanceUntilIdle()
        assertTrue(BrowserMediaSnifferStore.media.value.isEmpty()); assertEquals(1, engine.state.value.rejected["MEDIA_ID_MISMATCH"]); engine.close()
    }
    @Test fun registryIsBounded() {
        val token = BrowserMediaSnifferStore.beginPage(url)
        repeat(150) { i -> BrowserMediaSnifferStore.recordCandidate(BrowserMediaCandidate("$i", url, "https://cdn.example.org/$i.mp4", "t", mediaType=MediaType.VIDEO, mimeType="video/mp4", containerFormat="mp4", qualityLabel="q", navigationId=token, verified=true)) }
        assertEquals(96, BrowserMediaSnifferStore.media.value.size)
    }
}
