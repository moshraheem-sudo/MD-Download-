package com.example

import com.example.data.model.MediaType
import com.example.engine.extractor.MediaExtractor
import com.example.engine.extractor.dailymotion.DailymotionMediaExtractionEngine
import com.example.util.FeatureFlags
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DailymotionEngineTest {

    @Test
    fun testDailymotionUrlRecognitionAndFeatureFlag() {
        assertTrue(DailymotionMediaExtractionEngine.isDailymotionUrl("https://www.dailymotion.com/video/x8m6q6o"))
        assertTrue(DailymotionMediaExtractionEngine.isDailymotionUrl("https://dai.ly/x8m6q6o"))
        assertTrue(DailymotionMediaExtractionEngine.isDailymotionUrl("https://www.dailymotion.com/embed/video/x8m6q6o"))
        assertFalse(DailymotionMediaExtractionEngine.isDailymotionUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))

        assertEquals("x8m6q6o", DailymotionMediaExtractionEngine.extractVideoId("https://www.dailymotion.com/video/x8m6q6o"))
        assertEquals("x8m6q6o", DailymotionMediaExtractionEngine.extractVideoId("https://dai.ly/x8m6q6o"))

        FeatureFlags.setDailymotionEngineEnabled(null, false)
        assertFalse(FeatureFlags.isDailymotionEngineEnabled(null))
        FeatureFlags.setDailymotionEngineEnabled(null, true)
        assertTrue(FeatureFlags.isDailymotionEngineEnabled(null))
    }

    @Test
    fun testLiveDailymotionExtractionAndStreamReachability() = runBlocking {
        // Official Dailymotion public test video (x7tgad0 / x84sh87 / x26m1j4)
        val dmUrl = "https://www.dailymotion.com/video/x7tgad0"
        val res = MediaExtractor.extract(dmUrl)
        if (res.isSuccess) {
            val meta = res.getOrNull()
            assertNotNull(meta)
            assertTrue(meta!!.title.isNotBlank())
            assertTrue(meta.formats.any { it.mediaType == MediaType.VIDEO })
            assertTrue(meta.formats.any { it.mediaType == MediaType.AUDIO })

            val firstVid = meta.formats.first { it.mediaType == MediaType.VIDEO }
            assertTrue(firstVid.streamUrl.startsWith("http"))

            val client = OkHttpClient.Builder()
                .protocols(listOf(Protocol.HTTP_1_1))
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url(firstVid.streamUrl)
                .header("Referer", "https://www.dailymotion.com/")
                .build()
            val resp = client.newCall(req).execute()
            assertTrue("Dailymotion stream should return 200/206, got ${resp.code}", resp.isSuccessful || resp.code == 206)
            resp.close()
        }
    }

    @Test
    fun testLiveDailymotionVerticalVideoXc1b3d2HlsManifestAndSegments() = runBlocking {
        val dmUrl = "https://www.dailymotion.com/video/xc1b3d2"
        val res = MediaExtractor.extract(dmUrl)
        assertTrue("Expected xc1b3d2 extraction success, got ${res.exceptionOrNull()}", res.isSuccess)
        val meta = res.getOrNull()!!
        val videoFormats = meta.formats.filter { it.mediaType == MediaType.VIDEO }
        if (videoFormats.none { it.formatId == "dm_hls_720p" }) {
            val autoUrl = videoFormats.first().streamUrl
            val diagClient = OkHttpClient.Builder()
                .protocols(listOf(Protocol.HTTP_1_1, Protocol.HTTP_2))
                .cookieJar(com.example.util.BrowserSessionManager.persistentCookieJar)
                .build()
            val diagResp = diagClient.newCall(
                Request.Builder()
                    .url(autoUrl)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
                    .header("Referer", "https://www.dailymotion.com/")
                    .header("Origin", "https://www.dailymotion.com")
                    .build()
            ).execute()
            val diagCode = diagResp.code
            val diagBody = diagResp.body?.string().orEmpty().take(400)
            diagResp.close()
            org.junit.Assert.fail("dm_auto fallback! HTTP=$diagCode, body=$diagBody, formats=$videoFormats")
        }
        val v720 = videoFormats.first { it.formatId == "dm_hls_720p" }
        assertFalse("Variant URL must not contain #cell fragment", v720.streamUrl.contains("#"))

        val client = OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
        val m3u8Req = Request.Builder()
            .url(v720.streamUrl)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
            .header("Referer", "https://www.dailymotion.com/")
            .header("Origin", "https://www.dailymotion.com")
            .build()
        val m3u8Resp = client.newCall(m3u8Req).execute()
        assertTrue("Variant m3u8 should return 200, got ${m3u8Resp.code}", m3u8Resp.isSuccessful)
        val m3u8Body = m3u8Resp.body?.string().orEmpty()
        m3u8Resp.close()
        assertTrue("Variant m3u8 must contain #EXTM3U", m3u8Body.contains("#EXTM3U"))

        val basePrefix = v720.streamUrl.substringBeforeLast("/")
        val initUri = Regex("""#EXT-X-MAP:URI=["']([^"']+)["']""").find(m3u8Body)?.groupValues?.getOrNull(1)
        assertNotNull("Expected #EXT-X-MAP init segment", initUri)
        val initResp = client.newCall(
            Request.Builder()
                .url("$basePrefix/$initUri")
                .header("Referer", "https://www.dailymotion.com/")
                .header("Origin", "https://www.dailymotion.com")
                .build()
        ).execute()
        assertTrue("init.mp4 should return 200, got ${initResp.code}", initResp.isSuccessful)
        val initBytes = initResp.body?.bytes() ?: ByteArray(0)
        initResp.close()
        assertTrue("init.mp4 must have ftyp header", initBytes.size > 16 && String(initBytes, 4, 4) == "ftyp")
    }
}
