package com.example.engine.extractor.multi

import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class BrowserCandidateKind { VIDEO, AUDIO, IMAGE, THUMBNAIL, VIDEO_ONLY, AUDIO_ONLY, HLS_MANIFEST, DASH_MANIFEST, UNKNOWN }

data class BrowserMediaCandidate(
    val id: String,
    val pageUrl: String,
    val streamUrl: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val mediaType: MediaType,
    val mimeType: String,
    val containerFormat: String,
    val qualityLabel: String,
    val estimatedSizeBytes: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val hasAudio: Boolean = true,
    val hasVideo: Boolean = true,
    val isCoverOrThumbnail: Boolean = false,
    val isManifest: Boolean = false,
    val mediaIdHint: String = "",
    val navigationId: Long = 0L,
    val verified: Boolean = false,
    val contentId: String = "",
    val detectedAt: Long = System.currentTimeMillis(),
    val audioStreamUrl: String? = null,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val requestHeaders: Map<String, String> = emptyMap()
) {
    val kind: BrowserCandidateKind get() = when {
        isCoverOrThumbnail -> BrowserCandidateKind.THUMBNAIL
        containerFormat == "m3u8" -> BrowserCandidateKind.HLS_MANIFEST
        containerFormat == "mpd" -> BrowserCandidateKind.DASH_MANIFEST
        mediaType == MediaType.IMAGE -> BrowserCandidateKind.IMAGE
        hasVideo && !hasAudio -> BrowserCandidateKind.VIDEO_ONLY
        hasAudio && !hasVideo -> BrowserCandidateKind.AUDIO_ONLY
        hasVideo -> BrowserCandidateKind.VIDEO
        hasAudio -> BrowserCandidateKind.AUDIO
        else -> BrowserCandidateKind.UNKNOWN
    }
}

/**
 * Shared in-memory store for verified media candidates detected by the built-in WebView
 * (via network request interception + DOM media observer).
 * Filters out ads, tracking pixels, and HTML/JSON endpoints.
 */
object BrowserMediaSnifferStore {

    private val _media = MutableStateFlow<List<BrowserMediaCandidate>>(emptyList())
    val media = _media.asStateFlow()
    @Volatile var navigationId: Long = 0L
        private set
    @Volatile private var activePage = ""

    @Synchronized fun beginPage(url: String, force: Boolean = false): Long {
        val key = normalizeKey(url)
        if (force || key != activePage) {
            navigationId++
            activePage = key
            candidatesByStream.clear()
            drmFlagsByPage.clear()
            publish()
        }
        return navigationId
    }

    fun isCurrent(url: String, token: Long) = token == navigationId && normalizeKey(url) == activePage
    fun contentKey(c: BrowserMediaCandidate): String = c.contentId.ifBlank { c.mediaIdHint }.ifBlank { c.streamUrl }
    fun visibleForNavigation(candidates: List<BrowserMediaCandidate>, token: Long): List<BrowserMediaCandidate> =
        candidates.filter { it.navigationId == token && isCurrent(it.pageUrl, token) }
    private fun publish() { _media.value = candidatesByStream.values.filter { !it.isCoverOrThumbnail }.sortedBy { it.id } }

    private val candidatesByStream = ConcurrentHashMap<String, BrowserMediaCandidate>()
    private val drmFlagsByPage = ConcurrentHashMap<String, Boolean>()

    private val adOrTrackerHints = listOf(
        "doubleclick.net", "googlesyndication", "google-analytics", "analytics.",
        "pixel.", "ads.", "/ad/", "/ads/", "adservice", "telemetry", "beacon",
        "favicon.ico", "blank.gif", "1x1", "sprite", "emoji", "avatar_default",
        "/rsrc.php/", "static.cdninstagram.com/rsrc"
    )

    @Synchronized fun markDrmDetected(pageUrl: String) {
        drmFlagsByPage[normalizeKey(pageUrl)] = true
        candidatesByStream.entries.removeIf { normalizeKey(it.value.pageUrl) == normalizeKey(pageUrl) }
        publish()
    }

