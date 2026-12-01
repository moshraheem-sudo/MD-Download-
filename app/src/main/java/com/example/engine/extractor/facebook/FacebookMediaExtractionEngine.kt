package com.example.engine.extractor.facebook

import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.util.BrowserSessionManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Dedicated, modular Facebook Media Extraction Engine for IRQ Download.
 *
 * Implements:
 * - Multi-strategy local extraction (Plugin/Embed, ExternalHit OG/JSON-LD, Desktop Relay/DASH, mbasic/m.facebook.com)
 *   with optional public Cobalt fallback on technical failure.
 * - DASH manifest & progressive stream parsing for SD, HD, Full HD, 2K, 4K, plus M4A/MP3 audio.
 * - Metadata Cache with fbcdn.net `oe=` expiration awareness.
 * - Request Deduplication for concurrent calls to the same URL.
 * - Adaptive Retry for transient network errors without misclassifying failures as private/login-required.
 */
object FacebookMediaExtractionEngine {

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    private const val EXTERNAL_HIT_UA =
        "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"

    private const val CACHE_TTL_MS = 5 * 60 * 1000L // 5 minutes
    private const val MAX_CACHE_ENTRIES = 64

    private data class CachedMetadata(
        val metadata: MediaMetadata,
        val cachedAtMs: Long
    )

    private val metadataCache = ConcurrentHashMap<String, CachedMetadata>()
    private val inFlightRequests = ConcurrentHashMap<String, CompletableDeferred<Result<MediaMetadata>>>()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .cookieJar(BrowserSessionManager.persistentCookieJar)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Checks if a Facebook CDN URL (`fbcdn.net`) has expired or is about to expire based on `oe=<hex_epoch>`.
     */
    fun isFbCdnUrlExpired(streamUrl: String, bufferSeconds: Long = 90L): Boolean {
        val oeHex = Regex("""[?&]oe=([0-9a-fA-F]+)""").find(streamUrl)?.groupValues?.getOrNull(1)
            ?: return false
        val expiryEpochSec = oeHex.toLongOrNull(16) ?: return false
        val nowSec = System.currentTimeMillis() / 1000L
        return (nowSec + bufferSeconds) >= expiryEpochSec
    }

    fun invalidateCache(url: String) {
        val normalized = FacebookUrlResolver.unwrapWrapperUrl(url)
        val info = FacebookUrlResolver.parseUrlInfo(normalized)
        metadataCache.remove(normalized)
        if (info.videoId.isNotBlank()) {
            metadataCache.remove("vid:${info.videoId}")
        }
    }

    fun clearCache() {
        metadataCache.clear()
    }

    /**
     * Extracts Facebook media metadata and stream options with caching, deduplication, and adaptive retry.
     */
    suspend fun extract(
        rawUrl: String,
        bypassCache: Boolean = false
    ): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        val normalized = FacebookUrlResolver.unwrapWrapperUrl(rawUrl)
        if (!FacebookUrlResolver.isFacebookUrl(normalized)) {
            return@withContext Result.failure(
                FacebookExtractionException(
                    errorType = FacebookErrorType.INVALID_URL,
                    userMessageEn = "Not a valid Facebook URL.",
                    userMessageAr = "الرابط المدخل ليس رابط فيسبوك صالحاً."
                )
            )
        }

        val initialInfo = FacebookUrlResolver.parseUrlInfo(rawUrl, normalized)
        val cacheKey = if (initialInfo.videoId.isNotBlank()) "vid:${initialInfo.videoId}" else normalized

        if (!bypassCache) {
            getCachedIfValid(cacheKey)?.let { return@withContext Result.success(it) }
            getCachedIfValid(normalized)?.let { return@withContext Result.success(it) }
        }

        // Request Deduplication
        val newDeferred = CompletableDeferred<Result<MediaMetadata>>()
        val existing = inFlightRequests.putIfAbsent(cacheKey, newDeferred)
        if (existing != null) {
            return@withContext existing.await()
        }

