package com.example

import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.engine.downloader.MediaMuxerHelper
import com.example.engine.extractor.multi.MediaValidationEngine
import com.example.engine.extractor.multi.YtDlpFallbackEngine
import com.example.data.model.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class BrowserIntelligenceDeviceTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun report(name: String, text: String) {
        val dir = File(ctx.getExternalFilesDir(null), "intelligence-tests").apply { mkdirs() }
        File(dir, name + ".txt").writeText(text)
    }
    @Test fun publicMp4HlsDashResponsesAreRecognized() {
        val samples = listOf(
            "https://media.w3.org/2010/05/sintel/trailer.mp4" to "MP4",
            "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8" to "HLS",
            "https://dash.akamaized.net/envivio/EnvivioDash3/manifest.mpd" to "DASH")
        val outcomes = samples.map { (url, expected) ->
            val r = MediaValidationEngine.validateRemoteStream(url, "https://example.org/")
            Triple(expected, r.isValid, r.detectedType)
        }
        report("public-media", outcomes.joinToString("\n"))
        outcomes.forEach { (expected, valid, detected) -> assertTrue("$expected: $detected", valid && detected == expected) }
    }
    @Test fun actualMuxOutputContainsBothVideoAndAudioTracks() {
        val input = File(ctx.cacheDir, "sintel-test.mp4")
        val output = File(ctx.cacheDir, "sintel-mux-test.mp4")
        try {
            OkHttpClient.Builder().callTimeout(45, TimeUnit.SECONDS).build().newCall(Request.Builder()
                .url("https://media.w3.org/2010/05/sintel/trailer.mp4").build()).execute().use { response ->
                assertTrue(response.isSuccessful)
                response.body!!.byteStream().use { source -> input.outputStream().use { target -> source.copyTo(target) } }
            }
            assertTrue(MediaMuxerHelper.muxVideoAndAudio(input, input, output))
            val extractor = MediaExtractor()
            val types = try {
                extractor.setDataSource(output.absolutePath)
                (0 until extractor.trackCount).map { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty() }
            } finally { extractor.release() }
            report("mux-tracks", types.joinToString("\n"))
            assertTrue(types.any { it.startsWith("video/") }); assertTrue(types.any { it.startsWith("audio/") })
        } finally { input.delete(); output.delete() }
    }
    @Test fun embeddedYtDlpAndQuickJsRunWithPublicTestVideo() {
        YtDlpFallbackEngine.init(ctx)
        val qjs = File(ctx.applicationInfo.nativeLibraryDir, "libqjs.so")
        assertTrue("QuickJS packaged", qjs.canExecute())
        val js = ProcessBuilder(qjs.absolutePath, "-e", "console.log(1+1)").redirectErrorStream(true).start()
        assertTrue(js.waitFor(10, TimeUnit.SECONDS))
        assertEquals("2", js.inputStream.bufferedReader().readText().trim())
        val executor = Executors.newSingleThreadExecutor()
        val process = "irq-device-live-youtube"
        try {
            val result = executor.submit<com.example.data.model.MediaMetadata?> {
                YtDlpFallbackEngine.executeWithYtDlp("https://www.youtube.com/watch?v=BaW_jenozKc",
                    "https://www.youtube.com/watch?v=BaW_jenozKc", processId = process).getOrNull()
            }.get(60, TimeUnit.SECONDS)
            val video = result?.formats?.count { it.mediaType == MediaType.VIDEO } ?: 0
            val audio = result?.formats?.count { it.mediaType == MediaType.AUDIO } ?: 0
            report("youtube-live", "QuickJS: 2\nyt-dlp: ${YtDlpFallbackEngine.getStatusSummary()}\nVersion: ${YtDlpFallbackEngine.getVersionSummary()}\nVideo formats: $video\nAudio formats: $audio")
            assertTrue("Live YouTube extraction did not return video; see device report", video > 0)
        } finally { YtDlpFallbackEngine.cancel(process); executor.shutdownNow() }
    }
}
