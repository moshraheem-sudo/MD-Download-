package com.example.engine.extractor.okru

import org.json.JSONObject

/**
 * Parses OK.ru HTML, `data-options`, `flashvars.metadata`, `dk?cmd=videoPlayerMetadata` JSON,
 * OpenGraph tags, JSON-LD, and HLS master playlists (`.m3u8`), modeled after yt-dlp's OdnoklassnikiIE
 * and addressing escaped JSON / metadataUrl / disallowed stream issues (#17585, #17710).
 */
object OdnoklassnikiMetadataParser {

    fun decodeHtmlEntities(input: String): String {
        var result = input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
        result = Regex("""&#x([0-9a-fA-F]+);""").replace(result) { m ->
            m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
        }
        result = Regex("""&#(\d+);""").replace(result) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }
        return result.trim()
    }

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

    fun qualityNameToHeight(name: String): Int {
        return when (name.lowercase()) {
            "ultra", "2160p" -> 2160
            "quad", "1440p" -> 1440
            "full", "1080p" -> 1080
            "hd", "720p" -> 720
            "sd", "480p" -> 480
            "low", "360p" -> 360
            "lowest", "240p" -> 240
            "mobile", "144p" -> 144
            else -> Regex("""(\d{3,4})""").find(name)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        }
    }

    fun heightToQualityLabel(height: Int): String {
        return when {
            height >= 2160 -> "2160p 4K"
            height >= 1440 -> "1440p 2K"
            height >= 1080 -> "1080p FHD"
            height >= 720 -> "720p HD"
            height >= 480 -> "480p"
            height >= 360 -> "360p"
            height >= 240 -> "240p"
            height >= 144 -> "144p"
            else -> "${height}p"
        }
    }

    fun parseHtml(html: String): OkRuParsedPayload {
        if (html.isBlank()) return OkRuParsedPayload()

        var title: String? = null
        var thumbnailUrl: String? = null
        var durationSeconds = 0L
        var publisherName: String? = null
        var publisherId: String? = null
        var videoId: String? = null
        var metadataUrl: String? = null
        var isLive = false
        var errorHint: String? = null
        var hlsManifestUrl: String? = null
        var dashManifestUrl: String? = null
        val streams = mutableListOf<OkRuVideoStream>()

        // 1. OpenGraph & <title>
        val ogTitle = Regex("""<meta\s+(?:property|name)=["']og:title["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)
            ?: Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
        if (!ogTitle.isNullOrBlank()) {
            val cleaned = decodeHtmlEntities(ogTitle).replace("| OK.RU", "").replace("— Видео", "").trim()
            if (cleaned.isNotBlank() && !cleaned.equals("OK.RU", true) && !cleaned.equals("Одноклассники", true)) {
                title = cleaned
            }
        }

        val ogImage = Regex("""<meta\s+(?:property|name)=["']og:image["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)
        if (!ogImage.isNullOrBlank()) {
            thumbnailUrl = cleanEscapedUrl(ogImage)
        }

        val ogDuration = Regex("""<meta\s+(?:property|name)=["'](?:og:video:duration|video:duration)["']\s+content=["'](\d+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.toLongOrNull()
        if (ogDuration != null && ogDuration > 0L) {
            durationSeconds = ogDuration
        }

        // 2. Parse data-options JSON (supports single or double quoted attribute)
        val dataOptionsMatches = Regex("""data-options=(["'])(.*?)\1""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .findAll(html)
        for (match in dataOptionsMatches) {
            val rawJson = decodeHtmlEntities(match.groupValues[2])
            if (!rawJson.trimStart().startsWith("{")) continue
            val parsedJson = parsePlayerJson(rawJson)
            if (parsedJson.title != null) title = parsedJson.title
            if (parsedJson.thumbnailUrl != null) thumbnailUrl = parsedJson.thumbnailUrl
            if (parsedJson.durationSeconds > 0L) durationSeconds = parsedJson.durationSeconds
            if (parsedJson.publisherName != null) publisherName = parsedJson.publisherName
            if (parsedJson.publisherId != null) publisherId = parsedJson.publisherId
            if (parsedJson.videoId != null) videoId = parsedJson.videoId
            if (parsedJson.metadataUrl != null) metadataUrl = parsedJson.metadataUrl
            if (parsedJson.isLive) isLive = true
            if (parsedJson.errorHint != null) errorHint = parsedJson.errorHint
            if (parsedJson.hlsManifestUrl != null) hlsManifestUrl = parsedJson.hlsManifestUrl
            if (parsedJson.dashManifestUrl != null) dashManifestUrl = parsedJson.dashManifestUrl
            streams.addAll(parsedJson.streams)
        }

        // 3. Fallback regex for escaped named quality pairs if data-options failed or was partial
        if (streams.isEmpty()) {
            val unescapedHtml = decodeHtmlEntities(html)
                .replace("\\\"", "\"")
                .replace("\\/", "/")

            val pairPatterns = listOf(
                Regex(""""name"\s*:\s*"(ultra|quad|full|hd|sd|low|lowest|mobile)"\s*,\s*"url"\s*:\s*"([^"]+)"""", RegexOption.IGNORE_CASE),
                Regex(""""url"\s*:\s*"([^"]+)"\s*,\s*"name"\s*:\s*"(ultra|quad|full|hd|sd|low|lowest|mobile)"""", RegexOption.IGNORE_CASE)
            )
            for ((idx, pat) in pairPatterns.withIndex()) {
                pat.findAll(unescapedHtml).forEach { m ->
                    val qName = (if (idx == 0) m.groupValues[1] else m.groupValues[2]).lowercase()
                    val cleanStream = cleanEscapedUrl(if (idx == 0) m.groupValues[2] else m.groupValues[1])
                    if (!cleanStream.isNullOrBlank() && cleanStream.startsWith("http", true)) {
                        streams.add(
                            OkRuVideoStream(
                                qualityName = qName,
                                url = cleanStream,
                                container = detectContainerFromUrl(cleanStream),
                                height = qualityNameToHeight(qName)
                            )
                        )
                    }
                }
            }

            if (hlsManifestUrl.isNullOrBlank()) {
                hlsManifestUrl = Regex(""""(?:hlsManifestUrl|hlsMasterPlaylistUrl|ondemandHls|liveHls)"\s*:\s*"([^"]+)"""")
                    .find(unescapedHtml)?.groupValues?.getOrNull(1)?.let { cleanEscapedUrl(it) }
            }
            if (dashManifestUrl.isNullOrBlank()) {
                dashManifestUrl = Regex(""""(?:ondemandDash|dashManifestUrl)"\s*:\s*"([^"]+)"""")
                    .find(unescapedHtml)?.groupValues?.getOrNull(1)?.let { cleanEscapedUrl(it) }
            }
            if (metadataUrl.isNullOrBlank()) {
                metadataUrl = Regex(""""metadataUrl"\s*:\s*"([^"]+)"""")
                    .find(unescapedHtml)?.groupValues?.getOrNull(1)?.let { cleanEscapedUrl(it) }
            }
        }

        return OkRuParsedPayload(
            title = title,
            thumbnailUrl = thumbnailUrl,
            durationSeconds = durationSeconds,
            publisherName = publisherName,
            publisherId = publisherId,
            videoId = videoId,
            metadataUrl = metadataUrl,
            isLive = isLive,
            errorHint = errorHint,
            streams = streams.distinctBy { "${it.qualityName}|${it.url}" },
            hlsManifestUrl = hlsManifestUrl,
            dashManifestUrl = dashManifestUrl
        )
    }

    /**
     * Parses either `data-options` JSON or direct `dk?cmd=videoPlayerMetadata` JSON response.
     */
    fun parsePlayerJson(rawJson: String): OkRuParsedPayload {
        if (rawJson.isBlank() || !rawJson.trimStart().startsWith("{")) return OkRuParsedPayload()
        return runCatching {
            val jsonObj = JSONObject(rawJson)
            val flashvars = jsonObj.optJSONObject("flashvars")

            val metadataUrl = cleanEscapedUrl(flashvars?.optString("metadataUrl")?.takeIf { it.isNotBlank() })
                ?: cleanEscapedUrl(jsonObj.optString("metadataUrl").takeIf { it.isNotBlank() })

            val metaObj: JSONObject? = flashvars?.optJSONObject("metadata")
                ?: flashvars?.optString("metadata")?.takeIf { it.isNotBlank() }?.let { rawMeta ->
                    runCatching { JSONObject(rawMeta) }.getOrNull()
                        ?: runCatching { JSONObject(decodeHtmlEntities(rawMeta)) }.getOrNull()
                }
                ?: jsonObj.optJSONObject("metadata")
                ?: jsonObj

            val errorHint = metaObj?.optString("error")?.takeIf { it.isNotBlank() }
                ?: jsonObj.optString("error").takeIf { it.isNotBlank() }

            val movieObj = metaObj?.optJSONObject("movie") ?: jsonObj.optJSONObject("movie")
            val title = movieObj?.optString("title")?.takeIf { it.isNotBlank() }?.let { decodeHtmlEntities(it) }
            val poster = cleanEscapedUrl(movieObj?.optString("poster")?.takeIf { it.isNotBlank() })
            val duration = movieObj?.optLong("duration", 0L) ?: 0L
            val videoId = movieObj?.optString("id")?.takeIf { it.isNotBlank() }
                ?: movieObj?.optString("contentId")?.takeIf { it.isNotBlank() }
            val isLive = movieObj?.optBoolean("isLive", false) == true

            val authorObj = metaObj?.optJSONObject("author") ?: movieObj?.optJSONObject("author")
            val publisherName = authorObj?.optString("name")?.takeIf { it.isNotBlank() }
                ?: movieObj?.optString("author")?.takeIf { it.isNotBlank() && !it.startsWith("{") }
            val publisherId = authorObj?.optString("id")?.takeIf { it.isNotBlank() }
                ?: authorObj?.optString("profileId")?.takeIf { it.isNotBlank() }

            val hlsManifestUrl = cleanEscapedUrl(
                metaObj?.optString("hlsManifestUrl")?.takeIf { it.isNotBlank() }
                    ?: metaObj?.optString("hlsMasterPlaylistUrl")?.takeIf { it.isNotBlank() }
                    ?: metaObj?.optString("ondemandHls")?.takeIf { it.isNotBlank() }
                    ?: metaObj?.optString("liveHls")?.takeIf { it.isNotBlank() }
            )
            val dashManifestUrl = cleanEscapedUrl(
                metaObj?.optString("ondemandDash")?.takeIf { it.isNotBlank() }
                    ?: metaObj?.optString("dashManifestUrl")?.takeIf { it.isNotBlank() }
            )

            val streams = mutableListOf<OkRuVideoStream>()
            val videosArray = metaObj?.optJSONArray("videos")
                ?: jsonObj.optJSONArray("videos")
                ?: flashvars?.optJSONArray("videos")

            if (videosArray != null) {
                for (i in 0 until videosArray.length()) {
                    val vItem = videosArray.optJSONObject(i) ?: continue
                    if (vItem.optBoolean("disallowed", false)) continue
                    val qName = vItem.optString("name", "sd").lowercase()
                    val streamUrl = cleanEscapedUrl(vItem.optString("url")) ?: continue
                    if (!streamUrl.startsWith("http", true)) continue
                    streams.add(
                        OkRuVideoStream(
                            qualityName = qName,
                            url = streamUrl,
                            container = detectContainerFromUrl(streamUrl),
                            height = qualityNameToHeight(qName)
                        )
                    )
                }
            }

            OkRuParsedPayload(
                title = title,
                thumbnailUrl = poster,
                durationSeconds = duration,
                publisherName = publisherName,
                publisherId = publisherId,
                videoId = videoId,
                metadataUrl = metadataUrl,
                isLive = isLive,
                errorHint = errorHint,
                streams = streams,
                hlsManifestUrl = hlsManifestUrl,
                dashManifestUrl = dashManifestUrl
            )
        }.getOrDefault(OkRuParsedPayload())
    }

    /**
     * Parses an HLS Master Playlist (#EXT-X-STREAM-INF) into concrete OkRuVideoStream entries.
     */
    fun parseHlsMasterPlaylist(playlistText: String, baseUrl: String): List<OkRuVideoStream> {
        if (!playlistText.contains("#EXTM3U", ignoreCase = true)) return emptyList()
        val lines = playlistText.lines()
        val result = mutableListOf<OkRuVideoStream>()
        val basePrefix = baseUrl.substringBeforeLast("/")

        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                val nextUrl = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.trim()
                    ?: continue
                val resolvedUrl = when {
                    nextUrl.startsWith("http", true) -> nextUrl
                    nextUrl.startsWith("/") -> {
                        val origin = Regex("""^(https?://[^/]+)""").find(baseUrl)?.groupValues?.getOrNull(1) ?: ""
                        "$origin$nextUrl"
                    }
                    else -> "$basePrefix/$nextUrl"
                }
                val bandwidth = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                val height = Regex("""RESOLUTION=\d+x(\d+)""").find(line)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                result.add(
                    OkRuVideoStream(
                        qualityName = if (height > 0) "${height}p" else "hls",
                        url = resolvedUrl,
                        container = "m3u8",
                        height = height,
                        bandwidth = bandwidth,
                        isHls = true
                    )
                )
            }
        }
        return result.sortedByDescending { it.height }
    }

    fun detectContainerFromUrl(url: String): String {
        val lower = url.lowercase().substringBefore("?")
        return when {
            lower.endsWith(".webm") -> "webm"
            lower.endsWith(".m3u8") -> "m3u8"
            lower.endsWith(".mpd") -> "mpd"
            else -> "mp4"
        }
    }

    fun classifyFailure(httpCode: Int, html: String, errorHint: String?, finalUrl: String): OkRuErrorType {
        if (httpCode == 429) return OkRuErrorType.RATE_LIMITED
        if (httpCode == 404 || httpCode == 410) return OkRuErrorType.CONTENT_UNAVAILABLE
        if (httpCode >= 500) return OkRuErrorType.NETWORK_ERROR

        val hintLower = errorHint.orEmpty().lowercase()
        val lower = html.lowercase()

        if (hintLower.contains("copyright") || lower.contains("copyrightsrestricted")) {
            return OkRuErrorType.COPYRIGHT_RESTRICTED
        }
        if (hintLower.contains("not_found") || hintLower.contains("notfound") ||
            lower.contains("video has not been found") || lower.contains("видео не найдено") ||
            lower.contains("page not found")
        ) {
            return OkRuErrorType.CONTENT_UNAVAILABLE
        }
        if (hintLower.contains("private") || hintLower.contains("access_denied") ||
            finalUrl.contains("st.cmd=anonymLogin", true) ||
            lower.contains("only friends can watch") ||
            lower.contains("доступ ограничен") ||
            lower.contains("вход в одноклассники")
        ) {
            return OkRuErrorType.LOGIN_REQUIRED_OR_PRIVATE
        }
        if (html.isNotBlank()) {
            return OkRuErrorType.NO_PUBLIC_MEDIA_FOUND
        }
        return OkRuErrorType.PARSE_ERROR
    }
}
