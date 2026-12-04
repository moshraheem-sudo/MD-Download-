package com.example

import android.content.Context
import com.example.data.model.MediaDownload
import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.downloader.DownloadEngineKind
import com.example.engine.downloader.DownloadDiagnosticsStore
import com.example.engine.downloader.DownloadFailureClassifier
import com.example.engine.downloader.DownloadFailureKind
import com.example.engine.downloader.MultiDownloadEngineRouter
import com.example.engine.downloader.YouTubeDownloadMode
import com.example.engine.downloader.YouTubeDownloadSettings
import com.example.engine.downloader.YtDlpDownloadEngine
import com.example.engine.extractor.multi.SmartRecoveryEngine
import com.example.engine.extractor.multi.YtDlpFallbackEngine
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YouTubeDownloadEngineTest {

    @Test
    fun ytDlpRequiresReportedFinalPathAndRejectsOtherFiles() {
        val dir = Files.createTempDirectory("irq-ytdlp-output").toFile()
        try {
            val completed = File(dir, ".irq-ytdlp-42.webm").apply { writeBytes(ByteArray(1024)) }
            val stale = File(dir, ".irq-ytdlp-42.mp4").apply { writeBytes(ByteArray(1024)) }
            assertEquals(completed.canonicalFile, YtDlpDownloadEngine.resolveCompletedOutput(
                "[download] finished\nIRQ_FINAL_PATH:${completed.absolutePath}\n", dir, 42L
            ))
            assertTrue(runCatching { YtDlpDownloadEngine.resolveCompletedOutput("[download] finished", dir, 42L) }.isFailure)
            assertTrue(runCatching { YtDlpDownloadEngine.resolveCompletedOutput("IRQ_FINAL_PATH:${stale.absolutePath}.part", dir, 42L) }.isFailure)
            assertTrue(runCatching { YtDlpDownloadEngine.resolveCompletedOutput("IRQ_FINAL_PATH:${File(dir.parentFile, "outside.webm").absolutePath}", dir, 42L) }.isFailure)
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun http403IsAccessDeniedUnlessExpiryOrContextMismatchIsExplicit() {
        val now = System.currentTimeMillis()
        val currentUrl = "https://cdn.example.test/video?expire=${(now / 1000L) + 3600L}"
        val normal403 = DownloadFailureClassifier.classifyHttp(403, currentUrl, "Forbidden", now)
        assertEquals(DownloadFailureKind.ACCESS_DENIED, normal403.kind)
        assertFalse(normal403.retryable)

        val expiredUrl = "https://cdn.example.test/video?expire=${(now / 1000L) - 60L}"
        assertEquals(
            DownloadFailureKind.URL_EXPIRED,
            DownloadFailureClassifier.classifyHttp(403, expiredUrl, nowMs = now).kind
        )
        assertEquals(
            DownloadFailureKind.REQUEST_CONTEXT_MISMATCH,
            DownloadFailureClassifier.classifyHttp(
                403,
                currentUrl,
                responseHint = "Request context mismatch",
                nowMs = now
            ).kind
        )
        assertTrue(
            SmartRecoveryEngine.shouldRecoverDownload(
                DownloadFailureClassifier.classifyHttp(
                    403,
                    currentUrl,
                    responseHint = "Request context mismatch",
                    nowMs = now
                )
            )
        )
        assertEquals(
            DownloadFailureKind.ACCESS_DENIED,
            DownloadFailureClassifier.classify(
                IOException("HTTP Error 403: Forbidden"),
                currentUrl
            ).kind
        )
        assertEquals(
            DownloadFailureKind.ACCESS_DENIED,
            DownloadFailureClassifier.classify(
                IllegalStateException("ERROR: unable to download video data: HTTP Error 403: Forbidden"),
                "https://www.youtube.com/watch?v=abcdefghijk"
            ).kind
        )
    }

    @Test
    fun mockWebServer403DoesNotTriggerRecoveryClassification() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden"))
        server.start()
        try {
            val response = OkHttpClient().newCall(
                Request.Builder().url(server.url("/media")).build()
            ).execute()
            val failure = try {
                DownloadFailureClassifier.classifyHttp(
                    response.code,
                    server.url("/media").toString(),
                    response.message
                )
            } finally {
                response.close()
            }
            assertEquals(DownloadFailureKind.ACCESS_DENIED, failure.kind)
            assertFalse(failure.retryable)
            assertFalse(SmartRecoveryEngine.shouldRecoverDownload(failure))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun formatSelectionKeepsRequestedHeightAndPairsSeparateAudio() {
        val item = mediaDownload(
            sourceUrl = "https://www.youtube.com/watch?v=abcdefghijk",
            quality = "1080p FHD",
            selectedFormatId = "299"
        )
        val selection = YtDlpDownloadEngine.selectFormats(item, metadataWith1080p())
        assertEquals("299+140", selection.selector)
        assertEquals("299", selection.videoFormatId)
        assertEquals("140", selection.audioFormatId)
    }

    @Test
    fun unavailableRequestedQualityIsReportedInsteadOfSilentlyLoweringIt() {
        val item = mediaDownload(
            sourceUrl = "https://www.youtube.com/watch?v=abcdefghijk",
            quality = "1080p",
            selectedFormatId = "yt_savetube_1080p"
        )
        val error = runCatching {
            YtDlpDownloadEngine.selectFormats(item, metadataWith720p())
        }.exceptionOrNull()
        assertTrue(error is YtDlpDownloadEngine.FormatUnavailableException)
        assertTrue(error?.message.orEmpty().contains("720p"))
    }

    @Test
    fun automaticEngineUsesYtDlpForYoutubeOnly() {
        val context: Context = RuntimeEnvironment.getApplication()
        YouTubeDownloadSettings.setMode(context, YouTubeDownloadMode.AUTOMATIC)
        assertEquals(
            DownloadEngineKind.YT_DLP,
            MultiDownloadEngineRouter.select(
                context,
                mediaDownload("https://youtu.be/abcdefghijk", "1080p")
            )
        )
        YouTubeDownloadSettings.setMode(context, YouTubeDownloadMode.YT_DLP)
        assertEquals(
            DownloadEngineKind.NATIVE,
            MultiDownloadEngineRouter.select(
                context,
                mediaDownload("https://www.tiktok.com/@demo/video/123", "1080p")
            )
        )
        assertFalse(
            MultiDownloadEngineRouter.mayFallbackToYtDlp(
                context,
                mediaDownload("https://www.tiktok.com/@demo/video/123", "1080p"),
                DownloadEngineKind.HLS,
                DownloadFailureKind.UNSUPPORTED_PROTOCOL
            )
        )
    }

    @Test
    fun mobileYoutubeWatchUrlIsCanonicalizedForYtDlp() {
        assertEquals(
            "https://www.youtube.com/watch?v=GF39z8PEKdI",
            YtDlpFallbackEngine.canonicalYouTubeWatchUrl(
                "https://m.youtube.com/watch?v=GF39z8PEKdI&feature=share"
            )
        )
        assertEquals(
            "https://www.youtube.com/watch?v=GF39z8PEKdI",
            YtDlpFallbackEngine.canonicalYouTubeWatchUrl(
                "https://youtu.be/GF39z8PEKdI?t=12"
            )
        )
        assertEquals(
            "https://www.youtube.com/watch?v=GF39z8PEKdI",
            YtDlpFallbackEngine.canonicalYouTubeWatchUrl(
                "https://youtu.be/GF39z8PEKdI?si=share-tracking-token"
            )
        )
    }

    @Test
    fun oneReExtractionCountsAsOneRecoveryAttempt() {
        val id = System.nanoTime()
        DownloadDiagnosticsStore.begin(
            id,
            mediaDownload("https://youtu.be/abcdefghijk", "1080p"),
            DownloadEngineKind.DASH
        )
        DownloadDiagnosticsStore.recordRecovery(id, "REEXTRACTING")
        DownloadDiagnosticsStore.recordRecovery(id, "REFRESHED")
        assertEquals(1, DownloadDiagnosticsStore.get(id)?.recoveryAttempts)
    }

    private fun metadataWith1080p(): MediaMetadata = metadataWithVideo(
        videoFormatId = "299",
        height = 1080
    )

    private fun metadataWith720p(): MediaMetadata = metadataWithVideo(
        videoFormatId = "136",
        height = 720
    )

    private fun metadataWithVideo(videoFormatId: String, height: Int): MediaMetadata = MediaMetadata(
        url = "https://www.youtube.com/watch?v=abcdefghijk",
        title = "Authorized test media",
        author = "Test",
        durationSeconds = 12L,
        thumbnailUrl = null,
        formats = listOf(
            MediaFormatOption(
                formatId = videoFormatId,
                mediaType = MediaType.VIDEO,
                label = "${height}p MP4",
                resolutionOrQuality = "${height}p",
                containerFormat = "mp4",
                estimatedSizeBytes = 100L,
                streamUrl = "https://cdn.example.test/video?itag=$videoFormatId",
                hasAudio = false,
                hasVideo = true,
                videoCodec = "avc1.640028",
                height = height
            ),
            MediaFormatOption(
                formatId = "140",
                mediaType = MediaType.AUDIO,
                label = "M4A audio",
                resolutionOrQuality = "Audio",
                containerFormat = "m4a",
                estimatedSizeBytes = 20L,
                streamUrl = "https://cdn.example.test/audio?itag=140",
                hasAudio = true,
                hasVideo = false,
                audioCodec = "mp4a.40.2"
            )
        )
    )

    private fun mediaDownload(
        sourceUrl: String,
        quality: String,
        selectedFormatId: String = ""
    ) = MediaDownload(
        title = "Authorized test media",
        sourceUrl = sourceUrl,
        downloadUrl = "https://cdn.example.test/video.mp4",
        mediaType = MediaType.VIDEO,
        quality = quality,
        containerFormat = "mp4",
        thumbnailUrl = null,
        selectedFormatId = selectedFormatId
    )
}
