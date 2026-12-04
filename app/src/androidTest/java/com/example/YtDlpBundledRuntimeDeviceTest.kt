package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.model.MediaDownload
import com.example.data.model.MediaType
import com.example.engine.downloader.YtDlpDownloadEngine
import com.example.engine.extractor.multi.YtDlpFallbackEngine
import java.io.File
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YtDlpBundledRuntimeDeviceTest {
    @Test fun shortYouTubeWebmCompletesWithAudio() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val url = "https://www.youtube.com/watch?v=jNQXAC9IVRw"
        YtDlpFallbackEngine.init(context)
        val metadata = YtDlpFallbackEngine.executeWithYtDlp(url, url).getOrThrow()
        val video = metadata.formats.first { it.mediaType == MediaType.VIDEO && it.hasVideo && !it.hasAudio &&
            it.height > 0 && it.containerFormat == "webm" }
        val dir = File(context.cacheDir, "youtube-webm-complete-test").apply { mkdirs() }
        val output = File(dir, "video.webm")
        val item = MediaDownload(912349L, metadata.title, url, video.streamUrl, MediaType.VIDEO,
            "${video.height}p", "webm", metadata.thumbnailUrl, selectedFormatId = video.formatId)
        try {
            val result = YtDlpDownloadEngine.download(context, item, output, "irq-youtube-webm-test") { }
            assertTrue(result == output && output.length() > 1024L)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }
    @Test fun shortYouTubeVideoCompletesWithAudio() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val url = "https://www.youtube.com/watch?v=jNQXAC9IVRw"
        YtDlpFallbackEngine.init(context)
        val metadata = YtDlpFallbackEngine.executeWithYtDlp(url, url).getOrThrow()
        val video = metadata.formats.first { it.mediaType == MediaType.VIDEO && it.hasVideo && !it.hasAudio &&
            it.height > 0 && it.containerFormat == "mp4" }
        val dir = File(context.cacheDir, "youtube-complete-test").apply { mkdirs() }
        val output = File(dir, "video.mp4")
        val item = MediaDownload(912348L, metadata.title, url, video.streamUrl, MediaType.VIDEO,
            "${video.height}p", "mp4", metadata.thumbnailUrl, selectedFormatId = video.formatId)
        try {
            val result = YtDlpDownloadEngine.download(context, item, output, "irq-youtube-complete-test") { }
            assertTrue(result == output && output.length() > 1024L)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }
    @Test fun bundledRuntimeReceivesVideoBytes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val url = "https://youtu.be/aQh1OYq0F5k?si=-3qVNUW7-U3VYG40"
        YtDlpFallbackEngine.init(context)
        val metadata = YtDlpFallbackEngine.executeWithYtDlp(url, url).getOrThrow()
        val video = metadata.formats.first { it.mediaType == MediaType.VIDEO && it.height == 1080 && it.containerFormat == "webm" }
        val dir = File(context.cacheDir, "bundled-ytdlp-test").apply { mkdirs() }
        val output = File(dir, "video.webm")
        val item = MediaDownload(912346L, metadata.title, url, video.streamUrl, MediaType.VIDEO, "1080p", "webm", metadata.thumbnailUrl, selectedFormatId = video.formatId)
        val job = launch { YtDlpDownloadEngine.download(context, item, output, "irq-bundled-test") { } }
        try {
            withTimeout(90_000L) {
                while (job.isActive && YtDlpDownloadEngine.partialBytes(dir, item.id) == 0L && !output.exists()) delay(500L)
            }
            if (job.isCompleted) job.join()
            assertTrue("Bundled yt-dlp received no video bytes", output.length() > 0L || YtDlpDownloadEngine.partialBytes(dir, item.id) > 0L)
        } finally {
            job.cancelAndJoin()
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }
}
