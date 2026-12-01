package com.example.engine.extractor

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class SaveTubeVideoFormat(
    val height: Int,
    val label: String,
    val quality: String,
    val directUrl: String?
)

data class SaveTubeAudioFormat(
    val quality: String,
    val label: String,
    val directUrl: String?
)

data class SaveTubeVideoInfo(
    val videoId: String,
    val title: String,
    val durationSec: Long,
    val thumbnailUrl: String?,
    val cdnHost: String,
    val key: String,
    val videoFormats: List<SaveTubeVideoFormat>,
    val audioFormats: List<SaveTubeAudioFormat>
)

object SaveTubeYouTubeEngine {

    private const val AES_KEY_HEX = "C5D58EF67A7584E4A29F6C35BBC4EB12"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val fallbackCdns = listOf(
        "cdn401.savetube.vip",
        "cdn402.savetube.vip",
        "cdn400.savetube.vip",
        "cdn403.savetube.vip"
    )

    @Volatile
    var lastInnerTubeReason: String? = null
        private set

    fun fetchActiveCdn(): String {
        return try {
            val req = Request.Builder()
                .url("https://media.savetube.vip/api/random-cdn")
                .header("User-Agent", USER_AGENT)
                .header("Origin", "https://yt-mp4.net")
                .header("Referer", "https://yt-mp4.net/")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string() ?: "{}"
                    val cdn = JSONObject(body).optString("cdn").trim()
                    if (cdn.isNotBlank()) return cdn
                }
            }
            fallbackCdns.first()
        } catch (_: Exception) {
            fallbackCdns.first()
        }
    }

    fun fetchVideoInfo(youtubeUrl: String, videoId: String): SaveTubeVideoInfo? {
        val cleanUrl = if (videoId.isNotBlank()) {
            "https://www.youtube.com/watch?v=$videoId"
        } else {
            youtubeUrl
        }
        val cdnsToTry = (listOf(fetchActiveCdn()) + fallbackCdns).distinct()

        for (cdn in cdnsToTry) {
            try {
                val payload = JSONObject().put("url", cleanUrl).toString()
                val req = Request.Builder()
                    .url("https://$cdn/v2/info")
                    .post(payload.toRequestBody("application/json".toMediaType()))
                    .header("User-Agent", USER_AGENT)
                    .header("Origin", "https://yt-mp4.net")
                    .header("Referer", "https://yt-mp4.net/")
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string() ?: return@use
                    if (!body.startsWith("{")) return@use

                    val json = JSONObject(body)
                    if (!json.optBoolean("status", false)) return@use
                    val encryptedBase64 = json.optString("data")
                    if (encryptedBase64.isBlank()) return@use

                    val decryptedStr = decryptSaveTubePayload(encryptedBase64) ?: return@use
                    val data = JSONObject(decryptedStr)
                    val key = data.optString("key")
                    if (key.isBlank()) return@use

                    val title = data.optString("title").ifBlank { "YouTube Video ($videoId)" }
                    val duration = data.optLong("duration", 180L).coerceAtLeast(1L)
                    val thumbnail = data.optString("thumbnail").ifBlank {
                        if (videoId.isNotBlank()) "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" else null
                    }

                    val vFormats = mutableListOf<SaveTubeVideoFormat>()
                    val vArr = data.optJSONArray("video_formats")
                    if (vArr != null) {
                        for (i in 0 until vArr.length()) {
                            val item = vArr.optJSONObject(i) ?: continue
                            val h = item.optInt("height", 0)
                            val lbl = item.optString("label", "${h}p")
                            val q = item.optString("quality", if (h > 0) "$h" else "360")
                            val u = item.optString("url").takeIf { it.startsWith("http") }
                            if (h > 0) {
                                vFormats.add(SaveTubeVideoFormat(h, lbl, q, u))
                            }
                        }
                    }

                    val aFormats = mutableListOf<SaveTubeAudioFormat>()
                    val aArr = data.optJSONArray("audio_formats")
                    if (aArr != null) {
                        for (i in 0 until aArr.length()) {
                            val item = aArr.optJSONObject(i) ?: continue
                            val q = item.optString("quality", "128")
                            val lbl = item.optString("label", "MP3 Audio")
                            val u = item.optString("url").takeIf { it.startsWith("http") }
                            aFormats.add(SaveTubeAudioFormat(q, lbl, u))
                        }
                    }

                    return SaveTubeVideoInfo(
                        videoId = videoId.ifBlank { data.optString("id") },
                        title = title,
                        durationSec = duration,
                        thumbnailUrl = thumbnail,
                        cdnHost = cdn,
                        key = key,
                        videoFormats = vFormats,
                        audioFormats = aFormats
                    )
                }
            } catch (_: Exception) {
                // Try next CDN
            }
        }
        return null
    }

    fun requestDirectDownloadUrl(
        cdnHost: String,
        key: String,
        downloadType: String, // "video" or "audio"
        quality: String       // "1080", "720", "480", "360", "240", "144", "128"
    ): String? {
        val normalizedQ = when (quality) {
            "120" -> "144"
            else -> quality
        }
        val qualitiesToTry = if (downloadType == "audio") {
            listOf(normalizedQ, "128").distinct()
        } else {
            listOf(normalizedQ, "360", "720", "480", "240", "144").distinct()
        }

        for (q in qualitiesToTry) {
            try {
                val payload = JSONObject()
                    .put("downloadType", downloadType)
                    .put("quality", q)
                    .put("key", key)
                    .toString()

                val req = Request.Builder()
                    .url("https://$cdnHost/download")
                    .post(payload.toRequestBody("application/json".toMediaType()))
                    .header("User-Agent", USER_AGENT)
                    .header("Origin", "https://yt-mp4.net")
                    .header("Referer", "https://yt-mp4.net/")
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string() ?: return@use
                    if (!body.startsWith("{")) return@use
                    val json = JSONObject(body)
                    val data = json.optJSONObject("data")
                    val dlUrl = data?.optString("downloadUrl")?.trim() ?: ""
                    if (dlUrl.startsWith("http", ignoreCase = true)) {
                        return dlUrl
                    }
                }
            } catch (_: Exception) {
                // Try next quality fallback
            }
        }
        return null
    }

    fun resolveYouTubeStreamForDownload(
        streamUrl: String,
        sourceUrl: String,
        isAudio: Boolean,
        preferredQuality: String
    ): String? {
        val targetQuality = when {
            isAudio -> "128"
            preferredQuality.contains("1080") -> "1080"
            preferredQuality.contains("720") -> "720"
            preferredQuality.contains("480") -> "480"
            preferredQuality.contains("360") -> "360"
            preferredQuality.contains("240") -> "240"
            preferredQuality.contains("144") || preferredQuality.contains("120") -> "144"
            else -> "720"
        }
        val downloadType = if (isAudio) "audio" else "video"

        // 1. If streamUrl already carries savetube key & cdn parameters, try them directly first
        if (streamUrl.contains("savetube.vip/resolve", ignoreCase = true)) {
            runCatching {
                val uri = URI(streamUrl)
                val params = parseQueryParams(uri.rawQuery ?: "")
                val cdn = params["cdn"].orEmpty()
                val key = params["key"].orEmpty()
                val type = params["type"].orEmpty().ifBlank { downloadType }
                val q = params["quality"].orEmpty().ifBlank { targetQuality }
                if (cdn.isNotBlank() && key.isNotBlank()) {
                    val direct = requestDirectDownloadUrl(cdn, key, type, q)
                    if (!direct.isNullOrBlank()) return direct
                }
            }
        }

        // 2. Extract YouTube video ID from sourceUrl or streamUrl
        val candidateUrl = extractEmbeddedUrlIfNeeded(streamUrl).ifBlank { sourceUrl }
        val videoId = extractYouTubeVideoId(sourceUrl)
            .ifBlank { extractYouTubeVideoId(candidateUrl) }
            .ifBlank { extractYouTubeVideoId(streamUrl) }

        val watchUrl = if (videoId.isNotBlank()) {
            "https://www.youtube.com/watch?v=$videoId"
        } else if (sourceUrl.contains("youtube.com", true) || sourceUrl.contains("youtu.be", true)) {
            sourceUrl
        } else if (candidateUrl.contains("youtube.com", true) || candidateUrl.contains("youtu.be", true)) {
            candidateUrl
        } else {
            return null
        }

        // 3. Fetch fresh SaveTube v2/info and resolve direct CDN download URL
        val info = fetchVideoInfo(watchUrl, videoId)
        if (info != null) {
            val resolved = requestDirectDownloadUrl(
                cdnHost = info.cdnHost,
                key = info.key,
                downloadType = downloadType,
                quality = targetQuality
            )
            if (!resolved.isNullOrBlank()) {
                return resolved
            }
        }

        // 4. Secondary fallback: On-device InnerTube (ANDROID_VR / IOS) for residential phone IPs
        if (videoId.isNotBlank()) {
            val desiredH = targetQuality.toIntOrNull() ?: 720
            val innerTubeUrl = fetchInnerTubeDirectUrl(videoId, isAudio, desiredH)
            if (!innerTubeUrl.isNullOrBlank()) {
                return innerTubeUrl
            }
        }

        return null
    }

    fun fetchInnerTubeDirectUrl(videoId: String, preferAudio: Boolean, desiredHeight: Int = 720): String? {
        lastInnerTubeReason = null
        val clients = listOf(
            Triple(
                "ANDROID_VR",
                "1.60.19",
                "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
            ),
            Triple(
                "IOS",
                "20.03.02",
                "com.google.ios.youtube/20.03.02 (iPhone16,2; U; CPU iOS 18_2_1 like Mac OS X;)"
            ),
            Triple(
                "ANDROID",
                "20.05.38",
                "com.google.android.youtube/20.05.38 (Linux; U; Android 14) gzip"
            )
        )

        for ((clientName, clientVersion, ua) in clients) {
            try {
                val clientObj = JSONObject()
                    .put("clientName", clientName)
                    .put("clientVersion", clientVersion)
                    .put("hl", "en")
                    .put("gl", "US")

                when (clientName) {
                    "ANDROID_VR" -> {
                        clientObj.put("osName", "Android")
                        clientObj.put("osVersion", "12L")
                        clientObj.put("deviceMake", "Oculus")
                        clientObj.put("deviceModel", "Quest 3")
                        clientObj.put("androidSdkVersion", 32)
                    }
                    "IOS" -> {
                        clientObj.put("deviceMake", "Apple")
                        clientObj.put("deviceModel", "iPhone16,2")
                        clientObj.put("osName", "iPhone")
                        clientObj.put("osVersion", "18.2.1.22C161")
                    }
                    "ANDROID" -> {
                        clientObj.put("osName", "Android")
                        clientObj.put("osVersion", "14")
                        clientObj.put("androidSdkVersion", 34)
                    }
                }

                val bodyJson = JSONObject()
                    .put("videoId", videoId)
                    .put("context", JSONObject().put("client", clientObj))
                    .put("contentCheckOk", true)
                    .put("racyCheckOk", true)

                val reqBuilder = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                    .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
                    .header("User-Agent", ua)
                    .header("Content-Type", "application/json")

                runCatching {
                    val cookie = android.webkit.CookieManager.getInstance()
                        ?.getCookie("https://www.youtube.com")
                    if (!cookie.isNullOrBlank()) {
                        reqBuilder.header("Cookie", cookie)
                    }
                }

                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val respStr = resp.body?.string() ?: return@use
                    val root = JSONObject(respStr)
                    val playability = root.optJSONObject("playabilityStatus")
                    val pStatus = playability?.optString("status").orEmpty()
                    val pReason = playability?.optString("reason").orEmpty()
                    if (pStatus != "OK" && pReason.isNotBlank()) {
                        lastInnerTubeReason = pReason
                    }
                    val streamingData = root.optJSONObject("streamingData") ?: return@use

                    val adaptive = streamingData.optJSONArray("adaptiveFormats")
                    if (preferAudio && adaptive != null) {
                        for (i in 0 until adaptive.length()) {
                            val fmt = adaptive.optJSONObject(i) ?: continue
                            val mime = fmt.optString("mimeType").lowercase()
                            val u = fmt.optString("url")
                            if (u.startsWith("http") && mime.startsWith("audio/mp4")) {
                                return u
                            }
                        }
                        for (i in 0 until adaptive.length()) {
                            val fmt = adaptive.optJSONObject(i) ?: continue
                            val mime = fmt.optString("mimeType").lowercase()
                            val u = fmt.optString("url")
                            if (u.startsWith("http") && mime.startsWith("audio/")) {
                                return u
                            }
                        }
                    }

                    // For HD video (>=720p), try adaptive video/mp4 + audio/mp4 DASH muxing first
                    if (!preferAudio && desiredHeight >= 720 && adaptive != null) {
                        var bestDashVidUrl: String? = null
                        var bestDashVidH = -1
                        var bestDashAudUrl: String? = null
                        for (i in 0 until adaptive.length()) {
                            val fmt = adaptive.optJSONObject(i) ?: continue
                            val mime = fmt.optString("mimeType").lowercase()
                            val u = fmt.optString("url")
                            if (!u.startsWith("http")) continue
                            if (mime.startsWith("video/mp4")) {
                                val h = fmt.optInt("height", 0)
                                if (h in 1..desiredHeight && h > bestDashVidH) {
                                    bestDashVidH = h
                                    bestDashVidUrl = u
                                }
                            } else if (mime.startsWith("audio/mp4") && bestDashAudUrl == null) {
                                bestDashAudUrl = u
                            }
                        }
                        if (!bestDashVidUrl.isNullOrBlank() && !bestDashAudUrl.isNullOrBlank() && bestDashVidH >= 720) {
                            return "$bestDashVidUrl${com.example.engine.downloader.MediaMuxerHelper.MUX_SEPARATOR}$bestDashAudUrl"
                        }
                    }

                    val formats = streamingData.optJSONArray("formats")
                    if (formats != null) {
                        var bestUrl: String? = null
                        var bestHeight = -1
                        for (i in 0 until formats.length()) {
                            val fmt = formats.optJSONObject(i) ?: continue
                            val u = fmt.optString("url")
                            val h = fmt.optInt("height", 360)
                            if (u.startsWith("http") && h >= bestHeight) {
                                bestHeight = h
                                bestUrl = u
                            }
                        }
                        if (!bestUrl.isNullOrBlank()) return bestUrl
                    }
                }
            } catch (_: Exception) {
                // Continue to next client
            }
        }
        return null
    }

    internal fun decryptSaveTubePayload(encryptedBase64: String): String? {
        return try {
            val cleanBase64 = encryptedBase64.replace(Regex("\\s+"), "")
            val rawBytes = try {
                Base64.decode(cleanBase64, Base64.DEFAULT)
            } catch (_: Throwable) {
                java.util.Base64.getDecoder().decode(cleanBase64)
            }
            if (rawBytes.size <= 16) return null

            val ivBytes = rawBytes.copyOfRange(0, 16)
            val cipherBytes = rawBytes.copyOfRange(16, rawBytes.size)
            val keyBytes = hexStringToByteArray(AES_KEY_HEX)

            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            val secretKey = SecretKeySpec(keyBytes, "AES")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, IvParameterSpec(ivBytes))
            val decrypted = cipher.doFinal(cipherBytes)
            String(decrypted, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun hexStringToByteArray(hex: String): ByteArray {
        val len = hex.length
        val data = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            data[i / 2] = ((Character.digit(hex[i], 16) shl 4) + Character.digit(hex[i + 1], 16)).toByte()
            i += 2
        }
        return data
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            } else null
        }.toMap()
    }

    private fun extractEmbeddedUrlIfNeeded(url: String): String {
        return try {
            val uri = URI(url)
            val params = parseQueryParams(uri.rawQuery ?: "")
            params["url"].orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    fun extractYouTubeVideoId(url: String): String {
        if (url.isBlank()) return ""
        val patterns = listOf(
            Regex("(?:v=|/v/|youtu\\.be/|/embed/|/shorts/|/live/)([a-zA-Z0-9_-]{11})"),
            Regex("^([a-zA-Z0-9_-]{11})$")
        )
        for (regex in patterns) {
            val match = regex.find(url.trim())
            if (match != null) {
                return match.groupValues[1]
            }
        }
        return ""
    }
}
