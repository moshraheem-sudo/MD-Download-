package com.example.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import com.example.BuildConfig
import com.example.data.model.MediaDownload
import com.example.engine.downloader.DownloadDiagnosticsStore
import com.example.engine.downloader.DownloadFailureClassifier
import com.example.engine.downloader.MediaMuxerHelper
import com.example.engine.extractor.multi.MediaSessionManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.net.URI
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Developer-focused Error Diagnostics & Bug Report Helper for IRQ Download.
 * Captures exact extraction/download failures with platform, URL, exception type,
 * and compact stack trace so users can inspect and copy exact error reports.
 */
object ErrorDiagnosticsHelper {

    data class DiagnosticEvent(
        val timestampMs: Long,
        val stage: String,
        val platform: String,
        val url: String,
        val errorClass: String,
        val errorMessage: String,
        val extra: String,
        val stackSnippet: String
    )

    private const val MAX_EVENTS = 30
    private val recentEvents = ConcurrentLinkedDeque<DiagnosticEvent>()

    fun detectPlatform(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("dailymotion.com") || lower.contains("dai.ly") || lower.contains("dmcdn.net") -> "Dailymotion"
            lower.contains("youtube.com") || lower.contains("youtu.be") -> "YouTube"
            lower.contains("instagram.com") || lower.contains("instagr.am") -> "Instagram"
            lower.contains("facebook.com") || lower.contains("fb.watch") || lower.contains("fb.com") -> "Facebook"
            lower.contains("tiktok.com") -> "TikTok"
            lower.contains("twitter.com") || lower.contains("x.com") -> "X (Twitter)"
            lower.contains("ok.ru") || lower.contains("odnoklassniki.ru") -> "OK.ru"
            lower.contains("pinterest.") || lower.contains("pin.it") -> "Pinterest"
            lower.contains("reddit.com") || lower.contains("redd.it") -> "Reddit"
            lower.contains("vimeo.com") -> "Vimeo"
            lower.startsWith("magnet:") || lower.endsWith(".torrent", true) -> "Torrent"
            else -> "Universal/Web"
        }
    }

    fun recordError(
        stage: String,
        url: String,
        error: Throwable?,
        extra: String = ""
    ) {
        val errClass = error?.javaClass?.simpleName ?: "UnknownError"
        val errMsg = error?.localizedMessage ?: error?.message ?: "No error message"
        val stack = error?.stackTrace
            ?.filter { it.className.startsWith("com.example") }
            ?.take(6)
            ?.joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
            .orEmpty()

        val event = DiagnosticEvent(
            timestampMs = System.currentTimeMillis(),
            stage = stage,
            platform = detectPlatform(url),
            url = url.trim(),
            errorClass = errClass,
            errorMessage = errMsg,
            extra = extra,
            stackSnippet = stack
        )
        recentEvents.addFirst(event)
        while (recentEvents.size > MAX_EVENTS) {
            recentEvents.pollLast()
        }
    }

    fun findLatestForUrl(url: String): DiagnosticEvent? {
        val clean = url.trim()
        return recentEvents.firstOrNull { it.url == clean }
            ?: recentEvents.firstOrNull { clean.isNotBlank() && it.url.contains(clean, true) }
    }

    fun formatDownloadBugReport(item: MediaDownload): String {
        val matched = findLatestForUrl(item.sourceUrl)
        val diagnostics = DownloadDiagnosticsStore.get(item.id)
        val tracks = item.downloadUrl.split(MediaMuxerHelper.MUX_SEPARATOR, limit = 2)
        val expiryTimes = tracks.mapNotNull(DownloadFailureClassifier::expiryTimestampMs)
        val expiryStatus = diagnostics?.urlExpiryStatus?.takeIf { it != "NOT_CHECKED" }
            ?: when {
                expiryTimes.isEmpty() -> "NOT_DECLARED"
                expiryTimes.any { it <= (matched?.timestampMs ?: System.currentTimeMillis()) } -> "EXPIRED_AT_FAILURE"
                else -> "FUTURE_AT_FAILURE"
            }
        val videoFormatId = safeFormatId(item.selectedFormatId)
            ?: extractItag(tracks.firstOrNull().orEmpty())
        val audioFormatId = tracks.getOrNull(1)?.let(::extractItag)
        val extra = matched?.extra.orEmpty()
        val httpStatus = diagnostics?.httpStatus ?: extraValue(extra, "httpStatus")?.toIntOrNull()
        val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(matched?.timestampMs ?: System.currentTimeMillis()))
        val deviceStr = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})"

        return buildString {
            appendLine("=== IRQ Download Bug Report ===")
            appendLine("App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Build Commit: ${BuildConfig.BUILD_COMMIT}")
            appendLine("Time: $timeStr")
            appendLine("Device: $deviceStr")
            appendLine("Stage: ${matched?.stage ?: "DOWNLOAD"}")
            appendLine("Platform: ${detectPlatform(item.sourceUrl.ifBlank { item.downloadUrl })}")
            appendLine("Source Host: ${safeHost(item.sourceUrl)}")
            appendLine("Media ID: ${extractYouTubeId(item.sourceUrl) ?: "unknown"}")
            appendLine("Title: ${item.title}")
            appendLine("MediaType: ${item.mediaType.name} | Quality: ${item.quality} | Format: ${item.containerFormat}")
            appendLine("Extraction Engine: ${item.extractionEngine.ifBlank { "UNKNOWN" }}")
            appendLine("Download Engine: ${diagnostics?.downloadEngine ?: extraValue(extra, "downloadEngine") ?: "UNKNOWN"}")
            appendLine("yt-dlp Version: ${com.example.engine.extractor.multi.YtDlpFallbackEngine.getVersionSummary()}")
            appendLine("FFmpeg Availability: ${com.example.engine.extractor.multi.YtDlpFallbackEngine.getFfmpegStatus()}")
            appendLine("Video Format ID: ${videoFormatId ?: "unknown"}")
            appendLine("Audio Format ID: ${audioFormatId ?: "unknown"}")
            appendLine("Selected Protocol: ${safeField(item.selectedProtocol.ifBlank { "unknown" })}")
            appendLine("Failed Track Type: ${diagnostics?.failedTrackType ?: extraValue(extra, "failedTrack") ?: "UNKNOWN"}")
            appendLine("HTTP Status: ${httpStatus ?: "unknown"}")
            appendLine("URL Expiration Status: $expiryStatus")
            appendLine("Recovery Attempts: ${diagnostics?.recoveryAttempts ?: 0}")
            appendLine("Recovery Result: ${diagnostics?.recoveryResult ?: "NOT_RECORDED"}")
            appendLine("Fallback Attempted: ${diagnostics?.fallbackAttempted ?: false}")
            appendLine("Fallback Result: ${diagnostics?.fallbackResult ?: "NOT_RECORDED"}")
            appendLine("Downloaded Bytes: ${diagnostics?.downloadedBytes ?: item.downloadedBytes}")
            appendLine("Muxing Result: ${diagnostics?.muxingResult ?: "NOT_RECORDED"}")
            appendLine("Final File Verification: ${diagnostics?.finalFileVerification ?: "NOT_RECORDED"}")
            appendLine("Stream Host: ${safeHost(tracks.firstOrNull().orEmpty())}")
            appendLine("Error: ${safeText(item.errorMessage ?: matched?.errorMessage ?: "Unknown error")}")
            if (matched != null) {
                appendLine("Exception: ${matched.errorClass}")
                val safeExtra = safeDiagnosticExtra(matched.extra)
                if (safeExtra.isNotBlank()) appendLine("Extra: $safeExtra")
                if (matched.stackSnippet.isNotBlank()) appendLine("Trace: ${matched.stackSnippet}")
            }
            appendLine("===============================")
        }
    }

    fun formatExtractionBugReport(url: String, errorMessage: String): String {
        val matched = findLatestForUrl(url)
        val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(matched?.timestampMs ?: System.currentTimeMillis()))
        val deviceStr = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})"

        return buildString {
            appendLine("=== IRQ Download Extraction Bug Report ===")
            appendLine("Time: $timeStr")
            appendLine("Device: $deviceStr")
            appendLine("Stage: ${matched?.stage ?: "EXTRACTION"}")
            appendLine("Platform: ${detectPlatform(url)}")
            appendLine("Source Host: ${safeHost(url)}")
            appendLine("Media ID: ${extractYouTubeId(url) ?: "unknown"}")
            appendLine("Error: ${safeText(errorMessage)}")
            if (matched != null) {
                appendLine("Exception: ${matched.errorClass}")
                val safeExtra = safeDiagnosticExtra(matched.extra)
                if (safeExtra.isNotBlank()) appendLine("Extra: $safeExtra")
                if (matched.stackSnippet.isNotBlank()) appendLine("Trace: ${matched.stackSnippet}")
            }
            appendLine("==========================================")
        }
    }

    fun copyReportToClipboard(context: Context, label: String, report: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, report))
        Toast.makeText(context, "تم نسخ تفاصيل الخلل للحافظة بنجاح", Toast.LENGTH_SHORT).show()
    }

    private fun safeHost(raw: String): String {
        val host = runCatching { URI(raw).host.orEmpty() }.getOrDefault("")
        if (host.isBlank()) return "redacted"
        return if (host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))) "[IP redacted]" else host
    }

    private fun extractYouTubeId(raw: String): String? =
        Regex("""(?:v=|youtu\.be/|/shorts/)([A-Za-z0-9_-]{11})""")
            .find(raw)?.groupValues?.getOrNull(1)

    private fun extractItag(raw: String): String? =
        Regex("""[?&]itag=(\d+)""").find(raw)?.groupValues?.getOrNull(1)

    private fun safeFormatId(raw: String): String? =
        raw.takeIf { it.matches(Regex("""[A-Za-z0-9._-]{1,64}""")) && !it.startsWith("yt_savetube_") }

    private fun safeField(raw: String): String =
        raw.take(48).filter { it.isLetterOrDigit() || it in "._- " }.ifBlank { "unknown" }

    private fun extraValue(extra: String, key: String): String? =
        extra.split(',').firstOrNull { it.trim().startsWith("$key=") }
            ?.substringAfter('=')?.trim()

    private fun safeDiagnosticExtra(extra: String): String {
        val allowed = setOf(
            "type",
            "quality",
            "format",
            "extractionEngine",
            "downloadEngine",
            "failure",
            "httpStatus",
            "failedTrack"
        )
        return extra.split(',').mapNotNull { entry ->
            val key = entry.substringBefore('=').trim()
            val value = entry.substringAfter('=', "").trim()
            if (key in allowed && value.isNotBlank()) "$key=${safeField(value)}" else null
        }.joinToString(", ")
    }

    private fun safeText(raw: String): String {
        val noUrls = raw.replace(Regex("""https?://\S+""", RegexOption.IGNORE_CASE), "[URL redacted]")
        val noIps = noUrls.replace(Regex("""\b\d{1,3}(\.\d{1,3}){3}\b"""), "[IP redacted]")
        return MediaSessionManager.redactSensitiveUrl(noIps).take(500)
    }
}
