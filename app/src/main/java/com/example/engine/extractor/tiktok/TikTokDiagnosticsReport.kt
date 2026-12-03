package com.example.engine.extractor.tiktok

import com.example.engine.extractor.multi.MediaSessionManager

data class TikTokDiagnosticsReport(
    val sourceUrl: String,
    val canonicalUrl: String,
    val redirectCount: Int,
    val httpStatus: Int,
    val contentType: String,
    val mediaId: String,
    val expectedMediaType: String,
    val nativeExtractorStatus: String,
    val ytDlpInitStatus: String,
    val ytDlpVersion: String,
    val fallbackAttempted: Boolean,
    val fallbackResult: String,
    val videoCandidates: Int,
    val audioCandidates: Int,
    val imageCandidates: Int,
    val rejectedCandidates: List<String>,
    val failureReason: String?,
    val extractionDurationMs: Long,
    val finalErrorCode: String
) {
    fun toFormattedReport(): String = buildString {
        appendLine("=== IRQ TikTok Extraction Diagnostics ===")
        appendLine("Source URL: ${MediaSessionManager.redactSensitiveUrl(sourceUrl)}")
        appendLine("Canonical URL: ${MediaSessionManager.redactSensitiveUrl(canonicalUrl)}")
        appendLine("Redirect Count: $redirectCount | HTTP Status: $httpStatus | Content-Type: $contentType")
        appendLine("Media ID: ${mediaId.ifBlank { "N/A" }} | Expected Type: $expectedMediaType")
        appendLine("Native Extractor Status: $nativeExtractorStatus")
        appendLine("yt-dlp Init Status: $ytDlpInitStatus | Version: $ytDlpVersion")
        appendLine("Fallback Attempted: $fallbackAttempted | Fallback Result: $fallbackResult")
        appendLine("Candidates -> Video: $videoCandidates | Audio: $audioCandidates | Image: $imageCandidates")
        appendLine("Rejected Candidates (${rejectedCandidates.size}): ${rejectedCandidates.joinToString("; ") { MediaSessionManager.redactSensitiveUrl(it) }}")
        appendLine("Extraction Duration: ${extractionDurationMs}ms | Final Error Code: $finalErrorCode")
        if (!failureReason.isNullOrBlank()) {
            appendLine("Failure Reason: ${MediaSessionManager.redactSensitiveUrl(failureReason)}")
        }
    }
}

object TikTokDiagnosticsStore {
    @Volatile
    var lastReport: TikTokDiagnosticsReport? = null
}
