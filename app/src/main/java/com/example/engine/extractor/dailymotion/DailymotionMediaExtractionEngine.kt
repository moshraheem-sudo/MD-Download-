package com.example.engine.extractor.dailymotion

import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.extractor.okru.OdnoklassnikiMetadataParser
import com.example.util.BrowserSessionManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Dedicated Dailymotion Extraction & Download Metadata Engine for IRQ Download.
 *
 * Modeled after yt-dlp's DailymotionIE (`dailymotion.py`):
 * - Supports dailymotion.com/video/<id>, embed/video/<id>, dai.ly/<id>, and share links.
 * - Fetches `player/metadata/video/<id>` and parses both direct MP4 & HLS master playlists
 *   into concrete quality tiers (2160p, 1440p, 1080p, 720p, 480p, 360p, 240p) + MP3/M4A.
 * - Includes Metadata Cache, Request Deduplication, Adaptive Retry, and URL Refresh support.
 */
object DailymotionMediaExtractionEngine {

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private const val CACHE_TTL_MS = 4 * 60 * 1000L
    private const val MAX_CACHE_ENTRIES = 64

    private data class CachedEntry(
        val metadata: MediaMetadata,
        val cachedAtMs: Long
    )

    private val cache = ConcurrentHashMap<String, CachedEntry>()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Result<MediaMetadata>>>()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .cookieJar(BrowserSessionManager.persistentCookieJar)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun isDailymotionUrl(rawUrl: String): Boolean {
        val lower = rawUrl.lowercase()
        return lower.contains("dailymotion.com") || lower.contains("dai.ly")
    }

    fun extractVideoId(url: String): String {
        val patterns = listOf(
            Regex("""(?i)dailymotion\.com/(?:embed/)?video/([a-zA-Z0-9]+)"""),
            Regex("""(?i)dai\.ly/([a-zA-Z0-9]+)""")
        )
        for (p in patterns) {
            val m = p.find(url)?.groupValues?.getOrNull(1)
            if (!m.isNullOrBlank()) return m
        }
        return ""
    }

    fun invalidateCache(url: String) {
        val id = extractVideoId(url)
        cache.remove(url.trim())
        if (id.isNotBlank()) cache.remove("dm:$id")
    }

    suspend fun extract(
        rawUrl: String,
        bypassCache: Boolean = false
    ): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        if (!isDailymotionUrl(trimmed)) {
            return@withContext Result.failure(IllegalArgumentException("رابط Dailymotion غير صالح."))
        }

        val initialId = extractVideoId(trimmed)
        val cacheKey = if (initialId.isNotBlank()) "dm:$initialId" else trimmed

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
            val res = extractWithRetry(trimmed)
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

    private suspend fun extractWithRetry(rawUrl: String): Result<MediaMetadata> {
        var lastError: Throwable? = null
        for (attempt in 1..2) {
            val res = runExtraction(rawUrl)
            if (res.isSuccess) return res
            lastError = res.exceptionOrNull()
            if (lastError is IOException && attempt < 2) {
                delay(500L)
            } else {
                break
            }
        }
        return Result.failure(lastError ?: IllegalStateException("تعذر استخراج فيديو Dailymotion."))
    }

