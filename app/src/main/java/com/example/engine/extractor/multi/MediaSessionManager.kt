package com.example.engine.extractor.multi

import com.example.util.BrowserSessionManager
import org.json.JSONObject
import okhttp3.Request
import java.net.URI

/**
 * Manages per-platform HTTP headers, cookies (via encrypted BrowserSessionManager),
 * and sensitive-data redaction for diagnostics.
 */
object MediaSessionManager {

    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val persistableDownloadHeaders = setOf(
        "accept",
        "accept-language",
        "origin",
        "referer",
        "user-agent"
    )

    private val staticCdnHosts = listOf(
        "fbcdn.net", "okcdn.ru", "mycdn.me", "googlevideo.com",
        "twimg.com", "tiktokcdn.com", "tiktokv.com", "pinimg.com", "savetube.vip"
    )

    fun isStaticMediaCdn(url: String): Boolean {
        val host = runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")
        return staticCdnHosts.any { host.contains(it) }
    }

    fun applyHeaders(builder: Request.Builder, streamUrl: String, sourceUrl: String) {
        val lower = (streamUrl + " " + sourceUrl).lowercase()
        val host = runCatching { URI(streamUrl).host?.lowercase().orEmpty() }.getOrDefault("")
        val sourceHost = runCatching { URI(sourceUrl).host?.lowercase().orEmpty() }.getOrDefault("")

        val isYouTube = lower.contains("youtube.com") || lower.contains("youtu.be") ||
            lower.contains("googlevideo.com")
        builder.header("User-Agent", if (lower.contains("tiktok") || isYouTube) MOBILE_UA else DESKTOP_UA)
        builder.header("Accept", "*/*")

        when {
            lower.contains("tiktok") -> {
                builder.header("Referer", "https://www.tiktok.com/")
                builder.header("Origin", "https://www.tiktok.com")
            }
            lower.contains("instagram") || lower.contains("cdninstagram") -> {
                builder.header("Referer", "https://www.instagram.com/")
            }
            lower.contains("ok.ru") || lower.contains("okcdn") || lower.contains("mycdn") -> {
                builder.header("Referer", "https://ok.ru/")
            }
            lower.contains("dailymotion") || lower.contains("dmcdn") -> {
                builder.header("Referer", "https://www.dailymotion.com/")
            }
            lower.contains("bilibili") -> {
                builder.header("Referer", "https://www.bilibili.com/")
            }
            sourceUrl.startsWith("http", ignoreCase = true) -> {
                builder.header("Referer", sourceUrl)
            }
        }

        if (!isStaticMediaCdn(streamUrl)) {
            val directCookie = BrowserSessionManager.getCookieHeaderForUrl(streamUrl)
            if (directCookie != null) {
                builder.header("Cookie", directCookie)
            } else if (host.isNotBlank() && sourceHost.isNotBlank() &&
                (host == sourceHost || host.endsWith(".$sourceHost") || sourceHost.endsWith(".$host"))
            ) {
                BrowserSessionManager.getCookieHeaderForUrl(sourceUrl)?.let {
                    builder.header("Cookie", it)
                }
            }
        }
    }

    fun encodeDownloadHeaders(headers: Map<String, String>): String {
        val json = JSONObject()
        headers.forEach { (name, value) ->
            if (name.trim().lowercase() in persistableDownloadHeaders &&
                value.isNotBlank() &&
                value.none { it == '\r' || it == '\n' }
            ) {
                json.put(name.trim(), value.trim())
            }
        }
        return if (json.length() == 0) "" else json.toString()
    }

    fun decodeDownloadHeaders(encoded: String): Map<String, String> {
        if (encoded.isBlank()) return emptyMap()
        val json = JSONObject(encoded)
        val headers = linkedMapOf<String, String>()
        val names = json.keys()
        while (names.hasNext()) {
            val name = names.next()
            val value = json.optString(name)
            if (name.trim().lowercase() in persistableDownloadHeaders &&
                value.isNotBlank() &&
                value.none { it == '\r' || it == '\n' }
            ) {
                headers[name.trim()] = value
            }
        }
        return headers
    }

    /**
     * Redacts sensitive tokens, cookies, and CDN signature query parameters before
     * placing any URL or error into diagnostics or bug reports.
     */
    fun redactSensitiveUrl(raw: String): String {
        if (raw.isBlank()) return raw
        return raw
            .replace(
                Regex("(?i)(token|auth|auth_token|sig|signature|key|cookie|session|sessionid|sessionid_ss|sid_tt|uid_tt|ds_user_id|c_user|xs|ct0|x-expires|policy)=[^&\\s]+"),
                "$1=[REDACTED]"
            )
    }
}
