package com.example.engine.extractor.okru

/**
 * Accurate classification of OK.ru (Odnoklassniki) extraction failures.
 * Prevents misclassifying network, rate-limit, or JSON parsing errors as private/protected content.
 */
enum class OkRuErrorType {
    INVALID_URL,
    NETWORK_ERROR,
    RATE_LIMITED,
    CONTENT_UNAVAILABLE,
    COPYRIGHT_RESTRICTED,
    LOGIN_REQUIRED_OR_PRIVATE,
    NO_PUBLIC_MEDIA_FOUND,
    PARSE_ERROR
}

class OkRuExtractionException(
    val errorType: OkRuErrorType,
    val userMessageEn: String,
    val userMessageAr: String,
    cause: Throwable? = null
) : Exception(userMessageAr, cause)

enum class OkRuContentKind {
    VIDEO,
    VIDEO_EMBED,
    LIVE,
    MOBILE_VIDEO,
    STATUS_OR_POST,
    UNKNOWN
}

data class OkRuUrlInfo(
    val rawUrl: String,
    val normalizedUrl: String,
    val canonicalUrl: String,
    val videoId: String,
    val kind: OkRuContentKind
)

data class OkRuVideoStream(
    val qualityName: String, // ultra, quad, full, hd, sd, low, lowest, mobile
    val url: String,
    val container: String = "mp4", // mp4, webm, m3u8, mpd
    val height: Int = 0,
    val bandwidth: Long = 0L,
    val isHls: Boolean = false,
    val isDash: Boolean = false,
    val audioUrl: String? = null
)

data class OkRuParsedPayload(
    val title: String? = null,
    val thumbnailUrl: String? = null,
    val durationSeconds: Long = 0L,
    val publisherName: String? = null,
    val publisherId: String? = null,
    val videoId: String? = null,
    val metadataUrl: String? = null,
    val isLive: Boolean = false,
    val errorHint: String? = null,
    val streams: List<OkRuVideoStream> = emptyList(),
    val hlsManifestUrl: String? = null,
    val dashManifestUrl: String? = null
)
