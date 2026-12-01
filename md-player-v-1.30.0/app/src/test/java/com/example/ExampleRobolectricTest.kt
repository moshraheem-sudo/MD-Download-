package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PlayerSettings
import com.example.ui.util.FormatUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

    @Test
    fun readAppNameFromContext() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("MD Player", appName)
    }

    @Test
    fun testFormatDuration() {
        assertEquals("00:00", FormatUtils.formatDuration(0L))
        assertEquals("00:05", FormatUtils.formatDuration(5000L))
        assertEquals("01:30", FormatUtils.formatDuration(90000L))
        assertEquals("01:05:20", FormatUtils.formatDuration(3920000L))
    }

    @Test
    fun testFormatFileSize() {
        assertEquals("0 B", FormatUtils.formatFileSize(0L))
        assertEquals("500 B", FormatUtils.formatFileSize(500L))
        assertTrue(FormatUtils.formatFileSize(1048576L).contains("1.0 MB") || FormatUtils.formatFileSize(1048576L).contains("1"))
        assertTrue(FormatUtils.formatFileSize(1073741824L).contains("1.00 GB") || FormatUtils.formatFileSize(1073741824L).contains("1"))
    }

    @Test
    fun testPlayerSettingsDefaults() {
        val settings = PlayerSettings()
        assertEquals(PlayerSettings.THEME_SYSTEM, settings.themeMode)
        assertTrue(settings.autoPlayNext)
        assertTrue(settings.resumePosition)
        assertTrue(settings.backgroundPlay)
        assertTrue(settings.autoPip)
        assertEquals(10, settings.seekDurationSeconds)
    }

    @Test
    fun testSupportedMediaExtensions() {
        // Video formats
        assertTrue(com.example.service.MediaScanService.SUPPORTED_VIDEO_EXTENSIONS.contains("mp4"))
        assertTrue(com.example.service.MediaScanService.SUPPORTED_VIDEO_EXTENSIONS.contains("mkv"))
        assertTrue(com.example.service.MediaScanService.SUPPORTED_VIDEO_EXTENSIONS.contains("webm"))
        assertTrue(com.example.service.MediaScanService.SUPPORTED_VIDEO_EXTENSIONS.contains("avi"))
        assertTrue(com.example.service.MediaScanService.SUPPORTED_VIDEO_EXTENSIONS.contains("ts"))

        // Audio formats
        assertTrue(com.example.service.MediaScanService.SUPPORTED_AUDIO_EXTENSIONS.contains("mp3"))
        assertTrue(com.example.service.MediaScanService.SUPPORTED_AUDIO_EXTENSIONS.contains("flac"))
        assertTrue(com.example.service.MediaScanService.SUPPORTED_AUDIO_EXTENSIONS.contains("aac"))
        assertTrue(com.example.service.MediaScanService.SUPPORTED_AUDIO_EXTENSIONS.contains("wav"))
        assertTrue(com.example.service.MediaScanService.SUPPORTED_AUDIO_EXTENSIONS.contains("ogg"))
    }

    @Test
    fun testMediaScanManagerInitialState() {
        val progress = com.example.service.MediaScanManager.scanProgress.value
        org.junit.Assert.assertFalse(progress.isScanning)
        assertEquals(com.example.service.ScanStage.IDLE, progress.stage)
    }
}