        try {
            val result = extractWithAdaptiveRetry(rawUrl, normalized)
            result.onSuccess { meta ->
                putCache(cacheKey, meta)
                putCache(normalized, meta)
                if (initialInfo.videoId.isNotBlank()) {
                    putCache("vid:${initialInfo.videoId}", meta)
                }
            }
            newDeferred.complete(result)
            result
        } catch (t: Throwable) {
            val failure = Result.failure<MediaMetadata>(t)
            newDeferred.complete(failure)
            failure
        } finally {
            inFlightRequests.remove(cacheKey, newDeferred)
        }
    }

    private fun getCachedIfValid(key: String): MediaMetadata? {
        val entry = metadataCache[key] ?: return null
        if (System.currentTimeMillis() - entry.cachedAtMs > CACHE_TTL_MS) {
            metadataCache.remove(key)
            return null
        }
        val anyExpired = entry.metadata.formats.any { isFbCdnUrlExpired(it.streamUrl) }
        if (anyExpired) {
            metadataCache.remove(key)
            return null
        }
        return entry.metadata
    }

    private fun putCache(key: String, metadata: MediaMetadata) {
        if (metadataCache.size >= MAX_CACHE_ENTRIES) {
            val oldestKey = metadataCache.entries.minByOrNull { it.value.cachedAtMs }?.key
            if (oldestKey != null) metadataCache.remove(oldestKey)
        }
        metadataCache[key] = CachedMetadata(metadata, System.currentTimeMillis())
    }

    private suspend fun extractWithAdaptiveRetry(
        rawUrl: String,
        normalizedUrl: String
    ): Result<MediaMetadata> {
        val maxAttempts = 2
        var lastException: Throwable? = null

        for (attempt in 1..maxAttempts) {
            val res = runMultiStrategyExtraction(rawUrl, normalizedUrl)
            if (res.isSuccess) return res

            val ex = res.exceptionOrNull()
            lastException = ex

            // Do not retry deterministic non-transient failures
            if (ex is FacebookExtractionException) {
                when (ex.errorType) {
                    FacebookErrorType.INVALID_URL,
                    FacebookErrorType.LOGIN_REQUIRED_OR_PRIVATE,
                    FacebookErrorType.CONTENT_UNAVAILABLE -> return res
                    FacebookErrorType.RATE_LIMITED,
                    FacebookErrorType.NETWORK_ERROR,
                    FacebookErrorType.PARSE_ERROR,
                    FacebookErrorType.NO_PUBLIC_MEDIA_FOUND -> {
                        if (attempt < maxAttempts) {
                            delay(500L * attempt)
                        }
                    }
                }
            } else if (ex is IOException && attempt < maxAttempts) {
                delay(500L * attempt)
            } else {
                return res
            }
        }

        return Result.failure(
            lastException ?: FacebookExtractionException(
                errorType = FacebookErrorType.PARSE_ERROR,
                userMessageEn = "Unable to extract Facebook video.",
                userMessageAr = "تعذر استخراج فيديو فيسبوك حالياً."
            )
        )
    }

    private fun runMultiStrategyExtraction(
        rawUrl: String,
        normalizedUrl: String
    ): Result<MediaMetadata> {
        // Step 1: Resolve shortlinks & share redirects (fb.watch, share/v, share/r, share/p)
        val urlInfo = FacebookUrlResolver.resolveRedirects(normalizedUrl, httpClient)
        var resolvedUrl = urlInfo.canonicalUrl
        var videoId = urlInfo.videoId

        var bestTitle: String? = null
        var bestThumbnail: String? = null
        var bestDuration = 0L
        var bestPublisherName: String? = null
        var bestPublisherId: String? = null

        val hdUrls = LinkedHashSet<String>()
        val sdUrls = LinkedHashSet<String>()
        val dashVideoTracks = mutableListOf<FacebookDashTrack>()
        val dashAudioTracks = mutableListOf<FacebookDashTrack>()

        var lastHttpCode = 200
        var lastHtml = ""
        var lastFinalUrl = resolvedUrl
        var hadNetworkError = false

        fun mergePayload(p: FacebookParsedPayload) {
            if (bestTitle.isNullOrBlank() && !p.title.isNullOrBlank()) bestTitle = p.title
            if (bestThumbnail.isNullOrBlank() && !p.thumbnailUrl.isNullOrBlank()) bestThumbnail = p.thumbnailUrl
            if (bestDuration <= 0L && p.durationSeconds > 0L) bestDuration = p.durationSeconds
            if (bestPublisherName.isNullOrBlank() && !p.publisherName.isNullOrBlank()) bestPublisherName = p.publisherName
            if (bestPublisherId.isNullOrBlank() && !p.publisherId.isNullOrBlank()) bestPublisherId = p.publisherId
            if (videoId.isBlank() && !p.extractedVideoId.isNullOrBlank()) videoId = p.extractedVideoId
            if (!p.canonicalUrl.isNullOrBlank()) {
                val candId = FacebookUrlResolver.extractNumericVideoId(p.canonicalUrl)
                if (videoId.isBlank() && candId.isNotBlank()) videoId = candId
            }
            hdUrls.addAll(p.hdUrls)
            sdUrls.addAll(p.sdUrls)
            dashVideoTracks.addAll(p.dashVideoTracks)
            dashAudioTracks.addAll(p.dashAudioTracks)
        }

        fun fetchAndMerge(targetUrl: String, userAgent: String, extraHeaders: Map<String, String> = emptyMap()): Boolean {
            val fetch = fetchPage(targetUrl, userAgent, extraHeaders)
            if (fetch.networkError) {
                hadNetworkError = true
                return false
            }
            lastHttpCode = fetch.httpCode
            lastFinalUrl = fetch.finalUrl
            if (fetch.html.isNotBlank()) {
                lastHtml = fetch.html
                val payload = FacebookDashAndMetadataParser.parseHtml(fetch.html)
                mergePayload(payload)
            }
            return (hdUrls.isNotEmpty() || sdUrls.isNotEmpty() || dashVideoTracks.isNotEmpty())
        }

        // Strategy 1: Official Facebook Video Plugin & Embed
        val encodedTarget = URLEncoder.encode(resolvedUrl, StandardCharsets.UTF_8.name())
        val embedEndpoints = mutableListOf("https://www.facebook.com/plugins/video.php?href=$encodedTarget")
        if (videoId.isNotBlank()) {
            embedEndpoints.add("https://www.facebook.com/video/embed?video_id=$videoId")
            embedEndpoints.add("https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fwatch%2F%3Fv%3D$videoId")
        }
        for (ep in embedEndpoints) {
            fetchAndMerge(ep, DESKTOP_UA)
            if ((hdUrls.isNotEmpty() || dashVideoTracks.isNotEmpty()) && !bestTitle.isNullOrBlank()) break
        }

        // Strategy 2: facebookexternalhit/1.1 (OpenGraph + JSON-LD + og:video)
        if (hdUrls.isEmpty() || bestTitle.isNullOrBlank() || bestThumbnail.isNullOrBlank()) {
            fetchAndMerge(resolvedUrl, EXTERNAL_HIT_UA)
        }

        // Strategy 3: Desktop Web (www.facebook.com / watch / reel) for full DASH & Relay JSON
        if (hdUrls.isEmpty() && dashVideoTracks.isEmpty()) {
            val desktopCandidates = mutableListOf(resolvedUrl)
            if (videoId.isNotBlank()) {
                desktopCandidates.add("https://www.facebook.com/watch/?v=$videoId")
                desktopCandidates.add("https://www.facebook.com/reel/$videoId")
            }
            val desktopHeaders = mapOf(
                "Sec-Fetch-Dest" to "document",
                "Sec-Fetch-Mode" to "navigate",
                "Sec-Fetch-Site" to "none"
            )
            for (cand in desktopCandidates.distinct()) {
                if (fetchAndMerge(cand, DESKTOP_UA, desktopHeaders)) break
            }
        }

        // Strategy 4: Mobile & mbasic (mbasic.facebook.com / m.facebook.com)
        if (hdUrls.isEmpty() && sdUrls.isEmpty() && dashVideoTracks.isEmpty()) {
            val mobileCandidates = mutableListOf<String>()
            if (videoId.isNotBlank()) {
                mobileCandidates.add("https://mbasic.facebook.com/watch/?v=$videoId")
                mobileCandidates.add("https://m.facebook.com/watch/?v=$videoId")
                mobileCandidates.add("https://mbasic.facebook.com/video/playback/?id=$videoId")
            }
            mobileCandidates.add(resolvedUrl.replace("www.facebook.com", "mbasic.facebook.com").replace("web.facebook.com", "mbasic.facebook.com"))
            mobileCandidates.add(resolvedUrl.replace("www.facebook.com", "m.facebook.com").replace("web.facebook.com", "m.facebook.com"))

            for (mUrl in mobileCandidates.distinct()) {
                if (fetchAndMerge(mUrl, MOBILE_UA)) break
            }
        }

        // Strategy 5: Public Cobalt fallback (only when local strategies found no stream and no login/private wall was seen)
        val preliminaryError = FacebookDashAndMetadataParser.classifyFailure(lastHttpCode, lastHtml, lastFinalUrl)
        if (hdUrls.isEmpty() && sdUrls.isEmpty() && dashVideoTracks.isEmpty() &&
            preliminaryError != FacebookErrorType.LOGIN_REQUIRED_OR_PRIVATE &&
            preliminaryError != FacebookErrorType.CONTENT_UNAVAILABLE
        ) {
            fetchCobaltFallback(resolvedUrl)?.let { hdUrls.add(it) }
        }

        // Build formats if any media stream was found
        val formats = buildFormatOptions(
            hdUrls = hdUrls.toList(),
            sdUrls = sdUrls.toList(),
            dashVideoTracks = dashVideoTracks.distinctBy { it.url }.sortedByDescending { it.height },
            dashAudioTracks = dashAudioTracks.distinctBy { it.url }.sortedByDescending { it.bandwidth },
            durationSeconds = bestDuration
        )

        if (formats.isEmpty()) {
            val errorType = if (hadNetworkError && lastHtml.isBlank()) {
                FacebookErrorType.NETWORK_ERROR
            } else {
                FacebookDashAndMetadataParser.classifyFailure(lastHttpCode, lastHtml, lastFinalUrl)
            }
            return Result.failure(buildExceptionForType(errorType))
        }

        val finalTitle = bestTitle?.takeIf { it.isNotBlank() }
            ?: if (videoId.isNotBlank()) "Facebook Video ($videoId)" else "Facebook Video"

        val finalAuthor = bestPublisherName?.takeIf { it.isNotBlank() } ?: "Facebook"

        return Result.success(
            MediaMetadata(
                url = rawUrl,
                title = finalTitle,
                author = finalAuthor,
                durationSeconds = bestDuration,
                thumbnailUrl = bestThumbnail,
                formats = formats,
                publisherId = bestPublisherId
            )
        )
    }

    private fun buildFormatOptions(
        hdUrls: List<String>,
        sdUrls: List<String>,
        dashVideoTracks: List<FacebookDashTrack>,
        dashAudioTracks: List<FacebookDashTrack>,
        durationSeconds: Long
    ): List<MediaFormatOption> {
        val formats = mutableListOf<MediaFormatOption>()
        val bestDashAudio = dashAudioTracks.firstOrNull()

        val primaryHd = hdUrls.firstOrNull() ?: sdUrls.firstOrNull()
        val primarySd = sdUrls.firstOrNull() ?: hdUrls.firstOrNull()

        val effectiveDuration = if (durationSeconds > 0L) durationSeconds else 30L

        fun estimateBytes(bitrateBps: Long, fallbackBytes: Long): Long {
            return if (bitrateBps > 0L && durationSeconds > 0L) {
                ((bitrateBps / 8L) * durationSeconds).coerceAtLeast(150_000L)
            } else {
                fallbackBytes
            }
        }

        // 1. Add DASH high-resolutions (4K 2160p, 2K 1440p, 1080p FHD, 720p HD, 480p, 360p) when available
        val seenHeights = HashSet<Int>()
        for (track in dashVideoTracks) {
            if (track.height <= 0 || !seenHeights.add(track.height)) continue
            val qualityTag = when {
                track.height >= 2160 -> "2160p 4K"
                track.height >= 1440 -> "1440p 2K"
                track.height >= 1080 -> "1080p FHD"
                track.height >= 720 -> "720p HD"
                track.height >= 480 -> "480p"
                track.height >= 360 -> "360p"
                else -> "${track.height}p"
            }
            val audioUrl = bestDashAudio?.url
            val estSize = estimateBytes(
                track.bandwidth + (bestDashAudio?.bandwidth ?: 128_000L),
                effectiveDuration * (track.height * 1_100L)
            )
            formats.add(
                MediaFormatOption(
                    formatId = "fb_dash_${track.height}p",
                    mediaType = MediaType.VIDEO,
                    label = "$qualityTag MP4 (${if (audioUrl != null) "Video + Audio" else "DASH"})",
                    resolutionOrQuality = qualityTag,
                    containerFormat = "mp4",
                    estimatedSizeBytes = estSize,
                    streamUrl = track.url,
                    hasAudio = audioUrl != null,
                    hasVideo = true,
                    audioStreamUrl = audioUrl
                )
            )
        }

        // 2. Add Progressive HD / SD MP4 (always muxed with audio, fast direct download)
        if (!primaryHd.isNullOrBlank()) {
            if (formats.none { it.resolutionOrQuality.startsWith("1080p") } && hdUrls.isNotEmpty()) {
                formats.add(
                    MediaFormatOption(
                        formatId = "fb_hd_1080p",
                        mediaType = MediaType.VIDEO,
                        label = "1080p Full HD MP4 (Video + Audio)",
                        resolutionOrQuality = "1080p FHD",
                        containerFormat = "mp4",
                        estimatedSizeBytes = estimateBytes(2_500_000L, 28_000_000L),
                        streamUrl = primaryHd,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
            }
            if (formats.none { it.resolutionOrQuality.startsWith("720p") }) {
                formats.add(
                    MediaFormatOption(
                        formatId = "fb_hd_720p",
                        mediaType = MediaType.VIDEO,
                        label = "720p HD MP4 (Video + Audio)",
                        resolutionOrQuality = "720p HD",
                        containerFormat = "mp4",
                        estimatedSizeBytes = estimateBytes(1_500_000L, 18_000_000L),
                        streamUrl = primaryHd,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
            }
        }

        if (!primarySd.isNullOrBlank()) {
            if (formats.none { it.resolutionOrQuality.startsWith("480p") }) {
                formats.add(
                    MediaFormatOption(
                        formatId = "fb_sd_480p",
                        mediaType = MediaType.VIDEO,
                        label = "480p SD MP4 (Video + Audio)",
                        resolutionOrQuality = "480p",
                        containerFormat = "mp4",
                        estimatedSizeBytes = estimateBytes(850_000L, 10_000_000L),
                        streamUrl = primarySd,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
            }
            if (formats.none { it.resolutionOrQuality.startsWith("360p") }) {
                formats.add(
                    MediaFormatOption(
                        formatId = "fb_sd_360p",
                        mediaType = MediaType.VIDEO,
                        label = "360p Data Saver MP4",
                        resolutionOrQuality = "360p",
                        containerFormat = "mp4",
                        estimatedSizeBytes = estimateBytes(550_000L, 6_500_000L),
                        streamUrl = primarySd,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
            }
        }

        // 3. Audio Extraction Options (M4A & MP3)
        val audioStream = bestDashAudio?.url ?: primarySd ?: primaryHd
        if (!audioStream.isNullOrBlank()) {
            val m4aBytes = estimateBytes(bestDashAudio?.bandwidth ?: 128_000L, 3_200_000L)
            formats.add(
                MediaFormatOption(
                    formatId = "fb_audio_m4a",
                    mediaType = MediaType.AUDIO,
                    label = "M4A High Quality Audio",
                    resolutionOrQuality = "128 kbps M4A",
                    containerFormat = "m4a",
                    estimatedSizeBytes = m4aBytes,
                    streamUrl = audioStream,
                    hasAudio = true,
                    hasVideo = false
                )
            )
            formats.add(
                MediaFormatOption(
                    formatId = "fb_audio_mp3",
                    mediaType = MediaType.AUDIO,
                    label = "MP3 Audio Track",
                    resolutionOrQuality = "192 kbps MP3",
                    containerFormat = "mp3",
                    estimatedSizeBytes = (m4aBytes * 12) / 10,
                    streamUrl = audioStream,
                    hasAudio = true,
                    hasVideo = false
                )
            )
        }

        return formats
    }

    private data class PageFetchResult(
        val httpCode: Int,
        val html: String,
        val finalUrl: String,
        val networkError: Boolean = false
    )

    private fun fetchPage(
        url: String,
        userAgent: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): PageFetchResult {
        return try {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")

            extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

            BrowserSessionManager.getCookieHeaderForUrl(url)?.let { cookieHeader ->
                reqBuilder.header("Cookie", cookieHeader)
            }

            val resp = httpClient.newCall(reqBuilder.build()).execute()
            BrowserSessionManager.saveCookiesForUrl(url, resp.headers("Set-Cookie"))
            val code = resp.code
            val finalUrl = resp.request.url.toString()
            val body = resp.body?.string().orEmpty()
            resp.close()
            PageFetchResult(httpCode = code, html = body, finalUrl = finalUrl)
        } catch (_: Exception) {
            PageFetchResult(httpCode = 0, html = "", finalUrl = url, networkError = true)
        }
    }

    private fun fetchCobaltFallback(targetUrl: String): String? {
        val endpoints = listOf(
            "https://api.cobalt.tools/api/json",
            "https://cobalt-backend.canine.tools/api/json"
        )
        for (endpoint in endpoints) {
            try {
                val reqJson = JSONObject().apply {
                    put("url", targetUrl)
                    put("videoQuality", "1080")
                    put("audioFormat", "mp3")
                }
                val postReq = Request.Builder()
                    .url(endpoint)
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .header("User-Agent", DESKTOP_UA)
                    .post(reqJson.toString().toRequestBody("application/json".toMediaType()))
                    .build()

                val postResp = httpClient.newCall(postReq).execute()
                val postBody = postResp.body?.string().orEmpty()
                val ok = postResp.isSuccessful
                postResp.close()

                if (ok && postBody.startsWith("{")) {
                    val streamFound = JSONObject(postBody).optString("url")
                    if (streamFound.startsWith("http", ignoreCase = true)) {
                        return streamFound
                    }
                }
            } catch (_: Exception) {
                // Continue to next endpoint
            }
        }
        return null
    }

    private fun buildExceptionForType(type: FacebookErrorType): FacebookExtractionException {
        return when (type) {
            FacebookErrorType.INVALID_URL -> FacebookExtractionException(
                type,
                "Invalid Facebook URL.",
                "رابط فيسبوك غير صالح."
            )
            FacebookErrorType.NETWORK_ERROR -> FacebookExtractionException(
                type,
                "Network error while connecting to Facebook. Please check your connection and try again.",
                "تعذر الاتصال بفيسبوك بسبب خطأ في الشبكة. يرجى التحقق من الإنترنت والمحاولة مجدداً."
            )
            FacebookErrorType.RATE_LIMITED -> FacebookExtractionException(
                type,
                "Facebook temporarily rate-limited requests. Please wait a moment and try again.",
                "تم تقييد الطلبات مؤقتاً من فيسبوك. يرجى الانتظار قليلاً والمحاولة مرة أخرى."
            )
            FacebookErrorType.CONTENT_UNAVAILABLE -> FacebookExtractionException(
                type,
                "This Facebook video is unavailable or has been removed.",
                "هذا الفيديو غير متاح على فيسبوك أو تم حذفه."
            )
            FacebookErrorType.LOGIN_REQUIRED_OR_PRIVATE -> FacebookExtractionException(
                type,
                "This Facebook post appears to be private or requires login. You can open it in the Built-in Browser.",
                "هذا المنشور خاص أو يتطلب تسجيل الدخول في فيسبوك. يمكنك فتحه عبر المتصفح المدمج."
            )
            FacebookErrorType.NO_PUBLIC_MEDIA_FOUND -> FacebookExtractionException(
                type,
                "No downloadable video was found on this Facebook page.",
                "لم يتم العثور على فيديو قابل للتحميل في هذه الصفحة."
            )
            FacebookErrorType.PARSE_ERROR -> FacebookExtractionException(
                type,
                "Technical failure parsing Facebook media metadata. Try opening the link in the Built-in Browser.",
                "حدث خطأ تقني أثناء تحليل بيانات فيديو فيسبوك. جرب فتح الرابط في المتصفح المدمج."
            )
        }
    }
}
