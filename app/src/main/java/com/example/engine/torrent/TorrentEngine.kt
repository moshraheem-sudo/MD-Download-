package com.example.engine.torrent

import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Torrent & Magnet Extraction Engine for IRQ Download.
 * Supports:
 * - Magnet links (`magnet:?xt=urn:btih:...`) & `.torrent` file URLs
 * - HTTP WebSeed (`ws=` / `url-list`) direct file downloads
 * - HTTP Tracker announce peer discovery
 */
object TorrentEngine {

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    suspend fun extract(rawUri: String): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        try {
            val trimmed = rawUri.trim()
            val torrentMeta: TorrentMetadata = if (trimmed.startsWith("magnet:?", ignoreCase = true)) {
                TorrentParser.parseMagnetUri(trimmed)
                    ?: return@withContext Result.failure(IllegalArgumentException("رابط Magnet غير صالح أو لا يحتوي على InfoHash."))
            } else {
                val req = Request.Builder()
                    .url(trimmed)
                    .header("User-Agent", "IRQDownload/2.4")
                    .build()
                val resp = httpClient.newCall(req).execute()
                val bytes = if (resp.isSuccessful) resp.body?.bytes() else null
                resp.close()
                if (bytes == null || bytes.isEmpty()) {
                    return@withContext Result.failure(IllegalStateException("تعذر تحميل ملف التورنت (.torrent)."))
                }
                TorrentParser.parseTorrentBytes(trimmed, bytes)
                    ?: return@withContext Result.failure(IllegalArgumentException("ملف التورنت تالف أو غير صالح."))
            }

            // Query HTTP tracker(s) for peer availability if present
            val peerCount = queryHttpTrackersForPeerCount(torrentMeta)

            val formats = mutableListOf<MediaFormatOption>()

            // 1. Direct WebSeed HTTP streams (BEP-19) when available -> directly downloadable by DownloadEngine
            torrentMeta.webSeeds.forEachIndexed { idx, seedUrl ->
                val targetFile = torrentMeta.files.firstOrNull()
                val ext = targetFile?.path?.substringAfterLast(".", "")?.lowercase()
                    ?.takeIf { it in listOf("mp4", "mkv", "webm", "mp3", "m4a", "zip", "pdf", "apk") }
                    ?: "mp4"
                val mType = when (ext) {
                    "mp3", "m4a" -> MediaType.AUDIO
                    else -> MediaType.VIDEO
                }
                formats.add(
                    MediaFormatOption(
                        formatId = "torrent_webseed_$idx",
                        mediaType = mType,
                        label = "Torrent WebSeed (${ext.uppercase()}) • ${torrentMeta.name.take(30)}",
                        resolutionOrQuality = "Direct WebSeed",
                        containerFormat = ext,
                        estimatedSizeBytes = torrentMeta.totalBytes.coerceAtLeast(1_000_000L),
                        streamUrl = seedUrl,
                        hasAudio = true,
                        hasVideo = mType == MediaType.VIDEO
                    )
                )
            }

            // 2. If .torrent URL (not magnet) and no webseed, allow saving the .torrent file itself
            if (formats.isEmpty() && !torrentMeta.isMagnet) {
                formats.add(
                    MediaFormatOption(
                        formatId = "torrent_file",
                        mediaType = MediaType.VIDEO,
                        label = "ملف Torrent (${torrentMeta.files.size} ملفات • $peerCount أقران)",
                        resolutionOrQuality = "Torrent Meta",
                        containerFormat = "torrent",
                        estimatedSizeBytes = torrentMeta.totalBytes.coerceAtLeast(16_384L),
                        streamUrl = torrentMeta.sourceUri,
                        hasAudio = false,
                        hasVideo = false
                    )
                )
            }

            if (formats.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "تم تحليل التورنت (${torrentMeta.name} • Hash: ${torrentMeta.infoHashHex.take(10)}... • الأقران: $peerCount)، لكنه لا يحتوي على WebSeed HTTP للتحميل المباشر."
                    )
                )
            }

            Result.success(
                MediaMetadata(
                    url = rawUri,
                    title = torrentMeta.name,
                    author = "BitTorrent ($peerCount peers)",
                    durationSeconds = 0L,
                    thumbnailUrl = null,
                    formats = formats
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun queryHttpTrackersForPeerCount(meta: TorrentMetadata): Int {
        val httpTracker = meta.trackers.firstOrNull { it.startsWith("http", true) } ?: return 0
        if (meta.infoHashHex.length != 40) return 0
        return runCatching {
            val hashBytes = meta.infoHashHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val encodedHash = hashBytes.joinToString("") { "%${"%02x".format(it)}" }
            val sep = if (httpTracker.contains("?")) "&" else "?"
            val url = "${httpTracker}${sep}info_hash=$encodedHash&peer_id=-IQ0240-123456789012&port=6881&uploaded=0&downloaded=0&left=1000&compact=1"
            val req = Request.Builder().url(url).header("User-Agent", "IRQDownload/2.4").build()
            val resp = httpClient.newCall(req).execute()
            val body = if (resp.isSuccessful) resp.body?.bytes() else null
            resp.close()
            if (body != null && body.isNotEmpty()) {
                val str = String(body, StandardCharsets.ISO_8859_1)
                val peersIdx = str.indexOf("5:peers")
                if (peersIdx >= 0) {
                    val colon = str.indexOf(':', peersIdx + 7)
                    val len = str.substring(peersIdx + 7, colon).toIntOrNull() ?: 0
                    (len / 6).coerceAtLeast(0)
                } else 0
            } else 0
        }.getOrDefault(0)
    }
}