    private fun runExtraction(rawUrl: String): Result<MediaMetadata> {
        val resolvedUrl = if (rawUrl.contains("dai.ly", true)) resolveRedirect(rawUrl) else rawUrl
        val videoId = extractVideoId(resolvedUrl).ifBlank { extractVideoId(rawUrl) }
        if (videoId.isBlank()) {
            return Result.failure(IllegalArgumentException("تعذر استخراج معرف فيديو Dailymotion."))
        }

        val metaUrl = "https://www.dailymotion.com/player/metadata/video/$videoId"
        val req = Request.Builder()
            .url(metaUrl)
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://www.dailymotion.com/")
            .header("Origin", "https://www.dailymotion.com")
            .header("Accept", "application/json")
            .build()

        val resp = httpClient.newCall(req).execute()
        val body = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
        val httpCode = resp.code
        resp.close()

        if (!body.startsWith("{")) {
            return Result.failure(IllegalStateException("فشل جلب بيانات Dailymotion (HTTP $httpCode)."))
        }

        val root = JSONObject(body)
        val errObj = root.optJSONObject("error")
        if (errObj != null) {
            val msg = errObj.optString("message").ifBlank { "فيديو Dailymotion غير متاح أو محذوف." }
            return Result.failure(IllegalStateException(msg))
        }

        val title = root.optString("title").ifBlank { "Dailymotion Video ($videoId)" }
        val author = root.optJSONObject("owner")?.optString("screenname")?.ifBlank { "Dailymotion" } ?: "Dailymotion"
        val duration = root.optLong("duration", 60L)
        val posters = root.optJSONObject("posters")
        val thumbUrl = posters?.optString("720")?.ifBlank { posters.optString("480") }?.ifBlank { null }

        val formats = mutableListOf<MediaFormatOption>()
        val qualities = root.optJSONObject("qualities")
        val qualityOrder = listOf("2160", "1440", "1080", "720", "480", "380", "240")
        var autoHlsUrl: String? = null

        if (qualities != null) {
            for (qKey in qualityOrder) {
                val arr = qualities.optJSONArray(qKey) ?: continue
                var chosenUrl: String? = null
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val type = item.optString("type").lowercase()
                    val sUrl = item.optString("url")
                    if (!sUrl.startsWith("http", true)) continue
                    if (type.contains("mp4")) {
                        chosenUrl = sUrl
                        break
                    } else if (type.contains("mpegurl") && chosenUrl == null) {
                        chosenUrl = sUrl
                    }
                }
                if (!chosenUrl.isNullOrBlank()) {
                    val qLabel = qualityKeyToLabel(qKey)
                    val heightNum = qKey.toIntOrNull() ?: 720
                    formats.add(
                        MediaFormatOption(
                            formatId = "dm_$qKey",
                            mediaType = MediaType.VIDEO,
                            label = "$qLabel MP4",
                            resolutionOrQuality = qLabel,
                            containerFormat = "mp4",
                            estimatedSizeBytes = (duration.coerceAtLeast(20L) * heightNum * 1_100L),
                            streamUrl = chosenUrl,
                            hasAudio = true,
                            hasVideo = true
                        )
                    )
                }
            }

            // Parse `auto` HLS Master Playlist into concrete resolutions when direct qualities aren't listed
            val autoArr = qualities.optJSONArray("auto")
            if (autoArr != null) {
                for (i in 0 until autoArr.length()) {
                    val sUrl = autoArr.optJSONObject(i)?.optString("url").orEmpty()
                    if (sUrl.startsWith("http", true) && sUrl.contains(".m3u8", true)) {
                        autoHlsUrl = sUrl
                        break
                    }
                }
            }
        }

