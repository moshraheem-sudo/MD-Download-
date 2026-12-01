package com.example.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import com.example.data.model.MediaDownload
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
        val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(matched?.timestampMs ?: System.currentTimeMillis()))
        val deviceStr = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})"

        return buildString {
            appendLine("=== IRQ Download Bug Report ===")
            appendLine("Time: $timeStr")
            appendLine("Device: $deviceStr")
            appendLine("Stage: ${matched?.stage ?: "DOWNLOAD"}")
            appendLine("Platform: ${detectPlatform(item.sourceUrl.ifBlank { item.downloadUrl })}")
            appendLine("Title: ${item.title}")
            appendLine("MediaType: ${item.mediaType.name} | Quality: ${item.quality} | Format: ${item.containerFormat}")
            appendLine("Source URL: ${item.sourceUrl}")
            appendLine("Stream URL: ${item.downloadUrl.take(320)}")
            appendLine("Error: ${item.errorMessage ?: matched?.errorMessage ?: "Unknown error"}")
            if (matched != null) {
                appendLine("Exception: ${matched.errorClass}")
                if (matched.extra.isNotBlank()) appendLine("Extra: ${matched.extra}")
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
            appendLine("Source URL: $url")
            appendLine("Error: $errorMessage")
            if (matched != null) {
                appendLine("Exception: ${matched.errorClass}")
                if (matched.extra.isNotBlank()) appendLine("Extra: ${matched.extra}")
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
}
