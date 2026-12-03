package com.example.engine.extractor.threads

import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.extractor.multi.BrowserMediaSnifferStore
import com.example.engine.extractor.multi.MediaSessionManager
import com.example.engine.extractor.multi.MediaValidationEngine
import com.example.engine.extractor.multi.SmartUrlResolver
import com.example.util.BrowserSessionManager
import com.example.util.SecurityGuard
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit

/**
 * Dedicated Threads (threads.com / threads.net) Media Extraction Engine.
 * Resolves /share/... links and extracts real post video_versions & carousel media
 * from Threads SSR payload while ignoring static UI assets (/rsrc.php/).
 */
object ThreadsMediaExtractionEngine {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .cookieJar(BrowserSessionManager.persistentCookieJar)
            .build()
    }

    private val POST_ID_REGEX = Regex("""/(?:post|t)/([A-Za-z0-9_-]+)""")

    fun isThreadsUrl(rawUrl: String): Boolean {
        val lower = rawUrl.trim().lowercase()
        return lower.contains("threads.com") || lower.contains("threads.net")
    }

    fun extract(rawUrl: String): Result<MediaMetadata> {
        val safeUrl = SecurityGuard.sanitizeExternalUrl(rawUrl.trim())
            ?: return Result.failure(IllegalArgumentException("رابط Threads غير صالح أو غير آمن."))
        if (!isThreadsUrl(safeUrl)) {
            return Result.failure(IllegalArgumentException("الرابط ليس من منصة Threads."))
        }

        // Check if built-in WebView already captured valid media for this post
        val browserHit = BrowserMediaSnifferStore.toMediaMetadata(
            pageUrl = safeUrl,
            canonicalUrl = safeUrl,
            fallbackTitle = "Threads Post"
        )
        if (browserHit != null && browserHit.formats.any { !it.isCoverOnly }) {
            return Result.success(browserHit)
        }

        return runCatching {
            val reqBuilder = Request.Builder()
                .url(safeUrl)
                .header("User-Agent", MediaSessionManager.DESKTOP_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Site", "none")
                .header("Sec-Fetch-Dest", "document")

            BrowserSessionManager.getCookieHeaderForUrl(safeUrl)?.let { cookie ->
                reqBuilder.header("Cookie", cookie)
            }

            var finalUrl = safeUrl
            val html = client.newCall(reqBuilder.build()).execute().use { resp ->
                finalUrl = resp.request.url.toString()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Threads HTTP ${resp.code}")
                }
                resp.body?.string().orEmpty()
            }

            if (html.isBlank()) {
                throw IllegalStateException("تعذر قراءة محتوى صفحة Threads.")
            }

            val canonical = SmartUrlResolver.stripTrackingParams(finalUrl)
            val mediaId = POST_ID_REGEX.find(canonical)?.groupValues?.getOrNull(1)
            parseThreadsHtml(html = html, sourceUrl = safeUrl, canonicalUrl = canonical, mediaId = mediaId)
        }
    }

    internal fun parseThreadsHtml(
        html: String,
        sourceUrl: String,
        canonicalUrl: String,
        mediaId: String?
    ): MediaMetadata {
        val formats = mutableListOf<MediaFormatOption>()
        val seenUrls = linkedSetOf<String>()

        val title = extractMetaContent(html, "og:title")
            ?.let { decodeEntities(it) }
            ?.ifBlank { null }
            ?: "Threads Video"

        val thumb = extractMetaContent(html, "og:image")
            ?.let { decodeEntities(it) }
            ?.takeIf { it.startsWith("http", true) && !it.contains("/rsrc.php/") }

        // 1. Parse video_versions arrays from Threads SSR JSON (pure-Kotlin regex + JSON-safe)
        val videoVersionsRegex = Regex(""""video_versions"\s*:\s*\[([^\]]+)\]""")
        val itemRegex = Regex("""\{[^{}]*"url"\s*:\s*"([^"]+)"[^{}]*\}""")
        val heightRegex = Regex(""""height"\s*:\s*(\d+)""")
        val widthRegex = Regex(""""width"\s*:\s*(\d+)""")
        for (match in videoVersionsRegex.findAll(html)) {
            val inner = match.groupValues.getOrNull(1) ?: continue
            for (itemMatch in itemRegex.findAll(inner)) {
                val objStr = itemMatch.value
                val rawStream = unescapeJsonUrl(itemMatch.groupValues[1])
                if (!isValidThreadsMediaUrl(rawStream, sourceUrl)) continue
                if (!seenUrls.add(rawStream)) continue

                val width = widthRegex.find(objStr)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 720
                val height = heightRegex.find(objStr)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1280
                val qualityLabel = if (height > 0) "${height}p HD" else "HD MP4"
                formats.add(
                    MediaFormatOption(
                        formatId = "threads_vid_${formats.size}_${height}p",
                        mediaType = MediaType.VIDEO,
                        label = "$qualityLabel MP4 (Threads)",
                        resolutionOrQuality = qualityLabel,
                        containerFormat = "mp4",
                        estimatedSizeBytes = 12_000_000L,
                        streamUrl = rawStream,
                        hasAudio = true,
                        hasVideo = true,
                        width = width,
                        height = height,
                        extractorName = "ThreadsMediaExtractionEngine"
                    )
                )
            }
        }

        // 2. Fallback: og:video tag if present
        if (formats.none { it.mediaType == MediaType.VIDEO }) {
            val ogVideo = extractMetaContent(html, "og:video")
                ?: extractMetaContent(html, "og:video:secure_url")
            val cleanOgVid = ogVideo?.let { decodeEntities(it) }.orEmpty()
            if (isValidThreadsMediaUrl(cleanOgVid, sourceUrl) && seenUrls.add(cleanOgVid)) {
                formats.add(
                    MediaFormatOption(
                        formatId = "threads_og_mp4",
                        mediaType = MediaType.VIDEO,
                        label = "Threads Video (MP4)",
                        resolutionOrQuality = "HD MP4",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 12_000_000L,
                        streamUrl = cleanOgVid,
                        hasAudio = true,
                        hasVideo = true,
                        extractorName = "ThreadsMediaExtractionEngine"
                    )
                )
            }
        }

        // 3. Fallback: image_versions2 / og:image if no video was found (photo post)
        if (formats.isEmpty() && !thumb.isNullOrBlank() && seenUrls.add(thumb)) {
            formats.add(
                MediaFormatOption(
                    formatId = "threads_img_0",
                    mediaType = MediaType.IMAGE,
                    label = "Threads Photo (JPG)",
                    resolutionOrQuality = "Original Photo",
                    containerFormat = "jpg",
                    estimatedSizeBytes = 1_500_000L,
                    streamUrl = thumb,
                    hasAudio = false,
                    hasVideo = false,
                    extractorName = "ThreadsMediaExtractionEngine"
                )
            )
        }

        if (formats.isEmpty()) {
            throw IllegalStateException("لم يتم العثور على فيديو أو صورة صالحة في منشور Threads. جرب فتحه عبر المتصفح المدمج.")
        }

        return MediaMetadata(
            url = sourceUrl,
            canonicalUrl = canonicalUrl,
            mediaId = mediaId,
            title = title,
            author = "Threads",
            durationSeconds = 0L,
            thumbnailUrl = thumb,
            formats = formats,
            extractorName = "ThreadsMediaExtractionEngine"
        )
    }

    private fun isValidThreadsMediaUrl(url: String, sourceUrl: String): Boolean {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
        val lower = url.lowercase()
        if (lower.contains("/rsrc.php/") || lower.contains("static.cdninstagram.com/rsrc")) return false
        if (MediaValidationEngine.isWebpageShareUrl(url, sourceUrl)) return false
        return true
    }

    private fun extractMetaContent(html: String, property: String): String? {
        val p1 = Regex("""<meta[^>]+property=["']$property["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)
        if (!p1.isNullOrBlank()) return p1
        return Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+property=["']$property["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)
    }

    private fun unescapeJsonUrl(raw: String): String {
        return raw.trim()
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("\\u0025", "%")
            .replace("\\u003d", "=")
            .replace("&amp;", "&")
    }

    private fun decodeEntities(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&#064;", "@")
            .replace("&#x40;", "@")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .trim()
    }
}
