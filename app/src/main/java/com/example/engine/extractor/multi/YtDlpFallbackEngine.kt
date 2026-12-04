package com.example.engine.extractor.multi

import android.content.Context
import android.os.Build
import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.util.SecurityGuard
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Level-2 Universal Fallback Extraction Engine:
 *  - Embedded Python + yt-dlp runtime via io.github.junkfood02.youtubedl-android:library:0.18.1
 *  - Local yt-dlp binary bridge (when running on host/Termux)
 *  - Pure-Kotlin yt-dlp JSON & TikTok HTML/JSON rehydration parser
 */
object YtDlpFallbackEngine {

    const val ENGINE_VERSION = "2026.11.23 (bundled yt-dlp)"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    var isRuntimeInitialized: Boolean = false
        private set

    @Volatile
    var initStatus: String = "NOT_INITIALIZED"
        private set

    @Volatile
    var runtimeVersion: String = ENGINE_VERSION
        private set

    @Volatile
    private var ffmpegInitialized: Boolean = false

    @Volatile
    private var ffmpegStatus: String = "NOT_INITIALIZED"

    @Volatile
    var lastInitError: String? = null
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
        if (isRuntimeInitialized) return
        synchronized(this) {
            if (isRuntimeInitialized) return
            runCatching {
                YoutubeDL.getInstance().init(context.applicationContext)
                isRuntimeInitialized = true
                val ver = runCatching { YoutubeDL.getInstance().version(context.applicationContext) }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                runtimeVersion = ver ?: ENGINE_VERSION
                initStatus = "INITIALIZED (${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"})"
                lastInitError = null
                runCatching {
                    FFmpeg.getInstance().init(context.applicationContext)
                    ffmpegInitialized = File(
                        context.applicationInfo.nativeLibraryDir,
                        "libffmpeg.so"
                    ).exists()
                    ffmpegStatus = if (ffmpegInitialized) "AVAILABLE" else "NOT_PACKAGED"
                }.onFailure { error ->
                    ffmpegInitialized = false
                    ffmpegStatus = "INIT_FAILED: ${error.javaClass.simpleName}"
                }
            }.onFailure { err ->
                isRuntimeInitialized = false
                initStatus = "INIT_FAILED: ${err.javaClass.simpleName}"
                lastInitError = err.message
                ffmpegInitialized = false
                ffmpegStatus = "YT_DLP_NOT_INITIALIZED"
            }
        }
    }

    fun getStatusSummary(): String = when {
        isRuntimeInitialized -> initStatus
        isLocalYtDlpBinaryAvailable() -> "LOCAL_BINARY_READY"
        else -> initStatus
    }

    fun getVersionSummary(): String = if (isRuntimeInitialized) runtimeVersion else "NOT_AVAILABLE"
    fun isFfmpegAvailable(): Boolean = ffmpegInitialized
    fun getFfmpegStatus(): String = ffmpegStatus
    fun cancel(processId: String) { YoutubeDL.getInstance().destroyProcessById(processId) }
    fun javascriptRuntimeStatus(): String {
        val dir = appContext?.applicationInfo?.nativeLibraryDir ?: return "NOT_CHECKED"
        return if (File(dir, "libqjs.so").isFile || File(dir, "libdeno.so").isFile) {
            "PACKAGED"
        } else {
            "NOT_PACKAGED: yt-dlp Android's configured QuickJS runtime is missing"
        }
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun isLocalYtDlpBinaryAvailable(): Boolean {
        val candidates = listOf(
            "/data/data/com.termux/files/usr/bin/yt-dlp",
            "/system/bin/yt-dlp",
            "/usr/local/bin/yt-dlp"
        )
        return candidates.any { File(it).canExecute() }
    }

    fun canonicalYouTubeWatchUrl(url: String): String {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return url
        val host = uri.host?.lowercase() ?: return url
        if (host !in setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be", "www.youtu.be")) {
            return url
        }

        val videoId = if (host.endsWith("youtu.be")) {
            uri.path.orEmpty().trim('/').substringBefore('/')
        } else {
            uri.rawQuery.orEmpty().split('&')
                .firstOrNull { it.substringBefore('=').equals("v", true) }
                ?.substringAfter('=', "")
                ?: uri.path.orEmpty().split('/')
                    .windowed(2)
                    .firstNotNullOfOrNull { (segment, id) ->
                        id.takeIf { segment in setOf("shorts", "embed", "live") }
                    }
        }
        if (videoId.isNullOrBlank() || !videoId.matches(Regex("[A-Za-z0-9_-]{11}"))) return url
        return "https://www.youtube.com/watch?v=$videoId"
    }

    /**
     * Executes real embedded yt-dlp via youtubedl-android (or local binary fallback)
     * with optional Netscape cookie map for authenticated extraction.
     */
    fun executeWithYtDlp(
        targetUrl: String,
        sourceUrl: String,
        cookies: Map<String, String> = emptyMap(),
        cookieDomain: String = ".tiktok.com",
        processId: String? = null
    ): Result<MediaMetadata> {
        val ctx = appContext
        if (ctx != null && !isRuntimeInitialized) {
            init(ctx)
        }

        if (isRuntimeInitialized) {
            var tempCookieFile: File? = null
            try {
                val isYouTube = targetUrl.contains("youtube.com", true) || targetUrl.contains("youtu.be", true)
                val cleanTarget = if (isYouTube) canonicalYouTubeWatchUrl(targetUrl) else targetUrl

                val request = YoutubeDLRequest(cleanTarget).apply {
                    addOption("--dump-single-json")
                    addOption("--no-warnings")
                    addOption("--no-playlist")
                    ctx?.applicationInfo?.nativeLibraryDir?.let { dir ->
                        val qjs = File(dir, "libqjs.so")
                        if (qjs.canExecute()) addOption("--js-runtimes", "quickjs:" + qjs.absolutePath)
                    }
                    if (isYouTube) {
                        addOption("--remote-components", "ejs:github")
                    } else {
                        addOption("--user-agent", MediaSessionManager.MOBILE_UA)
                        addOption("--referer", sourceUrl)
                    }
                    addOption("--socket-timeout", "12")
                    addOption("--retries", "1")
                    if (cookies.isNotEmpty() && ctx != null) {
                        tempCookieFile = writeTempNetscapeCookieFile(ctx.cacheDir, cookieDomain, cookies)
                        tempCookieFile?.let { addOption("--cookies", it.absolutePath) }
                    }
                }
                val response = YoutubeDL.getInstance().execute(request, processId, null)
                val out = response.out.orEmpty().trim()
                if (out.startsWith("{")) {
                    return parseYtDlpJson(out, sourceUrl)
                }
                val errOut = response.err.orEmpty().trim().take(240)
                return Result.failure(IllegalStateException(errOut.ifBlank { "yt-dlp returned empty output" }))
            } catch (t: Throwable) {
                return Result.failure(IllegalStateException(t.message ?: "yt-dlp execution failed", t))
            } finally {
                runCatching { tempCookieFile?.delete() }
            }
        }

        // Host / Termux binary fallback
        if (isLocalYtDlpBinaryAvailable()) {
            return runCatching {
                val proc = ProcessBuilder("yt-dlp", "--dump-single-json", "--no-warnings", targetUrl)
                    .redirectErrorStream(false)
                    .start()
                val out = proc.inputStream.bufferedReader().readText()
                val err = proc.errorStream.bufferedReader().readText()
                val code = proc.waitFor()
                if (code == 0 && out.trim().startsWith("{")) {
                    parseYtDlpJson(out, sourceUrl).getOrThrow()
                } else {
                    throw IllegalStateException(err.take(240).ifBlank { "yt-dlp exit=$code" })
                }
            }
        }

        return Result.failure(IllegalStateException("yt-dlp runtime not initialized ($initStatus)"))
    }

    internal fun writeTempNetscapeCookieFile(
        cacheDir: File,
        domain: String,
        cookies: Map<String, String>
    ): File? {
        if (cookies.isEmpty()) return null
        val file = File.createTempFile("irq_sess_", ".txt", cacheDir)
        try {
            val expiry = (System.currentTimeMillis() / 1000L) + 86400L * 30L
            val content = buildString {
                appendLine("# Netscape HTTP Cookie File")
                for ((k, v) in cookies) {
                    if (k.isNotBlank() && v.isNotBlank() && !k.startsWith("session_active")) {
                        appendLine("$domain\tTRUE\t/\tTRUE\t$expiry\t$k\t$v")
                    }
                }
            }
            file.writeText(content)
            return file
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    /**
     * Parses standard yt-dlp `--dump-single-json` output into unified [MediaMetadata].
     */
    fun parseYtDlpJson(jsonStr: String, sourceUrl: String): Result<MediaMetadata> {
        return runCatching {
            val root = JSONObject(jsonStr)
            require(!root.optBoolean("has_drm", false)) { "DRM_PROTECTED" }
            val title = root.optString("title").ifBlank { "Extracted Media" }
            val author = root.optString("uploader")
                .ifBlank { root.optString("channel") }
                .ifBlank { "Creator" }
            val duration = root.optLong("duration", 0L)
            val thumb = root.optString("thumbnail").ifBlank { null }

            val formatsOut = mutableListOf<MediaFormatOption>()
            val formatsArr = root.optJSONArray("formats")
            if (formatsArr != null) {
                for (i in 0 until formatsArr.length()) {
                    val f = formatsArr.optJSONObject(i) ?: continue
                    if (f.optBoolean("has_drm", false)) continue
                    val streamUrl = f.optString("url").trim()
                    if (!streamUrl.startsWith("http", true)) continue
                    if (MediaValidationEngine.isWebpageShareUrl(streamUrl, sourceUrl)) continue

                    val ext = f.optString("ext", "mp4").lowercase()
                    val vcodec = f.optString("vcodec", "none")
                    val acodec = f.optString("acodec", "none")
                    val hasVideo = vcodec != "none" && vcodec.isNotBlank()
                    val hasAudio = acodec != "none" && acodec.isNotBlank()
                    val width = f.optInt("width", 0)
                    val height = f.optInt("height", 0)
                    val protocol = f.optString("protocol", "https").lowercase()
                    val size = f.optLong("filesize", f.optLong("filesize_approx", 0L)).coerceAtLeast(0L)

                    if (ext == "mhtml" || f.optString("format_note").equals("storyboard", true)) continue
                    if (!hasAudio && !hasVideo) continue
                    val headersObj = f.optJSONObject("http_headers")
                    val headersMap = buildMap {
                        if (headersObj != null) {
                            val keys = headersObj.keys()
                            while (keys.hasNext()) {
                                val hk = keys.next()
                                val hv = headersObj.optString(hk)
                                if (hk.isNotBlank() && hv.isNotBlank() && !hk.equals("Cookie", true)) {
                                    put(hk, hv)
                                }
                            }
                        }
                    }
                    val mediaType = when {
                        !hasVideo && hasAudio -> MediaType.AUDIO
                        ext in setOf("jpg", "jpeg", "png", "webp") -> MediaType.IMAGE
                        else -> MediaType.VIDEO
                    }
                    val qualityLabel = when {
                        mediaType == MediaType.AUDIO -> "Audio (${ext.uppercase()})"
                        mediaType == MediaType.IMAGE -> "Original Photo (${ext.uppercase()})"
                        height > 0 -> "${height}p ${ext.uppercase()}"
                        else -> f.optString("format_note", ext.uppercase())
                    }

                    formatsOut.add(
                        MediaFormatOption(
                            formatId = f.optString("format_id", "ytdlp_$i"),
                            mediaType = mediaType,
                            label = qualityLabel,
                            resolutionOrQuality = if (height > 0) "${height}p" else qualityLabel,
                            containerFormat = ext,
                            estimatedSizeBytes = size,
                            streamUrl = streamUrl,
                            hasAudio = hasAudio,
                            hasVideo = hasVideo,
                            extractorName = "YtDlpFallbackEngine",
                            protocol = protocol,
                            videoCodec = vcodec.takeIf { it != "none" && it.isNotBlank() },
                            audioCodec = acodec.takeIf { it != "none" && it.isNotBlank() },
                            width = width,
                            height = height,
                            frameRate = f.optDouble("fps", 0.0),
                            audioBitrateKbps = f.optDouble("abr", 0.0),
                            requestHeaders = headersMap
                        )
                    )
                }
            }

            // Single direct url fallback from yt-dlp root object
            val rootUrl = root.optString("url").trim()
            if (formatsOut.isEmpty() && rootUrl.startsWith("http", true) &&
                !MediaValidationEngine.isWebpageShareUrl(rootUrl, sourceUrl)
            ) {
                val ext = root.optString("ext", "mp4").lowercase()
                formatsOut.add(
                    MediaFormatOption(
                        formatId = "ytdlp_best",
                        mediaType = if (ext in setOf("mp3", "m4a", "aac", "ogg")) MediaType.AUDIO else MediaType.VIDEO,
                        label = "Best Quality (${ext.uppercase()})",
                        resolutionOrQuality = "Best",
                        containerFormat = ext,
                        estimatedSizeBytes = root.optLong("filesize", 0L),
                        streamUrl = rootUrl,
                        hasAudio = true,
                        hasVideo = ext !in setOf("mp3", "m4a", "aac", "ogg")
                    )
                )
            }

            if (formatsOut.isEmpty()) {
                return Result.failure(IllegalStateException("لم يعثر المحرك الاحتياطي على روابط وسائط صالحة."))
            }

            MediaMetadata(
                url = sourceUrl,
                title = title,
                author = author,
                durationSeconds = duration,
                thumbnailUrl = thumb,
                formats = formatsOut.distinctBy { it.streamUrl }
            )
        }
    }

    /**
     * Fallback extractor for TikTok HTML (__UNIVERSAL_DATA_FOR_REHYDRATION__ / SIGI_STATE)
     * and generic OpenGraph video/image tags.
     */
    fun extract(resolved: ResolvedUrlInfo): Result<MediaMetadata> {
        val targetUrl = resolved.canonicalUrl
        val safeUrl = SecurityGuard.sanitizeExternalUrl(targetUrl)
            ?: return Result.failure(IllegalArgumentException("رابط غير صالح أو غير آمن."))

        return runCatching {
            val reqBuilder = Request.Builder().url(safeUrl)
            MediaSessionManager.applyHeaders(reqBuilder, safeUrl, resolved.sourceUrl)
            val html = client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
            if (html.isBlank()) throw IllegalStateException("استجابة فارغة من الصفحة.")

            if (resolved.platform == "TikTok") {
                val ttResult = parseTikTokHtmlRehydration(html, resolved.sourceUrl)
                if (ttResult.isSuccess) return ttResult
            }

            // Generic OpenGraph media fallback (og:video / og:image)
            val ogVideo = Regex("<meta[^>]+property=[\"']og:video(?::secure_url)?[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.replace("&amp;", "&").orEmpty()
            val ogTitle = Regex("<meta[^>]+property=[\"']og:title[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1).orEmpty().ifBlank { "${resolved.platform} Media" }
            val ogThumb = Regex("<meta[^>]+property=[\"']og:image[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.replace("&amp;", "&")

            if (ogVideo.startsWith("http", true) && !MediaValidationEngine.isWebpageShareUrl(ogVideo, resolved.sourceUrl)) {
                return Result.success(
                    MediaMetadata(
                        url = resolved.sourceUrl,
                        title = ogTitle,
                        author = resolved.platform,
                        durationSeconds = 0L,
                        thumbnailUrl = ogThumb,
                        formats = listOf(
                            MediaFormatOption(
                                formatId = "fallback_og_video",
                                mediaType = MediaType.VIDEO,
                                label = "MP4 Video (Fallback)",
                                resolutionOrQuality = "HD",
                                containerFormat = "mp4",
                                estimatedSizeBytes = 10_000_000L,
                                streamUrl = ogVideo,
                                hasAudio = true,
                                hasVideo = true
                            )
                        )
                    )
                )
            }

            throw IllegalStateException("تعذر استخراج رابط وسائط مباشر من ${resolved.platform}.")
        }
    }

    fun parseTikTokHtmlRehydration(html: String, sourceUrl: String): Result<MediaMetadata> {
        return runCatching {
            val jsonRegex = Regex(
                "<script[^>]+id=[\"']__UNIVERSAL_DATA_FOR_REHYDRATION__[\"'][^>]*>([\\s\\S]*?)</script>",
                RegexOption.IGNORE_CASE
            )
            val rawJson = jsonRegex.find(html)?.groupValues?.getOrNull(1)
                ?: throw IllegalStateException("لم يتم العثور على بيانات TikTok المضمنة.")

            val root = JSONObject(rawJson)
            val defaultScope = root.optJSONObject("__DEFAULT_SCOPE__") ?: root
            val videoDetail = defaultScope.optJSONObject("webapp.video-detail")
            val itemStruct = videoDetail?.optJSONObject("itemInfo")?.optJSONObject("itemStruct")
                ?: throw IllegalStateException("تعذر قراءة تفاصيل منشور TikTok.")

            val title = itemStruct.optString("desc").ifBlank { "TikTok Media" }
            val author = itemStruct.optJSONObject("author")?.optString("nickname")
                ?.ifBlank { itemStruct.optJSONObject("author")?.optString("uniqueId") }
                ?: "TikTok Creator"
            val videoObj = itemStruct.optJSONObject("video")
            val duration = videoObj?.optLong("duration", 0L) ?: 0L
            val cover = videoObj?.optString("cover")?.ifBlank { videoObj.optString("originCover") }

            val formats = mutableListOf<MediaFormatOption>()

            // Photo Mode (ImagePost)
            val imagePost = itemStruct.optJSONObject("imagePost")
            val imagesArr = imagePost?.optJSONArray("images")
            if (imagesArr != null && imagesArr.length() > 0) {
                for (i in 0 until imagesArr.length()) {
                    val imgObj = imagesArr.optJSONObject(i) ?: continue
                    val urlList = imgObj.optJSONObject("imageURL")?.optJSONArray("urlList")
                    val imgUrl = urlList?.optString(0).orEmpty()
                    if (imgUrl.startsWith("http", true)) {
                        formats.add(
                            MediaFormatOption(
                                formatId = "tt_rehydrate_img_$i",
                                mediaType = MediaType.IMAGE,
                                label = "Photo ${i + 1} (HD)",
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

            // Video Stream
            val playAddr = videoObj?.optString("playAddr").orEmpty().ifBlank { videoObj?.optString("downloadAddr").orEmpty() }
            if (imagesArr == null && playAddr.startsWith("http", true) && !MediaValidationEngine.isWebpageShareUrl(playAddr, sourceUrl)) {
                formats.add(
                    MediaFormatOption(
                        formatId = "tt_rehydrate_mp4",
                        mediaType = MediaType.VIDEO,
                        label = "TikTok MP4 (Direct)",
                        resolutionOrQuality = "${videoObj?.optInt("height", 720) ?: 720}p",
                        containerFormat = "mp4",
                        estimatedSizeBytes = 12_000_000L,
                        streamUrl = playAddr,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
            }

            // Audio Stream
            val musicUrl = itemStruct.optJSONObject("music")?.optString("playUrl").orEmpty()
            if (musicUrl.startsWith("http", true)) {
                formats.add(
                    MediaFormatOption(
                        formatId = "tt_rehydrate_mp3",
                        mediaType = MediaType.AUDIO,
                        label = "TikTok Audio (MP3)",
                        resolutionOrQuality = "Audio",
                        containerFormat = "mp3",
                        estimatedSizeBytes = 2_000_000L,
                        streamUrl = musicUrl,
                        hasAudio = true,
                        hasVideo = false
                    )
                )
            }

            if (formats.isEmpty()) {
                throw IllegalStateException("لم يتم العثور على رابط فيديو أو صور مباشر في TikTok.")
            }

            MediaMetadata(
                url = sourceUrl,
                title = title,
                author = author,
                durationSeconds = duration,
                thumbnailUrl = cover?.ifBlank { null },
                formats = formats
            )
        }
    }
}
