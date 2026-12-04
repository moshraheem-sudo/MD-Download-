package com.example.engine.extractor.instagram

import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.extractor.facebook.FacebookDashAndMetadataParser
import com.example.util.BrowserSessionManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Unified Instagram Media Engine (Video, Reels, Photo, Carousel, Mixed Posts & Audio).
 *
 * Modeled after yt-dlp (`instagram.py`) & gallery-dl (`instagram.py`):
 * - Extracts real video resolutions, original photos, carousel slides in order,
 *   cover thumbnails, and genuine audio tracks.
 * - Never sends user cookies to third-party embed proxies and never accepts HTML/ad URLs as media.
 */
object InstagramUnifiedMediaEngine {

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    private const val DISCORD_BOT_UA =
        "Mozilla/5.0 (compatible; Discordbot/2.0; +https://discordapp.com)"

    private const val CACHE_TTL_MS = 4 * 60 * 1000L
    private const val MAX_CACHE_ENTRIES = 64

    private data class CachedEntry(val metadata: MediaMetadata, val cachedAtMs: Long)
    private val cache = ConcurrentHashMap<String, CachedEntry>()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Result<MediaMetadata>>>()

    private val igClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .cookieJar(BrowserSessionManager.persistentCookieJar)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    // Cookie-free HTTP/1.1 client for embed pages & mirrors (matches curl SSR embed response & never leaks user cookies)
    private val cookieFreeClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun isInstagramUrl(rawUrl: String): Boolean {
        val lower = rawUrl.lowercase()
        return lower.contains("instagram.com") || lower.contains("instagr.am")
    }

    internal fun selectBestImageCandidateUrl(
        candidates: JSONArray?,
        originalWidth: Int = 0,
        originalHeight: Int = 0
    ): String? {
        if (candidates == null) return null
        val validCandidates = (0 until candidates.length()).mapNotNull { index ->
            val candidate = candidates.optJSONObject(index) ?: return@mapNotNull null
            val url = candidate.optString("url").takeIf(::isValidMediaCdnUrl)
                ?: return@mapNotNull null
            val width = candidate.optInt("width", 0).coerceAtLeast(0)
            val height = candidate.optInt("height", 0).coerceAtLeast(0)
            Triple(url, width, height)
        }
        if (validCandidates.isEmpty()) return null

        val originalAspectRatio = if (originalWidth > 0 && originalHeight > 0) {
            originalWidth.toDouble() / originalHeight
        } else {
            null
        }
        val aspectMatchedCandidates = originalAspectRatio?.let { ratio ->
            validCandidates.filter { (_, width, height) ->
                width > 0 && height > 0 &&
                    kotlin.math.abs(width.toDouble() / height - ratio) / ratio <= 0.02
            }
        }.orEmpty()
        val candidatesToRank = aspectMatchedCandidates.ifEmpty { validCandidates }
        return candidatesToRank.maxByOrNull { (_, width, height) ->
            width.toLong() * height
        }?.first
    }

    fun extractShortcode(url: String): String {
        val patterns = listOf(
            Regex("""/(?:reel|reels|p|tv|share/reel|share/p|share/v)/([a-zA-Z0-9_-]+)"""),
            Regex("""(?:instagram\.com|instagr\.am)/(?:[a-zA-Z0-9_.-]+/)?(?:reel|reels|p|tv)/([a-zA-Z0-9_-]+)""")
        )
        for (p in patterns) {
            val m = p.find(url)?.groupValues?.getOrNull(1)
            if (!m.isNullOrBlank()) return m
        }
        return ""
    }

    fun invalidateCache(url: String) {
        val code = extractShortcode(url)
        cache.remove(url.trim())
        if (code.isNotBlank()) cache.remove("ig:$code")
    }

    suspend fun extract(
        rawUrl: String,
        bypassCache: Boolean = false
    ): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        if (!isInstagramUrl(trimmed)) {
            return@withContext Result.failure(IllegalArgumentException("رابط إنستغرام غير صالح."))
        }

        val initialCode = extractShortcode(trimmed)
        val cacheKey = if (initialCode.isNotBlank()) "ig:$initialCode" else trimmed

        if (!bypassCache) {
            cache[cacheKey]?.let { entry ->
                if (System.currentTimeMillis() - entry.cachedAtMs <= CACHE_TTL_MS) {
                    return@withContext Result.success(entry.metadata)
                }
                cache.remove(cacheKey)
            }
        }

