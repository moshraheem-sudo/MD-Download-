package com.example.engine.extractor.multi

import com.example.util.SecurityGuard
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

data class ResolvedUrlInfo(
    val sourceUrl: String,
    val canonicalUrl: String,
    val platform: String,
    val isShortLink: Boolean,
    val contentHint: String // VIDEO, AUDIO, PHOTO_POST, PLAYLIST, UNKNOWN
)

/**
 * Unified, SSRF-safe URL resolver for share links, short URLs (vt.tiktok.com, vm.tiktok.com,
 * fb.watch, pin.it, youtu.be, t.co), and HTTP redirect chains.
 */
object SmartUrlResolver {

    private const val MAX_HOPS = 6
    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val noRedirectClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    fun isShortOrShareUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("vt.tiktok.com") ||
            lower.contains("vm.tiktok.com") ||
            lower.contains("tiktok.com/t/") ||
            lower.contains("fb.watch") ||
            lower.contains("facebook.com/share/") ||
            lower.contains("pin.it/") ||
            lower.contains("youtu.be/") ||
            lower.contains("t.co/") ||
            lower.contains("instagr.am/")
    }

    fun detectPlatform(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("tiktok.com") -> "TikTok"
            lower.contains("youtube.com") || lower.contains("youtu.be") -> "YouTube"
            lower.contains("facebook.com") || lower.contains("fb.watch") -> "Facebook"
            lower.contains("instagram.com") || lower.contains("instagr.am") -> "Instagram"
            lower.contains("twitter.com") || lower.contains("x.com") || lower.contains("t.co") -> "X"
            lower.contains("pinterest.") || lower.contains("pin.it") -> "Pinterest"
            lower.contains("dailymotion.com") || lower.contains("dai.ly") -> "Dailymotion"
            lower.contains("ok.ru") || lower.contains("odnoklassniki.ru") -> "OK.ru"
            lower.contains("reddit.com") || lower.contains("redd.it") -> "Reddit"
            lower.contains("vimeo.com") -> "Vimeo"
            lower.contains("vk.com") -> "VK"
            lower.contains("soundcloud.com") -> "SoundCloud"
            lower.contains("rumble.com") -> "Rumble"
            lower.contains("bilibili.com") -> "Bilibili"
            lower.contains("tumblr.com") -> "Tumblr"
            lower.contains("snapchat.com") -> "Snapchat"
            lower.contains("archive.org") -> "Archive.org"
            lower.contains("wikimedia.org") -> "Wikimedia"
            lower.startsWith("magnet:?") || lower.endsWith(".torrent") -> "Torrent"
            else -> "Direct"
        }
    }

    fun detectContentHint(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("list=") || lower.contains("/playlist") -> "PLAYLIST"
            lower.contains("/photo/") || lower.contains("/pin/") -> "PHOTO_POST"
            lower.contains("soundcloud.com") -> "AUDIO"
            else -> "VIDEO"
        }
    }

    /**
     * Resolves redirects hop-by-hop while enforcing [SecurityGuard.sanitizeExternalUrl]
     * on every redirect target to prevent SSRF to private/loopback/metadata IPs.
     */
    fun resolve(rawUrl: String): ResolvedUrlInfo? {
        val safeSource = SecurityGuard.sanitizeExternalUrl(rawUrl.trim()) ?: return null
        var current = safeSource
        val isShort = isShortOrShareUrl(safeSource)

        if (isShort) {
            for (hop in 0 until MAX_HOPS) {
                val next = followSingleHopSafely(current) ?: break
                if (next == current) break
                current = next
            }
        }

        val canonical = stripTrackingParams(current)
        return ResolvedUrlInfo(
            sourceUrl = safeSource,
            canonicalUrl = canonical,
            platform = detectPlatform(canonical),
            isShortLink = isShort,
            contentHint = detectContentHint(canonical)
        )
    }

    private fun followSingleHopSafely(url: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", MOBILE_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .get()
                .build()
            noRedirectClient.newCall(req).execute().use { resp ->
                if (resp.code in 300..399) {
                    val loc = resp.header("Location")?.trim() ?: return@use null
                    val resolved = URI(url).resolve(loc).toString()
                    SecurityGuard.sanitizeExternalUrl(resolved)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    fun stripTrackingParams(url: String): String {
        return runCatching {
            val uri = URI(url)
            val query = uri.rawQuery ?: return url
            val kept = query.split("&").filter { param ->
                val key = param.substringBefore("=").lowercase()
                key !in setOf(
                    "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
                    "fbclid", "gclid", "si", "_r", "_t", "is_from_webapp", "sender_device"
                )
            }
            val newQuery = if (kept.isEmpty()) null else kept.joinToString("&")
            URI(uri.scheme, uri.authority, uri.path, newQuery, null).toString()
        }.getOrDefault(url)
    }
}
