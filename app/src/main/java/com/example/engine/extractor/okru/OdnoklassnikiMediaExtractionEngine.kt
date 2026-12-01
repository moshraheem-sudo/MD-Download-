package com.example.engine.extractor.okru

import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.extractor.facebook.FacebookDashAndMetadataParser
import com.example.engine.extractor.facebook.FacebookDashTrack
import com.example.util.BrowserSessionManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Dedicated Odnoklassniki (OK.ru) Media Extraction Engine for IRQ Download.
 *
 * Implements:
 * - Multi-strategy extraction (videoembed, dk?cmd=videoPlayerMetadata, ok.ru/video, m.ok.ru, HLS/DASH manifests)
 *   modeled after yt-dlp's OdnoklassnikiIE and addressing issues #17585 & #17710.
 * - Real quality extraction (144p, 240p, 360p, 480p, 720p, 1080p, 2K, 4K) + MP4/WebM/HLS/DASH + MP3/M4A.
 * - Metadata Cache with CDN expiration awareness (`expires=`/`exp=`).
 * - Request Deduplication & Adaptive Retry.
 * - Accurate failure classification.
 */
object OdnoklassnikiMediaExtractionEngine {

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private const val CACHE_TTL_MS = 5 * 60 * 1000L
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
     * Checks if an OK.ru CDN URL (`mycdn.me` / `okcdn.ru`) has expired via `expires=` or `exp=`.
     */
    fun isOkCdnUrlExpired(streamUrl: String, bufferSeconds: Long = 90L): Boolean {
        val expStr = Regex("""[?&](?:expires|exp)=(\d+)""").find(streamUrl)?.groupValues?.getOrNull(1)
            ?: return false
        val expirySec = expStr.toLongOrNull() ?: return false
        val nowSec = System.currentTimeMillis() / 1000L
        return (nowSec + bufferSeconds) >= expirySec
    }

    fun invalidateCache(url: String) {
        val normalized = OdnoklassnikiUrlResolver.normalizeUrl(url)
        val info = OdnoklassnikiUrlResolver.parseUrlInfo(normalized)
        metadataCache.remove(normalized)
        if (info.videoId.isNotBlank()) {
            metadataCache.remove("ok:${info.videoId}")
        }
    }

    fun clearCache() {
        metadataCache.clear()
    }

    suspend fun extract(
        rawUrl: String,
        bypassCache: Boolean = false
    ): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        val normalized = OdnoklassnikiUrlResolver.normalizeUrl(rawUrl)
        if (!OdnoklassnikiUrlResolver.isOkRuUrl(normalized)) {
            return@withContext Result.failure(
                OkRuExtractionException(
                    errorType = OkRuErrorType.INVALID_URL,
                    userMessageEn = "Not a valid OK.ru URL.",
                    userMessageAr = "الرابط المدخل ليس رابط OK.ru صالحاً."
                )
            )
        }

        val info = OdnoklassnikiUrlResolver.parseUrlInfo(rawUrl, normalized)
        val cacheKey = if (info.videoId.isNotBlank()) "ok:${info.videoId}" else normalized

