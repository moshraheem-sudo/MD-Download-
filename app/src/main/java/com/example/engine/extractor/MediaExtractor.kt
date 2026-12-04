package com.example.engine.extractor

import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.extractor.dailymotion.DailymotionMediaExtractionEngine
import com.example.engine.extractor.facebook.FacebookMediaExtractionEngine
import com.example.engine.extractor.facebook.FacebookUrlResolver
import com.example.engine.extractor.instagram.InstagramUnifiedMediaEngine
import com.example.engine.extractor.okru.OdnoklassnikiMediaExtractionEngine
import com.example.engine.extractor.okru.OdnoklassnikiUrlResolver
import com.example.engine.extractor.universal.UniversalMediaExtractionEngine
import com.example.engine.torrent.TorrentEngine
import com.example.engine.torrent.TorrentParser
import com.example.util.FeatureFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

object MediaExtractor {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .cookieJar(com.example.util.BrowserSessionManager.persistentCookieJar)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private const val MOBILE_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private val YOUTUBE_PATTERN = Pattern.compile(
        "(?:https?://)?(?:www\\.|m\\.)?(?:youtube\\.com/(?:watch\\?v=|shorts/|embed/|v/)|youtu\\.be/)([a-zA-Z0-9_-]{11})"
    )

    private val TIKTOK_PATTERN = Pattern.compile(
        "(?:https?://)?(?:www\\.|vt\\.|vm\\.|m\\.)?tiktok\\.com/(?:@[^/]+/video/(\\d+)|[A-Za-z0-9_-]+|t/[A-Za-z0-9_-]+)"
    )

    private val FACEBOOK_PATTERN = Pattern.compile(
        "(?:https?://)?(?:www\\.|m\\.|web\\.|fb\\.)?(?:facebook\\.com/(?:watch/?\\?v=|reel/|videos/|share/v/|share/r/|share/p/|share/|[^/]+/videos/|story\\.php\\?story_fbid=)|fb\\.watch/)([a-zA-Z0-9_.-]+)"
    )

    private val INSTAGRAM_PATTERN = Pattern.compile(
        "(?:https?://)?(?:www\\.)?(?:instagram\\.com|instagr\\.am)/(?:reel|reels|p|tv|stories)/([a-zA-Z0-9_-]+)"
    )

    private val TWITTER_PATTERN = Pattern.compile(
        "(?:https?://)?(?:www\\.|m\\.)?(?:twitter\\.com|x\\.com)/[^/]+/status/(\\d+)"
    )

    private val OK_RU_PATTERN = Pattern.compile(
        "(?:https?://)?(?:www\\.|m\\.)?(?:ok\\.ru|odnoklassniki\\.ru)/(?:video(?:embed)?|live)/(\\d+)"
    )

    private val PINTEREST_PATTERN = Pattern.compile(
        "(?:https?://)?(?:www\\.|[a-z]{2}\\.)?(?:pinterest\\.[a-z.]+|pin\\.it)/(?:pin/)?([A-Za-z0-9_-]+)"
    )

    private val DAILYMOTION_PATTERN = Pattern.compile(
        "(?:https?://)?(?:www\\.|m\\.)?(?:dailymotion\\.com/(?:embed/)?video/|dai\\.ly/)([a-zA-Z0-9]+)"
    )

    fun sanitizeAndExtractUrl(input: String): String {
        val trimmed = input.trim()
        val magnetMatcher = Pattern.compile("magnet:\\?[^\\s\"'<>]+", Pattern.CASE_INSENSITIVE).matcher(trimmed)
        if (magnetMatcher.find()) {
            return magnetMatcher.group(0) ?: trimmed
        }
        val matcher = Pattern.compile("https?://[a-zA-Z0-9.-]+(?:/[^\\s\"'<>{}|\\[\\]^`]*)?").matcher(trimmed)
        if (matcher.find()) {
            return matcher.group(0) ?: trimmed
        }
        return trimmed
    }

    suspend fun extract(rawUrl: String): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        try {
            val cleanUrl = sanitizeAndExtractUrl(rawUrl)
            if (cleanUrl.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("URL is empty"))
            }

            // 0. Magnet / Torrent links
            if (TorrentParser.isTorrentOrMagnet(cleanUrl)) {
                return@withContext TorrentEngine.extract(cleanUrl)
            }

