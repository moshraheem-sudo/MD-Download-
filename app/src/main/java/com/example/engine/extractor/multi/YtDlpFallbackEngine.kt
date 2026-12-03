package com.example.engine.extractor.multi

import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.util.SecurityGuard
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Level-2 Fallback Extraction Engine (yt-dlp JSON bridge + pure-Kotlin HTML/JSON rehydration).
 * Avoids bundling heavy non-16KB-aligned Python runtimes while supporting yt-dlp JSON parsing
 * and direct extraction for TikTok (video, audio, photo mode), YouTube, Instagram, and OpenGraph.
 */
object YtDlpFallbackEngine {

    const val ENGINE_VERSION = "2026.12-kotlin-ytdlp-bridge"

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

    /**
     * Parses standard yt-dlp `--dump-single-json` output into unified [MediaMetadata].
     */
    fun parseYtDlpJson(jsonStr: String, sourceUrl: String): Result<MediaMetadata> {
        return runCatching {
            val root = JSONObject(jsonStr)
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
                    val size = f.optLong("filesize", f.optLong("filesize_approx", 0L)).coerceAtLeast(1_000_000L)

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
                            height = height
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
                        estimatedSizeBytes = 12_000_000L,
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