        if (!bypassCache) {
            getCachedIfValid(cacheKey)?.let { return@withContext Result.success(it) }
            getCachedIfValid(normalized)?.let { return@withContext Result.success(it) }
        }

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
        if (entry.metadata.formats.any { isOkCdnUrlExpired(it.streamUrl) }) {
            metadataCache.remove(key)
            return null
        }
        return entry.metadata
    }

    private fun putCache(key: String, metadata: MediaMetadata) {
        if (metadataCache.size >= MAX_CACHE_ENTRIES) {
            val oldest = metadataCache.entries.minByOrNull { it.value.cachedAtMs }?.key
            if (oldest != null) metadataCache.remove(oldest)
        }
        metadataCache[key] = CachedMetadata(metadata, System.currentTimeMillis())
    }

    private suspend fun extractWithAdaptiveRetry(rawUrl: String, normalizedUrl: String): Result<MediaMetadata> {
        val maxAttempts = 2
        var lastEx: Throwable? = null
        for (attempt in 1..maxAttempts) {
            val res = runMultiStrategyExtraction(rawUrl, normalizedUrl)
            if (res.isSuccess) return res
            val ex = res.exceptionOrNull()
            lastEx = ex
            if (ex is OkRuExtractionException) {
                when (ex.errorType) {
                    OkRuErrorType.INVALID_URL,
                    OkRuErrorType.CONTENT_UNAVAILABLE,
                    OkRuErrorType.COPYRIGHT_RESTRICTED,
                    OkRuErrorType.LOGIN_REQUIRED_OR_PRIVATE -> return res
                    OkRuErrorType.RATE_LIMITED,
                    OkRuErrorType.NETWORK_ERROR,
                    OkRuErrorType.PARSE_ERROR,
                    OkRuErrorType.NO_PUBLIC_MEDIA_FOUND -> if (attempt < maxAttempts) delay(450L * attempt)
                }
            } else if (ex is IOException && attempt < maxAttempts) {
                delay(450L * attempt)
            } else {
                return res
            }
        }
        return Result.failure(lastEx ?: buildExceptionForType(OkRuErrorType.PARSE_ERROR))
    }

    private fun runMultiStrategyExtraction(rawUrl: String, normalizedUrl: String): Result<MediaMetadata> {
        val urlInfo = OdnoklassnikiUrlResolver.resolveRedirects(normalizedUrl, httpClient)
        var videoId = urlInfo.videoId
        val canonicalUrl = urlInfo.canonicalUrl

        var bestTitle: String? = null
        var bestThumb: String? = null
        var bestDuration = 0L
        var bestPublisherName: String? = null
        var bestPublisherId: String? = null
        var metadataUrl: String? = null
        var errorHint: String? = null
        var hlsManifestUrl: String? = null
        var dashManifestUrl: String? = null
        val collectedStreams = mutableListOf<OkRuVideoStream>()

        var lastHttpCode = 200
        var lastHtml = ""
        var lastFinalUrl = canonicalUrl
        var hadNetworkError = false

        fun mergePayload(p: OkRuParsedPayload) {
            if (bestTitle.isNullOrBlank() && !p.title.isNullOrBlank()) bestTitle = p.title
            if (bestThumb.isNullOrBlank() && !p.thumbnailUrl.isNullOrBlank()) bestThumb = p.thumbnailUrl
            if (bestDuration <= 0L && p.durationSeconds > 0L) bestDuration = p.durationSeconds
            if (bestPublisherName.isNullOrBlank() && !p.publisherName.isNullOrBlank()) bestPublisherName = p.publisherName
            if (bestPublisherId.isNullOrBlank() && !p.publisherId.isNullOrBlank()) bestPublisherId = p.publisherId
            if (videoId.isBlank() && !p.videoId.isNullOrBlank()) videoId = p.videoId
            if (metadataUrl.isNullOrBlank() && !p.metadataUrl.isNullOrBlank()) metadataUrl = p.metadataUrl
            if (errorHint.isNullOrBlank() && !p.errorHint.isNullOrBlank()) errorHint = p.errorHint
            if (hlsManifestUrl.isNullOrBlank() && !p.hlsManifestUrl.isNullOrBlank()) hlsManifestUrl = p.hlsManifestUrl
            if (dashManifestUrl.isNullOrBlank() && !p.dashManifestUrl.isNullOrBlank()) dashManifestUrl = p.dashManifestUrl
            collectedStreams.addAll(p.streams)
        }

        // Strategy 1: videoembed -> video -> m.ok.ru
        val candidatePages = mutableListOf<String>()
        if (videoId.isNotBlank()) {
            candidatePages.add("https://ok.ru/videoembed/$videoId")
            candidatePages.add("https://ok.ru/video/$videoId")
            candidatePages.add("https://m.ok.ru/video/$videoId")
        }
        candidatePages.add(canonicalUrl)

        for (pageUrl in candidatePages.distinct()) {
            val ua = if (pageUrl.contains("m.ok.ru", true)) MOBILE_UA else DESKTOP_UA
            val fetch = fetchPage(pageUrl, ua)
            if (fetch.networkError) {
                hadNetworkError = true
                continue
            }
            lastHttpCode = fetch.httpCode
            lastFinalUrl = fetch.finalUrl
            if (fetch.html.isNotBlank()) {
                lastHtml = fetch.html
                mergePayload(OdnoklassnikiMetadataParser.parseHtml(fetch.html))
            }
            if (collectedStreams.isNotEmpty()) break
        }

        // Strategy 2: metadataUrl or dk?cmd=videoPlayerMetadata (yt-dlp OdnoklassnikiIE fallback)
        if (collectedStreams.isEmpty()) {
            val metaEndpoints = mutableListOf<String>()
            metadataUrl?.let { metaEndpoints.add(it) }
            if (videoId.isNotBlank()) {
                metaEndpoints.add("https://ok.ru/dk?cmd=videoPlayerMetadata&mid=$videoId")
            }
            for (ep in metaEndpoints.distinct()) {
                val jsonFetch = fetchMetadataJson(ep)
                if (jsonFetch.isNotBlank()) {
                    mergePayload(OdnoklassnikiMetadataParser.parsePlayerJson(jsonFetch))
                    if (collectedStreams.isNotEmpty()) break
                }
            }
        }

        // Strategy 3: Parse DASH manifest if available (for 2K/4K or when progressive streams are sparse)
        val dashVideoTracks = mutableListOf<FacebookDashTrack>()
        val dashAudioTracks = mutableListOf<FacebookDashTrack>()
        if (!dashManifestUrl.isNullOrBlank()) {
            val dashXml = fetchPage(dashManifestUrl!!, DESKTOP_UA).html
            if (dashXml.isNotBlank()) {
                FacebookDashAndMetadataParser.parseDashManifestXml(dashXml, dashVideoTracks, dashAudioTracks)
            }
        }

        // Strategy 4: Parse HLS Master Playlist if progressive streams are empty
        if (collectedStreams.isEmpty() && !hlsManifestUrl.isNullOrBlank()) {
            val hlsText = fetchPage(hlsManifestUrl!!, DESKTOP_UA).html
            if (hlsText.isNotBlank()) {
                collectedStreams.addAll(
                    OdnoklassnikiMetadataParser.parseHlsMasterPlaylist(hlsText, hlsManifestUrl!!)
                )
            }
        }

        val formats = buildFormatOptions(
            streams = collectedStreams.distinctBy { "${it.height}|${it.container}|${it.url}" },
            dashVideoTracks = dashVideoTracks.distinctBy { it.url }.sortedByDescending { it.height },
            dashAudioTracks = dashAudioTracks.distinctBy { it.url }.sortedByDescending { it.bandwidth },
            durationSeconds = bestDuration
        )

        if (formats.isEmpty()) {
            val errType = if (hadNetworkError && lastHtml.isBlank()) {
                OkRuErrorType.NETWORK_ERROR
            } else {
                OdnoklassnikiMetadataParser.classifyFailure(lastHttpCode, lastHtml, errorHint, lastFinalUrl)
            }
            return Result.failure(buildExceptionForType(errType))
        }

        val finalTitle = bestTitle?.takeIf { it.isNotBlank() }
            ?: if (videoId.isNotBlank()) "OK.ru Video ($videoId)" else "OK.ru Video"
        val finalAuthor = bestPublisherName?.takeIf { it.isNotBlank() } ?: "Odnoklassniki"

        val finalFormats = if (!bestThumb.isNullOrBlank() && bestThumb.startsWith("http", true)) {
            formats + MediaFormatOption(
                formatId = "ok_cover_jpg",
                mediaType = MediaType.IMAGE,
                label = "Cover Photo (HD JPG)",
                resolutionOrQuality = "HD Cover",
                containerFormat = "jpg",
                estimatedSizeBytes = 250_000L,
                streamUrl = bestThumb,
                hasAudio = false,
                hasVideo = false
            )
        } else {
            formats
        }

        return Result.success(
            MediaMetadata(
                url = rawUrl,
                title = finalTitle,
                author = finalAuthor,
                durationSeconds = bestDuration,
                thumbnailUrl = bestThumb,
                formats = finalFormats,
                publisherId = bestPublisherId
            )
        )
    }

    private fun buildFormatOptions(
        streams: List<OkRuVideoStream>,
        dashVideoTracks: List<FacebookDashTrack>,
        dashAudioTracks: List<FacebookDashTrack>,
        durationSeconds: Long
    ): List<MediaFormatOption> {
        val formats = mutableListOf<MediaFormatOption>()
        val effectiveDuration = if (durationSeconds > 0L) durationSeconds else 60L

        // 1. Progressive MP4 / WebM / HLS streams sorted highest quality first
        val sortedStreams = streams.sortedByDescending { it.height }
        val seenKeys = HashSet<String>()
        for (s in sortedStreams) {
            val height = if (s.height > 0) s.height else 480
            val qualityTag = OdnoklassnikiMetadataParser.heightToQualityLabel(height)
            val dedupeKey = "${qualityTag}_${s.container}"
            if (!seenKeys.add(dedupeKey)) continue

            val estBitrate = when {
                s.bandwidth > 0L -> s.bandwidth
                height >= 2160 -> 8_000_000L
                height >= 1440 -> 4_500_000L
                height >= 1080 -> 2_600_000L
                height >= 720 -> 1_500_000L
                height >= 480 -> 850_000L
                height >= 360 -> 550_000L
                height >= 240 -> 350_000L
                else -> 220_000L
            }
            val estBytes = ((estBitrate / 8L) * effectiveDuration).coerceAtLeast(300_000L)
            val extUpper = s.container.uppercase()
            val labelSuffix = if (s.isHls) "HLS Stream" else "Video + Audio"

            formats.add(
                MediaFormatOption(
                    formatId = "ok_${height}p_${s.container}",
                    mediaType = MediaType.VIDEO,
                    label = "$qualityTag $extUpper ($labelSuffix)",
                    resolutionOrQuality = qualityTag,
                    containerFormat = if (s.isHls) "mp4" else s.container,
                    estimatedSizeBytes = estBytes,
                    streamUrl = s.url,
                    hasAudio = true,
                    hasVideo = true
                )
            )
        }

        // 2. Add DASH tracks not already covered by progressive streams
        val bestDashAudio = dashAudioTracks.firstOrNull()
        for (track in dashVideoTracks) {
            if (track.height <= 0) continue
            val qualityTag = OdnoklassnikiMetadataParser.heightToQualityLabel(track.height)
            if (formats.any { it.resolutionOrQuality == qualityTag }) continue
            val estBytes = if (track.bandwidth > 0L && durationSeconds > 0L) {
                ((track.bandwidth / 8L) * durationSeconds).coerceAtLeast(300_000L)
            } else {
                effectiveDuration * (track.height * 1_100L)
            }
            formats.add(
                MediaFormatOption(
                    formatId = "ok_dash_${track.height}p",
                    mediaType = MediaType.VIDEO,
                    label = "$qualityTag MP4 (DASH)",
                    resolutionOrQuality = qualityTag,
                    containerFormat = "mp4",
                    estimatedSizeBytes = estBytes,
                    streamUrl = track.url,
                    hasAudio = bestDashAudio != null,
                    hasVideo = true,
                    audioStreamUrl = bestDashAudio?.url
                )
            )
        }

        // 3. Audio-only extraction options (MP3 & M4A) from real stream
        val audioSource = bestDashAudio?.url
            ?: sortedStreams.firstOrNull { !it.isHls }?.url
            ?: sortedStreams.firstOrNull()?.url

        if (!audioSource.isNullOrBlank()) {
            val baseAudioBytes = ((128_000L / 8L) * effectiveDuration).coerceAtLeast(250_000L)
            formats.add(
                MediaFormatOption(
                    formatId = "ok_audio_m4a",
                    mediaType = MediaType.AUDIO,
                    label = "M4A High Quality Audio",
                    resolutionOrQuality = "192 kbps M4A",
                    containerFormat = "m4a",
                    estimatedSizeBytes = baseAudioBytes,
                    streamUrl = audioSource,
                    hasAudio = true,
                    hasVideo = false
                )
            )
            formats.add(
                MediaFormatOption(
                    formatId = "ok_audio_mp3",
                    mediaType = MediaType.AUDIO,
                    label = "MP3 Audio Track",
                    resolutionOrQuality = "320 kbps MP3",
                    containerFormat = "mp3",
                    estimatedSizeBytes = (baseAudioBytes * 13) / 10,
                    streamUrl = audioSource,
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

    private fun fetchPage(url: String, userAgent: String): PageFetchResult {
        return try {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Referer", "https://ok.ru/")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9,ru;q=0.8,ar;q=0.7")
            BrowserSessionManager.getCookieHeaderForUrl(url)?.let { reqBuilder.header("Cookie", it) }

            val resp = httpClient.newCall(reqBuilder.build()).execute()
            BrowserSessionManager.saveCookiesForUrl(url, resp.headers("Set-Cookie"))
            val code = resp.code
            val finalUrl = resp.request.url.toString()
            val body = resp.body?.string().orEmpty()
            resp.close()
            PageFetchResult(code, body, finalUrl)
        } catch (_: Exception) {
            PageFetchResult(0, "", url, networkError = true)
        }
    }

    private fun fetchMetadataJson(endpointUrl: String): String {
        return try {
            val req = Request.Builder()
                .url(endpointUrl)
                .header("User-Agent", DESKTOP_UA)
                .header("Referer", "https://ok.ru/")
                .header("Accept", "application/json, text/javascript, */*; q=0.01")
                .header("X-Requested-With", "XMLHttpRequest")
                .post("".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                .build()
            val resp = httpClient.newCall(req).execute()
            val body = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            resp.close()
            body
        } catch (_: Exception) {
            ""
        }
    }

    private fun buildExceptionForType(type: OkRuErrorType): OkRuExtractionException {
        return when (type) {
            OkRuErrorType.INVALID_URL -> OkRuExtractionException(
                type,
                "Invalid OK.ru URL.",
                "رابط OK.ru غير صالح."
            )
            OkRuErrorType.NETWORK_ERROR -> OkRuExtractionException(
                type,
                "Network error while connecting to OK.ru. Please check your connection.",
                "تعذر الاتصال بموقع OK.ru بسبب خطأ في الشبكة."
            )
            OkRuErrorType.RATE_LIMITED -> OkRuExtractionException(
                type,
                "OK.ru temporarily rate-limited requests. Please wait a moment and try again.",
                "تم تقييد الطلبات مؤقتاً من OK.ru. يرجى المحاولة بعد قليل."
            )
            OkRuErrorType.CONTENT_UNAVAILABLE -> OkRuExtractionException(
                type,
                "This OK.ru video was not found or has been removed.",
                "هذا الفيديو غير موجود على OK.ru أو تم حذفه."
            )
            OkRuErrorType.COPYRIGHT_RESTRICTED -> OkRuExtractionException(
                type,
                "This OK.ru video is restricted due to copyright.",
                "هذا الفيديو مقيد بسبب حقوق النشر على OK.ru."
            )
            OkRuErrorType.LOGIN_REQUIRED_OR_PRIVATE -> OkRuExtractionException(
                type,
                "This OK.ru video is private or requires login. Try opening it in the Built-in Browser.",
                "هذا الفيديو خاص أو يتطلب تسجيل الدخول في OK.ru. يمكنك فتحه عبر المتصفح المدمج."
            )
            OkRuErrorType.NO_PUBLIC_MEDIA_FOUND -> OkRuExtractionException(
                type,
                "No downloadable video stream was found on this OK.ru page.",
                "لم يتم العثور على بث فيديو قابل للتحميل في هذه الصفحة."
            )
            OkRuErrorType.PARSE_ERROR -> OkRuExtractionException(
                type,
                "Technical failure parsing OK.ru metadata. Try opening in the Built-in Browser.",
                "حدث خطأ تقني أثناء تحليل بيانات فيديو OK.ru. جرب فتحه في المتصفح المدمج."
            )
        }
    }
}
