package com.example.engine.extractor.facebook

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Resolves Facebook URLs, shortlinks (fb.watch), and share links (share/v, share/r, share/p),
 * preserving full numeric video IDs without truncation or confusion with share tokens.
 */
object FacebookUrlResolver {

    private val FACEBOOK_HOSTS = setOf(
        "facebook.com",
        "www.facebook.com",
        "m.facebook.com",
        "mbasic.facebook.com",
        "web.facebook.com",
        "touch.facebook.com",
        "l.facebook.com",
        "lm.facebook.com",
        "fb.watch",
        "www.fb.watch",
        "fb.com",
        "www.fb.com"
    )

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    fun isFacebookUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return false
        val withScheme = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val host = runCatching { URI(withScheme).host?.lowercase() }.getOrNull() ?: return false
        return FACEBOOK_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    /**
     * Unwraps l.facebook.com/l.php?u=... and /login/?next=... wrapper URLs.
     */
    fun unwrapWrapperUrl(url: String): String {
        var current = url.trim()
        if (current.isBlank()) return current

        if (!current.startsWith("http://", true) && !current.startsWith("https://", true)) {
            current = "https://$current"
        }

        // Unwrap l.facebook.com/l.php?u=...
        val lPhpMatch = Regex("""[?&]u=([^&]+)""").find(current)
        if (current.contains("l.facebook.com", true) && lPhpMatch != null) {
            val decoded = runCatching {
                URLDecoder.decode(lPhpMatch.groupValues[1], StandardCharsets.UTF_8.name())
            }.getOrNull()
            if (!decoded.isNullOrBlank() && decoded.startsWith("http", true)) {
                current = decoded
            }
        }

        // Unwrap login/?next=... or login.php?next=...
        if (current.contains("/login", true) && current.contains("next=", true)) {
            val nextMatch = Regex("""[?&]next=([^&]+)""").find(current)
            if (nextMatch != null) {
                val decoded = runCatching {
                    URLDecoder.decode(nextMatch.groupValues[1], StandardCharsets.UTF_8.name())
                }.getOrNull()
                if (!decoded.isNullOrBlank() && decoded.startsWith("http", true)) {
                    current = decoded
                }
            }
        }

        return current
    }

    /**
     * Parses URL structure without network calls, cleanly separating shareToken vs numeric videoId.
     */
    fun parseUrlInfo(rawUrl: String, resolvedUrl: String = rawUrl): FacebookUrlInfo {
        val normalized = unwrapWrapperUrl(rawUrl)
        val canonical = unwrapWrapperUrl(resolvedUrl).ifBlank { normalized }

        val kind = detectContentKind(canonical).let {
            if (it == FacebookContentKind.UNKNOWN) detectContentKind(normalized) else it
        }

        val shareToken = extractShareToken(canonical).ifBlank { extractShareToken(normalized) }
        val videoId = extractNumericVideoId(canonical).ifBlank { extractNumericVideoId(normalized) }

        return FacebookUrlInfo(
            rawUrl = rawUrl,
            normalizedUrl = normalized,
            canonicalUrl = canonical,
            videoId = videoId,
            shareToken = shareToken,
            kind = kind
        )
    }

    fun detectContentKind(url: String): FacebookContentKind {
        val lower = url.lowercase()
        return when {
            lower.contains("fb.watch/") -> FacebookContentKind.FB_WATCH
            lower.contains("/share/v/") -> FacebookContentKind.SHARE_V
            lower.contains("/share/r/") -> FacebookContentKind.SHARE_R
            lower.contains("/share/p/") -> FacebookContentKind.SHARE_P
            lower.contains("/reel/") || lower.contains("/reels/") -> FacebookContentKind.REEL
            lower.contains("/watch") -> FacebookContentKind.WATCH
            lower.contains("/videos/") || lower.contains("video.php") -> FacebookContentKind.VIDEO
            lower.contains("story.php") || lower.contains("/stories/") -> FacebookContentKind.STORY
            lower.contains("/posts/") || lower.contains("permalink.php") -> FacebookContentKind.POST
            else -> FacebookContentKind.UNKNOWN
        }
    }

