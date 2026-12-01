package com.example.engine.extractor.okru

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI

/**
 * Resolves OK.ru / Odnoklassniki URLs (video, videoembed, live, m.ok.ru, odnoklassniki.ru,
 * share links, statuses, and posts) and extracts the full numeric video ID without truncation.
 */
object OdnoklassnikiUrlResolver {

    private val OK_HOSTS = setOf(
        "ok.ru",
        "www.ok.ru",
        "m.ok.ru",
        "odnoklassniki.ru",
        "www.odnoklassniki.ru",
        "m.odnoklassniki.ru"
    )

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    fun isOkRuUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return false
        val withScheme = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val host = runCatching { URI(withScheme).host?.lowercase() }.getOrNull() ?: return false
        return OK_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    fun normalizeUrl(rawUrl: String): String {
        var url = rawUrl.trim()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            url = "https://$url"
        }
        return url
            .replace("http://", "https://", ignoreCase = true)
            .replace("odnoklassniki.ru", "ok.ru", ignoreCase = true)
    }

    fun detectContentKind(url: String): OkRuContentKind {
        val lower = url.lowercase()
        return when {
            lower.contains("/videoembed/") -> OkRuContentKind.VIDEO_EMBED
            lower.contains("/live/") -> OkRuContentKind.LIVE
            lower.contains("m.ok.ru/video") -> OkRuContentKind.MOBILE_VIDEO
            lower.contains("/video/") -> OkRuContentKind.VIDEO
            lower.contains("/statuses/") || lower.contains("/topic/") || lower.contains("st.cmd=") ->
                OkRuContentKind.STATUS_OR_POST
            else -> OkRuContentKind.UNKNOWN
        }
    }

    /**
     * Extracts the full numeric OK.ru video ID (typically 10-16 digits) without truncation.
     */
    fun extractVideoId(url: String): String {
        val patterns = listOf(
            Regex("""(?i)/(?:videoembed|video|live)/(\d{6,20})"""),
            Regex("""(?i)/(?:videoembed|video|live)/[^/?#]*-(\d{6,20})"""),
            Regex("""(?i)[?&](?:st\.vId|movieId|mid|videoId|id)=(\d{6,20})"""),
            Regex("""(?i)/statuses/(\d{6,20})""")
        )
        for (p in patterns) {
            val m = p.find(url)?.groupValues?.getOrNull(1)
            if (!m.isNullOrBlank()) return m
        }
        return ""
    }

    fun parseUrlInfo(rawUrl: String, resolvedUrl: String = rawUrl): OkRuUrlInfo {
        val normalized = normalizeUrl(rawUrl)
        val canonical = normalizeUrl(resolvedUrl).ifBlank { normalized }
        val kind = detectContentKind(canonical).let {
            if (it == OkRuContentKind.UNKNOWN) detectContentKind(normalized) else it
        }
        val videoId = extractVideoId(canonical).ifBlank { extractVideoId(normalized) }
        return OkRuUrlInfo(
            rawUrl = rawUrl,
            normalizedUrl = normalized,
            canonicalUrl = canonical,
            videoId = videoId,
            kind = kind
        )
    }

    fun resolveRedirects(rawUrl: String, httpClient: OkHttpClient): OkRuUrlInfo {
        val normalized = normalizeUrl(rawUrl)
        val initial = parseUrlInfo(rawUrl, normalized)
        if (initial.videoId.isNotBlank() && initial.kind != OkRuContentKind.STATUS_OR_POST) {
            return initial
        }

        return try {
            val req = Request.Builder()
                .url(normalized)
                .header("User-Agent", DESKTOP_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()
            val resp = httpClient.newCall(req).execute()
            var finalUrl = normalizeUrl(resp.request.url.toString())
            val snippet = runCatching { resp.peekBody(64 * 1024).string() }.getOrNull().orEmpty()
            resp.close()

            if (extractVideoId(finalUrl).isBlank() && snippet.isNotBlank()) {
                val videoLinkInHtml = Regex("""(?i)https?://(?:www\.|m\.)?ok\.ru/video(?:embed)?/(\d{6,20})""")
                    .find(snippet)?.value
                    ?: Regex("""(?i)/video(?:embed)?/(\d{6,20})""").find(snippet)?.groupValues?.getOrNull(1)?.let {
                        "https://ok.ru/video/$it"
                    }
                if (!videoLinkInHtml.isNullOrBlank()) {
                    finalUrl = videoLinkInHtml
                }
            }

            parseUrlInfo(rawUrl, finalUrl)
        } catch (_: Exception) {
            initial
        }
    }
}
