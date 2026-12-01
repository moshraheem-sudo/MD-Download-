package com.example

import com.example.data.model.MediaType
import com.example.engine.downloader.MediaMuxerHelper
import com.example.engine.extractor.MediaExtractor
import com.example.engine.extractor.okru.OkRuContentKind
import com.example.engine.extractor.okru.OkRuErrorType
import com.example.engine.extractor.okru.OdnoklassnikiMediaExtractionEngine
import com.example.engine.extractor.okru.OdnoklassnikiMetadataParser
import com.example.engine.extractor.okru.OdnoklassnikiUrlResolver
import com.example.util.FeatureFlags
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OdnoklassnikiEngineTest {

    @Test
    fun testOkRuUrlRecognitionAndVideoIdExtraction() {
        assertTrue(OdnoklassnikiUrlResolver.isOkRuUrl("https://ok.ru/video/16237163776629"))
        assertTrue(OdnoklassnikiUrlResolver.isOkRuUrl("https://m.ok.ru/video/16237163776629"))
        assertTrue(OdnoklassnikiUrlResolver.isOkRuUrl("https://ok.ru/videoembed/16237163776629"))
        assertTrue(OdnoklassnikiUrlResolver.isOkRuUrl("https://ok.ru/live/998877665544"))
        assertTrue(OdnoklassnikiUrlResolver.isOkRuUrl("https://odnoklassniki.ru/video/16237163776629"))
        assertFalse(OdnoklassnikiUrlResolver.isOkRuUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))

        val videoInfo = OdnoklassnikiUrlResolver.parseUrlInfo("https://odnoklassniki.ru/video/16237163776629")
        assertEquals("16237163776629", videoInfo.videoId)
        assertEquals(OkRuContentKind.VIDEO, videoInfo.kind)

        val liveInfo = OdnoklassnikiUrlResolver.parseUrlInfo("https://ok.ru/live/998877665544")
        assertEquals("998877665544", liveInfo.videoId)
        assertEquals(OkRuContentKind.LIVE, liveInfo.kind)
    }

    @Test
    fun testDataOptionsAndHlsPlaylistParsing() {
        val sampleHtml = """
            <html>
            <head>
                <meta property="og:title" content="OK Demo 4K | OK.RU" />
                <meta property="og:image" content="https://i.mycdn.me/poster.jpg" />
            </head>
            <body>
                <div data-options='{"flashvars":{"metadata":"{\"movie\":{\"id\":\"16237163776629\",\"title\":\"OK Demo 4K\",\"poster\":\"https://i.mycdn.me/poster.jpg\",\"duration\":245},\"author\":{\"id\":\"55512345\",\"name\":\"OK Creator\"},\"videos\":[{\"name\":\"ultra\",\"url\":\"https://vd1.mycdn.me/4k.mp4?expires=4102444800\"},{\"name\":\"full\",\"url\":\"https://vd1.mycdn.me/1080.mp4\"},{\"name\":\"hd\",\"url\":\"https://vd1.mycdn.me/720.mp4\"},{\"name\":\"sd\",\"url\":\"https://vd1.mycdn.me/480.mp4\"},{\"name\":\"mobile\",\"url\":\"https://vd1.mycdn.me/144.mp4\",\"disallowed\":true}],\"hlsManifestUrl\":\"https://vd1.mycdn.me/master.m3u8\"}"}}'></div>
            </body>
            </html>
        """.trimIndent()

        val parsed = OdnoklassnikiMetadataParser.parseHtml(sampleHtml)
        assertEquals("OK Demo 4K", parsed.title)
        assertEquals("OK Creator", parsed.publisherName)
        assertEquals("55512345", parsed.publisherId)
        assertEquals(245L, parsed.durationSeconds)
        assertEquals("16237163776629", parsed.videoId)
        // disallowed mobile stream filtered out, 4 valid streams kept
        assertEquals(4, parsed.streams.size)
        assertEquals(2160, parsed.streams.first().height)
        assertEquals("https://vd1.mycdn.me/master.m3u8", parsed.hlsManifestUrl)

        val hlsMaster = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080
            /hls/1080p.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=1280x720
            /hls/720p.m3u8
        """.trimIndent()
        val hlsStreams = OdnoklassnikiMetadataParser.parseHlsMasterPlaylist(hlsMaster, "https://vd1.mycdn.me/master.m3u8")
        assertEquals(2, hlsStreams.size)
        assertEquals(1080, hlsStreams[0].height)
        assertEquals("https://vd1.mycdn.me/hls/1080p.m3u8", hlsStreams[0].url)
    }

    @Test
    fun testErrorClassificationAndFeatureFlagAndExpiration() {
        assertEquals(
            OkRuErrorType.COPYRIGHT_RESTRICTED,
            OdnoklassnikiMetadataParser.classifyFailure(200, "<html>copyrightsRestricted</html>", "copyrightsRestricted", "https://ok.ru/video/1")
        )
        assertEquals(
            OkRuErrorType.CONTENT_UNAVAILABLE,
            OdnoklassnikiMetadataParser.classifyFailure(404, "", null, "https://ok.ru/video/1")
        )
        assertEquals(
            OkRuErrorType.LOGIN_REQUIRED_OR_PRIVATE,
            OdnoklassnikiMetadataParser.classifyFailure(200, "<html>Only friends can watch</html>", "private", "https://ok.ru/video/1")
        )
        assertEquals(
            OkRuErrorType.NO_PUBLIC_MEDIA_FOUND,
            OdnoklassnikiMetadataParser.classifyFailure(200, "<html><body>Public post without video</body></html>", null, "https://ok.ru/statuses/1")
        )

        assertTrue(OdnoklassnikiMediaExtractionEngine.isOkCdnUrlExpired("https://vd1.mycdn.me/v.mp4?expires=1000"))
        assertFalse(OdnoklassnikiMediaExtractionEngine.isOkCdnUrlExpired("https://vd1.mycdn.me/v.mp4?expires=4102444800"))

        FeatureFlags.setOkRuEngineEnabled(null, false)
        assertFalse(FeatureFlags.isOkRuEngineEnabled(null))
        FeatureFlags.setOkRuEngineEnabled(null, true)
        assertTrue(FeatureFlags.isOkRuEngineEnabled(null))
    }

    @Test
    fun testLiveOkRuExtractionAndRealStreamDownloadVerification() = runBlocking {
        val okUrl = "https://ok.ru/video/16237163776629"
        val result = MediaExtractor.extract(okUrl)
        assertTrue("Expected OK.ru extraction to succeed", result.isSuccess)
        val meta = result.getOrNull()
        assertNotNull(meta)
        assertTrue(meta!!.title.isNotBlank())
        assertTrue(meta.formats.isNotEmpty())
        assertTrue(meta.formats.any { it.mediaType == MediaType.VIDEO })
        assertTrue(meta.formats.any { it.mediaType == MediaType.AUDIO })

        val videoFmt = meta.formats.last { it.mediaType == MediaType.VIDEO }
        assertTrue(videoFmt.streamUrl.startsWith("http"))

        // Download real bytes (first ~128 KB) from the extracted OK.ru CDN URL and verify MP4 header
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
        val req = Request.Builder()
            .url(videoFmt.streamUrl)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
            .header("Referer", "https://ok.ru/")
            .header("Range", "bytes=0-131071")
            .build()
        val resp = client.newCall(req).execute()
        assertTrue("Expected HTTP 200/206 from OK.ru CDN, got ${resp.code}", resp.isSuccessful || resp.code == 206)

        val tempFile = File.createTempFile("okru_live_verify", ".mp4")
        try {
            FileOutputStream(tempFile).use { out ->
                resp.body?.byteStream()?.use { inp ->
                    inp.copyTo(out)
                }
            }
            resp.close()
            assertTrue("Downloaded OK.ru file should be > 10KB, got ${tempFile.length()}", tempFile.length() > 10_000L)
            assertTrue("Downloaded OK.ru file must pass playability/container verification", MediaMuxerHelper.verifyMediaFilePlayable(tempFile, false))
        } finally {
            tempFile.delete()
        }
    }
}
