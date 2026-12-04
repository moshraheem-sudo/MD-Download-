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
    assertFalse(report.contains(testUrl))
    assertTrue(report.contains("Source Host: www.dailymotion.com"))
  }

  @Test
  fun securityGuard_blocksUnsafeSchemesSsrfAndPathTraversal() {
    assertNull(com.example.util.SecurityGuard.sanitizeExternalUrl("javascript:alert(1)"))
    assertNull(com.example.util.SecurityGuard.sanitizeExternalUrl("file:///etc/passwd"))
    assertNull(com.example.util.SecurityGuard.sanitizeExternalUrl("http://127.0.0.1:8080/admin"))
    assertNull(com.example.util.SecurityGuard.sanitizeExternalUrl("http://192.168.1.1/"))
    assertNull(com.example.util.SecurityGuard.sanitizeExternalUrl("http://169.254.169.254/latest/meta-data/"))

    assertEquals(
      "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
      com.example.util.SecurityGuard.sanitizeExternalUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
    )
    assertEquals(
      "magnet:?xt=urn:btih:123456",
      com.example.util.SecurityGuard.sanitizeExternalUrl("magnet:?xt=urn:btih:123456")
    )

    val safeName = com.example.util.SecurityGuard.sanitizeFileName("../../secret/video:test?.mp4")
    assertFalse(safeName.contains(".."))
    assertFalse(safeName.contains("/"))
    assertFalse(safeName.contains("\\"))
  }
}
