package com.example

import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.ui.browser.BrowserWebViewEngine
import com.example.engine.extractor.multi.BrowserMediaSnifferStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class BrowserPlaybackDeviceTest {
    @Test fun eventDrivenObservationPreservesVideoPlaybackAndSpaNavigation() {
        val page = "https://example.org/irq-fixture"
        val candidate = CountDownLatch(1)
        val web = AtomicReference<WebView>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val view = WebView(activity); web.set(view); activity.setContentView(view)
                BrowserMediaSnifferStore.beginPage(page)
                BrowserWebViewEngine.configureWebView(view, activity, { view.url.orEmpty() }, { "Fixture" },
                    onPageStarted = {}, onPageFinished = { _, _, _ -> }, onProgressChanged = {},
                    onCandidateCaptured = { if (it.streamUrl.contains("trailer.mp4")) candidate.countDown() }, onDrmDetected = {})
                view.loadDataWithBaseURL(page, """<html><body><video id="v" width="300" autoplay muted playsinline controls src="https://media.w3.org/2010/05/sintel/trailer.mp4"></video></body></html>""", "text/html", "UTF-8", null)
            }
            assertTrue("DOM media event was not captured", candidate.await(35, TimeUnit.SECONDS))
            fun readTime(): Double {
                val ready = CountDownLatch(1); val value = AtomicReference("0")
                scenario.onActivity { web.get().evaluateJavascript("document.getElementById('v').currentTime") { value.set(it); ready.countDown() } }
                assertTrue(ready.await(5, TimeUnit.SECONDS)); return value.get().toDoubleOrNull() ?: 0.0
            }
            val before = readTime()
            Thread.sleep(1800)
            val after = readTime()
            assertTrue("Playback did not advance: $before -> $after", after > before)
            val previous = BrowserMediaSnifferStore.navigationId
            scenario.onActivity { web.get().evaluateJavascript("history.pushState({},'', '/irq-fixture-next')", null) }
            val deadline = System.currentTimeMillis() + 5000
            while (BrowserMediaSnifferStore.navigationId == previous && System.currentTimeMillis() < deadline) Thread.sleep(100)
            assertTrue("SPA navigation was not observed", BrowserMediaSnifferStore.navigationId > previous)
            scenario.onActivity { BrowserWebViewEngine.release(web.get()); web.get().destroy() }
        }
    }
}
