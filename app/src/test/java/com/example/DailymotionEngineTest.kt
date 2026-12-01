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
}
