package com.example.engine.extractor.universal

import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.extractor.facebook.FacebookDashAndMetadataParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

private val universalHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
}

private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

internal fun isAdOrLogoUrl(url: String): Boolean {
    val lower = url.lowercase()
    return lower.contains("affadaffa.com") ||
        lower.contains("loader.to") ||
        lower.contains("effectivegatecpm.com") ||
        lower.contains("doubleclick.net") ||
        lower.contains("googlesyndication") ||
        lower.contains("favicon") ||
        lower.contains("logo") ||
        lower.contains("avatar") ||
        lower.contains("sprite") ||
        lower.endsWith(".svg") ||
        lower.endsWith(".ico")
}

/**
 * Reddit Extractor: supports videos (with DASH audio muxing), gallery albums, and single images.
 */
object RedditSiteExtractor : MediaSiteExtractor {
    override val id = "reddit"
    override val displayName = "Reddit"
    override val priority = 80

    override fun supports(url: String): Boolean {
        val l = url.lowercase()
        return l.contains("reddit.com") || l.contains("redd.it")
    }

    override suspend fun extract(url: String): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        try {
            val resolved = if (url.contains("redd.it", true)) resolveUrl(url) else url
            val jsonUrl = resolved.substringBefore("?").trimEnd('/') + ".json"
            val req = Request.Builder()
                .url(jsonUrl)
                .header("User-Agent", "IRQDownload/2.4 (Android)")
                .header("Accept", "application/json")
                .build()
            val resp = universalHttpClient.newCall(req).execute()
            val body = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            resp.close()
            if (!body.startsWith("[")) {
                return@withContext Result.failure(IllegalStateException("تعذر جلب بيانات منشور Reddit."))
            }

            val arr = JSONArray(body)
            val postData = arr.optJSONObject(0)
                ?.optJSONObject("data")
                ?.optJSONArray("children")
                ?.optJSONObject(0)
                ?.optJSONObject("data")
                ?: return@withContext Result.failure(IllegalStateException("لم يتم العثور على بيانات المنشور."))

            val title = postData.optString("title").ifBlank { "Reddit Post" }
            val author = postData.optString("author").ifBlank { "Reddit" }
            var thumb = postData.optString("thumbnail").takeIf { it.startsWith("http", true) }
            val formats = mutableListOf<MediaFormatOption>()

            // 1. Reddit Video (with DASH audio muxing)
            val redditVideo = postData.optJSONObject("secure_media")?.optJSONObject("reddit_video")
                ?: postData.optJSONObject("media")?.optJSONObject("reddit_video")
            if (redditVideo != null) {
                val vidUrl = redditVideo.optString("fallback_url").replace("&amp;", "&")
                val height = redditVideo.optInt("height", 720)
                val duration = redditVideo.optLong("duration", 30L)
                if (vidUrl.startsWith("http", true)) {
                    val baseDash = vidUrl.substringBefore("DASH_")
                    val audioUrl = if (baseDash.startsWith("http", true)) "${baseDash}DASH_audio.mp4" else null
                    formats.add(
                        MediaFormatOption(
                            formatId = "reddit_vid_${height}p",
                            mediaType = MediaType.VIDEO,
                            label = "${height}p MP4",
                            resolutionOrQuality = "${height}p",
                            containerFormat = "mp4",
                            estimatedSizeBytes = (duration.coerceAtLeast(10L) * height * 900L),
                            streamUrl = vidUrl,
                            hasAudio = audioUrl != null,
                            hasVideo = true,
                            audioStreamUrl = audioUrl
                        )
                    )
                }
            }

            // 2. Reddit Multi-Image Gallery
            val mediaMetadata = postData.optJSONObject("media_metadata")
            val galleryItems = postData.optJSONObject("gallery_data")?.optJSONArray("items")
            if (galleryItems != null && mediaMetadata != null) {
                for (i in 0 until galleryItems.length()) {
                    val mediaId = galleryItems.optJSONObject(i)?.optString("media_id") ?: continue
                    val imgUrl = mediaMetadata.optJSONObject(mediaId)
                        ?.optJSONObject("s")
                        ?.optString("u")
                        ?.replace("&amp;", "&")
                        .orEmpty()
                    if (imgUrl.startsWith("http", true)) {
                        if (thumb.isNullOrBlank()) thumb = imgUrl
                        formats.add(
                            MediaFormatOption(
                                formatId = "reddit_gallery_$i",
                                mediaType = MediaType.IMAGE,
                                label = "Gallery Photo ${i + 1} (JPG)",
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

            // 3. Single Image Post
            val directDest = postData.optString("url_overridden_by_dest").replace("&amp;", "&")
            if (formats.isEmpty() && directDest.startsWith("http", true) &&
                (directDest.contains("i.redd.it", true) || directDest.endsWith(".jpg", true) ||
                    directDest.endsWith(".png", true) || directDest.endsWith(".webp", true))
            ) {
                thumb = directDest
                formats.add(
                    MediaFormatOption(
                        formatId = "reddit_img_orig",
                        mediaType = MediaType.IMAGE,
                        label = "Original Photo (JPG)",
                        resolutionOrQuality = "Original Photo",
                        containerFormat = "jpg",
                        estimatedSizeBytes = 1_500_000L,
                        streamUrl = directDest,
                        hasAudio = false,
                        hasVideo = false
                    )
                )
            }

            if (formats.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("لم يتم العثور على وسائط في منشور Reddit."))
            }

            Result.success(
                MediaMetadata(
                    url = url,
                    title = title,
                    author = author,
                    durationSeconds = redditVideo?.optLong("duration", 0L) ?: 0L,
                    thumbnailUrl = thumb,
                    formats = formats
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

/**
 * Vimeo Extractor using player.vimeo.com/video/<id>/config.
 */
object VimeoSiteExtractor : MediaSiteExtractor {
    override val id = "vimeo"
    override val displayName = "Vimeo"
    override val priority = 80

    override fun supports(url: String): Boolean = url.lowercase().contains("vimeo.com")

    override suspend fun extract(url: String): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        try {
            val vidId = Regex("""vimeo\.com/(?:video/)?(\d+)""").find(url)?.groupValues?.getOrNull(1)
                ?: return@withContext Result.failure(IllegalArgumentException("تعذر استخراج معرف فيديو Vimeo."))
            val configUrl = "https://player.vimeo.com/video/$vidId/config"
            val req = Request.Builder()
                .url(configUrl)
                .header("User-Agent", DESKTOP_UA)
                .header("Referer", "https://vimeo.com/")
                .build()
            val resp = universalHttpClient.newCall(req).execute()
            val body = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            resp.close()
            if (!body.startsWith("{")) {
                return@withContext Result.failure(IllegalStateException("فيديو Vimeo خاص أو غير متاح."))
            }
            val root = JSONObject(body)
            val video = root.optJSONObject("video") ?: JSONObject()
            val title = video.optString("title").ifBlank { "Vimeo Video ($vidId)" }
            val author = video.optJSONObject("owner")?.optString("name")?.ifBlank { "Vimeo" } ?: "Vimeo"
            val duration = video.optLong("duration", 60L)
            val thumb = video.optJSONObject("thumbs")?.optString("base")?.ifBlank { null }

            val formats = mutableListOf<MediaFormatOption>()
            val progressive = root.optJSONObject("request")?.optJSONObject("files")?.optJSONArray("progressive")
            if (progressive != null) {
                val list = mutableListOf<Pair<Int, JSONObject>>()
                for (i in 0 until progressive.length()) {
                    val obj = progressive.optJSONObject(i) ?: continue
                    list.add(obj.optInt("height", 0) to obj)
                }
                list.sortedByDescending { it.first }.forEachIndexed { idx, (h, obj) ->
                    val sUrl = obj.optString("url")
                    if (sUrl.startsWith("http", true)) {
                        formats.add(
                            MediaFormatOption(
                                formatId = "vimeo_${h}p_$idx",
                                mediaType = MediaType.VIDEO,
                                label = "${h}p MP4",
                                resolutionOrQuality = "${h}p",
                                containerFormat = "mp4",
                                estimatedSizeBytes = (duration.coerceAtLeast(15L) * h * 1_100L),
                                streamUrl = sUrl,
                                hasAudio = true,
                                hasVideo = true
                            )
                        )
                    }
                }
            }

            if (formats.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("لم يتم العثور على صيغ فيديو متاحة من Vimeo."))
            }
            Result.success(MediaMetadata(url, title, author, duration, thumb, formats))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

/**
 * Archive.org Extractor using https://archive.org/metadata/<id>.
 */
object ArchiveOrgSiteExtractor : MediaSiteExtractor {
    override val id = "archive_org"
    override val displayName = "Archive.org"
    override val priority = 80

    override fun supports(url: String): Boolean = url.lowercase().contains("archive.org/details/")

    override suspend fun extract(url: String): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        try {
            val itemId = Regex("""archive\.org/details/([^/?#]+)""").find(url)?.groupValues?.getOrNull(1)
                ?: return@withContext Result.failure(IllegalArgumentException("تعذر استخراج معرف Archive.org."))
            val metaUrl = "https://archive.org/metadata/$itemId"
            val req = Request.Builder().url(metaUrl).header("User-Agent", DESKTOP_UA).build()
            val resp = universalHttpClient.newCall(req).execute()
            val body = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            resp.close()
            if (!body.startsWith("{")) {
                return@withContext Result.failure(IllegalStateException("تعذر جلب بيانات Archive.org."))
            }
            val root = JSONObject(body)
            val meta = root.optJSONObject("metadata") ?: JSONObject()
            val title = meta.optString("title").ifBlank { itemId }
            val author = meta.optString("creator").ifBlank { "Archive.org" }
            val files = root.optJSONArray("files") ?: JSONArray()
            val formats = mutableListOf<MediaFormatOption>()
            val supportedExt = setOf("mp4", "webm", "mp3", "m4a", "aac", "wav", "flac", "jpg", "jpeg", "png")

            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                val name = f.optString("name")
                val ext = name.substringAfterLast(".", "").lowercase()
                if (ext !in supportedExt) continue
                val size = f.optString("size").toLongOrNull() ?: 2_000_000L
                val mType = when (ext) {
                    "mp3", "m4a", "aac", "wav", "flac" -> MediaType.AUDIO
                    "jpg", "jpeg", "png" -> MediaType.IMAGE
                    else -> MediaType.VIDEO
                }
                val encodedName = URLEncoder.encode(name, StandardCharsets.UTF_8.name()).replace("+", "%20")
                val dlUrl = "https://archive.org/download/$itemId/$encodedName"
                formats.add(
                    MediaFormatOption(
                        formatId = "archive_$i",
                        mediaType = mType,
                        label = "${name.take(32)} (${ext.uppercase()})",
                        resolutionOrQuality = ext.uppercase(),
                        containerFormat = ext,
                        estimatedSizeBytes = size,
                        streamUrl = dlUrl,
                        hasAudio = mType != MediaType.IMAGE,
                        hasVideo = mType == MediaType.VIDEO
                    )
                )
                if (formats.size >= 25) break
            }

            if (formats.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("لم يتم العثور على ملفات وسائط في Archive.org."))
            }
            Result.success(MediaMetadata(url, title, author, 0L, null, formats))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

/**
 * Wikimedia Commons Extractor using official MediaWiki imageinfo API.
 */
object WikimediaSiteExtractor : MediaSiteExtractor {
    override val id = "wikimedia"
    override val displayName = "Wikimedia Commons"
    override val priority = 80

    override fun supports(url: String): Boolean {
        val l = url.lowercase()
        return l.contains("commons.wikimedia.org/wiki/file:") || l.contains("upload.wikimedia.org")
    }

    override suspend fun extract(url: String): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        try {
            if (url.contains("upload.wikimedia.org", true)) {
                val ext = url.substringAfterLast(".", "jpg").substringBefore("?").lowercase()
                val mType = if (ext in listOf("webm", "mp4", "ogv")) MediaType.VIDEO else if (ext in listOf("ogg", "mp3", "wav", "flac")) MediaType.AUDIO else MediaType.IMAGE
                return@withContext Result.success(
                    MediaMetadata(
                        url = url,
                        title = url.substringAfterLast("/").substringBefore("?"),
                        author = "Wikimedia Commons",
                        durationSeconds = 0L,
                        thumbnailUrl = if (mType == MediaType.IMAGE) url else null,
                        formats = listOf(
                            MediaFormatOption("wm_direct", mType, "Original (${ext.uppercase()})", ext.uppercase(), ext, 2_000_000L, url, mType != MediaType.IMAGE, mType == MediaType.VIDEO)
                        )
                    )
                )
            }
            val fileTitle = url.substringAfter("/wiki/").substringBefore("?")
            val encodedTitle = URLEncoder.encode(fileTitle, StandardCharsets.UTF_8.name())
            val apiUrl = "https://commons.wikimedia.org/w/api.php?action=query&titles=$encodedTitle&prop=imageinfo&iiprop=url|size|mime&format=json"
            val req = Request.Builder().url(apiUrl).header("User-Agent", "IRQDownload/2.4").build()
            val resp = universalHttpClient.newCall(req).execute()
            val body = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            resp.close()

            val pages = JSONObject(body).optJSONObject("query")?.optJSONObject("pages")
            val firstKey = pages?.keys()?.asSequence()?.firstOrNull()
            val info = firstKey?.let { pages.optJSONObject(it)?.optJSONArray("imageinfo")?.optJSONObject(0) }
                ?: return@withContext Result.failure(IllegalStateException("تعذر جلب ملف Wikimedia."))
            val directUrl = info.optString("url")
            val mime = info.optString("mime").lowercase()
            val size = info.optLong("size", 1_500_000L)
            val ext = directUrl.substringAfterLast(".", "jpg").lowercase()
            val mType = when {
                mime.startsWith("video/") -> MediaType.VIDEO
                mime.startsWith("audio/") -> MediaType.AUDIO
                else -> MediaType.IMAGE
            }
            Result.success(
                MediaMetadata(
                    url = url,
                    title = fileTitle.removePrefix("File:").replace("_", " "),
                    author = "Wikimedia Commons",
                    durationSeconds = 0L,
                    thumbnailUrl = if (mType == MediaType.IMAGE) directUrl else null,
                    formats = listOf(
                        MediaFormatOption("wm_orig", mType, "Original (${ext.uppercase()})", ext.uppercase(), ext, size, directUrl, mType != MediaType.IMAGE, mType == MediaType.VIDEO)
                    )
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

/**
 * Multi-Site OpenGraph / JSON-LD Extractor for VK, Rumble, Bilibili, Tumblr, Snapchat, SoundCloud, etc.
 * Filters out avatars, logos, and ad domains.
 */
object SocialOpenGraphExtractor : MediaSiteExtractor {
    override val id = "social_opengraph"
    override val displayName = "VK / Rumble / Tumblr / Snapchat / SoundCloud / Bilibili"
    override val priority = 40

    private val SUPPORTED_HOSTS = listOf(
        "vk.com", "vkvideo.ru", "rumble.com", "bilibili.com", "b23.tv",
        "tumblr.com", "snapchat.com", "soundcloud.com"
    )

    override fun supports(url: String): Boolean {
        val l = url.lowercase()
        return SUPPORTED_HOSTS.any { l.contains(it) }
    }

    override suspend fun extract(url: String): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()
            val resp = universalHttpClient.newCall(req).execute()
            val html = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            val finalUrl = resp.request.url.toString()
            resp.close()
            if (html.isBlank()) return@withContext Result.failure(IllegalStateException("تعذر فتح الصفحة."))

            val formats = mutableListOf<MediaFormatOption>()
            val ogTitle = Regex("""<meta\s+(?:property|name)=["']og:title["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
                ?.let { FacebookDashAndMetadataParser.decodeHtmlEntities(it) }
                ?: "Media"
            val ogImage = Regex("""<meta\s+(?:property|name)=["']og:image["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
                ?.let { FacebookDashAndMetadataParser.cleanEscapedUrl(it) }
                ?.takeIf { it.startsWith("http", true) && !isAdOrLogoUrl(it) }

            val videoMatches = listOf(
                Regex("""<meta\s+(?:property|name)=["']og:video(?:\:secure_url|:url)?["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
                Regex("""<video[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
                Regex("""(https?:[/\\]+[^"'\s<>]+\.(?:mp4|m3u8)[^"'\s<>]*)""", RegexOption.IGNORE_CASE)
            )
            val seen = HashSet<String>()
            for (pat in videoMatches) {
                for (m in pat.findAll(html).take(3)) {
                    val vUrl = FacebookDashAndMetadataParser.cleanEscapedUrl(m.groupValues[1]) ?: continue
                    if (vUrl.startsWith("http", true) && !isAdOrLogoUrl(vUrl) && seen.add(vUrl)) {
                        formats.add(
                            MediaFormatOption(
                                formatId = "og_vid_${formats.size}",
                                mediaType = MediaType.VIDEO,
                                label = "Video Stream (MP4)",
                                resolutionOrQuality = "HD",
                                containerFormat = "mp4",
                                estimatedSizeBytes = 15_000_000L,
                                streamUrl = vUrl,
                                hasAudio = true,
                                hasVideo = true
                            )
                        )
                    }
                }
            }

            if (formats.isEmpty() && !ogImage.isNullOrBlank()) {
                formats.add(
                    MediaFormatOption(
                        formatId = "og_img_0",
                        mediaType = MediaType.IMAGE,
                        label = "Original Photo (JPG)",
                        resolutionOrQuality = "Original Photo",
                        containerFormat = "jpg",
                        estimatedSizeBytes = 1_500_000L,
                        streamUrl = ogImage,
                        hasAudio = false,
                        hasVideo = false
                    )
                )
            }

            if (formats.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("لم يتم العثور على وسائط مباشرة. جرب الفتح في المتصفح المدمج."))
            }

            Result.success(MediaMetadata(finalUrl, ogTitle.take(80), "Web Media", 0L, ogImage, formats))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

private fun resolveUrl(url: String): String {
    return try {
        val req = Request.Builder().url(url).header("User-Agent", DESKTOP_UA).build()
        val resp = universalHttpClient.newCall(req).execute()
        val final = resp.request.url.toString()
        resp.close()
        final
    } catch (_: Exception) {
        url
    }
}
