package com.example

import com.example.data.model.MediaIntentType
import com.example.engine.extractor.multi.MediaValidationEngine
import com.example.engine.extractor.tiktok.TikTokDiagnosticsReport
import com.example.engine.extractor.tiktok.TikTokDiagnosticsStore
import com.example.engine.extractor.tiktok.TikTokMultiStrategyExtractor
import com.example.engine.extractor.tiktok.TikTokSmartUrlResolver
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
class TikTokPhase03Test {

    @Test
    fun tikTokSmartUrlResolverExtractsMediaIdAndBlocksSsrf() {
        assertNull(TikTokSmartUrlResolver.resolve("http://127.0.0.1/tiktok.com/@a/video/123"))
        assertTrue(TikTokSmartUrlResolver.isTikTokUrl("https://vt.tiktok.com/ZSsCnepfo/"))
        assertTrue(TikTokSmartUrlResolver.isTikTokUrl("https://vm.tiktok.com/ZM12345/"))

        val fullVideo = TikTokSmartUrlResolver.resolve("Check this out https://www.tiktok.com/@rifun_em_sa/video/7714126027680664840?_r=1&_t=abc")
        assertNotNull(fullVideo)
        assertEquals("7714126027680664840", fullVideo?.mediaId)
        assertEquals(MediaIntentType.VIDEO, fullVideo?.expectedMediaType)
        assertEquals("https://www.tiktok.com/@rifun_em_sa/video/7714126027680664840", fullVideo?.canonicalUrl)

        val photoPost = TikTokSmartUrlResolver.resolve("https://www.tiktok.com/@user/photo/7714126027680664841")
        assertNotNull(photoPost)
        assertEquals("7714126027680664841", photoPost?.mediaId)
        assertEquals(MediaIntentType.GALLERY, photoPost?.expectedMediaType)
    }

    @Test
    fun tikTokDiagnosticsReportRedactsSensitiveTokensAndCoversAllFields() {
        val report = TikTokDiagnosticsReport(
            sourceUrl = "https://vt.tiktok.com/ZSsCnepfo/?token=secret_abc",
            canonicalUrl = "https://www.tiktok.com/@rifun_em_sa/video/7714126027680664840?sig=xyz123",
            redirectCount = 1,
            httpStatus = 200,
            contentType = "text/html; charset=utf-8",
            mediaId = "7714126027680664840",
            expectedMediaType = "VIDEO",
            nativeExtractorStatus = "FAILED",
            ytDlpInitStatus = "KOTLIN_BRIDGE_READY",
            ytDlpVersion = "2026.12-kotlin-ytdlp-bridge",
            fallbackAttempted = true,
            fallbackResult = "TIKTOK_WAF_CHALLENGE",
            videoCandidates = 0,
            audioCandidates = 0,
            imageCandidates = 0,
            rejectedCandidates = listOf("https://www.tiktok.com/...?cookie=ttwid_secret"),
            failureReason = "WAF challenge",
            extractionDurationMs = 420L,
            finalErrorCode = "TIKTOK_WAF_CHALLENGE"
        )
        val formatted = report.toFormattedReport()
        assertFalse(formatted.contains("secret_abc"))
        assertFalse(formatted.contains("xyz123"))
        assertFalse(formatted.contains("ttwid_secret"))
        assertTrue(formatted.contains("[REDACTED]"))
        assertTrue(formatted.contains("Media ID: 7714126027680664840"))
        assertTrue(formatted.contains("TIKTOK_WAF_CHALLENGE"))
    }

    @Test
    fun tikTokShareUrlsNeverPassWebpageGuardAndRecordDiagnosticsOnFailure() {
        val urls = listOf(
            "https://vt.tiktok.com/ZSsCnepfo/",
            "https://vt.tiktok.com/ZSsVV7Cpq/",
            "https://vt.tiktok.com/ZSsVqFteb/"
        )
        for (u in urls) {
            assertTrue(MediaValidationEngine.isWebpageShareUrl(u, u))
            val res = TikTokMultiStrategyExtractor.extract(u)
            val diag = TikTokDiagnosticsStore.lastReport
            assertNotNull(diag)
            if (res.isSuccess) {
                val meta = res.getOrThrow()
                assertTrue(meta.formats.none { MediaValidationEngine.isWebpageShareUrl(it.streamUrl, u) })
            } else {
                assertTrue(diag!!.finalErrorCode.isNotBlank())
            }
        }
    }
}
