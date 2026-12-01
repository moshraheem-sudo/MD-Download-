package com.example.engine.extractor.playlist

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class PlaylistItem(
    val id: String,
    val title: String,
    val url: String,
    val thumbnailUrl: String? = null,
    val durationText: String = "",
    val selected: Boolean = true
)

data class PlaylistMetadata(
    val sourceUrl: String,
    val title: String,
    val author: String,
    val items: List<PlaylistItem>
)

/**
 * Extracts video playlists from YouTube (`youtube.com/playlist?list=...` or `watch?v=...&list=...`)
 * and multi-item collections from supported pages for batch downloading.
 */
object PlaylistExtractionEngine {

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun isPlaylistUrl(url: String): Boolean {
        val lower = url.lowercase()
        if ((lower.contains("youtube.com") || lower.contains("youtu.be")) &&
            Regex("""[?&]list=([A-Za-z0-9_-]{10,})""").containsMatchIn(url)
        ) {
            // Ignore auto-generated Mixes (RD...) unless explicit playlist page
            val listId = extractYouTubePlaylistId(url)
            if (lower.contains("/playlist?") || !listId.startsWith("RD")) {
                return listId.isNotBlank()
            }
        }
        return false
    }

    fun extractYouTubePlaylistId(url: String): String {
        return Regex("""[?&]list=([A-Za-z0-9_-]+)""").find(url)?.groupValues?.getOrNull(1).orEmpty()
    }

    suspend fun extractPlaylist(rawUrl: String): Result<PlaylistMetadata> = withContext(Dispatchers.IO) {
        try {
            val listId = extractYouTubePlaylistId(rawUrl)
            if (listId.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("لم يتم العثور على معرف قائمة التشغيل."))
            }

            val playlistPageUrl = "https://www.youtube.com/playlist?list=$listId"
            val req = Request.Builder()
                .url(playlistPageUrl)
                .header("User-Agent", DESKTOP_UA)
                .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
                .build()
            val resp = httpClient.newCall(req).execute()
            val html = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            resp.close()

            if (html.isBlank()) {
                return@withContext Result.failure(IllegalStateException("تعذر تحميل صفحة قائمة التشغيل من يوتيوب."))
            }

            val parsed = parseYouTubePlaylistHtml(playlistPageUrl, html)
            if (parsed.items.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("قائمة التشغيل فارغة أو خاصة."))
            }
            Result.success(parsed)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun parseYouTubePlaylistHtml(sourceUrl: String, html: String): PlaylistMetadata {
        val initialDataJson = extractYtInitialDataJson(html)
        val items = mutableListOf<PlaylistItem>()
        var playlistTitle = "YouTube Playlist"
        var playlistAuthor = "YouTube"

        if (initialDataJson != null) {
            runCatching {
                val root = JSONObject(initialDataJson)
                val header = root.optJSONObject("header")?.optJSONObject("playlistHeaderRenderer")
                    ?: root.optJSONObject("header")?.optJSONObject("pageHeaderRenderer")
                header?.optJSONObject("title")?.let { t ->
                    val simple = t.optString("simpleText").ifBlank {
                        t.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty()
                    }
                    if (simple.isNotBlank()) playlistTitle = simple
                }
                header?.optJSONObject("ownerText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")?.let {
                    if (it.isNotBlank()) playlistAuthor = it
                }

                // Recursively collect playlistVideoRenderer objects
                collectPlaylistVideoRenderers(root, items)
            }
        }

        // Fallback regex if ytInitialData structure changed
        if (items.isEmpty()) {
            val vidMatches = Regex(""""videoId"\s*:\s*"([a-zA-Z0-9_-]{11})".*?"text"\s*:\s*"([^"]{2,120})"""")
                .findAll(html)
            val seen = HashSet<String>()
            for (m in vidMatches) {
                val vid = m.groupValues[1]
                if (!seen.add(vid)) continue
                val title = m.groupValues[2].replace("\\\"", "\"")
                items.add(
                    PlaylistItem(
                        id = vid,
                        title = title,
                        url = "https://www.youtube.com/watch?v=$vid",
                        thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                    )
                )
                if (items.size >= 100) break
            }
        }

        return PlaylistMetadata(
            sourceUrl = sourceUrl,
            title = playlistTitle,
            author = playlistAuthor,
            items = items.distinctBy { it.id }
        )
    }

    private fun extractYtInitialDataJson(html: String): String? {
        val marker = "var ytInitialData = "
        val startIdx = html.indexOf(marker)
        if (startIdx < 0) return null
        val jsonStart = startIdx + marker.length
        var depth = 0
        var inString = false
        var escape = false
        for (i in jsonStart until html.length) {
            val c = html[i]
            if (escape) {
                escape = false
                continue
            }
            if (c == '\\' && inString) {
                escape = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) {
                        return html.substring(jsonStart, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun collectPlaylistVideoRenderers(node: Any?, out: MutableList<PlaylistItem>) {
        if (out.size >= 100) return
        when (node) {
            is JSONObject -> {
                val renderer = node.optJSONObject("playlistVideoRenderer")
                if (renderer != null) {
                    val vid = renderer.optString("videoId")
                    if (vid.length == 11) {
                        val title = renderer.optJSONObject("title")?.optJSONArray("runs")
                            ?.optJSONObject(0)?.optString("text")
                            ?.ifBlank { renderer.optJSONObject("title")?.optString("simpleText").orEmpty() }
                            .orEmpty()
                            .ifBlank { "YouTube Video ($vid)" }
                        val durationText = renderer.optJSONObject("lengthText")?.optString("simpleText").orEmpty()
                        val thumb = renderer.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                            ?.optJSONObject(0)?.optString("url")
                            ?.ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }
                            ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                        out.add(
                            PlaylistItem(
                                id = vid,
                                title = title,
                                url = "https://www.youtube.com/watch?v=$vid",
                                thumbnailUrl = thumb,
                                durationText = durationText
                            )
                        )
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectPlaylistVideoRenderers(node.opt(keys.next()), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectPlaylistVideoRenderers(node.opt(i), out)
                }
            }
        }
    }
}
