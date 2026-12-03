package com.example.engine.extractor.multi

import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import java.util.concurrent.ConcurrentHashMap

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
    val detectedAt: Long = System.currentTimeMillis()
)

/**
 * Shared in-memory store for verified media candidates detected by the built-in WebView
 * (via network request interception + DOM media observer).
 * Filters out ads, tracking pixels, and HTML/JSON endpoints.
 */
object BrowserMediaSnifferStore {

    private val candidatesByStream = ConcurrentHashMap<String, BrowserMediaCandidate>()
    private val drmFlagsByPage = ConcurrentHashMap<String, Boolean>()

    private val adOrTrackerHints = listOf(
        "doubleclick.net", "googlesyndication", "google-analytics", "analytics.",
        "pixel.", "ads.", "/ad/", "/ads/", "adservice", "telemetry", "beacon",
        "favicon.ico", "blank.gif", "1x1", "sprite", "emoji", "avatar_default",
        "/rsrc.php/", "static.cdninstagram.com/rsrc"
    )

    fun markDrmDetected(pageUrl: String) {
        drmFlagsByPage[normalizeKey(pageUrl)] = true
    }

    fun isDrmDetected(pageUrl: String): Boolean = drmFlagsByPage[normalizeKey(pageUrl)] == true

    fun recordCandidate(candidate: BrowserMediaCandidate): Boolean {
        val cleanStream = candidate.streamUrl.trim()
        if (!cleanStream.startsWith("http://", true) && !cleanStream.startsWith("https://", true)) {
            return false
        }
        val lower = cleanStream.lowercase()
        if (adOrTrackerHints.any { lower.contains(it) }) return false
        if (MediaValidationEngine.isWebpageShareUrl(cleanStream, candidate.pageUrl)) return false

        candidatesByStream[cleanStream] = candidate
        return true
    }

    fun getAllForPage(pageUrl: String, mediaIdHint: String = ""): List<BrowserMediaCandidate> {
        val key = normalizeKey(pageUrl)
        return candidatesByStream.values
            .filter { item ->
                val samePage = normalizeKey(item.pageUrl) == key
                val sameId = mediaIdHint.isNotBlank() &&
                    (item.mediaIdHint == mediaIdHint || item.pageUrl.contains(mediaIdHint))
                samePage || sameId
            }
            .sortedByDescending { it.detectedAt }
    }

    fun getValidMediaForPage(pageUrl: String, mediaIdHint: String = ""): List<BrowserMediaCandidate> {
        return getAllForPage(pageUrl, mediaIdHint).filter { !it.isCoverOrThumbnail }
    }

    fun clearForPage(pageUrl: String) {
        val key = normalizeKey(pageUrl)
        candidatesByStream.entries.removeIf { normalizeKey(it.value.pageUrl) == key }
        drmFlagsByPage.remove(key)
    }

    fun clearAll() {
        candidatesByStream.clear()
        drmFlagsByPage.clear()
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
                estimatedSizeBytes = c.estimatedSizeBytes.coerceAtLeast(
                    when (c.mediaType) {
                        MediaType.AUDIO -> 2_000_000L
                        MediaType.IMAGE -> 800_000L
                        MediaType.VIDEO -> 10_000_000L
                    }
                ),
                streamUrl = c.streamUrl,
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
        return url.trim().substringBefore("#").substringBefore("?").trimEnd('/').lowercase()
    }
}