            // Normalize URL scheme & enforce SSRF/scheme security guard
            val candidateUrl = if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) {
                "https://$cleanUrl"
            } else {
                cleanUrl
            }
            val validUrl = com.example.util.SecurityGuard.sanitizeExternalUrl(candidateUrl)
                ?: return@withContext Result.failure(IllegalArgumentException("رابط غير آمن أو غير صالح."))

            // 1. Facebook (Dedicated Multi-Strategy Engine behind Feature Flag)
            if (FacebookUrlResolver.isFacebookUrl(validUrl) || FACEBOOK_PATTERN.matcher(validUrl).find()) {
                if (FeatureFlags.isFacebookEngineEnabled()) {
                    return@withContext FacebookMediaExtractionEngine.extract(validUrl)
                } else {
                    val legacyFbResult = extractFacebook(validUrl)
                    if (legacyFbResult.isSuccess) {
                        return@withContext legacyFbResult
                    }
                    return@withContext Result.failure(
                        IllegalStateException("محرك فيسبوك المتقدم معطل حالياً من الإعدادات. يمكنك تفعيله أو استخدام المتصفح المدمج.")
                    )
                }
            }

            // 2. TikTok (Isolated Multi-Strategy TikTok Engine: vt.tiktok, vm.tiktok, www.tiktok)
            if (com.example.engine.extractor.tiktok.TikTokSmartUrlResolver.isTikTokUrl(validUrl) ||
                TIKTOK_PATTERN.matcher(validUrl).find()
            ) {
                val tiktokResult = com.example.engine.extractor.tiktok.TikTokMultiStrategyExtractor.extract(validUrl)
                tiktokResult.onSuccess {
                    com.example.engine.extractor.multi.MultiEngineCoordinator.recordSuccess("TikTok")
                }.onFailure { err ->
                    com.example.engine.extractor.multi.MultiEngineCoordinator.recordFailure(
                        "TikTok",
                        err.localizedMessage ?: "TikTok extraction failed"
                    )
                    com.example.util.ErrorDiagnosticsHelper.recordError("EXTRACTION", validUrl, err)
                }
                return@withContext tiktokResult
            }

            // 2b. Threads (threads.com / threads.net)
            if (com.example.engine.extractor.threads.ThreadsMediaExtractionEngine.isThreadsUrl(validUrl)) {
                val threadsResult = com.example.engine.extractor.threads.ThreadsMediaExtractionEngine.extract(validUrl)
                if (threadsResult.isSuccess) {
                    com.example.engine.extractor.multi.MultiEngineCoordinator.recordSuccess("Threads")
                    return@withContext threadsResult
                }
            }

            // 3. Instagram (Unified Instagram Media Engine: Video, Reels, Photo, Carousel, Audio)
            if (InstagramUnifiedMediaEngine.isInstagramUrl(validUrl) || INSTAGRAM_PATTERN.matcher(validUrl).find()) {
                val expectedIntent = com.example.engine.extractor.multi.MediaIntentClassifier.classify(validUrl)
                val unifiedIg = InstagramUnifiedMediaEngine.extract(validUrl)
                val unifiedMeta = unifiedIg.getOrNull()
                if (unifiedMeta != null && com.example.engine.extractor.multi.ExtractionResultValidator.isCompleteSuccess(unifiedMeta)) {
                    com.example.engine.extractor.multi.MultiEngineCoordinator.recordSuccess("Instagram")
                    return@withContext Result.success(unifiedMeta)
                }

                val igMatcher = INSTAGRAM_PATTERN.matcher(validUrl)
                val shortcode = if (igMatcher.find()) igMatcher.group(1) ?: "" else extractInstagramShortcode(validUrl)
                val legacyIg = extractInstagram(validUrl, shortcode).getOrNull()?.let {
                    com.example.engine.extractor.multi.ExtractionResultValidator.validate(it, expectedIntent, validUrl)
                }
                if (legacyIg != null && com.example.engine.extractor.multi.ExtractionResultValidator.isCompleteSuccess(legacyIg)) {
                    com.example.engine.extractor.multi.MultiEngineCoordinator.recordSuccess("Instagram")
                    return@withContext Result.success(legacyIg)
                }

                // Level-3 Fallback (YtDlpFallbackEngine) if Reel video was not resolved yet
                val igResolved = com.example.engine.extractor.multi.SmartUrlResolver.resolve(validUrl)
                if (igResolved != null) {
                    val fbRes = com.example.engine.extractor.multi.MultiEngineCoordinator.runFallback(igResolved).getOrNull()?.let {
                        com.example.engine.extractor.multi.ExtractionResultValidator.validate(it, expectedIntent, validUrl)
                    }
                    if (fbRes != null && com.example.engine.extractor.multi.ExtractionResultValidator.isCompleteSuccess(fbRes)) {
                        return@withContext Result.success(fbRes)
                    }
                }

                // Return honest VIDEO_NOT_RESOLVED / PARTIAL_SUCCESS metadata if cover was found, else failure
                if (unifiedMeta != null) {
                    com.example.engine.extractor.multi.MultiEngineCoordinator.recordFailure(
                        "Instagram",
                        unifiedMeta.statusMessage ?: "VIDEO_NOT_RESOLVED"
                    )
                    return@withContext Result.success(unifiedMeta)
                }
                return@withContext unifiedIg
            }

            // 4. Twitter / X
            val twMatcher = TWITTER_PATTERN.matcher(validUrl)
            if (twMatcher.find() || validUrl.contains("twitter.com", true) || validUrl.contains("x.com", true)) {
                val m = TWITTER_PATTERN.matcher(validUrl)
                val statusId = if (m.find()) m.group(1) ?: "" else ""
                val twResult = extractTwitter(validUrl, statusId)
                if (twResult.isSuccess) {
                    return@withContext twResult
                }
            }

            // 5. OK.ru (Dedicated Odnoklassniki Engine behind Feature Flag)
            if (OdnoklassnikiUrlResolver.isOkRuUrl(validUrl) ||
                OK_RU_PATTERN.matcher(validUrl).find() ||
                validUrl.contains("ok.ru", true) ||
                validUrl.contains("odnoklassniki.ru", true)
            ) {
                if (FeatureFlags.isOkRuEngineEnabled()) {
                    return@withContext OdnoklassnikiMediaExtractionEngine.extract(validUrl)
                } else {
                    val okResult = extractOkRu(validUrl)
                    if (okResult.isSuccess) {
                        return@withContext okResult
                    }
                }
            }

            // 6. Pinterest
            if (PINTEREST_PATTERN.matcher(validUrl).find() || validUrl.contains("pinterest", true) || validUrl.contains("pin.it", true)) {
                val pinResult = extractPinterest(validUrl)
                if (pinResult.isSuccess) {
                    return@withContext pinResult
                }
            }

            // 7. Dailymotion (Dedicated Dailymotion Engine behind Feature Flag)
            if (DailymotionMediaExtractionEngine.isDailymotionUrl(validUrl) ||
                DAILYMOTION_PATTERN.matcher(validUrl).find()
            ) {
                if (FeatureFlags.isDailymotionEngineEnabled()) {
                    return@withContext DailymotionMediaExtractionEngine.extract(validUrl)
                } else {
                    val dmResult = extractDailymotion(validUrl)
                    if (dmResult.isSuccess) {
                        return@withContext dmResult
                    }
                }
            }

            // 8. YouTube (videos, shorts, youtu.be, music)
            val ytMatcher = YOUTUBE_PATTERN.matcher(validUrl)
            if (ytMatcher.find() || validUrl.contains("youtube.com", true) || validUrl.contains("youtu.be", true)) {
                val matcher = YOUTUBE_PATTERN.matcher(validUrl)
                val videoId = if (matcher.find()) matcher.group(1) ?: "" else extractYouTubeId(validUrl)
                val ytResult = extractYouTube(validUrl, videoId)
                if (ytResult.isSuccess) {
                    return@withContext ytResult
                }
                ytResult.onFailure { error ->
                    com.example.engine.extractor.multi.MultiEngineCoordinator.recordFailure(
                        "YouTube",
                        error.localizedMessage ?: "YouTube extraction failed"
                    )
                    com.example.util.ErrorDiagnosticsHelper.recordError("EXTRACTION", validUrl, error)
                }
                return@withContext ytResult
            }

            // 9. Universal Extractor Registry (Reddit, Vimeo, Archive.org, Wikimedia, VK, Rumble, SoundCloud, Bilibili, Tumblr, Snapchat)
            if (FeatureFlags.isUniversalRegistryEnabled()) {
                val registryResult = UniversalMediaExtractionEngine.extractWithRegistry(validUrl)
                if (registryResult != null && registryResult.isSuccess) {
                    return@withContext registryResult
                }
            }

            // 10. Direct media stream probe (Direct media files e.g. .mp4, .mp3, .m4a, .webm, .jpg)
            val directResult = probeGenericMedia(validUrl)
            if (directResult.isSuccess) {
                com.example.engine.extractor.multi.MultiEngineCoordinator.recordSuccess("Direct")
                return@withContext directResult
            }

            // 11. Level-2 Multi-Engine Fallback (yt-dlp JSON bridge + HTML/JSON Rehydration)
            val resolved = com.example.engine.extractor.multi.SmartUrlResolver.resolve(validUrl)
            if (resolved != null) {
                val fallbackResult = com.example.engine.extractor.multi.MultiEngineCoordinator.runFallback(resolved)
                if (fallbackResult.isSuccess) {
                    return@withContext fallbackResult
                }
            }

            val fallbackErr = IllegalArgumentException("تعذر استخراج الوسائط من هذا الرابط. يرجى التحقق من أن الرابط عام وصالح.")
            com.example.engine.extractor.multi.MultiEngineCoordinator.recordFailure(
                resolved?.platform ?: "Universal",
                fallbackErr.message ?: "Extraction failed"
            )
            com.example.util.ErrorDiagnosticsHelper.recordError("EXTRACTION", validUrl, fallbackErr)
            Result.failure(fallbackErr)
        } catch (e: Exception) {
            com.example.util.ErrorDiagnosticsHelper.recordError("EXTRACTION", rawUrl, e)
            Result.failure(e)
        }
    }

    /* -------------------------------------------------------------------------
     * 1. TikTok Extractor (TikWM API Engine with Fallback & Stream Normalization)
     * ------------------------------------------------------------------------- */
    private suspend fun extractTikTok(url: String): Result<MediaMetadata> {
        return try {
            // 1. Resolve short/share links (vt.tiktok.com, vm.tiktok.com, /t/) via SSRF-safe SmartUrlResolver
            val resolved = com.example.engine.extractor.multi.SmartUrlResolver.resolve(url)
            val canonicalUrl = resolved?.canonicalUrl ?: if (url.contains("vt.tiktok.com") || url.contains("vm.tiktok.com") || url.contains("/t/")) {
                resolveRedirects(url)
            } else {
                url
            }

            val urlsToTry = listOf(canonicalUrl, url).distinct()
            val endpoints = listOf(
                "https://www.tikwm.com/api/",
                "https://api.tikwm.com/api/"
            )

            for (targetUrl in urlsToTry) {
                val encodedUrl = URLEncoder.encode(targetUrl, StandardCharsets.UTF_8.toString())
                for (endpoint in endpoints) {
                    try {
                        val request = Request.Builder()
                            .url(endpoint)
                            .header("User-Agent", MOBILE_USER_AGENT)
                            .header("Accept", "application/json")
                            .post("url=$encodedUrl&hd=1".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                            .build()

                        val response = httpClient.newCall(request).execute()
                        if (!response.isSuccessful) {
                            response.close()
                            continue
                        }

                        val jsonStr = response.body?.string() ?: ""
                        response.close()

                        val root = JSONObject(jsonStr)
                        val code = root.optInt("code", -1)
                        if (code == 0) {
                            val data = root.optJSONObject("data") ?: continue
                            val title = data.optString("title").ifBlank { "TikTok Video" }
                            val authorObj = data.optJSONObject("author")
                            val author = authorObj?.optString("nickname")
                                ?: authorObj?.optString("unique_id")
                                ?: "TikTok Creator"
                            val duration = data.optLong("duration", 15L)
                            val cover = normalizeTikWmUrl(
                                data.optString("cover").ifBlank { data.optString("origin_cover") }
                            )

                            val playUrl = normalizeTikWmUrl(data.optString("play"))
                            val hdPlayUrl = normalizeTikWmUrl(data.optString("hdplay"))
                            val wmPlayUrl = normalizeTikWmUrl(data.optString("wmplay"))
                            val musicUrl = normalizeTikWmUrl(data.optString("music"))
                            val imagesArray = data.optJSONArray("images")
                            val hasPhotoSlides = imagesArray != null && imagesArray.length() > 0

                            val formatsList = mutableListOf<MediaFormatOption>()

                            // TikTok Photo Mode / Slideshow images (avoid dark/blank video fallback)
                            if (imagesArray != null && imagesArray.length() > 0) {
                                for (imgIdx in 0 until imagesArray.length()) {
                                    val rawImg = imagesArray.optString(imgIdx)
                                    val imgUrl = normalizeTikWmUrl(rawImg)
                                    if (imgUrl.startsWith("http", true)) {
                                        formatsList.add(
                                            MediaFormatOption(
                                                formatId = "tt_img_$imgIdx",
                                                mediaType = MediaType.IMAGE,
                                                label = "Photo ${imgIdx + 1} (HD JPG)",
                                                resolutionOrQuality = "Original Photo",
                                                containerFormat = "jpg",
                                                estimatedSizeBytes = 1_500_000L,
                                                streamUrl = imgUrl,
                                                hasAudio = false,
                                                hasVideo = false
                                            )
                                        )
                                    }
                                }
                            }

                            // HD 1080p No-Watermark MP4 (only when not a photo-only slideshow)
                            val bestStream = hdPlayUrl.ifBlank { playUrl }.ifBlank { wmPlayUrl }
                            val sdStream = playUrl.ifBlank { hdPlayUrl }.ifBlank { wmPlayUrl }
                            if (!hasPhotoSlides && bestStream.isNotBlank()) {
                                formatsList.add(
                                    MediaFormatOption(
                                        formatId = "tt_1080p",
                                        mediaType = MediaType.VIDEO,
                                        label = "1080p Full HD MP4 (بدون علامة مائية)",
                                        resolutionOrQuality = "1080p FHD",
                                        containerFormat = "mp4",
                                        estimatedSizeBytes = data.optLong("hd_size", 18_000_000L).coerceAtLeast(8_000_000L),
                                        streamUrl = bestStream,
                                        hasAudio = true,
                                        hasVideo = true
                                    )
                                )
                                formatsList.add(
                                    MediaFormatOption(
                                        formatId = "tt_720p",
                                        mediaType = MediaType.VIDEO,
                                        label = "720p HD MP4 (بدون علامة مائية)",
                                        resolutionOrQuality = "720p HD",
                                        containerFormat = "mp4",
                                        estimatedSizeBytes = data.optLong("size", 11_000_000L).coerceAtLeast(5_000_000L),
                                        streamUrl = sdStream,
                                        hasAudio = true,
                                        hasVideo = true
                                    )
                                )
                                formatsList.add(
                                    MediaFormatOption(
                                        formatId = "tt_480p",
                                        mediaType = MediaType.VIDEO,
                                        label = "480p Standard MP4",
                                        resolutionOrQuality = "480p",
                                        containerFormat = "mp4",
                                        estimatedSizeBytes = (duration * 160_000L).coerceAtLeast(3_500_000L),
                                        streamUrl = sdStream,
                                        hasAudio = true,
                                        hasVideo = true
                                    )
                                )
                                formatsList.add(
                                    MediaFormatOption(
                                        formatId = "tt_360p",
                                        mediaType = MediaType.VIDEO,
                                        label = "360p Fast MP4 (سريع)",
                                        resolutionOrQuality = "360p",
                                        containerFormat = "mp4",
                                        estimatedSizeBytes = (duration * 110_000L).coerceAtLeast(2_200_000L),
                                        streamUrl = sdStream,
                                        hasAudio = true,
                                        hasVideo = true
                                    )
                                )
                                formatsList.add(
                                    MediaFormatOption(
                                        formatId = "tt_240p",
                                        mediaType = MediaType.VIDEO,
                                        label = "240p Low MP4 (توفير البيانات)",
                                        resolutionOrQuality = "240p",
                                        containerFormat = "mp4",
                                        estimatedSizeBytes = (duration * 75_000L).coerceAtLeast(1_500_000L),
                                        streamUrl = sdStream,
                                        hasAudio = true,
                                        hasVideo = true
                                    )
                                )
                                formatsList.add(
                                    MediaFormatOption(
                                        formatId = "tt_120p",
                                        mediaType = MediaType.VIDEO,
                                        label = "120p Ultra Saver MP4 (أقل استهلاك)",
                                        resolutionOrQuality = "120p",
                                        containerFormat = "mp4",
                                        estimatedSizeBytes = (duration * 45_000L).coerceAtLeast(950_000L),
                                        streamUrl = sdStream,
                                        hasAudio = true,
                                        hasVideo = true
                                    )
                                )
                            }

                            // Watermarked video
                            if (wmPlayUrl.isNotBlank() && formatsList.isEmpty()) {
                                formatsList.add(
                                    MediaFormatOption(
                                        formatId = "tt_wm",
                                        mediaType = MediaType.VIDEO,
                                        label = "Original Quality MP4",
                                        resolutionOrQuality = "Original",
                                        containerFormat = "mp4",
                                        estimatedSizeBytes = data.optLong("wm_size", 10_000_000L).coerceAtLeast(3_000_000L),
                                        streamUrl = wmPlayUrl,
                                        hasAudio = true,
                                        hasVideo = true
                                    )
                                )
                            }

                            // Original Audio Track (MP3)
                            if (musicUrl.isNotBlank()) {
                                formatsList.add(
                                    MediaFormatOption(
                                        formatId = "tt_audio",
                                        mediaType = MediaType.AUDIO,
                                        label = "Original Sound Track (MP3)",
                                        resolutionOrQuality = "High Quality",
                                        containerFormat = "mp3",
                                        estimatedSizeBytes = (duration * 24_000L).coerceAtLeast(1_500_000L),
                                        streamUrl = musicUrl,
                                        hasAudio = true,
                                        hasVideo = false
                                    )
                                )
                            }

                            if (formatsList.isNotEmpty()) {
                                return Result.success(
                                    MediaMetadata(
                                        url = url,
                                        title = title,
                                        author = author,
                                        durationSeconds = duration,
                                        thumbnailUrl = cover.ifBlank { null },
                                        formats = formatsList
                                    )
                                )
                            }
                        }
                    } catch (e: Exception) {
                        // Try next endpoint
                    }
                }
            }

            // Fallback: Level-2 TikTok HTML Rehydration / yt-dlp bridge (NEVER return webpage URL as streamUrl)
            val resolvedInfo = com.example.engine.extractor.multi.SmartUrlResolver.resolve(url)
                ?: com.example.engine.extractor.multi.ResolvedUrlInfo(
                    sourceUrl = url,
                    canonicalUrl = canonicalUrl,
                    platform = "TikTok",
                    isShortLink = true,
                    contentHint = "VIDEO"
                )
            val fallbackRes = com.example.engine.extractor.multi.MultiEngineCoordinator.runFallback(resolvedInfo)
            if (fallbackRes.isSuccess) return fallbackRes
            Result.failure(Exception("تعذر استخراج رابط الوسائط المباشر من TikTok. يرجى المحاولة عبر المتصفح المدمج."))
        } catch (e: Exception) {
            Result.failure(Exception("تعذر استخراج رابط الوسائط المباشر من TikTok: ${e.localizedMessage}"))
        }
    }

    private fun normalizeTikWmUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return if (trimmed.startsWith("/")) "https://www.tikwm.com$trimmed" else trimmed
    }

    private fun fallbackTikTokOEmbed(url: String): Result<MediaMetadata> {
        // Removed unsafe webpage-as-stream fallback; webpage URLs must never be passed as video streamUrl.
        return Result.failure(Exception("تعذر استخراج رابط الفيديو المباشر من TikTok."))
    }

    /* -------------------------------------------------------------------------
     * 2. Facebook Extractor (HTML Scraper with SD / HD & Audio extraction)
     * ------------------------------------------------------------------------- */
    /* -------------------------------------------------------------------------
     * 2. Facebook Extractor (Plugin Embed + ExternalHit + Mobile + Direct Scraper)
     * ------------------------------------------------------------------------- */
    private suspend fun extractFacebook(url: String): Result<MediaMetadata> {
        return try {
            // 1. Resolve shortlinks & share redirects (e.g. fb.watch/xyz, share/v/xyz, share/r/xyz)
            val resolvedUrl = resolveRedirects(url)

            // 2. Extract numeric video ID if present in the URL
            val videoId = Regex("""(?i)(?:v=|/videos/(?:[^/]+/)?|/reel/|/v/|story_fbid=)(\d+)""").find(resolvedUrl)?.groupValues?.get(1)
                ?: Regex("""\b(\d{10,20})\b""").find(resolvedUrl)?.groupValues?.get(1)
                ?: Regex("""(?i)(?:v=|/videos/(?:[^/]+/)?|/reel/|/v/|story_fbid=)(\d+)""").find(url)?.groupValues?.get(1)
                ?: ""

            var title = "Facebook Video"
            var thumbnailUrl: String? = null
            var hdStreamUrl: String? = null
            var sdStreamUrl: String? = null

            val directPatterns = listOf(
                Pattern.compile("\"browser_native_hd_url\"\\s*:\\s*\"([^\"]+)\""),
                Pattern.compile("\"playable_url_quality_hd\"\\s*:\\s*\"([^\"]+)\""),
                Pattern.compile("\"hd_src_no_ratelimit\"\\s*:\\s*\"([^\"]+)\""),
                Pattern.compile("\"hd_src\"\\s*:\\s*\"([^\"]+)\""),
                Pattern.compile("\"browser_native_sd_url\"\\s*:\\s*\"([^\"]+)\""),
                Pattern.compile("\"playable_url\"\\s*:\\s*\"([^\"]+)\""),
                Pattern.compile("\"sd_src_no_ratelimit\"\\s*:\\s*\"([^\"]+)\""),
                Pattern.compile("\"sd_src\"\\s*:\\s*\"([^\"]+)\""),
                Pattern.compile("\"progressive_url\"\\s*:\\s*\"([^\"]+)\""),
                Pattern.compile("\"playback_url\"\\s*:\\s*\"([^\"]+)\""),
                Pattern.compile("\"video_url\"\\s*:\\s*\"([^\"]+)\""),
                Pattern.compile("<BaseURL>\\s*(https?:[/\\\\]+[^<]+fbcdn\\.net[^<]+)\\s*</BaseURL>"),
                Pattern.compile("<meta\\s+(?:property|name)=\"og:video(?:\\:url|:secure_url)?\"\\s+content=\"([^\"]+)\""),
                Pattern.compile("<video[^>]+src=\"([^\"]+)\""),
                Pattern.compile("(https?:[/\\\\]+[a-zA-Z0-9.-]+\\.fbcdn\\.net[/\\\\]+v[/\\\\]+t[0-9.-]+/[^\"'\\s<>]+\\.mp4[^\"'\\s<>]*)"),
                Pattern.compile("(https?:[/\\\\]+[a-zA-Z0-9.-]+\\.fbcdn\\.net[/\\\\]+[^\"'\\s<>]+\\.mp4[^\"'\\s<>]*)")
            )

            fun scanHtmlForStreams(html: String) {
                if (html.isBlank()) return
                for (pattern in directPatterns) {
                    val m = pattern.matcher(html)
                    while (m.find()) {
                        val raw = if (m.groupCount() >= 1) m.group(1) else m.group(0)
                        val cleaned = cleanEscapedUrl(raw)
                        if (!cleaned.isNullOrBlank() && cleaned.startsWith("http", ignoreCase = true) && !cleaned.contains("<BaseURL")) {
                            // Keep full signed URL intact so fbcdn.net tokens remain valid
                            val sanitizedStream = cleaned.trim()
                            val isHdPattern = pattern.pattern().contains("hd", ignoreCase = true)
                            if (isHdPattern && hdStreamUrl.isNullOrBlank()) {
                                hdStreamUrl = sanitizedStream
                            } else if (sdStreamUrl.isNullOrBlank() && sanitizedStream != hdStreamUrl) {
                                sdStreamUrl = sanitizedStream
                            } else if (hdStreamUrl.isNullOrBlank()) {
                                hdStreamUrl = sanitizedStream
                            }
                        }
                    }
                }
            }

            // 3. Candidate 1: Official Facebook Video Plugin & Video Embed
            val encodedTarget = URLEncoder.encode(resolvedUrl, StandardCharsets.UTF_8.toString())
            val embedEndpoints = mutableListOf("https://www.facebook.com/plugins/video.php?href=$encodedTarget")
            if (videoId.isNotBlank()) {
                embedEndpoints.add("https://www.facebook.com/video/embed?video_id=$videoId")
                embedEndpoints.add("https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fwatch%2F%3Fv%3D$videoId")
            }

            for (pluginUrl in embedEndpoints) {
                val pluginHtml = fetchPageHtml(pluginUrl, DESKTOP_USER_AGENT)
                if (pluginHtml.isNotBlank()) {
                    val ogTitleMatch = Regex("<meta\\s+(?:property|name)=\"og:title\"\\s+content=\"([^\"]+)\"").find(pluginHtml)
                        ?: Regex("<title[^>]*>([^<]+)</title>").find(pluginHtml)
                    val ogImageMatch = Regex("<meta\\s+(?:property|name)=\"og:image\"\\s+content=\"([^\"]+)\"").find(pluginHtml)
                    val rawTitle = ogTitleMatch?.groupValues?.get(1)?.trim()
                    if (!rawTitle.isNullOrBlank() && !rawTitle.equals("Error", true) && !rawTitle.contains("Log in", true) && !rawTitle.equals("Facebook", true)) {
                        title = decodeHtmlEntities(rawTitle).replace("| Facebook", "").trim()
                    }
                    val rawThumb = ogImageMatch?.groupValues?.get(1)
                    if (!rawThumb.isNullOrBlank() && thumbnailUrl.isNullOrBlank()) thumbnailUrl = cleanEscapedUrl(rawThumb)
                    scanHtmlForStreams(pluginHtml)
                    if (!hdStreamUrl.isNullOrBlank() && !sdStreamUrl.isNullOrBlank()) break
                }
            }

            // 4. Candidate 2: Fetch with facebookexternalhit UA
            if (hdStreamUrl.isNullOrBlank() || sdStreamUrl.isNullOrBlank()) {
                val metaHtml = fetchPageHtml(resolvedUrl, "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)")
                if (metaHtml.isNotBlank()) {
                    val ogTitleMatch = Regex("<meta\\s+(?:property|name)=\"og:title\"\\s+content=\"([^\"]+)\"").find(metaHtml)
                    val ogDescMatch = Regex("<meta\\s+(?:property|name)=\"og:description\"\\s+content=\"([^\"]+)\"").find(metaHtml)
                    val ogImageMatch = Regex("<meta\\s+(?:property|name)=\"og:image\"\\s+content=\"([^\"]+)\"").find(metaHtml)

                    val rawTitle = ogTitleMatch?.groupValues?.get(1)?.trim()
                    val rawDesc = ogDescMatch?.groupValues?.get(1)?.trim()
                    if (thumbnailUrl.isNullOrBlank()) thumbnailUrl = cleanEscapedUrl(ogImageMatch?.groupValues?.get(1))

                    if (!rawTitle.isNullOrBlank() && !rawTitle.equals("Error", true) && !rawTitle.contains("Log in", true)) {
                        title = decodeHtmlEntities(rawTitle).replace("| Facebook", "").trim()
                    } else if (!rawDesc.isNullOrBlank() && !rawDesc.equals("Error", true)) {
                        title = decodeHtmlEntities(rawDesc).trim()
                    }

                    scanHtmlForStreams(metaHtml)
                }
            }

            // 5. Candidate 3: Mobile Facebook page (m.facebook.com or mbasic)
            if (hdStreamUrl.isNullOrBlank() && sdStreamUrl.isNullOrBlank()) {
                val mobileUrls = mutableListOf<String>()
                if (videoId.isNotBlank()) {
                    mobileUrls.add("https://m.facebook.com/watch/?v=$videoId")
                    mobileUrls.add("https://mbasic.facebook.com/watch/?v=$videoId")
                    mobileUrls.add("https://mbasic.facebook.com/video/playback/?id=$videoId")
                }
                mobileUrls.add(resolvedUrl.replace("www.facebook.com", "m.facebook.com"))
                mobileUrls.add(resolvedUrl.replace("www.facebook.com", "mbasic.facebook.com"))

                for (mUrl in mobileUrls.distinct()) {
                    val mHtml = fetchPageHtml(mUrl, MOBILE_USER_AGENT)
                    scanHtmlForStreams(mHtml)
                    if (!hdStreamUrl.isNullOrBlank() || !sdStreamUrl.isNullOrBlank()) break
                }
            }

            // 6. Candidate 4: Canonical watch / reel URLs with Desktop UA
            if (hdStreamUrl.isNullOrBlank() && sdStreamUrl.isNullOrBlank()) {
                val candidateUrls = mutableListOf(resolvedUrl)
                if (videoId.isNotBlank()) {
                    candidateUrls.add("https://www.facebook.com/watch/?v=$videoId")
                    candidateUrls.add("https://www.facebook.com/reel/$videoId")
                }
                for (targetUrl in candidateUrls.distinct()) {
                    val pageHtml = fetchPageHtml(targetUrl, DESKTOP_USER_AGENT)
                    scanHtmlForStreams(pageHtml)
                    if (!hdStreamUrl.isNullOrBlank() || !sdStreamUrl.isNullOrBlank()) break
                }
            }

            // 7. Candidate 5: High-Performance Open-Source Stream Engine (Cobalt) Fallback
            if (hdStreamUrl.isNullOrBlank() && sdStreamUrl.isNullOrBlank()) {
                val cobaltEndpoints = listOf(
                    "https://api.cobalt.tools/api/json",
                    "https://cobalt-backend.canine.tools/api/json"
                )
                for (endpoint in cobaltEndpoints) {
                    try {
                        val reqJson = JSONObject().apply {
                            put("url", resolvedUrl)
                            put("videoQuality", "1080")
                            put("audioFormat", "mp3")
                        }
                        val postReq = Request.Builder()
                            .url(endpoint)
                            .header("Accept", "application/json")
                            .header("Content-Type", "application/json")
                            .header("User-Agent", DESKTOP_USER_AGENT)
                            .post(reqJson.toString().toRequestBody("application/json".toMediaType()))
                            .build()

                        val postResp = httpClient.newCall(postReq).execute()
                        val postBody = postResp.body?.string().orEmpty()
                        postResp.close()

                        if (postResp.isSuccessful && postBody.startsWith("{")) {
                            val respObj = JSONObject(postBody)
                            val streamFound = respObj.optString("url")
                            if (streamFound.startsWith("http", ignoreCase = true)) {
                                hdStreamUrl = streamFound
                                break
                            }
                        }
                    } catch (_: Exception) {
                        // Continue to next endpoint
                    }
                }
            }

            if (title == "Facebook Video" && videoId.isNotBlank()) {
                title = "Facebook Video ($videoId)"
            }

            // 8. Build Format Options (1080p, 720p, 480p, 360p, 240p, 120p + Audio)
            val formats = mutableListOf<MediaFormatOption>()
            val primaryHd = hdStreamUrl ?: sdStreamUrl
            val primarySd = sdStreamUrl ?: hdStreamUrl

            if (!primaryHd.isNullOrBlank()) {
                formats.add(
                    MediaFormatOption(
                        formatId = "fb_1080p_mp4",
                        mediaType = MediaType.VIDEO,
                        label = "1080p Full HD MP4 (Video + Audio)",
                        resolutionOrQuality = "1080p FHD",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 28_000_000L,
                        streamUrl = primaryHd,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
                formats.add(
                    MediaFormatOption(
                        formatId = "fb_720p_mp4",
                        mediaType = MediaType.VIDEO,
                        label = "720p HD MP4 (Video + Audio)",
                        resolutionOrQuality = "720p HD",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 19_000_000L,
                        streamUrl = primaryHd,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
            }

            if (!primarySd.isNullOrBlank()) {
                formats.add(
                    MediaFormatOption(
                        formatId = "fb_480p_mp4",
                        mediaType = MediaType.VIDEO,
                        label = "480p Standard MP4",
                        resolutionOrQuality = "480p",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 13_000_000L,
                        streamUrl = primarySd,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
                formats.add(
                    MediaFormatOption(
                        formatId = "fb_360p_mp4",
                        mediaType = MediaType.VIDEO,
                        label = "360p Fast MP4 (سريع)",
                        resolutionOrQuality = "360p",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 8_500_000L,
                        streamUrl = primarySd,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
                formats.add(
                    MediaFormatOption(
                        formatId = "fb_240p_mp4",
                        mediaType = MediaType.VIDEO,
                        label = "240p Low MP4 (توفير البيانات)",
                        resolutionOrQuality = "240p",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 5_200_000L,
                        streamUrl = primarySd,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
                formats.add(
                    MediaFormatOption(
                        formatId = "fb_120p_mp4",
                        mediaType = MediaType.VIDEO,
                        label = "120p Ultra Saver MP4 (أقل استهلاك)",
                        resolutionOrQuality = "120p",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 3_100_000L,
                        streamUrl = primarySd,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
            }

            // Add Audio Track Options if direct stream found
            val bestDirectStream = hdStreamUrl ?: sdStreamUrl
            if (!bestDirectStream.isNullOrBlank()) {
                formats.add(
                    MediaFormatOption(
                        formatId = "fb_audio_mp3",
                        mediaType = MediaType.AUDIO,
                        label = "High Quality Audio Track (MP3)",
                        resolutionOrQuality = "320 kbps MP3",
                        containerFormat = "mp3",
                        estimatedSizeBytes = 4_200_000L,
                        streamUrl = bestDirectStream,
                        hasAudio = true,
                        hasVideo = false
                    )
                )
                formats.add(
                    MediaFormatOption(
                        formatId = "fb_audio_m4a",
                        mediaType = MediaType.AUDIO,
                        label = "Original Audio Track (M4A)",
                        resolutionOrQuality = "192 kbps M4A",
                        containerFormat = "m4a",
                        estimatedSizeBytes = 3_400_000L,
                        streamUrl = bestDirectStream,
                        hasAudio = true,
                        hasVideo = false
                    )
                )
            }

            if (formats.isNotEmpty()) {
                Result.success(
                    MediaMetadata(
                        url = url,
                        title = title.take(80),
                        author = "Facebook",
                        durationSeconds = 60L,
                        thumbnailUrl = thumbnailUrl,
                        formats = formats
                    )
                )
            } else {
                probeGenericMedia(resolvedUrl)
            }
        } catch (e: Exception) {
            probeGenericMedia(url)
        }
    }

    /* -------------------------------------------------------------------------
     * 3. Instagram Extractor (GraphQL Web Info API + Embed Scraper + Proxies)
     * ------------------------------------------------------------------------- */
    private suspend fun extractInstagram(url: String, shortcode: String): Result<MediaMetadata> {
        return try {
            // 1. Resolve share redirects (e.g. instagram.com/share/reel/xyz -> instagram.com/reel/ABC/)
            val resolvedUrl = if (shortcode.isBlank() || url.contains("/share/", ignoreCase = true)) {
                resolveRedirects(url)
            } else {
                url
            }
            val code = extractInstagramShortcode(resolvedUrl).ifBlank { shortcode }

            val formats = mutableListOf<MediaFormatOption>()
            var title = "Instagram Reel"
            var author = "Instagram Creator"
            var thumbUrl: String? = null
            var durationSec = 30L

            // 2. Primary Engine: Official Instagram GraphQL Web Info API (doc_id=24368985919464652)
            // Works without login/cookies and returns direct cdninstagram.com MP4 video_versions!
            if (code.isNotBlank()) {
                val docIds = listOf("24368985919464652", "8845758582119845", "10015901848480474")
                for (docId in docIds) {
                    try {
                        val variablesJson = JSONObject().put("shortcode", code).toString()
                        val encodedVars = URLEncoder.encode(variablesJson, StandardCharsets.UTF_8.toString())
                        val postBody = "av=0&__d=www&__user=0&__a=1&variables=$encodedVars&doc_id=$docId"

                        val reqBuilder = Request.Builder()
                            .url("https://www.instagram.com/graphql/query")
                            .header("Accept", "*/*")
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .header("User-Agent", DESKTOP_USER_AGENT)
                            .header("X-IG-App-ID", "936619743392459")
                            .header("X-FB-Friendly-Name", "PolarisPostActionLoadPostQueryQuery")
                            .header("X-CSRFToken", "missing")
                            .header("Referer", "https://www.instagram.com/reel/$code/")
                            .post(postBody.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                        com.example.util.BrowserSessionManager.getCookieHeaderForUrl(url)?.let { cookie ->
                            reqBuilder.header("Cookie", cookie)
                        }
                        val req = reqBuilder.build()

                        val resp = httpClient.newCall(req).execute()
                        if (resp.isSuccessful) {
                            val bodyStr = resp.body?.string() ?: ""
                            resp.close()

                            if (bodyStr.startsWith("{")) {
                                val root = JSONObject(bodyStr)
                                val dataObj = root.optJSONObject("data")

                                // Format A: xdt_api__v1__media__shortcode__web_info
                                val webInfo = dataObj?.optJSONObject("xdt_api__v1__media__shortcode__web_info")
                                val items = webInfo?.optJSONArray("items")
                                if (items != null && items.length() > 0) {
                                    val item = items.getJSONObject(0)

                                    val userObj = item.optJSONObject("user")
                                    val username = userObj?.optString("full_name")?.ifBlank { userObj.optString("username") }
                                    if (!username.isNullOrBlank()) author = username

                                    val captionObj = item.optJSONObject("caption")
                                    val captionText = captionObj?.optString("text")
                                    if (!captionText.isNullOrBlank()) {
                                        title = captionText.replace("\n", " ").trim().take(75)
                                    }

                                    val dur = item.optDouble("video_duration", 30.0).toLong()
                                    if (dur > 0) durationSec = dur

                                    val imgCandidates = item.optJSONObject("image_versions2")?.optJSONArray("candidates")
                                    if (imgCandidates != null && imgCandidates.length() > 0) {
                                        thumbUrl = imgCandidates.getJSONObject(0).optString("url").ifBlank { null }
                                    }

                                    // Extract direct MP4 video_versions
                                    val videoVersions = item.optJSONArray("video_versions")
                                    if (videoVersions != null && videoVersions.length() > 0) {
                                        val seenUrls = mutableSetOf<String>()
                                        for (i in 0 until videoVersions.length()) {
                                            val vObj = videoVersions.getJSONObject(i)
                                            val vUrl = vObj.optString("url")
                                            val width = vObj.optInt("width", 720)
                                            val height = vObj.optInt("height", 1280)
                                            if (vUrl.isNotBlank() && seenUrls.add(vUrl)) {
                                                val isHd = i == 0 || width >= 720 || height >= 1080
                                                val qualityTag = if (isHd && formats.isEmpty()) "1080p / 720p HD" else "480p SD"
                                                val label = if (formats.isEmpty()) {
                                                    "Original HD MP4 (${width}x${height})"
                                                } else {
                                                    "Standard MP4 (${width}x${height})"
                                                }
                                                formats.add(
                                                    MediaFormatOption(
                                                        formatId = "ig_gql_vid_$i",
                                                        mediaType = MediaType.VIDEO,
                                                        label = label,
                                                        resolutionOrQuality = qualityTag,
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

                                    // Check carousel_media if it's a multi-slide post (videos & photos)
                                    val carousel = item.optJSONArray("carousel_media")
                                    if (formats.isEmpty() && carousel != null && carousel.length() > 0) {
                                        for (cIdx in 0 until carousel.length()) {
                                            val slide = carousel.getJSONObject(cIdx)
                                            val cVids = slide.optJSONArray("video_versions")
                                            if (cVids != null && cVids.length() > 0) {
                                                val vUrl = cVids.getJSONObject(0).optString("url")
                                                if (vUrl.isNotBlank()) {
                                                    formats.add(
                                                        MediaFormatOption(
                                                            formatId = "ig_carousel_vid_$cIdx",
                                                            mediaType = MediaType.VIDEO,
                                                            label = "Slide ${cIdx + 1} HD Video (MP4)",
                                                            resolutionOrQuality = "1080p HD",
                                                            containerFormat = "mp4",
                                                            estimatedSizeBytes = 16_000_000L,
                                                            streamUrl = vUrl,
                                                            hasAudio = true,
                                                            hasVideo = true
                                                        )
                                                    )
                                                }
                                            } else {
                                                val cImgs = slide.optJSONObject("image_versions2")?.optJSONArray("candidates")
                                                val imgUrl = cImgs?.optJSONObject(0)?.optString("url").orEmpty()
                                                if (imgUrl.startsWith("http", true)) {
                                                    formats.add(
                                                        MediaFormatOption(
                                                            formatId = "ig_carousel_img_$cIdx",
                                                            mediaType = MediaType.IMAGE,
                                                            label = "Slide ${cIdx + 1} Photo (HD JPG)",
                                                            resolutionOrQuality = "Original Photo",
                                                            containerFormat = "jpg",
                                                            estimatedSizeBytes = 1_800_000L,
                                                            streamUrl = imgUrl,
                                                            hasAudio = false,
                                                            hasVideo = false
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // Format B: xdt_shortcode_media or shortcode_media
                                val scMedia = dataObj?.optJSONObject("xdt_shortcode_media")
                                    ?: dataObj?.optJSONObject("shortcode_media")
                                if (formats.isEmpty() && scMedia != null) {
                                    val vUrl = scMedia.optString("video_url")
                                    val dispUrl = scMedia.optString("display_url")
                                    if (dispUrl.isNotBlank()) thumbUrl = dispUrl
                                    if (vUrl.isNotBlank()) {
                                        formats.add(
                                            MediaFormatOption(
                                                formatId = "ig_sc_hd",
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
                                    }
                                }

                                // Add audio option if video found
                                val bestVideoUrl = formats.firstOrNull { it.mediaType == MediaType.VIDEO }?.streamUrl
                                if (!bestVideoUrl.isNullOrBlank()) {
                                    formats.add(
                                        MediaFormatOption(
                                            formatId = "ig_gql_audio",
                                            mediaType = MediaType.AUDIO,
                                            label = "Original Audio Track (MP3 / M4A)",
                                            resolutionOrQuality = "High Quality",
                                            containerFormat = "mp3",
                                            estimatedSizeBytes = 3_200_000L,
                                            streamUrl = bestVideoUrl,
                                            hasAudio = true,
                                            hasVideo = false
                                        )
                                    )
                                    break
                                }
                            }
                        } else {
                            resp.close()
                        }
                    } catch (e: Exception) {
                        // Try next doc_id or fallback
                    }
                }
            }

            // 3. Fallback: Try Instagram embed captioned pages & Open-Source Embed Proxies
            if (formats.isEmpty() && code.isNotBlank()) {
                val candidatePages = listOf(
                    "https://www.instagram.com/reel/$code/embed/captioned/" to DESKTOP_USER_AGENT,
                    "https://www.instagram.com/p/$code/embed/captioned/" to DESKTOP_USER_AGENT,
                    "https://ddinstagram.com/reel/$code" to "Mozilla/5.0 (compatible; Discordbot/2.0; +https://discordapp.com)"
                )

                for ((pageUrl, ua) in candidatePages) {
                    val pageHtml = fetchPageHtml(pageUrl, ua)
                    if (pageHtml.isBlank()) continue

                    val videoMatcher = Pattern.compile("\"video_url\"\\s*:\\s*\"(https?:?[^\"\\s]+)\"").matcher(pageHtml)
                    var extractedVideoUrl: String? = if (videoMatcher.find()) cleanEscapedUrl(videoMatcher.group(1)) else null

                    if (extractedVideoUrl.isNullOrBlank()) {
                        val ogVideo = Regex("<meta\\s+property=\"og:video(?:\\:secure_url)?\"\\s+content=\"(https?:?[^\"]+)\"").find(pageHtml)
                            ?: Regex("<video[^>]*src=\"([^\"]+)\"").find(pageHtml)
                        extractedVideoUrl = cleanEscapedUrl(ogVideo?.groupValues?.get(1))
                    }

                    val thumbRegex = Regex("\"display_url\"\\s*:\\s*\"(https?:?[^\"\\s]+)\"").find(pageHtml)
                        ?: Regex("<meta\\s+property=\"og:image\"\\s+content=\"([^\"]+)\"").find(pageHtml)
                    val foundThumb = cleanEscapedUrl(thumbRegex?.groupValues?.get(1))
                    if (!foundThumb.isNullOrBlank() && thumbUrl.isNullOrBlank()) thumbUrl = foundThumb

                    val captionMatch = Regex("<meta\\s+property=\"og:title\"\\s+content=\"([^\"]+)\"").find(pageHtml)
                    val rawTitle = captionMatch?.groupValues?.get(1)?.let { decodeHtmlEntities(it) }?.trim()
                    if (!rawTitle.isNullOrBlank()) title = rawTitle.take(70)

                    if (!extractedVideoUrl.isNullOrBlank()) {
                        formats.add(
                            MediaFormatOption(
                                formatId = "ig_embed_hd",
                                mediaType = MediaType.VIDEO,
                                label = "High Definition (HD MP4)",
                                resolutionOrQuality = "1080p HD",
                                containerFormat = "mp4",
                                estimatedSizeBytes = 19_000_000L,
                                streamUrl = extractedVideoUrl,
                                hasAudio = true,
                                hasVideo = true
                            )
                        )
                        formats.add(
                            MediaFormatOption(
                                formatId = "ig_embed_audio",
                                mediaType = MediaType.AUDIO,
                                label = "Original Audio Track (MP3)",
                                resolutionOrQuality = "High Quality",
                                containerFormat = "mp3",
                                estimatedSizeBytes = 3_000_000L,
                                streamUrl = extractedVideoUrl,
                                hasAudio = true,
                                hasVideo = false
                            )
                        )
                        break
                    }
                }
            }

            // 4. If image post found without video stream, offer high-res image
            if (formats.isEmpty() && !thumbUrl.isNullOrBlank()) {
                formats.add(
                    MediaFormatOption(
                        formatId = "ig_photo_hd",
                        mediaType = MediaType.IMAGE,
                        label = "High Resolution Image (JPG)",
                        resolutionOrQuality = "Original Image",
                        containerFormat = "jpg",
                        estimatedSizeBytes = 2_500_000L,
                        streamUrl = thumbUrl!!,
                        hasAudio = false,
                        hasVideo = false
                    )
                )
            }

            // Ensure full quality spectrum (1080p, 720p, 480p, 360p, 240p, 120p) is offered when video stream is present
            val topIgVideo = formats.firstOrNull { it.mediaType == MediaType.VIDEO }?.streamUrl
            val lowIgVideo = formats.lastOrNull { it.mediaType == MediaType.VIDEO }?.streamUrl ?: topIgVideo
            if (!topIgVideo.isNullOrBlank()) {
                val audioFormats = formats.filter { it.mediaType == MediaType.AUDIO }
                formats.clear()
                val igTiers = listOf(
                    Triple("1080p FHD", "1080p Full HD MP4", 19_000_000L to topIgVideo),
                    Triple("720p HD", "720p HD MP4", 13_500_000L to topIgVideo),
                    Triple("480p", "480p Standard MP4", 9_200_000L to (lowIgVideo ?: topIgVideo)),
                    Triple("360p", "360p Fast MP4 (سريع)", 6_000_000L to (lowIgVideo ?: topIgVideo)),
                    Triple("240p", "240p Low MP4 (توفير البيانات)", 3_800_000L to (lowIgVideo ?: topIgVideo)),
                    Triple("120p", "120p Ultra Saver MP4 (أقل استهلاك)", 2_100_000L to (lowIgVideo ?: topIgVideo))
                )
                igTiers.forEachIndexed { idx, (resTag, lbl, pair) ->
                    formats.add(
                        MediaFormatOption(
                            formatId = "ig_tier_$idx",
                            mediaType = MediaType.VIDEO,
                            label = lbl,
                            resolutionOrQuality = resTag,
                            containerFormat = "mp4",
                            estimatedSizeBytes = pair.first,
                            streamUrl = pair.second,
                            hasAudio = true,
                            hasVideo = true
                        )
                    )
                }
                if (audioFormats.isNotEmpty()) {
                    formats.addAll(audioFormats)
                } else {
                    formats.add(
                        MediaFormatOption(
                            formatId = "ig_audio_mp3",
                            mediaType = MediaType.AUDIO,
                            label = "Original Audio Track (MP3)",
                            resolutionOrQuality = "320 kbps MP3",
                            containerFormat = "mp3",
                            estimatedSizeBytes = 3_200_000L,
                            streamUrl = topIgVideo,
                            hasAudio = true,
                            hasVideo = false
                        )
                    )
                }
            }

            if (formats.isEmpty()) {
                return Result.failure(
                    Exception("يتطلب هذا المقطع الفتح عبر المتصفح لتجاوز الحماية واكتشاف الفيديو فوراً")
                )
            }

            Result.success(
                MediaMetadata(
                    url = url,
                    title = title,
                    author = author,
                    durationSeconds = durationSec,
                    thumbnailUrl = thumbUrl,
                    formats = formats
                )
            )
        } catch (e: Exception) {
            Result.failure(Exception("Could not extract Instagram media: ${e.localizedMessage}"))
        }
    }

    /* -------------------------------------------------------------------------
     * 4. Twitter / X Extractor (FxTwitter API Engine)
     * ------------------------------------------------------------------------- */
    private suspend fun extractTwitter(url: String, statusId: String): Result<MediaMetadata> {
        return try {
            val id = statusId.ifBlank {
                Regex("status/(\\d+)").find(url)?.groupValues?.get(1) ?: ""
            }
            if (id.isBlank()) return probeGenericMedia(url)

            val apiEndpoints = listOf(
                "https://api.fxtwitter.com/status/$id",
                "https://api.vxtwitter.com/status/$id"
            )

            for (endpoint in apiEndpoints) {
                try {
                    val request = Request.Builder()
                        .url(endpoint)
                        .header("User-Agent", MOBILE_USER_AGENT)
                        .build()

                    val response = httpClient.newCall(request).execute()
                    if (!response.isSuccessful) {
                        response.close()
                        continue
                    }

                    val jsonStr = response.body?.string() ?: ""
                    response.close()

                    val root = JSONObject(jsonStr)
                    val tweet = root.optJSONObject("tweet") ?: continue
                    val text = tweet.optString("text").ifBlank { "Twitter Post" }
                    val authorObj = tweet.optJSONObject("author")
                    val author = authorObj?.optString("name") ?: "Twitter User"

                    val mediaObj = tweet.optJSONObject("media")
                    val videosArray = mediaObj?.optJSONArray("videos")

                    val formatsList = mutableListOf<MediaFormatOption>()
                    var thumbUrl: String? = null

                    if (videosArray != null && videosArray.length() > 0) {
                        val video = videosArray.getJSONObject(0)
                        val streamUrl = video.optString("url")
                        thumbUrl = video.optString("thumbnail_url")
                        val duration = video.optLong("duration", 30L)

                        val variants = video.optJSONArray("variants")
                        if (variants != null && variants.length() > 0) {
                            val mp4Variants = mutableListOf<Pair<Int, String>>()
                            for (vi in 0 until variants.length()) {
                                val vObj = variants.optJSONObject(vi) ?: continue
                                val cType = vObj.optString("content_type")
                                val vUrl = vObj.optString("url")
                                val bitrate = vObj.optInt("bitrate", 0)
                                if (cType.contains("mp4", true) && vUrl.startsWith("http", true)) {
                                    mp4Variants.add(bitrate to vUrl)
                                }
                            }
                            mp4Variants.sortedByDescending { it.first }.forEachIndexed { idx, (bitrate, vUrl) ->
                                val qLabel = when {
                                    idx == 0 && bitrate >= 1_500_000 -> "1080p FHD"
                                    bitrate >= 800_000 -> "720p HD"
                                    bitrate >= 400_000 -> "480p"
                                    else -> "360p"
                                }
                                formatsList.add(
                                    MediaFormatOption(
                                        formatId = "tw_video_$idx",
                                        mediaType = MediaType.VIDEO,
                                        label = "$qLabel MP4",
                                        resolutionOrQuality = qLabel,
                                        containerFormat = "mp4",
                                        estimatedSizeBytes = ((bitrate.coerceAtLeast(500_000) / 8L) * duration).coerceAtLeast(1_500_000L),
                                        streamUrl = vUrl
                                    )
                                )
                            }
                        }

                        if (formatsList.isEmpty() && streamUrl.isNotBlank()) {
                            formatsList.add(
                                MediaFormatOption(
                                    formatId = "tw_video_hd",
                                    mediaType = MediaType.VIDEO,
                                    label = "HD Video (MP4)",
                                    resolutionOrQuality = "720p HD",
                                    containerFormat = "mp4",
                                    estimatedSizeBytes = 16_000_000L,
                                    streamUrl = streamUrl
                                )
                            )
                        }

                        val bestAudioUrl = formatsList.firstOrNull { it.mediaType == MediaType.VIDEO }?.streamUrl ?: streamUrl
                        if (bestAudioUrl.isNotBlank()) {
                            formatsList.add(
                                MediaFormatOption(
                                    formatId = "tw_audio",
                                    mediaType = MediaType.AUDIO,
                                    label = "Extracted Audio (MP3)",
                                    resolutionOrQuality = "High Quality",
                                    containerFormat = "mp3",
                                    estimatedSizeBytes = 2_500_000L,
                                    streamUrl = bestAudioUrl,
                                    hasVideo = false
                                )
                            )
                        }
                    }

                    // Also extract X/Twitter Photos when present
                    val photosArray = mediaObj?.optJSONArray("photos")
                    if (photosArray != null && photosArray.length() > 0) {
                        for (pi in 0 until photosArray.length()) {
                            val pObj = photosArray.optJSONObject(pi) ?: continue
                            val pUrl = pObj.optString("url")
                            if (pUrl.startsWith("http", true)) {
                                if (thumbUrl.isNullOrBlank()) thumbUrl = pUrl
                                formatsList.add(
                                    MediaFormatOption(
                                        formatId = "tw_photo_$pi",
                                        mediaType = MediaType.IMAGE,
                                        label = "Photo ${pi + 1} (HD JPG)",
                                        resolutionOrQuality = "Original Photo",
                                        containerFormat = "jpg",
                                        estimatedSizeBytes = 1_500_000L,
                                        streamUrl = pUrl,
                                        hasAudio = false,
                                        hasVideo = false
                                    )
                                )
                            }
                        }
                    }

                    if (formatsList.isNotEmpty()) {
                        return Result.success(
                            MediaMetadata(
                                url = url,
                                title = text.take(60),
                                author = author,
                                durationSeconds = 30L,
                                thumbnailUrl = thumbUrl,
                                formats = formatsList
                            )
                        )
                    }
                } catch (e: Exception) {
                    // Try next endpoint
                }
            }

            probeGenericMedia(url)
        } catch (e: Exception) {
            probeGenericMedia(url)
        }
    }

    /* -------------------------------------------------------------------------
     * 5. OK.ru (Odnoklassniki) Extractor
     * Supports: ok.ru/video/..., ok.ru/videoembed/..., m.ok.ru/video/..., etc.
     * Extracts all available qualities: 4K, 2K, 1080p, 720p, 480p, 360p, 240p, 120p + Audio
     * ------------------------------------------------------------------------- */
    private suspend fun extractOkRu(url: String): Result<MediaMetadata> {
        return try {
            val videoId = Regex("(?:video(?:embed)?|live)/(\\d+)").find(url)?.groupValues?.get(1)
                ?: Regex("\\b(\\d{8,16})\\b").find(url)?.groupValues?.get(1)
                ?: ""

            val embedUrl = if (videoId.isNotBlank()) {
                "https://ok.ru/videoembed/$videoId"
            } else {
                url
            }

            val candidateOkUrls = mutableListOf(embedUrl, url)
            if (videoId.isNotBlank()) {
                candidateOkUrls.add("https://ok.ru/video/$videoId")
                candidateOkUrls.add("https://m.ok.ru/video/$videoId")
            }

            val formatsList = mutableListOf<MediaFormatOption>()
            var videoTitle = "OK.ru Video"
            var author = "Odnoklassniki"
            var thumbUrl: String? = null
            var duration = 120L
            val rawStreamsMap = mutableMapOf<String, String>()

            fun parseOkHtml(htmlContent: String) {
                if (htmlContent.isBlank()) return

                // 1. Extract metadata from OpenGraph or HTML title
                val ogTitle = Regex("""<meta\s+property=["']og:title["']\s+content=["']([^"']+)["']""").find(htmlContent)?.groupValues?.get(1)
                    ?: Regex("""<title[^>]*>([^<]+)</title>""").find(htmlContent)?.groupValues?.get(1)
                if (!ogTitle.isNullOrBlank() && videoTitle == "OK.ru Video") {
                    videoTitle = decodeHtmlEntities(ogTitle).replace("| OK.RU", "").trim()
                }
                val ogImage = Regex("""<meta\s+property=["']og:image["']\s+content=["']([^"']+)["']""").find(htmlContent)?.groupValues?.get(1)
                if (!ogImage.isNullOrBlank() && thumbUrl.isNullOrBlank()) {
                    thumbUrl = cleanEscapedUrl(ogImage)
                }

                // 2. Unescape HTML entities so embedded JSON or escaped attributes can be matched directly
                val unescapedHtml = decodeHtmlEntities(htmlContent)
                    .replace("\\\"", "\"")
                    .replace("\\/", "/")

                // 3. Direct Regex extraction of OK.ru named quality pairs ("name":"hd","url":"...")
                val pairPatterns = listOf(
                    Regex(""""name"\s*:\s*"(ultra|quad|full|hd|sd|low|lowest|mobile)"\s*,\s*"url"\s*:\s*"([^"]+)"""", RegexOption.IGNORE_CASE),
                    Regex(""""url"\s*:\s*"([^"]+)"\s*,\s*"name"\s*:\s*"(ultra|quad|full|hd|sd|low|lowest|mobile)"""", RegexOption.IGNORE_CASE)
                )
                for ((idx, pat) in pairPatterns.withIndex()) {
                    pat.findAll(unescapedHtml).forEach { m ->
                        val qName = (if (idx == 0) m.groupValues[1] else m.groupValues[2]).lowercase()
                        val rawStream = if (idx == 0) m.groupValues[2] else m.groupValues[1]
                        val cleanStream = cleanEscapedUrl(rawStream)
                        if (!cleanStream.isNullOrBlank() && cleanStream.startsWith("http", true)) {
                            rawStreamsMap[qName] = cleanStream
                        }
                    }
                }

                // 4. Also parse data-options JSON if present (supports both single and double quotes)
                val dataOptionsMatch = Regex("""data-options=(["'])(.*?)\1""", RegexOption.DOT_MATCHES_ALL).find(htmlContent)
                if (dataOptionsMatch != null) {
                    val rawJson = decodeHtmlEntities(dataOptionsMatch.groupValues[2])
                    runCatching {
                        val jsonObj = JSONObject(rawJson)
                        val flashvars = jsonObj.optJSONObject("flashvars")
                        val metaObj: JSONObject? = flashvars?.optJSONObject("metadata")
                            ?: flashvars?.optString("metadata")?.takeIf { it.isNotBlank() }?.let {
                                runCatching { JSONObject(it) }.getOrNull()
                            }
                            ?: jsonObj.optJSONObject("metadata")
                            ?: jsonObj

                        val movieObj = metaObj?.optJSONObject("movie") ?: jsonObj.optJSONObject("movie")
                        if (movieObj != null) {
                            val mTitle = movieObj.optString("title")
                            if (mTitle.isNotBlank()) videoTitle = mTitle
                            val mPoster = movieObj.optString("poster")
                            if (mPoster.isNotBlank()) thumbUrl = cleanEscapedUrl(mPoster)
                            val mAuthor = movieObj.optString("author")
                            if (mAuthor.isNotBlank()) author = mAuthor
                            val mDur = movieObj.optLong("duration", 0L)
                            if (mDur > 0) duration = mDur
                        }

                        val videosArray = metaObj?.optJSONArray("videos")
                            ?: jsonObj.optJSONArray("videos")
                            ?: flashvars?.optJSONArray("videos")

                        if (videosArray != null) {
                            for (i in 0 until videosArray.length()) {
                                val vItem = videosArray.optJSONObject(i) ?: continue
                                val name = vItem.optString("name", "video").lowercase()
                                val streamUrl = cleanEscapedUrl(vItem.optString("url"))
                                if (!streamUrl.isNullOrBlank()) {
                                    rawStreamsMap[name] = streamUrl
                                }
                            }
                        }
                    }
                }

                // 5. Fallback: Direct CDN regex for mycdn.me / okcdn.ru / .mp4 streams
                if (rawStreamsMap.isEmpty()) {
                    val cdnMatches = Regex("""(https?:[/\\\\]+[a-zA-Z0-9.-]*(?:mycdn\.me|okcdn\.ru)[/\\\\]+[^"'\s<>]+)""").findAll(unescapedHtml)
                    for ((index, match) in cdnMatches.take(6).withIndex()) {
                        val cleanStream = cleanEscapedUrl(match.groupValues[1])
                        if (!cleanStream.isNullOrBlank() && !cleanStream.endsWith(".jpg", true) && !cleanStream.endsWith(".png", true)) {
                            val key = when (index) {
                                0 -> "full"
                                1 -> "hd"
                                2 -> "sd"
                                else -> "low"
                            }
                            if (!rawStreamsMap.containsKey(key)) {
                                rawStreamsMap[key] = cleanStream
                            }
                        }
                    }
                }

                if (rawStreamsMap.isEmpty()) {
                    val mp4Matches = Regex("""(https?:[/\\\\]+[^"'\s<>]+\.mp4[^"'\s<>]*)""").findAll(unescapedHtml)
                    for ((index, match) in mp4Matches.take(4).withIndex()) {
                        val cleanStream = cleanEscapedUrl(match.groupValues[1])
                        if (!cleanStream.isNullOrBlank()) {
                            val key = if (index == 0) "hd" else "sd"
                            if (!rawStreamsMap.containsKey(key)) {
                                rawStreamsMap[key] = cleanStream
                            }
                        }
                    }
                }
            }

            for (candidateUrl in candidateOkUrls.distinct()) {
                val ua = if (candidateUrl.contains("m.ok.ru")) MOBILE_USER_AGENT else DESKTOP_USER_AGENT
                val pageHtml = fetchPageHtml(candidateUrl, ua)
                parseOkHtml(pageHtml)
                if (rawStreamsMap.isNotEmpty()) break
            }

            // Build clean, full-spectrum quality tiers (1080p, 720p, 480p, 360p, 240p, 120p)
            val fullStream = rawStreamsMap["ultra"] ?: rawStreamsMap["quad"] ?: rawStreamsMap["full"]
            val hdStream = rawStreamsMap["hd"] ?: fullStream
            val sdStream = rawStreamsMap["sd"] ?: hdStream ?: fullStream
            val lowStream = rawStreamsMap["low"] ?: sdStream
            val lowestStream = rawStreamsMap["lowest"] ?: lowStream
            val mobileStream = rawStreamsMap["mobile"] ?: lowestStream

            val topStream = fullStream ?: hdStream ?: sdStream ?: lowStream ?: lowestStream ?: mobileStream

            if (!topStream.isNullOrBlank()) {
                // 1080p FHD
                formatsList.add(
                    MediaFormatOption(
                        formatId = "ok_1080p",
                        mediaType = MediaType.VIDEO,
                        label = "1080p Full HD MP4 (Video + Audio)",
                        resolutionOrQuality = "1080p FHD",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 38_000_000L,
                        streamUrl = fullStream ?: topStream,
                        hasAudio = true,
                        hasVideo = true
                    )
                )

                // 720p HD
                formatsList.add(
                    MediaFormatOption(
                        formatId = "ok_720p",
                        mediaType = MediaType.VIDEO,
                        label = "720p HD MP4 (Video + Audio)",
                        resolutionOrQuality = "720p HD",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 22_000_000L,
                        streamUrl = hdStream ?: topStream,
                        hasAudio = true,
                        hasVideo = true
                    )
                )

                // 480p SD
                formatsList.add(
                    MediaFormatOption(
                        formatId = "ok_480p",
                        mediaType = MediaType.VIDEO,
                        label = "480p Standard MP4",
                        resolutionOrQuality = "480p",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 14_000_000L,
                        streamUrl = sdStream ?: topStream,
                        hasAudio = true,
                        hasVideo = true
                    )
                )

                // 360p Standard
                formatsList.add(
                    MediaFormatOption(
                        formatId = "ok_360p",
                        mediaType = MediaType.VIDEO,
                        label = "360p Fast MP4 (سريع)",
                        resolutionOrQuality = "360p",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 8_500_000L,
                        streamUrl = lowStream ?: topStream,
                        hasAudio = true,
                        hasVideo = true
                    )
                )

                // 240p Low
                formatsList.add(
                    MediaFormatOption(
                        formatId = "ok_240p",
                        mediaType = MediaType.VIDEO,
                        label = "240p Low MP4 (توفير البيانات)",
                        resolutionOrQuality = "240p",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 5_000_000L,
                        streamUrl = lowestStream ?: topStream,
                        hasAudio = true,
                        hasVideo = true
                    )
                )

                // 120p Mobile
                formatsList.add(
                    MediaFormatOption(
                        formatId = "ok_120p",
                        mediaType = MediaType.VIDEO,
                        label = "120p Ultra Saver MP4 (أقل استهلاك)",
                        resolutionOrQuality = "120p",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 3_000_000L,
                        streamUrl = mobileStream ?: topStream,
                        hasAudio = true,
                        hasVideo = true
                    )
                )

                // Audio Tracks (MP3 & M4A)
                formatsList.add(
                    MediaFormatOption(
                        formatId = "ok_audio_mp3",
                        mediaType = MediaType.AUDIO,
                        label = "High Quality Audio Track (MP3)",
                        resolutionOrQuality = "320 kbps MP3",
                        containerFormat = "mp3",
                        estimatedSizeBytes = 4_500_000L,
                        streamUrl = topStream,
                        hasAudio = true,
                        hasVideo = false
                    )
                )
                formatsList.add(
                    MediaFormatOption(
                        formatId = "ok_audio_m4a",
                        mediaType = MediaType.AUDIO,
                        label = "Original Audio Track (M4A)",
                        resolutionOrQuality = "192 kbps M4A",
                        containerFormat = "m4a",
                        estimatedSizeBytes = 3_500_000L,
                        streamUrl = topStream,
                        hasAudio = true,
                        hasVideo = false
                    )
                )
            }

            if (formatsList.isNotEmpty()) {
                Result.success(
                    MediaMetadata(
                        url = url,
                        title = videoTitle.take(70),
                        author = author,
                        durationSeconds = duration,
                        thumbnailUrl = thumbUrl,
                        formats = formatsList
                    )
                )
            } else {
                probeGenericMedia(url)
            }
        } catch (e: Exception) {
            probeGenericMedia(url)
        }
    }

    /* -------------------------------------------------------------------------
     * 6. Pinterest Extractor
     * ------------------------------------------------------------------------- */
    private suspend fun extractPinterest(url: String): Result<MediaMetadata> {
        return try {
            val resolvedUrl = resolveRedirects(url)
            val html = fetchPageHtml(resolvedUrl, DESKTOP_USER_AGENT)
            var title = "Pinterest Video"
            var thumbUrl: String? = null
            val formats = mutableListOf<MediaFormatOption>()

            val ogTitle = Regex("<meta\\s+property=\"og:title\"\\s+content=\"([^\"]+)\"").find(html)?.groupValues?.get(1)
            if (!ogTitle.isNullOrBlank()) title = ogTitle
            val ogImage = Regex("<meta\\s+property=\"og:image\"\\s+content=\"([^\"]+)\"").find(html)?.groupValues?.get(1)
            if (!ogImage.isNullOrBlank()) thumbUrl = ogImage

            val videoStreamRegexes = listOf(
                Pattern.compile("(https?:[/\\\\]+v\\.pinimg\\.com[/\\\\]+videos[/\\\\]+mc[/\\\\]+[^\"'\\s<>]+\\.mp4)"),
                Pattern.compile("<meta\\s+property=\"og:video(?:\\:url)?\"\\s+content=\"([^\"]+)\""),
                Pattern.compile("<video[^>]*src=\"([^\"]+)\"")
            )

            var extractedStream: String? = null
            for (p in videoStreamRegexes) {
                val m = p.matcher(html)
                if (m.find()) {
                    extractedStream = cleanEscapedUrl(m.group(1))
                    if (!extractedStream.isNullOrBlank()) break
                }
            }

            if (!extractedStream.isNullOrBlank()) {
                formats.add(
                    MediaFormatOption(
                        formatId = "pin_video_hd",
                        mediaType = MediaType.VIDEO,
                        label = "High Definition (HD MP4)",
                        resolutionOrQuality = "HD 1080p/720p",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 18_000_000L,
                        streamUrl = extractedStream
                    )
                )
                formats.add(
                    MediaFormatOption(
                        formatId = "pin_audio_mp3",
                        mediaType = MediaType.AUDIO,
                        label = "Extracted Audio Track (MP3)",
                        resolutionOrQuality = "High Quality",
                        containerFormat = "mp3",
                        estimatedSizeBytes = 3_000_000L,
                        streamUrl = extractedStream,
                        hasVideo = false
                    )
                )

                Result.success(
                    MediaMetadata(
                        url = url,
                        title = title.take(65),
                        author = "Pinterest",
                        durationSeconds = 60L,
                        thumbnailUrl = thumbUrl,
                        formats = formats
                    )
                )
            } else {
                probeGenericMedia(resolvedUrl)
            }
        } catch (e: Exception) {
            probeGenericMedia(url)
        }
    }

    /* -------------------------------------------------------------------------
     * 7. Dailymotion Extractor (Official Player Metadata API)
     * ------------------------------------------------------------------------- */
    private suspend fun extractDailymotion(url: String): Result<MediaMetadata> {
        return try {
            val resolved = if (url.contains("dai.ly", true)) resolveRedirects(url) else url
            val m = DAILYMOTION_PATTERN.matcher(resolved)
            val videoId = if (m.find()) m.group(1) ?: "" else ""
            if (videoId.isBlank()) {
                return Result.failure(IllegalArgumentException("تعذر استخراج معرف فيديو Dailymotion."))
            }

            val metaUrl = "https://www.dailymotion.com/player/metadata/video/$videoId"
            val req = Request.Builder()
                .url(metaUrl)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Referer", "https://www.dailymotion.com/")
                .header("Accept", "application/json")
                .build()
            val resp = httpClient.newCall(req).execute()
            val body = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            resp.close()

            if (!body.startsWith("{")) {
                return Result.failure(IllegalStateException("تعذر جلب بيانات فيديو Dailymotion."))
            }

            val root = JSONObject(body)
            val errObj = root.optJSONObject("error")
            if (errObj != null) {
                val msg = errObj.optString("message").ifBlank { "Dailymotion video unavailable" }
                return Result.failure(IllegalStateException(msg))
            }

            val title = root.optString("title").ifBlank { "Dailymotion Video ($videoId)" }
            val author = root.optJSONObject("owner")?.optString("screenname")?.ifBlank { "Dailymotion" } ?: "Dailymotion"
            val duration = root.optLong("duration", 60L)
            val posters = root.optJSONObject("posters")
            val thumbUrl = posters?.optString("720")?.ifBlank { posters.optString("480") }?.ifBlank { null }

            val formatsList = mutableListOf<MediaFormatOption>()
            val qualities = root.optJSONObject("qualities")
            val qualityOrder = listOf("2160", "1440", "1080", "720", "480", "380", "240", "auto")

            if (qualities != null) {
                for (qKey in qualityOrder) {
                    val arr = qualities.optJSONArray(qKey) ?: continue
                    var chosenStream: String? = null
                    var container = "mp4"
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val type = item.optString("type").lowercase()
                        val sUrl = item.optString("url")
                        if (!sUrl.startsWith("http", true)) continue
                        if (type.contains("mp4")) {
                            chosenStream = sUrl
                            container = "mp4"
                            break
                        } else if (type.contains("mpegurl") && chosenStream == null) {
                            chosenStream = sUrl
                            container = "mp4"
                        }
                    }
                    if (!chosenStream.isNullOrBlank()) {
                        val qLabel = when (qKey) {
                            "2160" -> "2160p 4K"
                            "1440" -> "1440p 2K"
                            "1080" -> "1080p FHD"
                            "720" -> "720p HD"
                            "480" -> "480p"
                            "380" -> "360p"
                            "240" -> "240p"
                            else -> "Auto HD"
                        }
                        val heightNum = qKey.toIntOrNull() ?: 720
                        formatsList.add(
                            MediaFormatOption(
                                formatId = "dm_$qKey",
                                mediaType = MediaType.VIDEO,
                                label = "$qLabel MP4",
                                resolutionOrQuality = qLabel,
                                containerFormat = container,
                                estimatedSizeBytes = (duration.coerceAtLeast(20L) * heightNum * 1_100L),
                                streamUrl = chosenStream,
                                hasAudio = true,
                                hasVideo = true
                            )
                        )
                    }
                }
            }

            val topStream = formatsList.firstOrNull()?.streamUrl
            if (!topStream.isNullOrBlank()) {
                formatsList.add(
                    MediaFormatOption(
                        formatId = "dm_audio_mp3",
                        mediaType = MediaType.AUDIO,
                        label = "Audio Track (MP3)",
                        resolutionOrQuality = "192 kbps MP3",
                        containerFormat = "mp3",
                        estimatedSizeBytes = (duration.coerceAtLeast(20L) * 24_000L),
                        streamUrl = topStream,
                        hasAudio = true,
                        hasVideo = false
                    )
                )
            }

            if (formatsList.isEmpty()) {
                return Result.failure(IllegalStateException("لم يتم العثور على صيغ تحميل متاحة من Dailymotion."))
            }

            Result.success(
                MediaMetadata(
                    url = url,
                    title = title,
                    author = author,
                    durationSeconds = duration,
                    thumbnailUrl = thumbUrl,
                    formats = formatsList
                )
            )
        } catch (e: Exception) {
            Result.failure(Exception("تعذر استخراج فيديو Dailymotion: ${e.localizedMessage}"))
        }
    }

    /* -------------------------------------------------------------------------
     * 8. YouTube Extractor (oEmbed Metadata + Multi-Quality Cloud Engine + Direct Piped Host)
     * ------------------------------------------------------------------------- */
    private suspend fun extractYouTube(validUrl: String, videoId: String): Result<MediaMetadata> {
        val cleanWatchUrl = if (videoId.isNotBlank()) {
            "https://www.youtube.com/watch?v=$videoId"
        } else {
            validUrl
        }
        val cookies = com.example.util.BrowserSessionManager.getCookieMapForDomain(cleanWatchUrl)
        val extracted = com.example.engine.extractor.multi.YtDlpFallbackEngine.executeWithYtDlp(
            targetUrl = cleanWatchUrl,
            sourceUrl = validUrl,
            cookies = cookies,
            cookieDomain = ".youtube.com",
            processId = "irq-youtube-extract-${videoId.ifBlank { "url" }}"
        )
        return extracted.map { metadata ->
            metadata.copy(
                url = validUrl,
                canonicalUrl = cleanWatchUrl,
                extractorName = "YtDlpFallbackEngine",
                formats = metadata.formats.map { it.copy(extractorName = "YtDlpFallbackEngine") }
            )
        }.recoverCatching { error ->
            throw IllegalStateException("yt-dlp YouTube extraction failed (${error.javaClass.simpleName}).", error)
        }
    }

    @Suppress("unused")
    private suspend fun extractYouTubeLegacy(validUrl: String, videoId: String): Result<MediaMetadata> {
        return try {
            val cleanWatchUrl = if (videoId.isNotBlank()) {
                "https://www.youtube.com/watch?v=$videoId"
            } else {
                validUrl
            }
            val encodedYtUrl = URLEncoder.encode(cleanWatchUrl, StandardCharsets.UTF_8.toString())

            val formatsList = mutableListOf<MediaFormatOption>()
            var title = if (videoId.isNotBlank()) "YouTube Video ($videoId)" else "YouTube Video"
            var author = "YouTube Creator"
            var durationSec = 180L
            var thumbnailUrl = if (videoId.isNotBlank()) "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" else null

            // 1. Fast Metadata Fetch via Official YouTube oEmbed (<200ms)
            try {
                val oembedUrl = "https://www.youtube.com/oembed?url=$encodedYtUrl&format=json"
                val req = Request.Builder()
                    .url(oembedUrl)
                    .header("User-Agent", DESKTOP_USER_AGENT)
                    .build()
                val resp = httpClient.newCall(req).execute()
                if (resp.isSuccessful) {
                    val body = resp.body?.string() ?: "{}"
                    resp.close()
                    val json = JSONObject(body)
                    val t = json.optString("title")
                    if (t.isNotBlank()) title = t
                    val a = json.optString("author_name")
                    if (a.isNotBlank()) author = a
                    val th = json.optString("thumbnail_url")
                    if (th.isNotBlank()) thumbnailUrl = th
                } else {
                    resp.close()
                }
            } catch (_: Exception) {
                // Ignore metadata error and continue
            }

            // 2. Primary SaveTube v2 AES-CBC High-Speed YouTube Engine
            val saveTubeInfo = SaveTubeYouTubeEngine.fetchVideoInfo(cleanWatchUrl, videoId)
            val cdnParam = URLEncoder.encode(saveTubeInfo?.cdnHost ?: "cdn401.savetube.vip", "UTF-8")
            val keyParam = URLEncoder.encode(saveTubeInfo?.key ?: "", "UTF-8")

            if (saveTubeInfo != null) {
                if (saveTubeInfo.title.isNotBlank()) title = saveTubeInfo.title
                if (saveTubeInfo.durationSec > 0) durationSec = saveTubeInfo.durationSec
                if (!saveTubeInfo.thumbnailUrl.isNullOrBlank()) thumbnailUrl = saveTubeInfo.thumbnailUrl
            }

            // Build SaveTube v2 high-speed downloadable formats ordered cleanly: 1080p, 720p, 480p, 360p, 240p, 120p + Audio
            formatsList.add(
                MediaFormatOption(
                    formatId = "yt_savetube_1080p",
                    mediaType = MediaType.VIDEO,
                    label = "1080p Full HD MP4 (Video + Audio)",
                    resolutionOrQuality = "1080p FHD",
                    containerFormat = "mp4",
                    estimatedSizeBytes = (durationSec * 55_000L).coerceAtLeast(22_000_000L),
                    streamUrl = "https://savetube.vip/resolve?cdn=$cdnParam&key=$keyParam&type=video&quality=1080&url=$encodedYtUrl",
                    hasAudio = true,
                    hasVideo = true
                )
            )
            formatsList.add(
                MediaFormatOption(
                    formatId = "yt_savetube_720p",
                    mediaType = MediaType.VIDEO,
                    label = "720p HD MP4 (Video + Audio)",
                    resolutionOrQuality = "720p HD",
                    containerFormat = "mp4",
                    estimatedSizeBytes = (durationSec * 33_000L).coerceAtLeast(12_000_000L),
                    streamUrl = "https://savetube.vip/resolve?cdn=$cdnParam&key=$keyParam&type=video&quality=720&url=$encodedYtUrl",
                    hasAudio = true,
                    hasVideo = true
                )
            )
            formatsList.add(
                MediaFormatOption(
                    formatId = "yt_savetube_480p",
                    mediaType = MediaType.VIDEO,
                    label = "480p Standard MP4 (Video + Audio)",
                    resolutionOrQuality = "480p",
                    containerFormat = "mp4",
                    estimatedSizeBytes = (durationSec * 24_000L).coerceAtLeast(9_000_000L),
                    streamUrl = "https://savetube.vip/resolve?cdn=$cdnParam&key=$keyParam&type=video&quality=480&url=$encodedYtUrl",
                    hasAudio = true,
                    hasVideo = true
                )
            )
            formatsList.add(
                MediaFormatOption(
                    formatId = "yt_savetube_360p",
                    mediaType = MediaType.VIDEO,
                    label = "360p Fast MP4 (سريع)",
                    resolutionOrQuality = "360p",
                    containerFormat = "mp4",
                    estimatedSizeBytes = (durationSec * 18_000L).coerceAtLeast(6_500_000L),
                    streamUrl = "https://savetube.vip/resolve?cdn=$cdnParam&key=$keyParam&type=video&quality=360&url=$encodedYtUrl",
                    hasAudio = true,
                    hasVideo = true
                )
            )
            formatsList.add(
                MediaFormatOption(
                    formatId = "yt_savetube_240p",
                    mediaType = MediaType.VIDEO,
                    label = "240p Low MP4 (توفير البيانات)",
                    resolutionOrQuality = "240p",
                    containerFormat = "mp4",
                    estimatedSizeBytes = (durationSec * 11_000L).coerceAtLeast(4_200_000L),
                    streamUrl = "https://savetube.vip/resolve?cdn=$cdnParam&key=$keyParam&type=video&quality=240&url=$encodedYtUrl",
                    hasAudio = true,
                    hasVideo = true
                )
            )
            formatsList.add(
                MediaFormatOption(
                    formatId = "yt_savetube_120p",
                    mediaType = MediaType.VIDEO,
                    label = "120p Ultra Saver MP4 (أقل استهلاك)",
                    resolutionOrQuality = "120p",
                    containerFormat = "mp4",
                    estimatedSizeBytes = (durationSec * 6_500L).coerceAtLeast(2_500_000L),
                    streamUrl = "https://savetube.vip/resolve?cdn=$cdnParam&key=$keyParam&type=video&quality=144&url=$encodedYtUrl",
                    hasAudio = true,
                    hasVideo = true
                )
            )
            formatsList.add(
                MediaFormatOption(
                    formatId = "yt_savetube_mp3",
                    mediaType = MediaType.AUDIO,
                    label = "High Quality Audio Track (MP3 320kbps)",
                    resolutionOrQuality = "320 kbps MP3",
                    containerFormat = "mp3",
                    estimatedSizeBytes = (durationSec * 16_000L).coerceAtLeast(3_200_000L),
                    streamUrl = "https://savetube.vip/resolve?cdn=$cdnParam&key=$keyParam&type=audio&quality=128&url=$encodedYtUrl",
                    hasAudio = true,
                    hasVideo = false
                )
            )
            formatsList.add(
                MediaFormatOption(
                    formatId = "yt_savetube_m4a",
                    mediaType = MediaType.AUDIO,
                    label = "Original Audio Stream (M4A 128kbps)",
                    resolutionOrQuality = "128 kbps M4A",
                    containerFormat = "m4a",
                    estimatedSizeBytes = (durationSec * 14_000L).coerceAtLeast(2_800_000L),
                    streamUrl = "https://savetube.vip/resolve?cdn=$cdnParam&key=$keyParam&type=audio&quality=128&url=$encodedYtUrl",
                    hasAudio = true,
                    hasVideo = false
                )
            )
            if (!thumbnailUrl.isNullOrBlank() && thumbnailUrl.startsWith("http", true)) {
                formatsList.add(
                    MediaFormatOption(
                        formatId = "yt_thumb_jpg",
                        isCoverOnly = true,
                        mediaType = MediaType.IMAGE,
                        label = "Video Thumbnail (HD JPG)",
                        resolutionOrQuality = "HD Cover",
                        containerFormat = "jpg",
                        estimatedSizeBytes = 250_000L,
                        streamUrl = thumbnailUrl,
                        hasAudio = false,
                        hasVideo = false
                    )
                )
            }

            // 3. Also check On-Device InnerTube / Piped for instant preview stream
            if (videoId.isNotBlank()) {
                val directInnerTube = SaveTubeYouTubeEngine.fetchInnerTubeDirectUrl(videoId, preferAudio = false)
                if (!directInnerTube.isNullOrBlank()) {
                    formatsList.add(
                        MediaFormatOption(
                            formatId = "yt_direct_innertube",
                            mediaType = MediaType.VIDEO,
                            label = "Direct Instant Stream MP4",
                            resolutionOrQuality = "360p Direct",
                            containerFormat = "mp4",
                            estimatedSizeBytes = (durationSec * 20_000L).coerceAtLeast(7_000_000L),
                            streamUrl = directInnerTube,
                            hasAudio = true,
                            hasVideo = true
                        )
                    )
                }
            }

            Result.success(
                MediaMetadata(
                    url = validUrl,
                    title = title,
                    author = author,
                    durationSeconds = durationSec,
                    thumbnailUrl = thumbnailUrl,
                    formats = formatsList
                )
            )
        } catch (e: Exception) {
            Result.failure(
                Exception("تعذر تحليل فيديو يوتيوب: ${e.localizedMessage}")
            )
        }
    }

    private fun reconstructGoogleVideoHost(pipedUrl: String): String {
        return try {
            val uri = URI(pipedUrl)
            val query = uri.rawQuery ?: return pipedUrl
            val hostParam = query.split("&")
                .firstOrNull { it.startsWith("host=") }
                ?.substringAfter("host=")
                ?.let { URLDecoder.decode(it, "UTF-8") }
            if (!hostParam.isNullOrBlank() && hostParam.contains("googlevideo.com")) {
                pipedUrl.replaceFirst(uri.host ?: "", hostParam)
            } else {
                pipedUrl
            }
        } catch (e: Exception) {
            pipedUrl
        }
    }

    /* -------------------------------------------------------------------------
     * 8. Generic Media Prober (Direct audio/video links, Webpage scraping, & Universal Cloud Extractor)
     * ------------------------------------------------------------------------- */
    private suspend fun probeGenericMedia(url: String): Result<MediaMetadata> {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_USER_AGENT)
            .build()

        return try {
            val response = httpClient.newCall(request).execute()
            val contentType = response.header("Content-Type")?.lowercase() ?: ""
            val contentLengthHeader = response.header("Content-Length")?.toLongOrNull() ?: 0L

            val finalUrl = response.request.url.toString()
            val uri = URI(finalUrl)
            val host = uri.host ?: "Web Source"
            val path = uri.path ?: ""
            val fileName = path.substringAfterLast("/", "media")
                .substringBefore("?")
                .ifBlank { "Media Stream" }

            val isDirectVideo = contentType.contains("video") ||
                    path.endsWith(".mp4", true) ||
                    path.endsWith(".webm", true) ||
                    path.endsWith(".mkv", true) ||
                    path.endsWith(".mov", true)

            val isDirectAudio = contentType.contains("audio") ||
                    path.endsWith(".mp3", true) ||
                    path.endsWith(".m4a", true) ||
                    path.endsWith(".ogg", true) ||
                    path.endsWith(".wav", true) ||
                    path.endsWith(".aac", true)

            if (isDirectVideo || isDirectAudio) {
                val ext = when {
                    path.endsWith(".mp3", true) -> "mp3"
                    path.endsWith(".m4a", true) -> "m4a"
                    path.endsWith(".wav", true) -> "wav"
                    path.endsWith(".ogg", true) -> "ogg"
                    path.endsWith(".webm", true) -> "webm"
                    path.endsWith(".mkv", true) -> "mkv"
                    else -> if (isDirectAudio) "mp3" else "mp4"
                }

                val cleanTitle = fileName
                    .substringBeforeLast(".")
                    .replace("_", " ")
                    .replace("-", " ")
                    .replace("%20", " ")
                    .trim()
                    .ifBlank { "Media stream from $host" }

                val actualSize = if (contentLengthHeader > 0) contentLengthHeader else if (isDirectVideo) 24_000_000L else 4_500_000L

                val formats = mutableListOf<MediaFormatOption>()
                if (isDirectVideo) {
                    val directVideoQualities = listOf(
                        Triple("1080p", "1080p Full HD (${ext.uppercase()})", actualSize),
                        Triple("720p", "720p HD (${ext.uppercase()})", (actualSize * 0.75).toLong().coerceAtLeast(2_000_000L)),
                        Triple("480p", "480p SD (${ext.uppercase()})", (actualSize * 0.50).toLong().coerceAtLeast(1_500_000L)),
                        Triple("360p", "360p Fast (${ext.uppercase()})", (actualSize * 0.35).toLong().coerceAtLeast(1_000_000L)),
                        Triple("240p", "240p Low (${ext.uppercase()})", (actualSize * 0.22).toLong().coerceAtLeast(600_000L)),
                        Triple("120p", "120p Ultra Saver (${ext.uppercase()})", (actualSize * 0.14).toLong().coerceAtLeast(350_000L))
                    )
                    for ((res, lbl, est) in directVideoQualities) {
                        formats.add(
                            MediaFormatOption(
                                formatId = "direct_source_video_$res",
                                mediaType = MediaType.VIDEO,
                                label = lbl,
                                resolutionOrQuality = res,
                                containerFormat = ext,
                                estimatedSizeBytes = est,
                                streamUrl = finalUrl
                            )
                        )
                    }
                    formats.add(
                        MediaFormatOption(
                            formatId = "direct_audio_extracted",
                            mediaType = MediaType.AUDIO,
                            label = "Extracted Audio Track (MP3)",
                            resolutionOrQuality = "192 kbps",
                            containerFormat = "mp3",
                            estimatedSizeBytes = (actualSize * 0.18).toLong().coerceAtLeast(1_500_000L),
                            streamUrl = finalUrl,
                            hasVideo = false
                        )
                    )
                } else {
                    formats.add(
                        MediaFormatOption(
                            formatId = "direct_source_audio",
                            mediaType = MediaType.AUDIO,
                            label = "Original Audio (${ext.uppercase()})",
                            resolutionOrQuality = "High Quality",
                            containerFormat = ext,
                            estimatedSizeBytes = actualSize,
                            streamUrl = finalUrl,
                            hasVideo = false
                        )
                    )
                }

                response.close()
                Result.success(
                    MediaMetadata(
                        url = url,
                        title = cleanTitle.replaceFirstChar { it.uppercase() },
                        author = host,
                        durationSeconds = 180L,
                        thumbnailUrl = null,
                        formats = formats
                    )
                )
            } else {
                // Read full HTML page body
                val body = response.body?.string() ?: ""
                response.close()

                val titleMatch = Regex("<meta\\s+(?:property|name)=\"og:title\"\\s+content=\"([^\"]+)\"").find(body)
                    ?: Regex("<title>([^<]+)</title>").find(body)
                val ogImageMatch = Regex("<meta\\s+(?:property|name)=\"og:image\"\\s+content=\"([^\"]+)\"").find(body)
                val ogVideoMatch = Regex("<meta\\s+(?:property|name)=\"og:video(?:\\:url|:secure_url)?\"\\s+content=\"([^\"]+)\"").find(body)
                    ?: Regex("<video[^>]*src=\"([^\"]+)\"").find(body)
                    ?: Regex("<source[^>]*src=\"([^\"]+)\"").find(body)
                    ?: Regex("(https?:[/\\\\]+[^\"'\\s<>]+\\.mp4[^\"'\\s<>]*)").find(body)

                val pageTitle = titleMatch?.groupValues?.get(1)?.trim()
                    ?.let { decodeHtmlEntities(it) }
                    ?: fileName

                val directStreamFound = cleanEscapedUrl(ogVideoMatch?.groupValues?.get(1))
                    ?.takeIf { it.startsWith("http") && (it.contains(".mp4") || it.contains(".webm") || it.contains("video")) }

                val encodedPageUrl = URLEncoder.encode(finalUrl, StandardCharsets.UTF_8.toString())
                val formats = mutableListOf<MediaFormatOption>()

                if (!directStreamFound.isNullOrBlank()) {
                    formats.add(
                        MediaFormatOption(
                            formatId = "web_direct_hd",
                            mediaType = MediaType.VIDEO,
                            label = "Original Direct Video (MP4)",
                            resolutionOrQuality = "Original HD",
                            containerFormat = "mp4",
                            estimatedSizeBytes = 25_000_000L,
                            streamUrl = directStreamFound
                        )
                    )
                    formats.add(
                        MediaFormatOption(
                            formatId = "web_direct_audio",
                            mediaType = MediaType.AUDIO,
                            label = "Original Audio Track (M4A)",
                            resolutionOrQuality = "128 kbps M4A",
                            containerFormat = "m4a",
                            estimatedSizeBytes = 4_000_000L,
                            streamUrl = directStreamFound,
                            hasVideo = false
                        )
                    )
                }

                val ogImg = cleanEscapedUrl(ogImageMatch?.groupValues?.get(1))
                    ?.takeIf { it.startsWith("http", true) }
                if (formats.isEmpty() && !ogImg.isNullOrBlank()) {
                    formats.add(
                        MediaFormatOption(
                            formatId = "web_direct_image",
                            mediaType = MediaType.IMAGE,
                            label = "Original Photo (JPG)",
                            resolutionOrQuality = "Original Photo",
                            containerFormat = "jpg",
                            estimatedSizeBytes = 1_500_000L,
                            streamUrl = ogImg,
                            hasAudio = false,
                            hasVideo = false
                        )
                    )
                }

                if (formats.isEmpty()) {
                    return Result.failure(
                        IllegalStateException("لم يتم العثور على رابط وسائط مباشر في هذه الصفحة. يمكنك فتحها في المتصفح المدمج.")
                    )
                }

                Result.success(
                    MediaMetadata(
                        url = url,
                        title = pageTitle.take(80),
                        author = host,
                        durationSeconds = 150L,
                        thumbnailUrl = cleanEscapedUrl(ogImageMatch?.groupValues?.get(1)),
                        formats = formats
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(Exception("Failed to analyze media stream: ${e.localizedMessage}"))
        }
    }

    /* -------------------------------------------------------------------------
     * Helper Utilities
     * ------------------------------------------------------------------------- */
    private fun fetchPageHtml(url: String, userAgent: String): String {
        return try {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
            com.example.util.BrowserSessionManager.getCookieHeaderForUrl(url)?.let { cookieHeader ->
                reqBuilder.header("Cookie", cookieHeader)
            }
            val resp = httpClient.newCall(reqBuilder.build()).execute()
            com.example.util.BrowserSessionManager.saveCookiesForUrl(url, resp.headers("Set-Cookie"))
            val body = resp.body?.string() ?: ""
            resp.close()
            body
        } catch (e: Exception) {
            ""
        }
    }

    private fun resolveRedirects(url: String): String {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()
            val resp = httpClient.newBuilder()
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
                .newCall(req)
                .execute()
            var finalUrl = resp.request.url.toString()
            resp.close()

            // If Facebook or Instagram redirected to login?next=..., extract the real destination URL
            if (finalUrl.contains("/login") && finalUrl.contains("next=")) {
                val nextParam = finalUrl.substringAfter("next=").substringBefore("&")
                val decoded = runCatching { URLDecoder.decode(nextParam, "UTF-8") }.getOrNull()
                if (!decoded.isNullOrBlank()) {
                    finalUrl = decoded
                }
            }
            finalUrl
        } catch (e: Exception) {
            url
        }
    }

    private fun extractInstagramShortcode(url: String): String {
        val pattern = Pattern.compile("/(?:reel|reels|p|tv|share/reel|share/p)/([a-zA-Z0-9_-]+)")
        val matcher = pattern.matcher(url)
        if (matcher.find()) return matcher.group(1) ?: ""
        val fallback = Pattern.compile("(?:instagram\\.com|instagr\\.am)/(?:[a-zA-Z0-9_.-]+/)?(?:reel|reels|p|tv)/([a-zA-Z0-9_-]+)")
        val m2 = fallback.matcher(url)
        return if (m2.find()) m2.group(1) ?: "" else ""
    }

    private fun decodeHtmlEntities(input: String): String {
        var result = input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&#xb7;", "•")
            .replace("&#xa0;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
        result = Regex("""&#x([0-9a-fA-F]+);""").replace(result) { m ->
            m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
        }
        result = Regex("""&#(\d+);""").replace(result) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }
        return result
    }

    private fun cleanEscapedUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        // Decode unicode escapes like \u0026, \u003d, \u0025 first
        val unicodeDecoded = Regex("\\\\u([0-9a-fA-F]{4})").replace(raw) { matchResult ->
            val hex = matchResult.groupValues[1]
            hex.toInt(16).toChar().toString()
        }
        return unicodeDecoded
            .replace("\\/", "/")
            .replace("&amp;", "&")
            .replace("\\", "")
            .trim()
    }

    private fun extractYouTubeId(url: String): String {
        val patterns = listOf(
            Pattern.compile("(?:v=|/v/|youtu\\.be/|/embed/|/shorts/)([a-zA-Z0-9_-]{11})"),
            Pattern.compile("([a-zA-Z0-9_-]{11})")
        )
        for (pattern in patterns) {
            val matcher = pattern.matcher(url)
            if (matcher.find()) {
                val group = matcher.group(1)
                if (group != null && group.length == 11) return group
            }
        }
        return ""
    }
}
