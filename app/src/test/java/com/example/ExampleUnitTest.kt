package com.example

import org.junit.Assert.*
import org.junit.Test

/**
 * Example local unit test, which will execute on the development machine (host).
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
class ExampleUnitTest {
  @Test
  fun addition_isCorrect() {
    assertEquals(4, 2 + 2)
  }

  @Test
  fun errorDiagnosticsHelper_formatsAndTracksErrors() {
    val testUrl = "https://www.dailymotion.com/video/xc1b3d2"
    assertEquals("Dailymotion", com.example.util.ErrorDiagnosticsHelper.detectPlatform(testUrl))
    assertEquals("X (Twitter)", com.example.util.ErrorDiagnosticsHelper.detectPlatform("https://x.com/user/status/123"))
    assertEquals("OK.ru", com.example.util.ErrorDiagnosticsHelper.detectPlatform("https://ok.ru/video/123"))

    val ex = IllegalStateException("Empty HLS playlist (HTTP 403)")
    com.example.util.ErrorDiagnosticsHelper.recordError("DOWNLOAD", testUrl, ex, "quality=720p")
    val recorded = com.example.util.ErrorDiagnosticsHelper.findLatestForUrl(testUrl)
    assertNotNull(recorded)
    assertEquals("Dailymotion", recorded!!.platform)
    assertEquals("IllegalStateException", recorded.errorClass)

    val report = com.example.util.ErrorDiagnosticsHelper.formatExtractionBugReport(testUrl, "Empty HLS playlist (HTTP 403)")
    assertTrue(report.contains("Platform: Dailymotion"))
    assertTrue(report.contains("Empty HLS playlist (HTTP 403)"))
    assertTrue(report.contains(testUrl))
  }
}
