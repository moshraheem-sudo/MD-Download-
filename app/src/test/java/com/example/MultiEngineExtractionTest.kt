package com.example

import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.extractor.multi.MediaSessionManager
import com.example.engine.extractor.multi.MediaValidationEngine
import com.example.engine.extractor.multi.MultiEngineCoordinator
import com.example.engine.extractor.multi.SmartUrlResolver
import com.example.engine.extractor.multi.YtDlpFallbackEngine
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
class MultiEngineExtractionTest {

    @Test
    fun regression_tiktokShareUrlNeverAcceptedAsStreamUrl() {
        val shareUrl = "https://vt.tiktok.com/ZSsCnepfo/"
        assertTrue(MediaValidationEngine.isWebpageShareUrl(shareUrl, shareUrl))
        assertTrue(MediaValidationEngine.isWebpageShareUrl("https://www.tiktok.com/@user/video/1234567890", shareUrl))

        val badMeta = MediaMetadata(
            url = shareUrl,
            title = "TikTok Video",
            author = "Creator",
            durationSeconds = 15L,
            thumbnailUrl = null,
            formats = listOf(
                MediaFormatOption(
                    formatId = "tt_fallback_video",
                    mediaType = MediaType.VIDEO,
                    label = "HD MP4",
                    resolutionOrQuality = "HD",
                    containerFormat = "mp4",
                    estimatedSizeBytes = 10_000_000L,
                    streamUrl = shareUrl
                )
            )
        )
        assertNull(MultiEngineCoordinator.sanitizeMetadataFormats(badMeta, shareUrl))

        val validCdnUrl = "https://v16-webapp-prime.tiktokcdn.com/video/tos/useast2a/sample.mp4?token=abc"
        assertFalse(MediaValidationEngine.isWebpageShareUrl(validCdnUrl, shareUrl))
    }

    @Test
    fun tiktokHtmlRehydrationExtractsVideoAudioAndPhotoSlides() {
        val videoHtml = """
            <html><head></head><body>
            <script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">
            {"__DEFAULT_SCOPE__":{"webapp.video-detail":{"itemInfo":{"itemStruct":{
              "desc":"Sample TikTok Clip",
              "author":{"nickname":"Ali","uniqueId":"ali_dev"},
              "video":{"duration":22,"height":1080,"cover":"https://p16-sign.tiktokcdn.com/cover.jpg","playAddr":"https://v16.tiktokcdn.com/video/sample.mp4"},
              "music":{"playUrl":"https://sf16.tiktokcdn.com/audio/sample.mp3"}
            }}}}}
            </script></body></html>
        """.trimIndent()

        val res = YtDlpFallbackEngine.parseTikTokHtmlRehydration(videoHtml, "https://vt.tiktok.com/ZSsCnepfo/")
        assertTrue(res.isSuccess)
        val meta = res.getOrNull()!!
        assertEquals("Sample TikTok Clip", meta.title)
        assertEquals(2, meta.formats.size)
        assertEquals(MediaType.VIDEO, meta.formats[0].mediaType)
        assertEquals(MediaType.AUDIO, meta.formats[1].mediaType)

        val photoHtml = """
            <html><body>
            <script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">
            {"__DEFAULT_SCOPE__":{"webapp.video-detail":{"itemInfo":{"itemStruct":{
              "desc":"Photo Carousel",
              "author":{"nickname":"Sara"},
              "imagePost":{"images":[
                {"imageURL":{"urlList":["https://p16.tiktokcdn.com/photo1.jpg"]}},
                {"imageURL":{"urlList":["https://p16.tiktokcdn.com/photo2.jpg"]}}
              ]},
              "music":{"playUrl":"https://sf16.tiktokcdn.com/audio/bg.mp3"}
            }}}}}
            </script></body></html>
        """.trimIndent()

        val photoRes = YtDlpFallbackEngine.parseTikTokHtmlRehydration(photoHtml, "https://vt.tiktok.com/photo123/")
        assertTrue(photoRes.isSuccess)
        val photoMeta = photoRes.getOrNull()!!
        assertEquals(2, photoMeta.formats.count { it.mediaType == MediaType.IMAGE })
        assertEquals(1, photoMeta.formats.count { it.mediaType == MediaType.AUDIO })
    }