        if (!autoHlsUrl.isNullOrBlank() && formats.isEmpty()) {
            val masterText = fetchText(autoHlsUrl!!)
            val dmVariants = parseDailymotionMasterPlaylist(masterText, autoHlsUrl!!)
            val seenQ = HashSet<Int>()
            for (v in dmVariants) {
                val qHeight = v.qualityHeight
                if (!seenQ.add(qHeight)) continue
                val qLabel = OdnoklassnikiMetadataParser.heightToQualityLabel(qHeight)
                val bw = if (v.bandwidth > 0L) v.bandwidth else qHeight * 1_500L
                formats.add(
                    MediaFormatOption(
                        formatId = "dm_hls_${qHeight}p",
                        mediaType = MediaType.VIDEO,
                        label = "$qLabel MP4 (HLS)",
                        resolutionOrQuality = qLabel,
                        containerFormat = "mp4",
                        estimatedSizeBytes = ((bw / 8L) * duration.coerceAtLeast(20L)).coerceAtLeast(500_000L),
                        streamUrl = v.url,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
            }
            if (formats.isEmpty()) {
                formats.add(
                    MediaFormatOption(
                        formatId = "dm_auto",
                        mediaType = MediaType.VIDEO,
                        label = "Auto HD MP4 (HLS)",
                        resolutionOrQuality = "720p HD",
                        containerFormat = "mp4",
                        estimatedSizeBytes = duration.coerceAtLeast(20L) * 720 * 1_100L,
                        streamUrl = autoHlsUrl!!,
                        hasAudio = true,
                        hasVideo = true
                    )
                )
            }
        }

        val topStream = formats.firstOrNull()?.streamUrl
        if (!topStream.isNullOrBlank()) {
            formats.add(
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
            formats.add(
                MediaFormatOption(
                    formatId = "dm_audio_m4a",
                    mediaType = MediaType.AUDIO,
                    label = "Audio Track (M4A)",
                    resolutionOrQuality = "128 kbps M4A",
                    containerFormat = "m4a",
                    estimatedSizeBytes = (duration.coerceAtLeast(20L) * 18_000L),
                    streamUrl = topStream,
                    hasAudio = true,
                    hasVideo = false
                )
            )
        }

        if (!thumbUrl.isNullOrBlank() && thumbUrl.startsWith("http", true)) {
            formats.add(
                MediaFormatOption(
                    formatId = "dm_cover_jpg",
                    mediaType = MediaType.IMAGE,
                    label = "Cover Photo (HD JPG)",
                    resolutionOrQuality = "HD Cover",
                    containerFormat = "jpg",
                    estimatedSizeBytes = 250_000L,
                    streamUrl = thumbUrl,
                    hasAudio = false,
                    hasVideo = false
                )
            )
        }

        if (formats.isEmpty()) {
            return Result.failure(IllegalStateException("لم يتم العثور على صيغ تحميل متاحة من Dailymotion."))
        }

        return Result.success(
            MediaMetadata(
                url = rawUrl,
                title = title,
                author = author,
                durationSeconds = duration,
                thumbnailUrl = thumbUrl,
                formats = formats
            )
        )
    }

    private fun qualityKeyToLabel(qKey: String): String {
        return when (qKey) {
            "2160" -> "2160p 4K"
            "1440" -> "1440p 2K"
            "1080" -> "1080p FHD"
            "720" -> "720p HD"
            "480" -> "480p"
            "380" -> "360p"
            "240" -> "240p"
            else -> "${qKey}p"
        }
    }

    private fun resolveRedirect(url: String): String {
        return try {
            val req = Request.Builder().url(url).header("User-Agent", DESKTOP_UA).build()
            val resp = httpClient.newCall(req).execute()
            val finalUrl = resp.request.url.toString()
            resp.close()
            finalUrl
        } catch (_: Exception) {
            url
        }
    }

    private data class DmHlsVariant(
        val qualityHeight: Int,
        val bandwidth: Long,
        val url: String
    )

    private fun parseDailymotionMasterPlaylist(playlistText: String, baseUrl: String): List<DmHlsVariant> {
        if (!playlistText.contains("#EXTM3U", ignoreCase = true)) return emptyList()
        val lines = playlistText.lines()
        val result = mutableListOf<DmHlsVariant>()
        val basePrefix = baseUrl.substringBeforeLast("/")

        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                val rawNext = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.trim()
                    ?: continue
                // Strip Dailymotion CDN fragment tags like `#cell=cf3` so .m3u8 detection and HTTP requests stay clean
                val cleanNext = rawNext.substringBefore("#")
                val resolvedUrl = when {
                    cleanNext.startsWith("http", true) -> cleanNext
                    cleanNext.startsWith("/") -> {
                        val origin = Regex("""^(https?://[^/]+)""").find(baseUrl)?.groupValues?.getOrNull(1) ?: ""
                        "$origin$cleanNext"
                    }
                    else -> "$basePrefix/$cleanNext"
                }
                val bandwidth = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                val resMatch = Regex("""RESOLUTION=(\d+)x(\d+)""").find(line)
                val w = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val h = resMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
                val nameNum = Regex("""NAME="(\d+)""").find(line)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                // For vertical videos (e.g. 720x1280), min(w, h) gives the true quality tier (720p, 1080p, 480p, 360p)
                val qualityHeight = when {
                    w > 0 && h > 0 -> minOf(w, h)
                    nameNum > 0 -> if (nameNum == 380) 360 else nameNum
                    else -> 720
                }
                result.add(DmHlsVariant(qualityHeight = qualityHeight, bandwidth = bandwidth, url = resolvedUrl))
            }
        }
        return result.sortedWith(compareByDescending<DmHlsVariant> { it.qualityHeight }.thenByDescending { it.bandwidth })
    }

    private fun fetchText(url: String): String {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_UA)
                .header("Referer", "https://www.dailymotion.com/")
                .header("Origin", "https://www.dailymotion.com")
                .header("Accept", "*/*")
                .build()
            val resp = httpClient.newCall(req).execute()
            val text = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            resp.close()
            text
        } catch (_: Exception) {
            ""
        }
    }
}
