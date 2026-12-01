package com.example.engine.extractor.facebook

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin Multi-Strategy HTML / JSON / DASH / OpenGraph / JSON-LD parser
 * modeled after yt-dlp's Facebook extractor patterns.
 */
object FacebookDashAndMetadataParser {

    fun cleanEscapedUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val unicodeDecoded = Regex("""\\u([0-9a-fA-F]{4})""").replace(raw) { m ->
            m.groupValues[1].toInt(16).toChar().toString()
        }
        return unicodeDecoded
            .replace("\\/", "/")
            .replace("&amp;", "&")
            .replace("\\\"", "\"")
            .replace("\\", "")
            .trim()
    }

    fun decodeHtmlEntities(input: String): String {
        var result = input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&#xb7;", "•")
            .replace("&#xa0;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
        // Decode hex entities like &#x627; (Arabic) and decimal entities like &#1575;
        result = Regex("""&#x([0-9a-fA-F]+);""").replace(result) { m ->
            val code = m.groupValues[1].toIntOrNull(16)
            if (code != null) code.toChar().toString() else m.value
        }
        result = Regex("""&#(\d+);""").replace(result) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null) code.toChar().toString() else m.value
        }
        return result.trim()
    }

    /**
     * Parses Facebook HTML/JSON response across Relay/GraphQL JSON, DASH manifest XML,
     * JSON-LD, OpenGraph, and mbasic video_redirect links.
     */
    fun parseHtml(html: String): FacebookParsedPayload {
        if (html.isBlank()) return FacebookParsedPayload()

        val hdUrls = LinkedHashSet<String>()
        val sdUrls = LinkedHashSet<String>()
        val dashVideoTracks = mutableListOf<FacebookDashTrack>()
        val dashAudioTracks = mutableListOf<FacebookDashTrack>()

        var title: String? = null
        var description: String? = null
        var thumbnailUrl: String? = null
        var durationSeconds = 0L
        var publisherName: String? = null
        var publisherId: String? = null
        var canonicalUrl: String? = null
        var extractedVideoId: String? = null

        // 1. JSON-LD (<script type="application/ld+json">)
        val jsonLdRegex = Regex("""<script[^>]+type=["']application/ld\+json["'][^>]*>(.*?)</script>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        for (match in jsonLdRegex.findAll(html)) {
            val rawJson = match.groupValues[1].trim()
            if (!rawJson.startsWith("{")) continue
            runCatching {
                val obj = JSONObject(rawJson)
                if (title.isNullOrBlank()) {
                    val n = obj.optString("name").ifBlank { obj.optString("headline") }
                    if (isMeaningfulTitle(n)) title = decodeHtmlEntities(n)
                }
                if (description.isNullOrBlank()) {
                    val d = obj.optString("description")
                    if (d.isNotBlank()) description = decodeHtmlEntities(d)
                }
                if (thumbnailUrl.isNullOrBlank()) {
                    val t = obj.optString("thumbnailUrl")
                    if (t.startsWith("http", true)) thumbnailUrl = cleanEscapedUrl(t)
                }
                if (durationSeconds <= 0L) {
                    durationSeconds = parseIso8601Duration(obj.optString("duration"))
                }
                val contentUrl = cleanEscapedUrl(obj.optString("contentUrl"))
                if (!contentUrl.isNullOrBlank() && contentUrl.startsWith("http", true)) {
                    sdUrls.add(contentUrl)
                }
                val authorObj = obj.optJSONObject("author")
                if (authorObj != null) {
                    if (publisherName.isNullOrBlank()) {
                        publisherName = authorObj.optString("name").takeIf { it.isNotBlank() }
                    }
                    if (publisherId.isNullOrBlank()) {
                        val aUrl = authorObj.optString("url")
                        publisherId = authorObj.optString("identifier").takeIf { it.isNotBlank() }
                            ?: Regex("""/(\d{5,25})/?""").find(aUrl)?.groupValues?.getOrNull(1)
                    }
                }
            }
        }

        // 2. OpenGraph & meta tags
        fun extractMeta(prop: String): String? {
            val r1 = Regex("""<meta\s+(?:property|name)=["']$prop["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            val r2 = Regex("""<meta\s+content=["']([^"']+)["']\s+(?:property|name)=["']$prop["']""", RegexOption.IGNORE_CASE)
            return r1.find(html)?.groupValues?.getOrNull(1) ?: r2.find(html)?.groupValues?.getOrNull(1)
        }

        if (title.isNullOrBlank()) {
            val ogTitle = extractMeta("og:title") ?: Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1)
            val cleaned = ogTitle?.let { decodeHtmlEntities(it).replace("| Facebook", "").trim() }
            if (isMeaningfulTitle(cleaned)) title = cleaned
        }
        if (description.isNullOrBlank()) {
            extractMeta("og:description")?.let { description = decodeHtmlEntities(it) }
        }
        if (thumbnailUrl.isNullOrBlank()) {
            extractMeta("og:image")?.let { thumbnailUrl = cleanEscapedUrl(it) }
        }
        if (canonicalUrl.isNullOrBlank()) {
            val ogUrl = extractMeta("og:url")
                ?: Regex("""<link\s+rel=["']canonical["']\s+href=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1)
            if (!ogUrl.isNullOrBlank() && ogUrl.startsWith("http", true)) {
                canonicalUrl = cleanEscapedUrl(ogUrl)
            }
        }
        if (durationSeconds <= 0L) {
            extractMeta("og:video:duration")?.toLongOrNull()?.let { durationSeconds = it }
        }

        listOf("og:video:secure_url", "og:video:url", "og:video").forEach { prop ->
            val v = cleanEscapedUrl(extractMeta(prop))
            if (!v.isNullOrBlank() && isValidMediaStreamUrl(v)) {
                sdUrls.add(v)
            }
        }

        // 3. Direct HD / SD JSON fields (yt-dlp facebook.py keys)
        val hdPatterns = listOf(
            Regex(""""browser_native_hd_url"\s*:\s*"([^"]+)""""),
            Regex(""""playable_url_quality_hd"\s*:\s*"([^"]+)""""),
            Regex(""""hd_src_no_ratelimit"\s*:\s*"([^"]+)""""),
            Regex(""""hd_src"\s*:\s*"([^"]+)"""")
        )
        val sdPatterns = listOf(
            Regex(""""browser_native_sd_url"\s*:\s*"([^"]+)""""),
            Regex(""""playable_url"\s*:\s*"([^"]+)""""),
            Regex(""""sd_src_no_ratelimit"\s*:\s*"([^"]+)""""),
            Regex(""""sd_src"\s*:\s*"([^"]+)""""),
            Regex(""""progressive_url"\s*:\s*"([^"]+)""""),
            Regex(""""playback_url"\s*:\s*"([^"]+)""""),
            Regex(""""video_url"\s*:\s*"([^"]+)""""),
            Regex("""<video[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        )

        for (p in hdPatterns) {
            for (m in p.findAll(html)) {
                val u = cleanEscapedUrl(m.groupValues[1])
                if (!u.isNullOrBlank() && isValidMediaStreamUrl(u)) hdUrls.add(u)
            }
        }
        for (p in sdPatterns) {
            for (m in p.findAll(html)) {
                val u = cleanEscapedUrl(m.groupValues[1])
                if (!u.isNullOrBlank() && isValidMediaStreamUrl(u) && !hdUrls.contains(u)) sdUrls.add(u)
            }
        }

        // mbasic /video_redirect/?src=...
        val redirectRegex = Regex("""/video_redirect/\?src=([^"'&\s<>]+)""")
        for (m in redirectRegex.findAll(html)) {
            val decoded = runCatching {
                URLDecoder.decode(m.groupValues[1], StandardCharsets.UTF_8.name())
            }.getOrNull()
            val cleaned = cleanEscapedUrl(decoded)
            if (!cleaned.isNullOrBlank() && cleaned.startsWith("http", true)) {
                sdUrls.add(cleaned)
            }
        }

        // 4. DASH Manifest XML parsing (dash_manifest / dash_manifest_xml / MPD)
        val dashMatches = Regex(""""dash_manifest(?:_xml)?"\s*:\s*"((?:[^"\\]|\\.)+)"""").findAll(html)
        for (m in dashMatches) {
            val xml = unescapeJsonString(m.groupValues[1])
            parseDashManifestXml(xml, dashVideoTracks, dashAudioTracks)
        }
        if (html.contains("<MPD", ignoreCase = true) && html.contains("<Representation", ignoreCase = true)) {
            parseDashManifestXml(html, dashVideoTracks, dashAudioTracks)
        }

        // 5. Fallback BaseURLs if not already captured in Representation blocks
        if (dashVideoTracks.isEmpty() && dashAudioTracks.isEmpty()) {
            val baseUrlRegex = Regex("""<BaseURL>\s*(https?:[/\\]+[^<]+fbcdn\.net[^<]+)\s*</BaseURL>""", RegexOption.IGNORE_CASE)
            for (m in baseUrlRegex.findAll(html)) {
                val u = cleanEscapedUrl(m.groupValues[1])
                if (!u.isNullOrBlank() && u.startsWith("http", true)) {
                    sdUrls.add(u)
                }
            }
        }

        // 6. Duration & Publisher & Video ID from Relay JSON
        if (durationSeconds <= 0L) {
            val secMatch = Regex(""""(?:length_in_second|duration_s|video_duration)"\s*:\s*(\d+(?:\.\d+)?)""").find(html)
            val msMatch = Regex(""""playable_duration_in_ms"\s*:\s*(\d+)""").find(html)
            durationSeconds = secMatch?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.toLong()
                ?: msMatch?.groupValues?.getOrNull(1)?.toLongOrNull()?.div(1000L)
                ?: 0L
        }

        if (publisherName.isNullOrBlank()) {
            val ownerName = Regex(""""owner"\s*:\s*\{[^}]*?"name"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.getOrNull(1)
                ?: Regex(""""actor"\s*:\s*\{[^}]*?"name"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.getOrNull(1)
                ?: Regex(""""author_name"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.getOrNull(1)
            if (!ownerName.isNullOrBlank()) {
                publisherName = decodeHtmlEntities(unescapeJsonString(ownerName))
            }
        }

        if (publisherId.isNullOrBlank()) {
            publisherId = Regex(""""(?:owner|owning_profile|actor)"\s*:\s*\{[^}]*?"id"\s*:\s*"(\d{5,25})"""").find(html)?.groupValues?.getOrNull(1)
        }

        extractedVideoId = Regex(""""video_id"\s*:\s*"(\d{6,25})"""").find(html)?.groupValues?.getOrNull(1)
            ?: Regex(""""target_id"\s*:\s*"(\d{6,25})"""").find(html)?.groupValues?.getOrNull(1)

        return FacebookParsedPayload(
            title = title,
            description = description,
            thumbnailUrl = thumbnailUrl,
            durationSeconds = durationSeconds,
            publisherName = publisherName,
            publisherId = publisherId,
            canonicalUrl = canonicalUrl,
            extractedVideoId = extractedVideoId,
            hdUrls = hdUrls.toList(),
            sdUrls = sdUrls.toList(),
            dashVideoTracks = dashVideoTracks.distinctBy { it.url }.sortedByDescending { it.height },
            dashAudioTracks = dashAudioTracks.distinctBy { it.url }.sortedByDescending { it.bandwidth }
        )
    }

    fun parseDashManifestXml(
        xml: String,
        videoOut: MutableList<FacebookDashTrack>,
        audioOut: MutableList<FacebookDashTrack>
    ) {
        if (!xml.contains("<Representation", ignoreCase = true)) return

        val adaptationRegex = Regex("""<AdaptationSet([^>]*)>(.*?)</AdaptationSet>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val repRegex = Regex("""<Representation([^>]*)>(.*?)</Representation>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val baseUrlRegex = Regex("""<BaseURL[^>]*>\s*([^<]+)\s*</BaseURL>""", RegexOption.IGNORE_CASE)

        for (adMatch in adaptationRegex.findAll(xml)) {
            val adAttrs = adMatch.groupValues[1]
            val adBody = adMatch.groupValues[2]
            val adMime = extractAttr(adAttrs, "mimeType").orEmpty()
            val adContentType = extractAttr(adAttrs, "contentType").orEmpty()

            for (repMatch in repRegex.findAll(adBody)) {
                val repAttrs = repMatch.groupValues[1]
                val repBody = repMatch.groupValues[2]
                val rawUrl = baseUrlRegex.find(repBody)?.groupValues?.getOrNull(1) ?: continue
                val url = cleanEscapedUrl(rawUrl) ?: continue
                if (!url.startsWith("http", true)) continue

                val mime = extractAttr(repAttrs, "mimeType")?.ifBlank { adMime } ?: adMime
                val codecs = extractAttr(repAttrs, "codecs").orEmpty()
                val width = extractAttr(repAttrs, "width")?.toIntOrNull() ?: 0
                val height = extractAttr(repAttrs, "height")?.toIntOrNull() ?: 0
                val bandwidth = extractAttr(repAttrs, "bandwidth")?.toLongOrNull() ?: 0L

                val isAudio = mime.contains("audio", true) || adContentType.equals("audio", true) ||
                    (height == 0 && width == 0 && codecs.contains("mp4a", true))
                val isVideo = !isAudio && (mime.contains("video", true) || adContentType.equals("video", true) || height > 0)

                val track = FacebookDashTrack(
                    url = url,
                    isVideo = isVideo,
                    width = width,
                    height = height,
                    bandwidth = bandwidth,
                    mimeType = mime,
                    codecs = codecs
                )
                if (isAudio) audioOut.add(track) else if (isVideo) videoOut.add(track)
            }
        }
    }

    private fun extractAttr(attrs: String, name: String): String? {
        return Regex("""\b$name=["']([^"']*)["']""", RegexOption.IGNORE_CASE)
            .find(attrs)?.groupValues?.getOrNull(1)
    }

    private fun unescapeJsonString(raw: String): String {
        val unicodeDecoded = Regex("""\\u([0-9a-fA-F]{4})""").replace(raw) { m ->
            m.groupValues[1].toInt(16).toChar().toString()
        }
        return unicodeDecoded
            .replace("\\/", "/")
            .replace("\\\"", "\"")
            .replace("\\n", "\n")
            .replace("\\t", "\t")
    }

    fun parseIso8601Duration(iso: String?): Long {
        if (iso.isNullOrBlank()) return 0L
        val m = Regex("""^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$""", RegexOption.IGNORE_CASE).find(iso.trim())
            ?: return 0L
        val h = m.groupValues[1].toLongOrNull() ?: 0L
        val min = m.groupValues[2].toLongOrNull() ?: 0L
        val s = m.groupValues[3].toDoubleOrNull()?.toLong() ?: 0L
        return (h * 3600L) + (min * 60L) + s
    }

    private fun isValidMediaStreamUrl(url: String): Boolean {
        if (!url.startsWith("http", true)) return false
        val lower = url.lowercase()
        if (lower.contains("facebook.com/plugins/") ||
            lower.contains("facebook.com/watch") ||
            lower.contains("facebook.com/reel") ||
            lower.contains("facebook.com/login")
        ) {
            return false
        }
        return lower.contains("fbcdn.net") ||
            lower.contains(".mp4") ||
            lower.contains(".m4a") ||
            lower.contains(".webm") ||
            lower.contains(".m3u8") ||
            lower.contains("video")
    }

    private fun isMeaningfulTitle(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val t = raw.trim()
        return !t.equals("Error", true) &&
            !t.equals("Facebook", true) &&
            !t.contains("Log in", true) &&
            !t.contains("Log Into Facebook", true) &&
            !t.contains("تسجيل الدخول", true)
    }

    /**
     * Classifies why extraction failed without falsely blaming "private/login required".
     */
    fun classifyFailure(httpCode: Int, html: String, finalUrl: String): FacebookErrorType {
        if (httpCode == 429) return FacebookErrorType.RATE_LIMITED
        if (httpCode == 404 || httpCode == 410) return FacebookErrorType.CONTENT_UNAVAILABLE
        if (httpCode >= 500) return FacebookErrorType.NETWORK_ERROR

        val lower = html.lowercase()
        val urlLower = finalUrl.lowercase()

        if (lower.contains("you're temporarily blocked") || lower.contains("rate limit")) {
            return FacebookErrorType.RATE_LIMITED
        }
        if (lower.contains("this content isn't available right now") ||
            lower.contains("this page isn't available") ||
            lower.contains("video may have been removed") ||
            lower.contains("المحتوى غير متوفر")
        ) {
            return FacebookErrorType.CONTENT_UNAVAILABLE
        }
        if (urlLower.contains("/login.php") ||
            urlLower.contains("/checkpoint/") ||
            lower.contains("id=\"login_form\"") ||
            lower.contains("name=\"login\"") ||
            lower.contains("\"is_private\":true") ||
            lower.contains("\"requires_login\":true") ||
            lower.contains("you must log in to continue") ||
            lower.contains("يرجى زيارة فيسبوك لاستكشاف مقاطع ريلز") ||
            lower.contains("<title id=\"pagetitle\">error facebook</title>")
        ) {
            return FacebookErrorType.LOGIN_REQUIRED_OR_PRIVATE
        }
        if (html.isNotBlank()) {
            return FacebookErrorType.NO_PUBLIC_MEDIA_FOUND
        }
        return FacebookErrorType.PARSE_ERROR
    }
}
