package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.model.MediaDownload
import com.example.data.model.MediaType
import com.example.engine.downloader.YtDlpDownloadEngine
import com.example.engine.downloader.MediaMuxerHelper
import com.example.engine.extractor.multi.YtDlpFallbackEngine
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YtDlpCompletedOutputDeviceTest {
    @Test fun completedDownloadReplacesPreviousFileOnlyAfterVerification() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        YtDlpFallbackEngine.init(context)
        val directory = File(context.cacheDir, "ytdlp-completed-output-test").apply { mkdirs() }
        val output = File(directory, "trailer.mp4")
        output.writeText("previous completed file")
        val url = "https://media.w3.org/2010/05/sintel/trailer.mp4"
        val item = MediaDownload(912347L, "Sintel trailer", url, url, MediaType.VIDEO, "HD", "mp4", null)
        try {
            val result = YtDlpDownloadEngine.download(context, item, output, "irq-complete-device-test") { }
            assertTrue(result == output && output.length() > 1024L)
            assertTrue(MediaMuxerHelper.verifyMediaFilePlayable(output, false))
        } finally {
            directory.listFiles()?.forEach { it.delete() }
            directory.delete()
        }
    }
}
