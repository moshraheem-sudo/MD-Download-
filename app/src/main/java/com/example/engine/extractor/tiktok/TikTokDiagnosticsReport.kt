package com.example.engine.extractor.tiktok

import com.example.engine.extractor.multi.MediaSessionManager

data class TikTokDiagnosticsReport(
    val sourceUrl: String,
    val canonicalUrl: String,
    val platform: String = "TikTok",
    val mediaId: String,
    val httpStatus: Int,
    val redirectCount: Int,
    val contentType: String = "",
    val expectedMediaType: String = "VIDEO",
    val nativeExtractorResult: String,
    val ytDlpInitStatus: String,
    val ytDlpVersion: String,
    val fallbackResult: String,
    val loginRequired: Boolean = false,
    val sessionStatus: String = "GUEST",
    val browserExtractionAttempted: Boolean = false,
    val browserMediaCandidates: Int = 0,
    val validVideoCandidates: Int,
    val validAudioCandidates: Int,
    val validImageCandidates: Int,
    val rejectedCandidates: List<String>,
    val finalErrorCode: String,
    val failureReason: String?,
    val extractionDurationMs: Long
) {
    fun toFormattedReport(): String = buildString {
        appendLine("=== IRQ TikTok V3 Extraction Diagnostics ===")
        appendLine("Source URL: ${MediaSessionManager.redactSensitiveUrl(sourceUrl)}")
        appendLine("Canonical URL: ${MediaSessionManager.redactSensitiveUrl(canonicalUrl)}")
        appendLine("Platform: $platform | Media ID: ${mediaId.ifBlank { "N/A" }} | Expected: $expectedMediaType")
        appendLine("HTTP Status: $httpStatus | Redirect Count: $redirectCount | Content-Type: $contentType")
        appendLine("Native Extractor Result: $nativeExtractorResult")
        appendLine("yt-dlp Init Status: $ytDlpInitStatus | yt-dlp Version: $ytDlpVersion")
        appendLine("Fallback Result: $fallbackResult")
        appendLine("Login Required: $loginRequired | Session Status: $sessionStatus")
        appendLine("Browser Extraction Attempted: $browserExtractionAttempted | Browser Media Candidates: $browserMediaCandidates")
        appendLine("Valid Candidates -> Video: $validVideoCandidates | Audio: $validAudioCandidates | Image: $validImageCandidates")
        appendLine("Rejected Candidates (${rejectedCandidates.size}): ${rejectedCandidates.joinToString("; ") { MediaSessionManager.redactSensitiveUrl(it) }}")
        appendLine("Final Error Code: $finalErrorCode | Extraction Duration: ${extractionDurationMs}ms")
        if (!failureReason.isNullOrBlank()) {
            appendLine("Failure Reason: ${MediaSessionManager.redactSensitiveUrl(failureReason)}")
        }
    }
}

object TikTokDiagnosticsStore {
    @Volatile
    var lastReport: TikTokDiagnosticsReport? = null
}
