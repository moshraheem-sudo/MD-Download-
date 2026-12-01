package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.AppDatabase
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaDownload
import com.example.data.model.MediaType
import com.example.engine.extractor.MediaExtractor
import com.example.util.FormatUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

    private lateinit var db: AppDatabase

    @Before
    fun createDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun closeDb() {
        db.close()
    }

    @Test
    fun testAppNameAndDeveloperCredit() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        val devCredit = context.getString(R.string.developer_credit)

        assertEquals("IRQ Download", appName)
        assertTrue(devCredit.contains("Eng. Mohammed Shaheed Al-A'ajibi"))
    }

    @Test
    fun testArabicLocalization() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config = android.content.res.Configuration(context.resources.configuration).apply {
            setLocale(java.util.Locale("ar"))
        }
        val arContext = context.createConfigurationContext(config)
        val arHome = arContext.getString(R.string.nav_home)
        val arTagline = arContext.getString(R.string.app_tagline)

        assertEquals("الرئيسية", arHome)
        assertTrue(arTagline.contains("الجيل المتقدم"))
    }

    @Test
    fun testFormatUtils() {
        assertEquals("0 B", FormatUtils.formatBytes(0))
        assertEquals("1.0 MB", FormatUtils.formatBytes(1024 * 1024))
        assertEquals("1.00 GB", FormatUtils.formatBytes(1024L * 1024L * 1024L))
        assertEquals("01:00", FormatUtils.formatDuration(60))
        assertEquals("01:00:00", FormatUtils.formatDuration(3600))
        assertEquals("5.00 MB/s", FormatUtils.formatSpeed(5 * 1024 * 1024))
    }

    @Test
    fun testRoomDatabasePersistence() = runBlocking {
        val dao = db.downloadDao()
        val item = MediaDownload(
            title = "Test Video",
            sourceUrl = "https://example.com/test.mp4",
            downloadUrl = "https://example.com/stream.mp4",
            mediaType = MediaType.VIDEO,
            quality = "1080p",
            containerFormat = "mp4",
            thumbnailUrl = null,
            totalBytes = 50_000_000L,
            downloadedBytes = 0L,
            status = DownloadStatus.QUEUED
        )

        val id = dao.insert(item)
        val saved = dao.getDownloadByIdSync(id)

        assertNotNull(saved)
        assertEquals("Test Video", saved?.title)
        assertEquals(DownloadStatus.QUEUED, saved?.status)

        // Update progress
        dao.update(saved!!.copy(progressPercent = 50, downloadedBytes = 25_000_000L, status = DownloadStatus.DOWNLOADING))
        val updated = dao.getDownloadByIdSync(id)
        assertEquals(50, updated?.progressPercent)
        assertEquals(DownloadStatus.DOWNLOADING, updated?.status)
    }

    @Test
    fun testMediaExtractorYouTubeUrl() = runBlocking {
        val result = MediaExtractor.extract("https://www.youtube.com/watch?v=jNQXAC9IVRw")
        assertTrue(result.isSuccess)
        val meta = result.getOrNull()
        assertNotNull(meta)
        assertTrue(meta!!.title.isNotBlank())
        assertTrue(meta.formats.isNotEmpty())
        assertTrue(meta.formats.any { it.mediaType == MediaType.VIDEO })
        assertTrue(meta.formats.any { it.mediaType == MediaType.AUDIO })

        val videoFormat = meta.formats.first { it.mediaType == MediaType.VIDEO }
        val resolvedVideoUrl = com.example.engine.extractor.SaveTubeYouTubeEngine.resolveYouTubeStreamForDownload(
            streamUrl = videoFormat.streamUrl,
            sourceUrl = "https://www.youtube.com/watch?v=jNQXAC9IVRw",
            isAudio = false,
            preferredQuality = "360p"
        )
        assertNotNull(resolvedVideoUrl)
        assertTrue(resolvedVideoUrl!!.startsWith("http"))
    }

    @Test
    fun testMediaExtractorInstagramReel() = runBlocking {
        val result = MediaExtractor.extract("https://www.instagram.com/reel/DOvzTywjPGN/")
        assertTrue(result.isSuccess)
        val meta = result.getOrNull()
        assertNotNull(meta)
        assertTrue(meta!!.formats.isNotEmpty())
        val firstStream = meta.formats.first().streamUrl
        assertTrue(firstStream.startsWith("http"))
    }

    @Test
    fun testMediaExtractorFacebookVideo() = runBlocking {
        // Test Facebook extraction
        val fbUrl = "https://www.facebook.com/facebook/videos/10153231379946729/"
        val fbRes = MediaExtractor.extract(fbUrl)
        assertTrue(fbRes.isSuccess)
        val fbMeta = fbRes.getOrNull()
        assertNotNull(fbMeta)
        assertTrue(fbMeta!!.formats.isNotEmpty())
        println("=== FB Title: ${fbMeta.title}")
        println("=== FB First Stream: ${fbMeta.formats.first().streamUrl}")

        // Test OK.ru extraction
        val okUrl = "https://ok.ru/video/16237163776629"
        val okRes = MediaExtractor.extract(okUrl)
        assertTrue(okRes.isSuccess)
        val okMeta = okRes.getOrNull()
        assertNotNull(okMeta)
        assertTrue(okMeta!!.formats.isNotEmpty())
        println("=== OK Title: ${okMeta.title}")
        println("=== OK First Stream: ${okMeta.formats.first().streamUrl}")
    }

    @Test
    fun testMediaExtractorDirectVideoUrl() = runBlocking {
        val result = MediaExtractor.extract("https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4")
        assertTrue(result.isSuccess)
        val meta = result.getOrNull()
        assertNotNull(meta)
        assertEquals(MediaType.VIDEO, meta!!.formats.first().mediaType)
    }

    @Test
    fun testSanitizeAndExtractUrl() {
        val rawPastedText = "Watch this amazing TikTok! https://www.tiktok.com/@user/video/1234567890 check it out"
        val extracted = MediaExtractor.sanitizeAndExtractUrl(rawPastedText)
        assertEquals("https://www.tiktok.com/@user/video/1234567890", extracted)

        val rawArabicShare = "شاهد هذا الفيديو المميز https://www.facebook.com/reel/9876543210 من فيسبوك"
        val extractedAr = MediaExtractor.sanitizeAndExtractUrl(rawArabicShare)
        assertEquals("https://www.facebook.com/reel/9876543210", extractedAr)

        val directUrl = "https://www.instagram.com/reel/C2Vf4XvO3Wz/"
        val extractedDirect = MediaExtractor.sanitizeAndExtractUrl(directUrl)
        assertEquals("https://www.instagram.com/reel/C2Vf4XvO3Wz/", extractedDirect)

        val okRuUrl = "فيديو رائع من موقع أوكي https://ok.ru/video/1234567890123 تابعه الآن"
        val extractedOk = MediaExtractor.sanitizeAndExtractUrl(okRuUrl)
        assertEquals("https://ok.ru/video/1234567890123", extractedOk)

        val ytUrl = "Check this clip https://youtu.be/dQw4w9WgXcQ on YouTube"
        val extractedYt = MediaExtractor.sanitizeAndExtractUrl(ytUrl)
        assertEquals("https://youtu.be/dQw4w9WgXcQ", extractedYt)
    }

    @Test
    fun testAllVideoQualitiesAndBrowserSessionPersistence() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config = android.content.res.Configuration(context.resources.configuration).apply {
            setLocale(java.util.Locale("ar"))
        }
        val arContext = context.createConfigurationContext(config)
        assertEquals("فتح عبر المتصفح", arContext.getString(R.string.btn_open_in_browser))

        // Verify BrowserSessionManager saves and restores login states and cookies
        com.example.util.BrowserSessionManager.init(context)
        com.example.util.BrowserSessionManager.savePlatformLoginSession(
            context = context,
            platformOrUrl = "https://www.instagram.com",
            accountIdentifier = "user@example.com",
            customCookieOrToken = "sessionid=test_sess_123; ds_user_id=999"
        )
        assertTrue(com.example.util.BrowserSessionManager.isDomainLoggedIn("https://www.instagram.com/reel/123"))
        assertEquals("user@example.com", com.example.util.BrowserSessionManager.getLoggedInAccountName("instagram.com"))
        val cookieHeader = com.example.util.BrowserSessionManager.getCookieHeaderForUrl("https://www.instagram.com")
        assertNotNull(cookieHeader)
        assertTrue(cookieHeader!!.contains("sessionid=test_sess_123"))

        // Verify all requested qualities (1080p, 720p, 480p, 360p, 240p, 120p) are available
        val directResult = MediaExtractor.extract("https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4")
        val directMeta = directResult.getOrNull()
        assertNotNull(directMeta)
        val qualities = directMeta!!.formats.map { it.resolutionOrQuality }
        assertTrue(qualities.contains("1080p"))
        assertTrue(qualities.contains("720p"))
        assertTrue(qualities.contains("480p"))
        assertTrue(qualities.contains("360p"))
        assertTrue(qualities.contains("240p"))
        assertTrue(qualities.contains("120p"))
    }
}
