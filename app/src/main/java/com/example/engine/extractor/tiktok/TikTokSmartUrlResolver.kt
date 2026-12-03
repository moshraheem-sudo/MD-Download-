package com.example.engine.extractor.tiktok

import com.example.data.model.MediaIntentType
import com.example.engine.extractor.multi.MediaIntentClassifier
import com.example.engine.extractor.multi.SmartUrlResolver
import com.example.util.SecurityGuard
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

data class TikTokResolvedUrl(
    val sourceUrl: String,
    val canonicalUrl: String,
    val mediaId: String,
    val redirectCount: Int,
    val lastHttpStatus: Int,
    val expectedMediaType: MediaIntentType,
    val isShortLink: Boolean
)

/**
 * Specialized SSRF-safe URL resolver for TikTok share links (vt.tiktok.com, vm.tiktok.com,
 * tiktok.com/t/...), video pages, photo posts (/photo/), and text-extracted URLs.
 * Strictly separates Source URL, Canonical URL, and Media ID.
 */
object TikTokSmartUrlResolver {

    private const val MAX_REDIRECT_HOPS = 6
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

    private val MEDIA_ID_REGEX = Regex("""/(?:video|photo)/(\d+)|/v/(\d+)\.html""")

    fun isTikTokUrl(rawUrl: String): Boolean {
        val lower = rawUrl.trim().lowercase()
        return lower.contains("tiktok.com")
    }

    fun extractMediaId(url: String): String {
        val m = MEDIA_ID_REGEX.find(url) ?: return ""
        return m.groupValues.drop(1).firstOrNull { it.isNotBlank() }.orEmpty()
    }

    fun resolve(rawInput: String): TikTokResolvedUrl? {
        val extracted = extractFirstHttpUrl(rawInput)
        val safeSource = SecurityGuard.sanitizeExternalUrl(extracted) ?: return null
        if (!isTikTokUrl(safeSource)) return null

        val isShort = SmartUrlResolver.isShortOrShareUrl(safeSource)
        var current = safeSource
        var hops = 0
        var lastStatus = 0

        if (isShort) {
            for (i in 0 until MAX_REDIRECT_HOPS) {
                val hopResult = followHop(current) ?: break
                lastStatus = hopResult.first
                val next = hopResult.second ?: break
                if (next == current) break
                current = next
                hops++
            }
        }

        val canonical = SmartUrlResolver.stripTrackingParams(current)
        val mediaId = extractMediaId(canonical).ifBlank { extractMediaId(safeSource) }
        val normalizedCanonical = if (canonical.contains("/@/video/") && mediaId.isNotBlank()) {
            "https://www.tiktok.com/@tiktok/video/$mediaId"
        } else if (canonical.contains("/@/photo/") && mediaId.isNotBlank()) {
            "https://www.tiktok.com/@tiktok/photo/$mediaId"
        } else {
            canonical
        }
        val expected = MediaIntentClassifier.classify(normalizedCanonical)

        return TikTokResolvedUrl(
            sourceUrl = safeSource,
            canonicalUrl = normalizedCanonical,
            mediaId = mediaId,
            redirectCount = hops,
            lastHttpStatus = lastStatus,
            expectedMediaType = expected,
            isShortLink = isShort
        )
    }

    private fun followHop(url: String): Pair<Int, String?>? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", MOBILE_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .get()
                .build()
            noRedirectClient.newCall(req).execute().use { resp ->
                val code = resp.code
                val nextUrl = if (code in 300..399) {
                    val loc = resp.header("Location")?.trim()
                    if (!loc.isNullOrBlank()) {
                        val abs = URI(url).resolve(loc).toString()
                        SecurityGuard.sanitizeExternalUrl(abs)
                    } else null
                } else null
                code to nextUrl
            }
        }.getOrNull()
    }

    private fun extractFirstHttpUrl(raw: String): String {
        val trimmed = raw.trim()
        val match = Regex("""https?://[^\s]+""", RegexOption.IGNORE_CASE).find(trimmed)?.value
        return match ?: trimmed
    }
}
