package com.example.engine.extractor.tiktok

import com.example.data.model.ExtractionStatus
import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaIntentType
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.extractor.multi.BrowserMediaSnifferStore
import com.example.engine.extractor.multi.ClassifiedExtractionException
import com.example.engine.extractor.multi.ExtractionErrorClassifier
import com.example.engine.extractor.multi.ExtractionResultValidator
import com.example.engine.extractor.multi.MediaSessionManager
import com.example.engine.extractor.multi.MediaValidationEngine
import com.example.engine.extractor.multi.YtDlpFallbackEngine
import com.example.util.BrowserSessionManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Isolated Multi-Strategy TikTok Extractor:
 *  Strategy 1: Native Kotlin TikWM API Extractor (Video HD/SD/WM, Audio, Photo Slideshow)
 *  Strategy 2: Web Page & Structured Media Data Extractor (Canonical + embed/v2 + player/v1 + __UNIVERSAL_DATA_FOR_REHYDRATION__ / SIGI_STATE)
 *  Strategy 3: yt-dlp Fallback (local binary when available + Kotlin JSON/rehydration bridge)
 *  Strategy 4: Authorized Browser/WebView WAF guidance (never passes webpage URL as streamUrl)
 */
object TikTokMultiStrategyExtractor {

    private const val MOBILE_UA = MediaSessionManager.MOBILE_UA
    private const val DESKTOP_UA = MediaSessionManager.DESKTOP_UA

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .cookieJar(BrowserSessionManager.persistentCookieJar)
            .build()
    }

    fun extract(rawUrl: String): Result<MediaMetadata> {
        val startMs = System.currentTimeMillis()
        val resolved = TikTokSmartUrlResolver.resolve(rawUrl)
            ?: return Result.failure(IllegalArgumentException("رابط TikTok غير صالح أو غير آمن."))

        val rejected = mutableListOf<String>()
        var lastHttpStatus = resolved.lastHttpStatus
        var lastContentType = ""
        var nativeStatus = "NOT_RUN"
        val ytDlpStatusInitial = YtDlpFallbackEngine.getStatusSummary()
        var ytDlpStatus = ytDlpStatusInitial
        val ytDlpVersion = YtDlpFallbackEngine.getVersionSummary()
        var fallbackAttempted = false
        var fallbackResult = "NOT_ATTEMPTED"
        var wafChallengeDetected = false
        var browserAttempted = false
        var browserCandidatesCount = 0
        val isLoggedIn = BrowserSessionManager.isDomainLoggedIn("https://www.tiktok.com")
        val isSessionExpired = BrowserSessionManager.isDomainSessionExpired("https://www.tiktok.com")
        val sessionStatus = when {
            isSessionExpired -> "EXPIRED"
            isLoggedIn -> "AUTHENTICATED"
            else -> "GUEST"
        }

        // Strategy 0: Check if Authenticated Browser WebView already captured verified streams for this post
        val browserMeta = BrowserMediaSnifferStore.toMediaMetadata(
            pageUrl = resolved.canonicalUrl,
            canonicalUrl = resolved.canonicalUrl,
            mediaId = resolved.mediaId,
            fallbackTitle = "TikTok Media"
        ) ?: BrowserMediaSnifferStore.toMediaMetadata(
            pageUrl = resolved.sourceUrl,
            canonicalUrl = resolved.canonicalUrl,
            mediaId = resolved.mediaId,
            fallbackTitle = "TikTok Media"
        )
        if (browserMeta != null) {
            browserAttempted = true
            browserCandidatesCount = browserMeta.formats.size
            val validated = ExtractionResultValidator.validate(browserMeta, resolved.expectedMediaType, resolved.sourceUrl)
            if (ExtractionResultValidator.isCompleteSuccess(validated)) {
                fallbackResult = "AUTHENTICATED_BROWSER_SUCCESS"
                recordReport(resolved, lastHttpStatus, lastContentType, "SKIPPED_BROWSER_HIT", ytDlpStatus, ytDlpVersion, fallbackResult, false, sessionStatus, browserAttempted, browserCandidatesCount, validated, rejected, null, startMs, "OK")
                return Result.success(validated)
            }
        }

        // Strategy 1: Native Kotlin TikWM API Extractor
        val nativeRes = runNativeTikWm(resolved, rejected)
        if (nativeRes.isSuccess) {
            val meta = ExtractionResultValidator.validate(nativeRes.getOrThrow(), resolved.expectedMediaType, resolved.sourceUrl)
            if (ExtractionResultValidator.isCompleteSuccess(meta)) {
                nativeStatus = "SUCCESS"
                recordReport(resolved, lastHttpStatus, lastContentType, nativeStatus, ytDlpStatus, ytDlpVersion, fallbackResult, false, sessionStatus, browserAttempted, browserCandidatesCount, meta, rejected, null, startMs, "OK")
                return Result.success(meta)
            }
            nativeStatus = "PARTIAL_${meta.extractionStatus.name}"
        } else {
            nativeStatus = "FAILED: ${nativeRes.exceptionOrNull()?.message.orEmpty()}"
        }

        // Strategy 2: Web Page & Structured Media Data Extractor (Canonical + Embed + Player + Mobile)
        fallbackAttempted = true
        val webTargets = buildList {
            add(resolved.canonicalUrl)
            if (resolved.mediaId.isNotBlank()) {
                add("https://www.tiktok.com/embed/v2/${resolved.mediaId}")
                add("https://www.tiktok.com/player/v1/${resolved.mediaId}")
                add("https://m.tiktok.com/v/${resolved.mediaId}.html")
            }
        }.distinct()

        for (target in webTargets) {
            val fetch = fetchPageWithCookies(target, resolved.sourceUrl)
            lastHttpStatus = fetch.statusCode
            lastContentType = fetch.contentType

            if (fetch.body.length in 1..64 && fetch.statusCode == 200) {
                wafChallengeDetected = true
                rejected.add("$target -> WAF/JS challenge (${fetch.body.length} bytes)")
                continue
            }

            if (fetch.body.isNotBlank()) {
                val rehydrated = YtDlpFallbackEngine.parseTikTokHtmlRehydration(fetch.body, resolved.sourceUrl)
                if (rehydrated.isSuccess) {
                    val validated = ExtractionResultValidator.validate(rehydrated.getOrThrow(), resolved.expectedMediaType, resolved.sourceUrl)
                    if (ExtractionResultValidator.isCompleteSuccess(validated)) {
                        fallbackResult = "REHYDRATION_SUCCESS"
                        recordReport(resolved, lastHttpStatus, lastContentType, nativeStatus, ytDlpStatus, ytDlpVersion, fallbackResult, false, sessionStatus, browserAttempted, browserCandidatesCount, validated, rejected, null, startMs, "OK")
                        return Result.success(validated)
                    }
                } else {
                    rehydrated.exceptionOrNull()?.message?.let { rejected.add("$target -> $it") }
                }
            }
        }

        // Strategy 3: Real yt-dlp Universal Fallback (youtubedl-android / local binary + session cookies)
        val tiktokCookies = BrowserSessionManager.getCookieMapForDomain("tiktok.com")
        val ytDlpRes = YtDlpFallbackEngine.executeWithYtDlp(
            targetUrl = resolved.canonicalUrl,
            sourceUrl = resolved.sourceUrl,
            cookies = tiktokCookies,
            cookieDomain = ".tiktok.com"
        )
        if (ytDlpRes.isSuccess) {
            val validated = ExtractionResultValidator.validate(ytDlpRes.getOrThrow(), resolved.expectedMediaType, resolved.sourceUrl)
            if (ExtractionResultValidator.isCompleteSuccess(validated)) {
                ytDlpStatus = YtDlpFallbackEngine.getStatusSummary()
                fallbackResult = "YTDLP_SUCCESS"
                recordReport(resolved, lastHttpStatus, lastContentType, nativeStatus, ytDlpStatus, ytDlpVersion, fallbackResult, false, sessionStatus, browserAttempted, browserCandidatesCount, validated, rejected, null, startMs, "OK")
                return Result.success(validated)
            }
        } else {
            ytDlpStatus = YtDlpFallbackEngine.getStatusSummary()
            rejected.add("yt-dlp: ${ytDlpRes.exceptionOrNull()?.message.orEmpty()}")
        }

        val drmDetected = BrowserMediaSnifferStore.isDrmDetected(resolved.canonicalUrl) ||
            BrowserMediaSnifferStore.isDrmDetected(resolved.sourceUrl)

        val preliminaryFailure = ExtractionErrorClassifier.classify(
            sourceUrl = resolved.sourceUrl,
            canonicalUrl = resolved.canonicalUrl,
            platform = "TikTok",
            httpStatus = lastHttpStatus,
            rawSignals = rejected + listOfNotNull(nativeStatus.takeIf { it.startsWith("FAILED") }),
            isLoggedIn = isLoggedIn,
            isSessionExpired = isSessionExpired,
            wafChallenge = wafChallengeDetected,
            drmDetected = drmDetected
        )
        fallbackResult = preliminaryFailure.errorCode.name

        recordReport(
            resolved = resolved,
            httpStatus = lastHttpStatus,
            contentType = lastContentType,
            nativeStatus = nativeStatus,
            ytDlpStatus = ytDlpStatus,
            ytDlpVersion = ytDlpVersion,
            fallbackResult = fallbackResult,
            loginRequired = preliminaryFailure.loginRequired,
            sessionStatus = sessionStatus,
            browserAttempted = browserAttempted,
            browserCandidatesCount = browserCandidatesCount,
            meta = null,
            rejected = rejected,
            failureReason = preliminaryFailure.userMessage,
            startMs = startMs,
            errorCode = preliminaryFailure.errorCode.name
        )
        val formattedDiag = TikTokDiagnosticsStore.lastReport?.toFormattedReport().orEmpty()
        val finalFailure = preliminaryFailure.copy(diagnosticReport = formattedDiag)
        return Result.failure(ClassifiedExtractionException(finalFailure))
    }

    private fun runNativeTikWm(resolved: TikTokResolvedUrl, rejected: MutableList<String>): Result<MediaMetadata> {
        val urlsToTry = listOf(resolved.canonicalUrl, resolved.sourceUrl).distinct()
        val endpoints = listOf("https://www.tikwm.com/api/", "https://api.tikwm.com/api/")

        for (targetUrl in urlsToTry) {
            val encoded = URLEncoder.encode(targetUrl, StandardCharsets.UTF_8.name())
            for (ep in endpoints) {
                try {
                    val req = Request.Builder()
                        .url(ep)
                        .header("User-Agent", MOBILE_UA)
                        .header("Accept", "application/json")
                        .post("url=$encoded&hd=1".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                        .build()
                    val jsonStr = client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use ""
                        resp.body?.string().orEmpty()
                    }
                    if (!jsonStr.startsWith("{")) continue
                    val root = JSONObject(jsonStr)
                    if (root.optInt("code", -1) != 0) {
                        rejected.add("$ep -> code=${root.optInt("code")} msg=${root.optString("msg")}")
                        continue
                    }
                    val data = root.optJSONObject("data") ?: continue
                    val title = data.optString("title").ifBlank { "TikTok Video" }
                    val authorObj = data.optJSONObject("author")
                    val author = authorObj?.optString("nickname")?.ifBlank { authorObj.optString("unique_id") } ?: "TikTok Creator"
                    val duration = data.optLong("duration", 15L)
                    val cover = normalizeTikWmUrl(data.optString("cover").ifBlank { data.optString("origin_cover") })
                    val playUrl = normalizeTikWmUrl(data.optString("play"))
                    val hdPlayUrl = normalizeTikWmUrl(data.optString("hdplay"))
                    val wmPlayUrl = normalizeTikWmUrl(data.optString("wmplay"))
                    val musicUrl = normalizeTikWmUrl(data.optString("music"))
                    val imagesArray = data.optJSONArray("images")
                    val hasPhotoSlides = imagesArray != null && imagesArray.length() > 0

                    val formats = mutableListOf<MediaFormatOption>()
                    if (imagesArray != null && imagesArray.length() > 0) {
                        for (i in 0 until imagesArray.length()) {
                            val imgUrl = normalizeTikWmUrl(imagesArray.optString(i))
                            if (imgUrl.startsWith("http", true) && !MediaValidationEngine.isWebpageShareUrl(imgUrl, resolved.sourceUrl)) {
                                formats.add(
                                    MediaFormatOption(
                                        formatId = "tt_img_$i",
                                        mediaType = MediaType.IMAGE,
                                        label = "Photo ${i + 1} (HD JPG)",
                                        resolutionOrQuality = "Original Photo",
                                        containerFormat = "jpg",
                                        estimatedSizeBytes = 1_500_000L,
                                        streamUrl = imgUrl,
                                        hasAudio = false,
                                        hasVideo = false,
                                        extractorName = "TikWM"
                                    )
                                )
                            }
                        }
                    }

                    val bestStream = hdPlayUrl.ifBlank { playUrl }.ifBlank { wmPlayUrl }
                    if (!hasPhotoSlides && bestStream.startsWith("http", true) && !MediaValidationEngine.isWebpageShareUrl(bestStream, resolved.sourceUrl)) {
                        formats.add(
                            MediaFormatOption(
                                formatId = "tt_1080p",
                                mediaType = MediaType.VIDEO,
                                label = "1080p Full HD MP4 (بدون علامة مائية)",
                                resolutionOrQuality = "1080p FHD",
                                containerFormat = "mp4",
                                estimatedSizeBytes = data.optLong("hd_size", 18_000_000L).coerceAtLeast(5_000_000L),
                                streamUrl = bestStream,
                                hasAudio = true,
                                hasVideo = true,
                                backupUrls = listOf(playUrl, wmPlayUrl).filter { it.startsWith("http", true) && it != bestStream },
                                extractorName = "TikWM"
                            )
                        )
                    }
                    if (!hasPhotoSlides && playUrl.startsWith("http", true) && playUrl != bestStream) {
                        formats.add(
                            MediaFormatOption(
                                formatId = "tt_720p",
                                mediaType = MediaType.VIDEO,
                                label = "720p HD MP4 (بدون علامة مائية)",
                                resolutionOrQuality = "720p HD",
                                containerFormat = "mp4",
                                estimatedSizeBytes = data.optLong("size", 10_000_000L).coerceAtLeast(2_000_000L),
                                streamUrl = playUrl,
                                hasAudio = true,
                                hasVideo = true,
                                extractorName = "TikWM"
                            )
                        )
                    }
                    if (musicUrl.startsWith("http", true) && !MediaValidationEngine.isWebpageShareUrl(musicUrl, resolved.sourceUrl)) {
                        formats.add(
                            MediaFormatOption(
                                formatId = "tt_audio",
                                mediaType = MediaType.AUDIO,
                                label = "Original Sound Track (MP3)",
                                resolutionOrQuality = "High Quality",
                                containerFormat = "mp3",
                                estimatedSizeBytes = (duration * 24_000L).coerceAtLeast(1_200_000L),
                                streamUrl = musicUrl,
                                hasAudio = true,
                                hasVideo = false,
                                extractorName = "TikWM"
                            )
                        )
                    }
                    if (cover.startsWith("http", true)) {
                        formats.add(
                            MediaFormatOption(
                                formatId = "tt_cover",
                                mediaType = MediaType.IMAGE,
                                label = "Cover Thumbnail (JPG)",
                                resolutionOrQuality = "Cover JPG",
                                containerFormat = "jpg",
                                estimatedSizeBytes = 400_000L,
                                streamUrl = cover,
                                hasAudio = false,
                                hasVideo = false,
                                isCoverOnly = true,
                                extractorName = "TikWM"
                            )
                        )
                    }

                    if (formats.isNotEmpty()) {
                        return Result.success(
                            MediaMetadata(
                                url = resolved.sourceUrl,
                                canonicalUrl = resolved.canonicalUrl,
                                mediaId = resolved.mediaId.ifBlank { null },
                                title = title,
                                author = author,
                                durationSeconds = duration,
                                thumbnailUrl = cover.ifBlank { null },
                                formats = formats,
                                intentType = resolved.expectedMediaType,
                                extractorName = "TikTokNativeTikWM"
                            )
                        )
                    }
                } catch (e: Exception) {
                    rejected.add("$ep -> ${e.localizedMessage}")
                }
            }
        }
        return Result.failure(IllegalStateException("Native TikWM returned no valid media"))
    }

    private data class PageFetch(val statusCode: Int, val contentType: String, val body: String)

    private fun fetchPageWithCookies(url: String, sourceUrl: String): PageFetch {
        return runCatching {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
            MediaSessionManager.applyHeaders(reqBuilder, url, sourceUrl)
            client.newCall(reqBuilder.build()).execute().use { resp ->
                PageFetch(
                    statusCode = resp.code,
                    contentType = resp.header("Content-Type").orEmpty(),
                    body = resp.body?.string().orEmpty()
                )
            }
        }.getOrElse { PageFetch(0, "", "") }
    }

    private fun runLocalYtDlpBinary(canonicalUrl: String, sourceUrl: String): Result<MediaMetadata> {
        val bin = listOf(
            "/data/data/com.termux/files/usr/bin/yt-dlp",
            "/system/bin/yt-dlp",
            "/usr/local/bin/yt-dlp"
        ).firstOrNull { File(it).canExecute() }
            ?: return Result.failure(IllegalStateException("yt-dlp binary not installed"))

        return runCatching {
            val pb = ProcessBuilder(bin, "--no-warnings", "--dump-single-json", "--no-playlist", canonicalUrl)
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val completed = proc.waitFor(20, TimeUnit.SECONDS)
            if (!completed) {
                proc.destroyForcibly()
                throw IllegalStateException("yt-dlp timed out")
            }
            val output = proc.inputStream.bufferedReader().readText()
            YtDlpFallbackEngine.parseYtDlpJson(output, sourceUrl).getOrThrow()
        }
    }

    private fun normalizeTikWmUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return if (trimmed.startsWith("/")) "https://www.tikwm.com$trimmed" else trimmed
    }

    private fun recordReport(
        resolved: TikTokResolvedUrl,
        httpStatus: Int,
        contentType: String,
        nativeStatus: String,
        ytDlpStatus: String,
        ytDlpVersion: String,
        fallbackResult: String,
        loginRequired: Boolean,
        sessionStatus: String,
        browserAttempted: Boolean,
        browserCandidatesCount: Int,
        meta: MediaMetadata?,
        rejected: List<String>,
        failureReason: String?,
        startMs: Long,
        errorCode: String
    ) {
        TikTokDiagnosticsStore.lastReport = TikTokDiagnosticsReport(
            sourceUrl = resolved.sourceUrl,
            canonicalUrl = resolved.canonicalUrl,
            platform = "TikTok",
            mediaId = resolved.mediaId,
            httpStatus = httpStatus,
            redirectCount = resolved.redirectCount,
            contentType = contentType,
            expectedMediaType = resolved.expectedMediaType.name,
            nativeExtractorResult = nativeStatus,
            ytDlpInitStatus = ytDlpStatus,
            ytDlpVersion = ytDlpVersion,
            fallbackResult = fallbackResult,
            loginRequired = loginRequired,
            sessionStatus = sessionStatus,
            browserExtractionAttempted = browserAttempted,
            browserMediaCandidates = browserCandidatesCount,
            validVideoCandidates = meta?.formats?.count { it.mediaType == MediaType.VIDEO } ?: 0,
            validAudioCandidates = meta?.formats?.count { it.mediaType == MediaType.AUDIO } ?: 0,
            validImageCandidates = meta?.formats?.count { it.mediaType == MediaType.IMAGE && !it.isCoverOnly } ?: 0,
            rejectedCandidates = rejected,
            finalErrorCode = errorCode,
            failureReason = failureReason,
            extractionDurationMs = System.currentTimeMillis() - startMs
        )
    }
}