        val newDeferred = CompletableDeferred<Result<MediaMetadata>>()
        val existing = inFlight.putIfAbsent(cacheKey, newDeferred)
        if (existing != null) {
            return@withContext existing.await()
        }

        try {
            val res = runExtraction(trimmed)
            res.onSuccess { meta ->
                if (cache.size >= MAX_CACHE_ENTRIES) {
                    cache.entries.minByOrNull { it.value.cachedAtMs }?.key?.let { cache.remove(it) }
                }
                cache[cacheKey] = CachedEntry(meta, System.currentTimeMillis())
            }
            newDeferred.complete(res)
            res
        } catch (t: Throwable) {
            val fail = Result.failure<MediaMetadata>(t)
            newDeferred.complete(fail)
            fail
        } finally {
            inFlight.remove(cacheKey, newDeferred)
        }
    }

    private fun runExtraction(rawUrl: String): Result<MediaMetadata> {
        val resolvedUrl = if (rawUrl.contains("/share/", true) || extractShortcode(rawUrl).isBlank()) {
            resolveRedirect(rawUrl)
        } else {
            rawUrl
        }
        val code = extractShortcode(resolvedUrl).ifBlank { extractShortcode(rawUrl) }
        if (code.isBlank()) {
            return Result.failure(IllegalArgumentException("تعذر تحديد معرف منشور إنستغرام. جرب الفتح في المتصفح المدمج."))
        }

        val expectedIntent = com.example.engine.extractor.multi.MediaIntentClassifier.classify(resolvedUrl)
        val formats = mutableListOf<MediaFormatOption>()
        var title = "Instagram Post ($code)"
        var author = "Instagram"
        var thumbUrl: String? = null
        var durationSec = 0L

        fun hasSatisfiedIntent(): Boolean {
            return if (expectedIntent == com.example.data.model.MediaIntentType.VIDEO) {
                formats.any { it.mediaType == MediaType.VIDEO }
            } else {
                formats.any { !it.isCoverOnly }
            }
        }

        // Strategy 1: Official Instagram GraphQL Web Info API
        val docIds = listOf("24368985919464652", "8845758582119845", "10015901848480474")
        for (docId in docIds) {
            try {
                val variablesJson = JSONObject().put("shortcode", code).toString()
                val encodedVars = URLEncoder.encode(variablesJson, StandardCharsets.UTF_8.name())
                val postBody = "av=0&__d=www&__user=0&__a=1&variables=$encodedVars&doc_id=$docId"

                val reqBuilder = Request.Builder()
                    .url("https://www.instagram.com/graphql/query")
                    .header("Accept", "*/*")
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("User-Agent", DESKTOP_UA)
                    .header("X-IG-App-ID", "936619743392459")
                    .header("X-FB-Friendly-Name", "PolarisPostActionLoadPostQueryQuery")
                    .header("X-CSRFToken", "missing")
                    .header("Referer", "https://www.instagram.com/reel/$code/")
                    .post(postBody.toRequestBody("application/x-www-form-urlencoded".toMediaType()))

                BrowserSessionManager.getCookieHeaderForUrl("https://www.instagram.com")?.let {
                    reqBuilder.header("Cookie", it)
                }

                val resp = igClient.newCall(reqBuilder.build()).execute()
                val bodyStr = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                resp.close()

                if (bodyStr.startsWith("{")) {
                    val root = JSONObject(bodyStr)
                    val dataObj = root.optJSONObject("data")
                    val webInfo = dataObj?.optJSONObject("xdt_api__v1__media__shortcode__web_info")
                    val items = webInfo?.optJSONArray("items")

                    if (items != null && items.length() > 0) {
                        val item = items.getJSONObject(0)
                        item.optJSONObject("user")?.let { u ->
                            val uName = u.optString("full_name").ifBlank { u.optString("username") }
                            if (uName.isNotBlank()) author = uName
                        }
                        item.optJSONObject("caption")?.optString("text")?.takeIf { it.isNotBlank() }?.let {
                            title = it.replace("\n", " ").trim().take(80)
                        }
                        val dur = item.optDouble("video_duration", 0.0).toLong()
                        if (dur > 0) durationSec = dur

                        val itemDimensions = item.optJSONObject("dimensions")
                        val originalWidth = item.optInt("original_width", itemDimensions?.optInt("width") ?: 0)
                        val originalHeight = item.optInt("original_height", itemDimensions?.optInt("height") ?: 0)
                        val coverCandidate = selectBestImageCandidateUrl(
                            candidates = item.optJSONObject("image_versions2")?.optJSONArray("candidates"),
                            originalWidth = originalWidth,
                            originalHeight = originalHeight
                        )
                        if (!coverCandidate.isNullOrBlank()) thumbUrl = coverCandidate

                        // 1a. Carousel (Mixed photos & videos in exact order)
                        val carousel = item.optJSONArray("carousel_media")
                        if (carousel != null && carousel.length() > 0) {
                            for (idx in 0 until carousel.length()) {
                                val slide = carousel.getJSONObject(idx)
                                val cVids = slide.optJSONArray("video_versions")
                                val cImgs = slide.optJSONObject("image_versions2")?.optJSONArray("candidates")
                                val slideDimensions = slide.optJSONObject("dimensions")
                                val slideImg = selectBestImageCandidateUrl(
                                    candidates = cImgs,
                                    originalWidth = slide.optInt(
                                        "original_width",
                                        slideDimensions?.optInt("width") ?: 0
                                    ),
                                    originalHeight = slide.optInt(
                                        "original_height",
                                        slideDimensions?.optInt("height") ?: 0
                                    )
                                ).orEmpty()
                                if (thumbUrl.isNullOrBlank() && slideImg.isNotBlank()) thumbUrl = slideImg

                                if (cVids != null && cVids.length() > 0) {
                                    val vUrl = cVids.getJSONObject(0).optString("url")
                                    val w = cVids.getJSONObject(0).optInt("width", 720)
                                    val h = cVids.getJSONObject(0).optInt("height", 1280)
                                    if (isValidMediaCdnUrl(vUrl)) {
                                        formats.add(
                                            MediaFormatOption(
                                                formatId = "ig_carousel_vid_$idx",
                                                mediaType = MediaType.VIDEO,
                                                label = "Slide ${idx + 1} Video (${w}x${h} MP4)",
                                                resolutionOrQuality = "${minOf(w, h)}p",
                                                containerFormat = "mp4",
                                                estimatedSizeBytes = 15_000_000L,
                                                streamUrl = vUrl,
                                                hasAudio = true,
                                                hasVideo = true
                                            )
                                        )
                                    }
                                }
                                if (isValidMediaCdnUrl(slideImg)) {
                                    formats.add(
                                        MediaFormatOption(
                                            formatId = "ig_carousel_img_$idx",
                                            mediaType = MediaType.IMAGE,
                                            label = "Slide ${idx + 1} Original Photo (JPG)",
                                            resolutionOrQuality = "Original Photo",
                                            containerFormat = "jpg",
                                            estimatedSizeBytes = 1_800_000L,
                                            streamUrl = slideImg,
                                            hasAudio = false,
                                            hasVideo = false
                                        )
                                    )
                                }
                            }
                        } else {
                            // 1b. Single Video / Reel
                            val videoVersions = item.optJSONArray("video_versions")
                            if (videoVersions != null && videoVersions.length() > 0) {
                                val seenUrls = HashSet<String>()
                                for (i in 0 until videoVersions.length()) {
                                    val vObj = videoVersions.getJSONObject(i)
                                    val vUrl = vObj.optString("url")
                                    val w = vObj.optInt("width", 720)
                                    val h = vObj.optInt("height", 1280)
                                    if (isValidMediaCdnUrl(vUrl) && seenUrls.add(vUrl)) {
                                        val resTag = "${minOf(w, h)}p"
                                        formats.add(
                                            MediaFormatOption(
                                                formatId = "ig_vid_$i",
                                                mediaType = MediaType.VIDEO,
                                                label = "MP4 (${w}x${h})",
                                                resolutionOrQuality = resTag,
                                                containerFormat = "mp4",
                                                estimatedSizeBytes = if (i == 0) 18_000_000L else 10_000_000L,
                                                streamUrl = vUrl,
                                                hasAudio = true,
                                                hasVideo = true
                                            )
                                        )
                                    }
                                }
                            }

                            // 1c. Original Photo / Cover Image
                            if (!coverCandidate.isNullOrBlank() && isValidMediaCdnUrl(coverCandidate)) {
                                val hasVideo = formats.any { it.mediaType == MediaType.VIDEO } ||
                                    expectedIntent == com.example.data.model.MediaIntentType.VIDEO ||
                                    item.optBoolean("is_video", false) ||
                                    item.optString("__typename").equals("GraphVideo", ignoreCase = true)
                                formats.add(
                                    MediaFormatOption(
                                        formatId = if (!hasVideo) "ig_photo_orig" else "ig_cover_img",
                                        mediaType = MediaType.IMAGE,
                                        label = if (!hasVideo) "Original Photo (HD JPG)" else "Cover Thumbnail (JPG)",
                                        resolutionOrQuality = if (!hasVideo) "Original Photo" else "Cover JPG",
                                        containerFormat = "jpg",
                                        estimatedSizeBytes = 1_800_000L,
                                        streamUrl = coverCandidate,
                                        hasAudio = false,
                                        hasVideo = false,
                                        isCoverOnly = hasVideo
                                    )
                                )
                            }
                        }

                        // 1d. Genuine Audio extraction option (only when a real video or music audio URL exists)
                        val musicUrl = item.optJSONObject("clips_metadata")
                            ?.optJSONObject("music_info")
                            ?.optJSONObject("music_asset_info")
                            ?.optString("progressive_download_url")
                            ?.takeIf { isValidMediaCdnUrl(it) }
                        val audioSource = musicUrl ?: formats.firstOrNull { it.mediaType == MediaType.VIDEO }?.streamUrl
                        if (!audioSource.isNullOrBlank()) {
                            formats.add(
                                MediaFormatOption(
                                    formatId = "ig_audio_m4a",
                                    mediaType = MediaType.AUDIO,
                                    label = "Extracted Audio (M4A)",
                                    resolutionOrQuality = "128 kbps M4A",
                                    containerFormat = "m4a",
                                    estimatedSizeBytes = (durationSec.coerceAtLeast(15L) * 16_000L),
                                    streamUrl = audioSource,
                                    hasAudio = true,
                                    hasVideo = false
                                )
                            )
                        }
                    }

                    // Format B: xdt_shortcode_media / shortcode_media
                    if (formats.isEmpty()) {
                        val scMedia = dataObj?.optJSONObject("xdt_shortcode_media")
                            ?: dataObj?.optJSONObject("shortcode_media")
                        if (scMedia != null) {
                            val vUrl = scMedia.optString("video_url")
                            val dispUrl = selectBestImageCandidateUrl(
                                candidates = scMedia.optJSONObject("image_versions2")?.optJSONArray("candidates"),
                                originalWidth = scMedia.optInt("original_width"),
                                originalHeight = scMedia.optInt("original_height")
                            ) ?: scMedia.optString("display_url")
                            if (dispUrl.isNotBlank()) thumbUrl = dispUrl
                            if (isValidMediaCdnUrl(vUrl)) {
                                formats.add(
                                    MediaFormatOption(
                                        formatId = "ig_sc_vid",
                                        mediaType = MediaType.VIDEO,
                                        label = "Original HD Video (MP4)",
                                        resolutionOrQuality = "1080p HD",
                                        containerFormat = "mp4",
                                        estimatedSizeBytes = 18_000_000L,
                                        streamUrl = vUrl,
                                        hasAudio = true,
                                        hasVideo = true
                                    )
                                )
                                formats.add(
                                    MediaFormatOption(
                                        formatId = "ig_sc_audio",
                                        mediaType = MediaType.AUDIO,
                                        label = "Extracted Audio (M4A)",
                                        resolutionOrQuality = "128 kbps M4A",
                                        containerFormat = "m4a",
                                        estimatedSizeBytes = 2_500_000L,
                                        streamUrl = vUrl,
                                        hasAudio = true,
                                        hasVideo = false
                                    )
                                )
                            }
                            if (isValidMediaCdnUrl(dispUrl)) {
                                val hasVid = formats.any { it.mediaType == MediaType.VIDEO } ||
                                    expectedIntent == com.example.data.model.MediaIntentType.VIDEO ||
                                    scMedia.optBoolean("is_video", false)
                                formats.add(
                                    MediaFormatOption(
                                        formatId = if (!hasVid) "ig_sc_img" else "ig_sc_cover",
                                        mediaType = MediaType.IMAGE,
                                        label = if (!hasVid) "Original Photo (HD JPG)" else "Cover Thumbnail (JPG)",
                                        resolutionOrQuality = if (!hasVid) "Original Photo" else "Cover JPG",
                                        containerFormat = "jpg",
                                        estimatedSizeBytes = 1_800_000L,
                                        streamUrl = dispUrl,
                                        hasAudio = false,
                                        hasVideo = false,
                                        isCoverOnly = hasVid
                                    )
                                )
                            }
                        }
                    }

                    if (hasSatisfiedIntent()) break
                }
            } catch (_: Exception) {
                // Continue to next doc_id or embed strategy
            }
        }

        // Strategy 2: Official Instagram Embed Captioned with SSR-triggering UA (returns full SSR JSON with video_url)
        if (!hasSatisfiedIntent()) {
            val embedClient = if (BrowserSessionManager.isDomainLoggedIn("instagram.com")) igClient else cookieFreeClient
            val ssrEmbedUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
            val officialEmbeds = listOf(
                "https://www.instagram.com/reel/$code/embed/captioned/",
                "https://www.instagram.com/p/$code/embed/captioned/"
            )
            for (ep in officialEmbeds) {
                val html = fetchHtml(embedClient, ep, ssrEmbedUa)
                parseEmbedHtml(html, formats, { title = it }, { if (thumbUrl == null) thumbUrl = it }, expectedIntent)
                if (hasSatisfiedIntent()) break
            }
        }

        // Strategy 3: Direct Instagram OpenGraph crawler fetch (extracts public photo/video posts when embed/captioned hides media)
        if (!hasSatisfiedIntent()) {
            val directUrls = listOf(
                "https://www.instagram.com/reel/$code/",
                "https://www.instagram.com/p/$code/"
            )
            val crawlerUas = listOf(DISCORD_BOT_UA, "facebookexternalhit/1.1")
            outer@ for (ua in crawlerUas) {
                for (ep in directUrls) {
                    val html = fetchHtml(cookieFreeClient, ep, ua)
                    parseEmbedHtml(html, formats, { title = it }, { if (thumbUrl == null) thumbUrl = it }, expectedIntent)
                    if (hasSatisfiedIntent()) break@outer
                }
            }
        }

        if (!hasSatisfiedIntent()) {
            val mirrors = listOf(
                "https://ddinstagram.com/reel/$code",
                "https://ddinstagram.com/p/$code"
            )
            for (ep in mirrors) {
                val html = fetchHtml(cookieFreeClient, ep, DISCORD_BOT_UA)
                parseEmbedHtml(html, formats, { title = it }, { if (thumbUrl == null) thumbUrl = it }, expectedIntent)
                if (hasSatisfiedIntent()) break
            }
        }

        if (formats.isEmpty() && thumbUrl.isNullOrBlank()) {
            return Result.failure(
                IllegalStateException("تعذر استخراج وسائط منشور إنستغرام. قد يكون المنشور خاصاً أو يتطلب الفتح في المتصفح المدمج.")
            )
        }

        val rawMeta = MediaMetadata(
            url = rawUrl,
            canonicalUrl = resolvedUrl,
            mediaId = code,
            title = title,
            author = author,
            durationSeconds = durationSec,
            thumbnailUrl = thumbUrl,
            formats = formats.distinctBy { it.streamUrl + "|" + it.mediaType },
            intentType = expectedIntent,
            extractorName = "InstagramUnifiedMediaEngine"
        )
        val validated = com.example.engine.extractor.multi.ExtractionResultValidator.validate(
            metadata = rawMeta,
            expectedIntent = expectedIntent,
            sourceUrl = rawUrl
        )
        return Result.success(validated)
    }

    internal fun parseEmbedHtmlForTest(
        html: String,
        formatsOut: MutableList<MediaFormatOption>,
        expectedIntent: com.example.data.model.MediaIntentType = com.example.data.model.MediaIntentType.UNKNOWN
    ): Boolean {
        return parseEmbedHtml(html, formatsOut, {}, {}, expectedIntent)
    }

    private fun parseEmbedHtml(
        html: String,
        formatsOut: MutableList<MediaFormatOption>,
        onTitle: (String) -> Unit,
        onThumb: (String) -> Unit,
        expectedIntent: com.example.data.model.MediaIntentType = com.example.data.model.MediaIntentType.UNKNOWN
    ): Boolean {
        if (html.isBlank()) return false

        // Normalize double-escaped ServerJS JSON inside embed/captioned/ HTML (\"video_url\":\"https:\\\/\\\/...\")
        val normalized = html
            .replace("\\\"", "\"")
            .replace("\\\\\\/", "/")
            .replace("\\\\/", "/")
            .replace("\\/", "/")

        val ogTitle = Regex("""<meta\s+(?:property|name)=["']og:title["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(normalized)?.groupValues?.getOrNull(1)
            ?: Regex("""<meta\s+content=["']([^"']+)["']\s+(?:property|name)=["']og:title["']""", RegexOption.IGNORE_CASE)
                .find(normalized)?.groupValues?.getOrNull(1)
        if (!ogTitle.isNullOrBlank()) {
            val decodedTitle = FacebookDashAndMetadataParser.decodeHtmlEntities(ogTitle).trim()
            if (!decodedTitle.equals("Instagram", ignoreCase = true) && decodedTitle.isNotBlank()) {
                onTitle(decodedTitle.take(80))
            }
        }

        val allDisplayUrls = Regex(""""display_url"\s*:\s*"(https?:?[^"\s]+)"""").findAll(normalized)
            .mapNotNull { FacebookDashAndMetadataParser.cleanEscapedUrl(it.groupValues.getOrNull(1)) }
            .filter { isValidMediaCdnUrl(it) }
            .distinct()
            .toList()

        val thumb = allDisplayUrls.firstOrNull()
            ?: FacebookDashAndMetadataParser.cleanEscapedUrl(
                Regex("""<meta\s+(?:property|name)=["']og:image["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(normalized)?.groupValues?.getOrNull(1)
                    ?: Regex("""<meta\s+content=["']([^"']+)["']\s+(?:property|name)=["']og:image["']""", RegexOption.IGNORE_CASE)
                        .find(normalized)?.groupValues?.getOrNull(1)
            )
        if (!thumb.isNullOrBlank() && thumb.startsWith("http", true)) {
            onThumb(thumb)
        }

        val isVideoSignal = expectedIntent == com.example.data.model.MediaIntentType.VIDEO ||
            normalized.contains("\"is_video\":true") ||
            normalized.contains("\"GraphVideo\"")

        val videoCandidates = mutableListOf<String>()
        Regex(""""video_url"\s*:\s*"(https?:?[^"\s]+)"""").findAll(normalized).forEach { m ->
            FacebookDashAndMetadataParser.cleanEscapedUrl(m.groupValues.getOrNull(1))?.let { videoCandidates.add(it) }
        }
        Regex(""""video_versions"\s*:\s*\[\s*\{[^}]*"url"\s*:\s*"(https?:?[^"\s]+)"""").findAll(normalized).forEach { m ->
            FacebookDashAndMetadataParser.cleanEscapedUrl(m.groupValues.getOrNull(1))?.let { videoCandidates.add(it) }
        }
        Regex("""<meta\s+(?:property|name)=["']og:video(?:\:secure_url|:url)?["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(normalized)?.groupValues?.getOrNull(1)?.let {
                FacebookDashAndMetadataParser.cleanEscapedUrl(it)?.let { c -> videoCandidates.add(c) }
            }
        Regex("""<meta\s+content=["']([^"']+)["']\s+(?:property|name)=["']og:video(?:\:secure_url|:url)?["']""", RegexOption.IGNORE_CASE)
            .find(normalized)?.groupValues?.getOrNull(1)?.let {
                FacebookDashAndMetadataParser.cleanEscapedUrl(it)?.let { c -> videoCandidates.add(c) }
            }
        Regex("""<video[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(normalized)?.groupValues?.getOrNull(1)?.let {
                FacebookDashAndMetadataParser.cleanEscapedUrl(it)?.let { c -> videoCandidates.add(c) }
            }
        // video_dash_manifest BaseURL fallback
        Regex("""<BaseURL>(https?://[^<]+)</BaseURL>""", RegexOption.IGNORE_CASE)
            .findAll(normalized).forEach { m ->
                FacebookDashAndMetadataParser.cleanEscapedUrl(m.groupValues.getOrNull(1))?.let { videoCandidates.add(it) }
            }

        val validVideoUrl = videoCandidates.firstOrNull { isValidMediaCdnUrl(it) }

        if (!validVideoUrl.isNullOrBlank()) {
            formatsOut.add(
                MediaFormatOption(
                    formatId = "ig_embed_vid",
                    mediaType = MediaType.VIDEO,
                    label = "Original HD Video (MP4)",
                    resolutionOrQuality = "1080p HD",
                    containerFormat = "mp4",
                    estimatedSizeBytes = 18_000_000L,
                    streamUrl = validVideoUrl,
                    hasAudio = true,
                    hasVideo = true,
                    extractorName = "InstagramUnifiedMediaEngine"
                )
            )
            formatsOut.add(
                MediaFormatOption(
                    formatId = "ig_embed_audio",
                    mediaType = MediaType.AUDIO,
                    label = "Extracted Audio (M4A)",
                    resolutionOrQuality = "128 kbps M4A",
                    containerFormat = "m4a",
                    estimatedSizeBytes = 2_800_000L,
                    streamUrl = validVideoUrl,
                    hasAudio = true,
                    hasVideo = false,
                    extractorName = "InstagramUnifiedMediaEngine"
                )
            )
        }

        if (allDisplayUrls.size > 1 && !isVideoSignal) {
            allDisplayUrls.forEachIndexed { idx, imgUrl ->
                formatsOut.add(
                    MediaFormatOption(
                        formatId = "ig_embed_photo_$idx",
                        mediaType = MediaType.IMAGE,
                        label = "Photo ${idx + 1} (HD JPG)",
                        resolutionOrQuality = "Original Photo",
                        containerFormat = "jpg",
                        estimatedSizeBytes = 1_500_000L,
                        streamUrl = imgUrl,
                        hasAudio = false,
                        hasVideo = false,
                        isCoverOnly = false
                    )
                )
            }
        } else if (!thumb.isNullOrBlank() && isValidMediaCdnUrl(thumb)) {
            val coverOnly = isVideoSignal || formatsOut.any { it.mediaType == MediaType.VIDEO }
            formatsOut.add(
                MediaFormatOption(
                    formatId = if (!coverOnly) "ig_embed_photo" else "ig_embed_cover",
                    mediaType = MediaType.IMAGE,
                    label = if (!coverOnly) "Original Photo (HD JPG)" else "Cover Thumbnail (JPG)",
                    resolutionOrQuality = if (!coverOnly) "Original Photo" else "Cover JPG",
                    containerFormat = "jpg",
                    estimatedSizeBytes = 1_500_000L,
                    streamUrl = thumb,
                    hasAudio = false,
                    hasVideo = false,
                    isCoverOnly = coverOnly
                )
            )
        }

        return if (isVideoSignal) {
            formatsOut.any { it.mediaType == MediaType.VIDEO }
        } else {
            formatsOut.any { !it.isCoverOnly }
        }
    }

    fun isValidMediaCdnUrl(url: String?): Boolean {
        if (url.isNullOrBlank() || !url.startsWith("http", true)) return false
        val lower = url.lowercase()
        if (lower.contains("affadaffa.com") || lower.contains("loader.to")) return false
        if (lower.contains("instagram.com/reel/") ||
            lower.contains("instagram.com/p/") ||
            lower.contains("instagram.com/accounts/") ||
            lower.contains("instagram.com/login")
        ) {
            return false
        }
        val pathOnly = lower.substringBefore("?")
        if (pathOnly.endsWith(".html") || pathOnly.endsWith(".js") || pathOnly.endsWith(".css")) {
            return false
        }
        return true
    }

    private fun resolveRedirect(url: String): String {
        return try {
            val req = Request.Builder().url(url).header("User-Agent", DESKTOP_UA).build()
            val resp = igClient.newCall(req).execute()
            val finalUrl = resp.request.url.toString()
            resp.close()
            finalUrl
        } catch (_: Exception) {
            url
        }
    }

    private fun fetchHtml(client: OkHttpClient, url: String, ua: String): String {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", ua)
                .header("Accept", "*/*")
                .build()
            val resp = client.newCall(req).execute()
            val body = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            resp.close()
            body
        } catch (_: Exception) {
            ""
        }
    }
}