    @Test
    fun ytdlpJsonBridgeParsesFormatsAndFiltersInvalidStreams() {
        val ytdlpJson = """
            {
              "title": "Demo Video",
              "uploader": "ChannelX",
              "duration": 120,
              "thumbnail": "https://cdn.example.com/thumb.jpg",
              "formats": [
                {"format_id":"18","ext":"mp4","height":360,"vcodec":"avc1","acodec":"mp4a","url":"https://cdn.example.com/v360.mp4","filesize":5000000,"http_headers":{"User-Agent":"yt-dlp-agent","Referer":"https://www.youtube.com/","Cookie":"private-cookie"}},
                {"format_id":"140","ext":"m4a","vcodec":"none","acodec":"mp4a","url":"https://cdn.example.com/audio.m4a","filesize":1500000},
                {"format_id":"bad","ext":"mp4","vcodec":"avc1","acodec":"mp4a","url":"https://vt.tiktok.com/ZSsCnepfo/"}
              ]
            }
        """.trimIndent()

        val res = YtDlpFallbackEngine.parseYtDlpJson(ytdlpJson, "https://vt.tiktok.com/ZSsCnepfo/")
        assertTrue(res.isSuccess)
        val meta = res.getOrNull()!!
        assertEquals(2, meta.formats.size)
        assertTrue(meta.formats.none { it.streamUrl.contains("vt.tiktok.com") })
        assertEquals("yt-dlp-agent", meta.formats.first().requestHeaders["User-Agent"])
        assertFalse(meta.formats.first().requestHeaders.containsKey("Cookie"))
    }

    @Test
    fun persistedStreamHeadersKeepYouTubeContextAndExcludeCredentials() {
        val encoded = MediaSessionManager.encodeDownloadHeaders(
            mapOf(
                "User-Agent" to "yt-dlp-agent",
                "Referer" to "https://www.youtube.com/",
                "Cookie" to "private-cookie",
                "Authorization" to "private-token",
                "X-Internal-Token" to "private-value"
            )
        )

        assertEquals(
            mapOf(
                "User-Agent" to "yt-dlp-agent",
                "Referer" to "https://www.youtube.com/"
            ),
            MediaSessionManager.decodeDownloadHeaders(encoded)
        )
        assertTrue(MediaSessionManager.encodeDownloadHeaders(emptyMap()).isEmpty())
    }

    @Test
    fun mediaValidationDetectsMagicBytesAndRejectsHtmlWebpages() {
        assertEquals("HTML", MediaValidationEngine.detectMagicBytesType("<!DOCTYPE html><html>".toByteArray()))
        assertEquals("JSON", MediaValidationEngine.detectMagicBytesType("{\"error\":\"expired\"}".toByteArray()))
        assertEquals("HLS", MediaValidationEngine.detectMagicBytesType("#EXTM3U\n#EXT-X-VERSION:3".toByteArray()))
        assertEquals("DASH", MediaValidationEngine.detectMagicBytesType("<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\">".toByteArray()))

        val mp4Header = byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())
        assertEquals("MP4", MediaValidationEngine.detectMagicBytesType(mp4Header))

        val jpgHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertEquals("JPEG", MediaValidationEngine.detectMagicBytesType(jpgHeader))

        assertTrue(MediaValidationEngine.isHtmlContentType("text/html; charset=utf-8"))
        assertFalse(MediaValidationEngine.isHtmlContentType("video/mp4"))
    }

    @Test
    fun smartUrlResolverEnforcesSsrfAndIdentifiesPlatforms() {
        assertNull(SmartUrlResolver.resolve("http://127.0.0.1:8080/video.mp4"))
        assertNull(SmartUrlResolver.resolve("http://192.168.1.10/admin"))
        assertNull(SmartUrlResolver.resolve("http://169.254.169.254/latest/meta-data"))

        assertEquals("TikTok", SmartUrlResolver.detectPlatform("https://vt.tiktok.com/ZSsCnepfo/"))
        assertEquals("YouTube", SmartUrlResolver.detectPlatform("https://youtu.be/d1QurfIzO2E"))
        assertEquals("Facebook", SmartUrlResolver.detectPlatform("https://www.facebook.com/share/v/123"))
        assertEquals("Instagram", SmartUrlResolver.detectPlatform("https://www.instagram.com/reel/abc"))

        val stripped = SmartUrlResolver.stripTrackingParams("https://www.youtube.com/watch?v=d1QurfIzO2E&si=track123&utm_source=share")
        assertEquals("https://www.youtube.com/watch?v=d1QurfIzO2E", stripped)

        val redacted = MediaSessionManager.redactSensitiveUrl("https://cdn.example.com/v.mp4?token=secret123&sig=xyz999")
        assertFalse(redacted.contains("secret123"))
        assertFalse(redacted.contains("xyz999"))
        assertTrue(redacted.contains("[REDACTED]"))
    }
}
