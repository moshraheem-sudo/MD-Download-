package com.example.ui.browser

import java.net.URI
import java.net.URLDecoder
import com.example.data.model.MediaIntentType

data class BrowserPage(val url: String, val platform: String, val mediaId: String, val expected: MediaIntentType) {
    val key: String get() = if (mediaId.isNotBlank()) "$platform:$mediaId" else url
    val isContent: Boolean get() = mediaId.isNotBlank()
}

/** Pure URL identity shared by navigation, registry and tests. Tracking parameters never define a post. */
object BrowserNavigationObserver {
    fun describe(url: String): BrowserPage {
        val uri = runCatching { URI(url) }.getOrNull()
        val host = uri?.host.orEmpty().lowercase()
        val path = uri?.path.orEmpty()
        fun domain(d: String) = host == d || host.endsWith(".$d")
        fun query(name: String) = uri?.rawQuery.orEmpty().split('&').firstOrNull { it.substringBefore('=') == name }
            ?.substringAfter('=', "")?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault("") }.orEmpty()
        val platform = when {
            domain("youtube.com") || domain("youtu.be") -> "YouTube"
            domain("tiktok.com") -> "TikTok"
            domain("instagram.com") -> "Instagram"
            domain("facebook.com") || domain("fb.watch") -> "Facebook"
            domain("x.com") || domain("twitter.com") -> "X"
            domain("dailymotion.com") || domain("dai.ly") -> "Dailymotion"
            domain("vimeo.com") -> "Vimeo"
            domain("reddit.com") || domain("redd.it") -> "Reddit"
            domain("pinterest.com") || domain("pin.it") -> "Pinterest"
            domain("ok.ru") -> "OK.ru"
            domain("soundcloud.com") -> "SoundCloud"
            else -> "Web"
        }
        val id = when (platform) {
            "YouTube" -> (if (domain("youtu.be")) path.trim('/').substringBefore('/') else query("v").ifBlank {
                Regex("/(?:shorts|embed|live)/([^/]+)").find(path)?.groupValues?.get(1).orEmpty()
            }).takeIf { Regex("[A-Za-z0-9_-]{11}").matches(it) }.orEmpty()
            "TikTok" -> Regex("/(?:video|photo)/(\\d+)").find(path)?.groupValues?.get(1).orEmpty()
            "Instagram" -> Regex("/(?:reel|reels|p|tv)/([^/]+)").find(path)?.groupValues?.get(1).orEmpty()
            "Facebook" -> query("v").ifBlank { Regex("/(?:videos|reel|share/[vr])/([^/]+)").find(path)?.groupValues?.get(1).orEmpty() }
            "X" -> Regex("/status/(\\d+)").find(path)?.groupValues?.get(1).orEmpty()
            "Dailymotion", "OK.ru" -> Regex("/video/([^/]+)").find(path)?.groupValues?.get(1).orEmpty()
            "Vimeo" -> path.trim('/').takeIf { it.all(Char::isDigit) }.orEmpty()
            "Reddit" -> Regex("/comments/([^/]+)").find(path)?.groupValues?.get(1).orEmpty()
            "Pinterest" -> Regex("/pin/([^/]+)").find(path)?.groupValues?.get(1).orEmpty()
            "SoundCloud" -> path.trim('/').takeIf { it.count { c -> c == '/' } == 1 }.orEmpty()
            else -> ""
        }
        val expected = when {
            platform == "SoundCloud" -> MediaIntentType.AUDIO
            platform == "Pinterest" || path.contains("/photo/") || (platform == "Instagram" && path.contains("/p/")) -> MediaIntentType.UNKNOWN
            id.isNotBlank() -> MediaIntentType.VIDEO
            else -> MediaIntentType.UNKNOWN
        }
        return BrowserPage(url, platform, id, expected)
    }
}
