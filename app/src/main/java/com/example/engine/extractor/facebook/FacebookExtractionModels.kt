package com.example.engine.extractor.facebook

/**
 * Accurate classification of Facebook extraction failures.
 * Avoids misclassifying network, rate-limit, or HTML parse failures as "private/login required".
 */
enum class FacebookErrorType {
    INVALID_URL,
    NETWORK_ERROR,
    RATE_LIMITED,
    CONTENT_UNAVAILABLE,
    LOGIN_REQUIRED_OR_PRIVATE,
    NO_PUBLIC_MEDIA_FOUND,
    PARSE_ERROR
}

class FacebookExtractionException(
    val errorType: FacebookErrorType,
    val userMessageEn: String,
    val userMessageAr: String,
    cause: Throwable? = null
) : Exception(userMessageAr, cause)

enum class FacebookContentKind {
    WATCH,
    REEL,
    VIDEO,
    POST,
    SHARE_V,
    SHARE_R,
    SHARE_P,
    FB_WATCH,
    STORY,
    UNKNOWN
}

data class FacebookUrlInfo(
    val rawUrl: String,
    val normalizedUrl: String,
    val canonicalUrl: String,
    val videoId: String,
    val shareToken: String,
    val kind: FacebookContentKind
)

data class FacebookDashTrack(
    val url: String,
    val isVideo: Boolean,
    val width: Int = 0,
    val height: Int = 0,
    val bandwidth: Long = 0L,
    val mimeType: String = "",
    val codecs: String = ""
)

data class FacebookParsedPayload(
    val title: String? = null,
    val description: String? = null,
    val thumbnailUrl: String? = null,
    val durationSeconds: Long = 0L,
    val publisherName: String? = null,
    val publisherId: String? = null,
    val canonicalUrl: String? = null,
    val extractedVideoId: String? = null,
    val hdUrls: List<String> = emptyList(),
    val sdUrls: List<String> = emptyList(),
    val dashVideoTracks: List<FacebookDashTrack> = emptyList(),
    val dashAudioTracks: List<FacebookDashTrack> = emptyList()
)
