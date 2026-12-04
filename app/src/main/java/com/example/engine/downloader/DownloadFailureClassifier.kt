package com.example.engine.downloader

import java.io.IOException
import java.net.URI

enum class DownloadFailureKind {
    URL_EXPIRED,
    INVALID_MEDIA_URL,
    REQUEST_CONTEXT_MISMATCH,
    UNSUPPORTED_PROTOCOL,
    ACCESS_DENIED,
    AUTHENTICATION_REQUIRED,
    TRACK_DOWNLOAD_FAILED,
    NETWORK_ERROR,
    MUXING_FAILED
}

data class DownloadFailureInfo(
    val kind: DownloadFailureKind,
    val httpStatus: Int? = null,
    val retryable: Boolean = false
)

class ClassifiedDownloadException(
    val failure: DownloadFailureInfo,
    message: String,
    val failedTrackType: String? = null,
    cause: Throwable? = null
) : IOException(message, cause)

object DownloadFailureClassifier {
    fun classifyHttp(
        status: Int,
        mediaUrl: String,
        responseHint: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): DownloadFailureInfo {
        val urlFailure = classifyUrl(mediaUrl)
        if (urlFailure != null) return urlFailure

        if (isExpired(mediaUrl, nowMs) || status == 410 ||
            responseHint.contains("url expired", true) ||
            responseHint.contains("signature expired", true)
        ) {
            return DownloadFailureInfo(DownloadFailureKind.URL_EXPIRED, status, retryable = true)
        }
        if (responseHint.contains("request context mismatch", true) ||
            responseHint.contains("user-agent mismatch", true) ||
            responseHint.contains("not available in this context", true)
        ) {
            return DownloadFailureInfo(DownloadFailureKind.REQUEST_CONTEXT_MISMATCH, status, retryable = true)
        }
        if (responseHint.contains("sign in", true) ||
            responseHint.contains("login required", true) ||
            responseHint.contains("authentication required", true)
        ) {
            return DownloadFailureInfo(DownloadFailureKind.AUTHENTICATION_REQUIRED, status)
        }

        return when (status) {
            401 -> DownloadFailureInfo(DownloadFailureKind.AUTHENTICATION_REQUIRED, status)
            403 -> DownloadFailureInfo(DownloadFailureKind.ACCESS_DENIED, status)
            404 -> DownloadFailureInfo(DownloadFailureKind.INVALID_MEDIA_URL, status, retryable = true)
            in 200..299 -> DownloadFailureInfo(DownloadFailureKind.TRACK_DOWNLOAD_FAILED, status)
            else -> DownloadFailureInfo(DownloadFailureKind.TRACK_DOWNLOAD_FAILED, status)
        }
    }

    fun classifyNetwork(error: IOException): DownloadFailureInfo =
        DownloadFailureInfo(DownloadFailureKind.NETWORK_ERROR, retryable = true)

    fun classify(
        error: Throwable,
        mediaUrl: String,
        stage: String = "DOWNLOAD"
    ): DownloadFailureInfo {
        if (error is ClassifiedDownloadException) return error.failure
        val message = error.message.orEmpty()
        val lower = message.lowercase()
        if (stage.equals("MUXING", true) || lower.contains("mux")) return classifyMuxing()
        if (lower.contains("sign in") || lower.contains("login required") ||
            lower.contains("authentication required")
        ) {
            return DownloadFailureInfo(DownloadFailureKind.AUTHENTICATION_REQUIRED)
        }
        val status = Regex("""http(?:\s+error)?\s+(\d{3})""", RegexOption.IGNORE_CASE)
            .find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (status != null) return classifyHttp(status, mediaUrl, message)
        if (error is IOException) return classifyNetwork(error)
        if (lower.contains("unsupported protocol") || lower.contains("protocol is not supported")) {
            return DownloadFailureInfo(DownloadFailureKind.UNSUPPORTED_PROTOCOL)
        }
        if (lower.contains("expired url") || lower.contains("url expired")) {
            return DownloadFailureInfo(DownloadFailureKind.URL_EXPIRED, retryable = true)
        }
        return classifyUrl(mediaUrl)
            ?: DownloadFailureInfo(DownloadFailureKind.TRACK_DOWNLOAD_FAILED)
    }

    fun classifyMuxing(): DownloadFailureInfo =
        DownloadFailureInfo(DownloadFailureKind.MUXING_FAILED)

    fun classifyUrl(mediaUrl: String): DownloadFailureInfo? {
        val uri = runCatching { URI(mediaUrl) }.getOrNull()
            ?: return DownloadFailureInfo(DownloadFailureKind.INVALID_MEDIA_URL)
        if (uri.scheme.isNullOrBlank() || uri.host.isNullOrBlank()) {
            return DownloadFailureInfo(DownloadFailureKind.INVALID_MEDIA_URL)
        }
        if (uri.scheme !in setOf("http", "https")) {
            return DownloadFailureInfo(DownloadFailureKind.UNSUPPORTED_PROTOCOL)
        }
        return null
    }

    fun isExpired(mediaUrl: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        return expiryTimestampMs(mediaUrl)?.let { it <= nowMs } ?: false
    }

    fun expiryTimestampMs(mediaUrl: String): Long? {
        val query = runCatching { URI(mediaUrl).rawQuery.orEmpty() }.getOrDefault("")
        val params = query.split('&').mapNotNull { entry ->
            val key = entry.substringBefore('=').lowercase()
            val value = entry.substringAfter('=', "")
            key.takeIf { it.isNotBlank() }?.let { it to value }
        }.toMap()
        val expirySeconds = listOf("expire", "expires", "x-expires")
            .firstNotNullOfOrNull { params[it]?.toLongOrNull() }
            ?: return null
        return if (expirySeconds < 10_000_000_000L) expirySeconds * 1000L else expirySeconds
    }
}