    fun isDrmDetected(pageUrl: String): Boolean = drmFlagsByPage[normalizeKey(pageUrl)] == true

    @Synchronized fun recordCandidate(candidate: BrowserMediaCandidate): Boolean {
        if (!candidate.verified || !isCurrent(candidate.pageUrl, candidate.navigationId)) return false
        if (isDrmDetected(candidate.pageUrl)) return false
        val cleanStream = candidate.streamUrl.trim()
        if (Regex("""\.(ts|m4s|cmfv|cmfa)(?:[?#]|$)""", RegexOption.IGNORE_CASE).containsMatchIn(cleanStream)) return false
        if (!cleanStream.startsWith("http://", true) && !cleanStream.startsWith("https://", true)) {
            return false
        }
        val lower = cleanStream.lowercase()
        if (adOrTrackerHints.any { lower.contains(it) }) return false
        if (MediaValidationEngine.isWebpageShareUrl(cleanStream, candidate.pageUrl)) return false

        if (candidatesByStream.size >= 96 && !candidatesByStream.containsKey(cleanStream)) return false
        candidatesByStream[cleanStream] = candidate
        publish()
        return true
    }

    fun getAllForPage(pageUrl: String, mediaIdHint: String = ""): List<BrowserMediaCandidate> {
        if (normalizeKey(pageUrl) != activePage) return emptyList()
        return candidatesByStream.values.filter { isCurrent(it.pageUrl, it.navigationId) }.sortedByDescending { it.detectedAt }
    }

    fun getValidMediaForPage(pageUrl: String, mediaIdHint: String = ""): List<BrowserMediaCandidate> {
        return getAllForPage(pageUrl, mediaIdHint).filter { !it.isCoverOrThumbnail }
    }

    @Synchronized fun clearForPage(pageUrl: String) {
        val key = normalizeKey(pageUrl)
        candidatesByStream.entries.removeIf { normalizeKey(it.value.pageUrl) == key }
        drmFlagsByPage.remove(key)
        publish()
    }

    @Synchronized fun clearAll() {
        candidatesByStream.clear()
        drmFlagsByPage.clear()
        navigationId++
        activePage = ""
        publish()
    }

    fun toMediaMetadata(
        pageUrl: String,
        canonicalUrl: String = pageUrl,
        mediaId: String = "",
        fallbackTitle: String = "Browser Detected Media"
    ): MediaMetadata? {
        val valid = getValidMediaForPage(pageUrl, mediaId)
        if (valid.isEmpty()) return null

        val all = getAllForPage(pageUrl, mediaId)
        val thumb = valid.firstNotNullOfOrNull { it.thumbnailUrl }
            ?: all.firstOrNull { it.isCoverOrThumbnail }?.streamUrl

        val formats = valid.mapIndexed { idx, c ->
            MediaFormatOption(
                formatId = "browser_${idx}_${c.containerFormat}",
                mediaType = c.mediaType,
                label = "${c.qualityLabel} (${c.containerFormat.uppercase()})",
                resolutionOrQuality = c.qualityLabel,
                containerFormat = c.containerFormat,
                estimatedSizeBytes = c.estimatedSizeBytes,
                streamUrl = c.streamUrl,
                audioStreamUrl = c.audioStreamUrl,
                hasAudio = c.hasAudio,
                hasVideo = c.hasVideo,
                width = c.width,
                height = c.height,
                protocol = if (c.isManifest) c.containerFormat else "https",
                extractorName = "AuthenticatedBrowserEngine"
            )
        }

        val title = valid.firstOrNull { it.title.isNotBlank() }?.title ?: fallbackTitle
        return MediaMetadata(
            url = pageUrl,
            canonicalUrl = canonicalUrl,
            mediaId = mediaId.ifBlank { null },
            title = title,
            author = "Browser Session",
            durationSeconds = 0L,
            thumbnailUrl = thumb,
            formats = formats,
            extractorName = "AuthenticatedBrowserEngine"
        )
    }

    private fun normalizeKey(url: String): String {
        return url.trim().trimEnd('/')
    }
}