    fun extractShareToken(url: String): String {
        val shareRegex = Regex("""(?i)facebook\.com/share/(?:[vrp]/)?([A-Za-z0-9_.-]+)""")
        shareRegex.find(url)?.groupValues?.getOrNull(1)?.let { return it }

        val fbWatchRegex = Regex("""(?i)fb\.watch/([A-Za-z0-9_.-]+)""")
        fbWatchRegex.find(url)?.groupValues?.getOrNull(1)?.let { return it }

        return ""
    }

    /**
     * Extracts the full numeric Facebook video/reel/post ID (6-25 digits) as String.
     * Never matches share tokens or shortlink codes.
     */
    fun extractNumericVideoId(url: String): String {
        // Explicit query/path video ID patterns first
        val patterns = listOf(
            Regex("""(?i)[?&]v=(\d{6,25})"""),
            Regex("""(?i)/watch/?\?v=(\d{6,25})"""),
            Regex("""(?i)/reels?/(\d{6,25})"""),
            Regex("""(?i)/videos/(?:[^/?#]+/)?(\d{6,25})"""),
            Regex("""(?i)/video\.php\?v=(\d{6,25})"""),
            Regex("""(?i)[?&]story_fbid=(\d{6,25})"""),
            Regex("""(?i)[?&]video_id=(\d{6,25})"""),
            Regex("""(?i)/posts/(?:[^/?#]+/)?(\d{6,25})""")
        )
        for (p in patterns) {
            val match = p.find(url)?.groupValues?.getOrNull(1)
            if (!match.isNullOrBlank()) return match
        }
        return ""
    }

    /**
     * Resolves redirects for shortlinks and share links using OkHttp.
     */
    fun resolveRedirects(rawUrl: String, httpClient: OkHttpClient): FacebookUrlInfo {
        val unwrapped = unwrapWrapperUrl(rawUrl)
        val initialInfo = parseUrlInfo(rawUrl, unwrapped)

        val needsRedirectResolution = initialInfo.shareToken.isNotBlank() ||
            initialInfo.kind == FacebookContentKind.FB_WATCH ||
            initialInfo.kind == FacebookContentKind.SHARE_V ||
            initialInfo.kind == FacebookContentKind.SHARE_R ||
            initialInfo.kind == FacebookContentKind.SHARE_P ||
            initialInfo.videoId.isBlank()

        if (!needsRedirectResolution) {
            return initialInfo
        }

        return try {
            val req = Request.Builder()
                .url(unwrapped)
                .header("User-Agent", DESKTOP_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()

            val resp = httpClient.newCall(req).execute()
            var finalUrl = unwrapWrapperUrl(resp.request.url.toString())
            val bodySnippet = runCatching {
                val peek = resp.peekBody(64 * 1024).string()
                peek
            }.getOrNull().orEmpty()
            resp.close()

            // If still on a wrapper/share URL, check canonical or og:url in HTML
            if (extractNumericVideoId(finalUrl).isBlank() && bodySnippet.isNotBlank()) {
                val canonicalHtmlUrl = Regex("""(?i)<link\s+rel=["']canonical["']\s+href=["']([^"']+)["']""")
                    .find(bodySnippet)?.groupValues?.getOrNull(1)
                    ?: Regex("""(?i)<meta\s+(?:property|name)=["']og:url["']\s+content=["']([^"']+)["']""")
                        .find(bodySnippet)?.groupValues?.getOrNull(1)
                if (!canonicalHtmlUrl.isNullOrBlank() && canonicalHtmlUrl.startsWith("http", true)) {
                    val decoded = unwrapWrapperUrl(canonicalHtmlUrl.replace("&amp;", "&"))
                    if (extractNumericVideoId(decoded).isNotBlank()) {
                        finalUrl = decoded
                    }
                }
            }

            parseUrlInfo(rawUrl, finalUrl)
        } catch (_: Exception) {
            initialInfo
        }
    }
}
