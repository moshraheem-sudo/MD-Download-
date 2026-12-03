package com.example

import com.example.data.model.MediaType
import com.example.engine.extractor.MediaExtractor
import com.example.engine.extractor.threads.ThreadsMediaExtractionEngine
import com.example.ui.browser.BrowserWebViewEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThreadsEngineTest {

    @Test
    fun testRsrcPhpUiSoundsAreFilteredOutInBrowser() {
        val rejectedMp3 = BrowserWebViewEngine.classifyNetworkRequest(
            "https://static.cdninstagram.com/rsrc.php/yZ/r/RrdRxxpsgqr.mp3",
            "audio/mpeg",
            "https://www.threads.com/share/BAFYu_MweL",
            "Threads"
        )
        assertNull(rejectedMp3)
    }

    @Test
    fun testThreadsShareLinkExtractsRealVideoNotAudioStub() = runBlocking {
        val url = "https://www.threads.com/share/BAFYu_MweL"
        assertTrue(ThreadsMediaExtractionEngine.isThreadsUrl(url))
        val res = MediaExtractor.extract(url)
        assertTrue("Expected Threads extraction success, got ${res.exceptionOrNull()}", res.isSuccess)
        val meta = res.getOrThrow()
        val videos = meta.formats.filter { it.mediaType == MediaType.VIDEO }
        assertTrue("Expected at least 1 VIDEO format, got ${meta.formats}", videos.isNotEmpty())
        assertFalse(videos.first().streamUrl.contains("/rsrc.php/"))
        assertTrue(videos.first().streamUrl.contains(".mp4"))
    }
}
