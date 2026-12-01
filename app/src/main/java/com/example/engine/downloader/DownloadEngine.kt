package com.example.engine.downloader

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.data.dao.DownloadDao
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaDownload
import com.example.data.model.MediaType
import com.example.engine.extractor.MediaExtractor
import com.example.engine.extractor.SaveTubeYouTubeEngine
import com.example.engine.extractor.dailymotion.DailymotionMediaExtractionEngine
import com.example.engine.extractor.facebook.FacebookMediaExtractionEngine
import com.example.engine.extractor.okru.OdnoklassnikiMediaExtractionEngine
import com.example.util.FormatUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class DownloadEngine(
    private val context: Context,
    private val downloadDao: DownloadDao
) {
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val notificationHelper = DownloadNotificationHelper(context)

    private val httpClient = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(5, 30, TimeUnit.SECONDS))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .cookieJar(com.example.util.BrowserSessionManager.persistentCookieJar)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val safeDownloadDir: File by lazy {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "downloads")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        dir
    }

    fun startDownload(downloadId: Long) {
        if (activeJobs.containsKey(downloadId)) return

        val job = engineScope.launch {
            executeDownload(downloadId)
        }
        activeJobs[downloadId] = job
        DownloadForegroundService.start(context, activeJobs.size)
    }

    fun pauseDownload(downloadId: Long) {
        val job = activeJobs.remove(downloadId)
        job?.cancel()
        notificationHelper.cancelNotification(downloadId)
        engineScope.launch {
            val item = downloadDao.getDownloadByIdSync(downloadId) ?: return@launch
            if (item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.QUEUED) {
                downloadDao.update(
                    item.copy(
                        status = DownloadStatus.PAUSED,
                        downloadSpeed = "0 kB/s",
                        eta = "--:--"
                    )
                )
            }
        }
    }

    fun resumeDownload(downloadId: Long) {
        startDownload(downloadId)
    }

    fun cancelDownload(downloadId: Long) {
        val job = activeJobs.remove(downloadId)
        job?.cancel()
        notificationHelper.cancelNotification(downloadId)
        engineScope.launch {
            val item = downloadDao.getDownloadByIdSync(downloadId) ?: return@launch
            item.localFilePath?.let { path ->
                val f = File(path)
                if (f.exists()) f.delete()
                val partFile = File("$path.part")
                if (partFile.exists()) partFile.delete()
            }
            downloadDao.update(
                item.copy(
                    status = DownloadStatus.CANCELLED,
                    downloadSpeed = "0 kB/s",
                    eta = "--:--"
                )
            )
        }
    }

    fun retryDownload(downloadId: Long) {
        engineScope.launch {
            val item = downloadDao.getDownloadByIdSync(downloadId) ?: return@launch
            item.localFilePath?.let { path ->
                val part = File("$path.part")
                if (part.exists()) part.delete()
            }
            downloadDao.update(
                item.copy(
                    downloadedBytes = 0L,
                    progressPercent = 0,
                    status = DownloadStatus.QUEUED,
                    errorMessage = null,
                    downloadSpeed = "0 kB/s",
                    eta = "--:--"
                )
            )
            startDownload(downloadId)
        }
    }

    fun deleteDownload(item: MediaDownload, deleteLocalFile: Boolean = true) {
        val job = activeJobs.remove(item.id)
        job?.cancel()
        engineScope.launch {
            if (deleteLocalFile && item.localFilePath != null) {
                val f = File(item.localFilePath)
                if (f.exists()) f.delete()
                val part = File("${item.localFilePath}.part")
                if (part.exists()) part.delete()
            }
            downloadDao.deleteById(item.id)
        }
    }

    private suspend fun executeDownload(downloadId: Long): Unit = withContext(Dispatchers.IO) {
        var currentItem = downloadDao.getDownloadByIdSync(downloadId) ?: return@withContext
        if (currentItem.status == DownloadStatus.COMPLETED) return@withContext

        // Sanitize file name
        val safeTitle = currentItem.title
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .take(60)
            .trim()
            .ifBlank { "Media_${System.currentTimeMillis()}" }

        val finalFileName = "$safeTitle.${currentItem.containerFormat}"
        val targetFile = File(safeDownloadDir, finalFileName)
        val partFile = File(safeDownloadDir, "$finalFileName.part")

        var downloadedBytes = if (partFile.exists()) partFile.length() else 0L

        downloadDao.update(
            currentItem.copy(
                status = DownloadStatus.DOWNLOADING,
                localFilePath = targetFile.absolutePath,
                downloadedBytes = downloadedBytes,
                errorMessage = null
            )
        )

        try {
            // 1. Resolve YouTube streams via SaveTube v2 AES-CBC High-Speed Engine or fallback cloud resolver
            var activeDownloadUrl = currentItem.downloadUrl
            val isYouTubeItem = currentItem.sourceUrl.contains("youtube.com", ignoreCase = true) ||
                    currentItem.sourceUrl.contains("youtu.be", ignoreCase = true) ||
                    activeDownloadUrl.contains("savetube.vip/resolve", ignoreCase = true) ||
                    (activeDownloadUrl.contains("loader.to", ignoreCase = true) &&
                            (activeDownloadUrl.contains("youtube.com", ignoreCase = true) ||
                                    activeDownloadUrl.contains("youtu.be", ignoreCase = true)))

            if (isYouTubeItem && (activeDownloadUrl.contains("savetube.vip/resolve", ignoreCase = true) ||
                        activeDownloadUrl.contains("loader.to", ignoreCase = true))) {
                activeDownloadUrl = resolveYouTubeStreamJob(currentItem, targetFile.absolutePath)
                currentItem = currentItem.copy(downloadUrl = activeDownloadUrl)
                downloadDao.update(currentItem)
            } else if (activeDownloadUrl.contains("loader.to/ajax/download.php", ignoreCase = true)) {
                activeDownloadUrl = resolveCloudStreamJob(currentItem, downloadId, targetFile.absolutePath)
                currentItem = currentItem.copy(downloadUrl = activeDownloadUrl)
                downloadDao.update(currentItem)
            }

            // Proactive expiration check for Facebook & OK.ru CDN URLs
            if ((FacebookMediaExtractionEngine.isFbCdnUrlExpired(activeDownloadUrl) ||
                    OdnoklassnikiMediaExtractionEngine.isOkCdnUrlExpired(activeDownloadUrl)) &&
                currentItem.sourceUrl.startsWith("http", true)
            ) {
                FacebookMediaExtractionEngine.invalidateCache(currentItem.sourceUrl)
                OdnoklassnikiMediaExtractionEngine.invalidateCache(currentItem.sourceUrl)
                val freshMeta = MediaExtractor.extract(currentItem.sourceUrl).getOrNull()
                val refreshed = selectMatchingFormatUrl(freshMeta, currentItem)
                if (!refreshed.isNullOrBlank()) {
                    activeDownloadUrl = refreshed
                    currentItem = currentItem.copy(downloadUrl = activeDownloadUrl)
                    downloadDao.update(currentItem)
                }
            }

            // If this is an HLS playlist (.m3u8), download segments sequentially
            if (activeDownloadUrl.substringBefore("?").endsWith(".m3u8", ignoreCase = true) ||
                activeDownloadUrl.contains(".m3u8?", ignoreCase = true)
            ) {
                executeHlsDownload(
                    downloadId = downloadId,
                    currentItem = currentItem,
                    playlistUrl = activeDownloadUrl,
                    targetFile = targetFile,
                    safeTitle = safeTitle
                )
                return@withContext
            }

            // If this is a DASH muxed format (video||AUDIO_MUX||audio), download both tracks & mux locally
            if (activeDownloadUrl.contains(MediaMuxerHelper.MUX_SEPARATOR)) {
                val parts = activeDownloadUrl.split(MediaMuxerHelper.MUX_SEPARATOR, limit = 2)
                val videoUrl = parts[0]
                val audioUrl = parts.getOrNull(1).orEmpty()
                if (audioUrl.isNotBlank()) {
                    executeMuxedDashDownload(
                        downloadId = downloadId,
                        currentItem = currentItem,
                        videoUrl = videoUrl,
                        audioUrl = audioUrl,
                        targetFile = targetFile,
                        safeTitle = safeTitle
                    )
                    return@withContext
                }
            }

            val browserUserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
            fun buildStreamRequest(urlToFetch: String, rangeStart: Long): Request {
                val reqBuilder = Request.Builder()
                    .url(urlToFetch)
                    .header("User-Agent", browserUserAgent)
                    .header("Accept", "*/*")
                    .header("Accept-Encoding", "identity")
                    .header("Connection", "keep-alive")

                val reqHost = runCatching { URI(urlToFetch).host?.lowercase() }.getOrNull() ?: ""
                val sourceHost = runCatching { URI(currentItem.sourceUrl).host?.lowercase() }.getOrNull() ?: ""

                if (reqHost.contains("savetube.vip") || reqHost.contains("savetube.me")) {
                    reqBuilder.header("Origin", "https://yt-mp4.net")
                    reqBuilder.header("Referer", "https://yt-mp4.net/")
                } else if (reqHost.contains("youtube.com") || reqHost.contains("googlevideo.com")) {
                    reqBuilder.header("Origin", "https://www.youtube.com")
                    reqBuilder.header("Referer", "https://www.youtube.com/")
                } else if (reqHost.contains("okcdn.ru") || reqHost.contains("mycdn.me") || reqHost.contains("ok.ru")) {
                    reqBuilder.header("Referer", "https://ok.ru/")
                    reqBuilder.header("Origin", "https://ok.ru")
                } else if (reqHost.contains("fbcdn.net") || reqHost.contains("facebook.com")) {
                    reqBuilder.header("Referer", "https://www.facebook.com/")
                } else if (currentItem.sourceUrl.startsWith("http", ignoreCase = true)) {
                    reqBuilder.header("Referer", currentItem.sourceUrl)
                }

                if (rangeStart > 0) {
                    reqBuilder.header("Range", "bytes=$rangeStart-")
                }

                // Media CDNs (like fbcdn.net, okcdn.ru, mycdn.me, googlevideo.com, etc.) use signed URLs with tokens in the query string.
                // Sending foreign/login session cookies to these CDNs triggers HTTP 403 Forbidden or 400 Bad Request!
                val isStaticMediaCdn = reqHost.contains("fbcdn.net") ||
                        reqHost.contains("okcdn.ru") ||
                        reqHost.contains("mycdn.me") ||
                        reqHost.contains("googlevideo.com") ||
                        reqHost.contains("twimg.com") ||
                        reqHost.contains("tiktokcdn.com") ||
                        reqHost.contains("pinimg.com") ||
                        reqHost.contains("savetube.vip")

                if (!isStaticMediaCdn) {
                    val directCookie = com.example.util.BrowserSessionManager.getCookieHeaderForUrl(urlToFetch)
                    if (directCookie != null) {
                        reqBuilder.header("Cookie", directCookie)
                    } else if (reqHost.isNotBlank() && sourceHost.isNotBlank() &&
                        (reqHost == sourceHost || reqHost.endsWith(".$sourceHost") || sourceHost.endsWith(".$reqHost"))
                    ) {
                        com.example.util.BrowserSessionManager.getCookieHeaderForUrl(currentItem.sourceUrl)?.let { cookie ->
                            reqBuilder.header("Cookie", cookie)
                        }
                    }
                }
                return reqBuilder.build()
            }

            // Adaptive Retry + Byte-Range Resume loop (handles `Software caused connection abort`, Timeout, Reset)
            val maxRetries = 4
            var attempt = 0
            while (true) {
                attempt++
                downloadedBytes = if (partFile.exists()) partFile.length() else 0L
                try {
                    var response = httpClient.newCall(buildStreamRequest(activeDownloadUrl, downloadedBytes)).execute()

                    if (response.code == 416) {
                        response.close()
                        partFile.delete()
                        downloadedBytes = 0L
                        response = httpClient.newCall(buildStreamRequest(activeDownloadUrl, 0L)).execute()
                    }

                    if (!response.isSuccessful && response.code != 206) {
                        response.close()
                        var refreshedUrl: String? = null
                        if (isYouTubeItem) {
                            refreshedUrl = SaveTubeYouTubeEngine.resolveYouTubeStreamForDownload(
                                streamUrl = "",
                                sourceUrl = currentItem.sourceUrl.ifBlank { activeDownloadUrl },
                                isAudio = currentItem.mediaType == MediaType.AUDIO,
                                preferredQuality = currentItem.quality
                            )
                        } else if (currentItem.sourceUrl.startsWith("http", true)) {
                            FacebookMediaExtractionEngine.invalidateCache(currentItem.sourceUrl)
                            OdnoklassnikiMediaExtractionEngine.invalidateCache(currentItem.sourceUrl)
                            DailymotionMediaExtractionEngine.invalidateCache(currentItem.sourceUrl)
                            val freshMeta = MediaExtractor.extract(currentItem.sourceUrl).getOrNull()
                            refreshedUrl = selectMatchingFormatUrl(freshMeta, currentItem)
                        }

                        if (!refreshedUrl.isNullOrBlank() && refreshedUrl != activeDownloadUrl) {
                            activeDownloadUrl = refreshedUrl
                            currentItem = currentItem.copy(downloadUrl = activeDownloadUrl)
                            downloadDao.update(currentItem)
                            response = httpClient.newCall(buildStreamRequest(activeDownloadUrl, downloadedBytes)).execute()
                        }
                    }

                    if (!response.isSuccessful && response.code != 206) {
                        val code = response.code
                        val msg = response.message
                        response.close()
                        throw IllegalStateException("Server returned HTTP $code: $msg")
                    }

                    val contentType = response.header("Content-Type")?.lowercase() ?: ""
                    if (contentType.contains("text/html") && currentItem.containerFormat != "html") {
                        response.close()
                        if (currentItem.sourceUrl.startsWith("http", true)) {
                            FacebookMediaExtractionEngine.invalidateCache(currentItem.sourceUrl)
                            OdnoklassnikiMediaExtractionEngine.invalidateCache(currentItem.sourceUrl)
                            DailymotionMediaExtractionEngine.invalidateCache(currentItem.sourceUrl)
                            val freshMeta = MediaExtractor.extract(currentItem.sourceUrl).getOrNull()
                            val refreshed = selectMatchingFormatUrl(freshMeta, currentItem)
                            if (!refreshed.isNullOrBlank() && refreshed != activeDownloadUrl) {
                                activeDownloadUrl = refreshed
                                currentItem = currentItem.copy(downloadUrl = activeDownloadUrl)
                                downloadDao.update(currentItem)
                                response = httpClient.newCall(buildStreamRequest(activeDownloadUrl, 0L)).execute()
                            }
                        }
                        val retryContentType = response.header("Content-Type")?.lowercase() ?: ""
                        if ((!response.isSuccessful && response.code != 206) || retryContentType.contains("text/html")) {
                            response.close()
                            throw IllegalStateException("Stream link expired or returned HTML webpage.")
                        }
                    }

                    val body = response.body ?: throw IllegalStateException("Empty response body from stream")
                    val contentLength = body.contentLength()
                    val totalBytes = if (contentLength > 0) {
                        if (response.code == 206) downloadedBytes + contentLength else contentLength
                    } else {
                        currentItem.totalBytes.coerceAtLeast(downloadedBytes + 1_000_000L)
                    }

                    val inputStream: InputStream = body.byteStream()
                    val outputStream = if (downloadedBytes > 0 && response.code == 206) {
                        FileOutputStream(partFile, true)
                    } else {
                        downloadedBytes = 0L
                        FileOutputStream(partFile, false)
                    }

                    val buffer = ByteArray(32 * 1024)
                    var bytesRead: Int
                    var lastUpdateTime = System.currentTimeMillis()
                    var bytesSinceLastUpdate = 0L

                    outputStream.use { out ->
                        inputStream.use { inp ->
                            while (inp.read(buffer).also { bytesRead = it } != -1) {
                                if (!isActive) throw CancellationException("Download cancelled/paused")
                                out.write(buffer, 0, bytesRead)
                                downloadedBytes += bytesRead
                                bytesSinceLastUpdate += bytesRead

                                val now = System.currentTimeMillis()
                                val elapsed = now - lastUpdateTime

                                if (elapsed >= 350) {
                                    val speedBytesPerSec = if (elapsed > 0) (bytesSinceLastUpdate * 1000) / elapsed else 0L
                                    val speedStr = FormatUtils.formatSpeed(speedBytesPerSec)
                                    val remainingBytes = (totalBytes - downloadedBytes).coerceAtLeast(0L)
                                    val etaStr = FormatUtils.formatEta(remainingBytes, speedBytesPerSec)
                                    val progress = if (totalBytes > 0) {
                                        ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 99)
                                    } else 0

                                    downloadDao.update(
                                        currentItem.copy(
                                            downloadedBytes = downloadedBytes,
                                            totalBytes = totalBytes,
                                            progressPercent = progress,
                                            status = DownloadStatus.DOWNLOADING,
                                            downloadSpeed = speedStr,
                                            eta = etaStr,
                                            localFilePath = targetFile.absolutePath
                                        )
                                    )

                                    notificationHelper.showProgressNotification(
                                        downloadId = downloadId,
                                        title = currentItem.title,
                                        progress = progress,
                                        speed = speedStr,
                                        eta = etaStr
                                    )

                                    lastUpdateTime = now
                                    bytesSinceLastUpdate = 0L
                                }
                            }
                            out.flush()
                        }
                    }
                    break // Completed stream successfully
                } catch (ce: CancellationException) {
                    throw ce
                } catch (ioe: IOException) {
                    if (attempt >= maxRetries) throw ioe
                    downloadDao.update(
                        currentItem.copy(
                            downloadedBytes = if (partFile.exists()) partFile.length() else downloadedBytes,
                            status = DownloadStatus.DOWNLOADING,
                            downloadSpeed = "Reconnecting ($attempt/$maxRetries)...",
                            eta = "--:--"
                        )
                    )
                    delay(1000L * attempt)
                }
            }

            // Successfully finished streaming: rename .part to target file
            if (partFile.exists()) {
                if (targetFile.exists()) targetFile.delete()
                partFile.renameTo(targetFile)
            }

            // Verify file integrity & playability before marking COMPLETED (skip for .torrent metadata files)
            if (!currentItem.containerFormat.equals("torrent", true) &&
                !MediaMuxerHelper.verifyMediaFilePlayable(
                    file = targetFile,
                    isAudio = currentItem.mediaType == MediaType.AUDIO,
                    isImage = currentItem.mediaType == MediaType.IMAGE
                )
            ) {
                targetFile.delete()
                throw IllegalStateException("Downloaded media file is corrupted or unplayable.")
            }

            // Export to public MediaStore so other apps & Gallery can see it immediately
            val mediaStoreUri = publishToMediaStore(targetFile, safeTitle, currentItem.containerFormat)

            // Update record as COMPLETED
            downloadDao.update(
                currentItem.copy(
                    downloadedBytes = targetFile.length(),
                    totalBytes = targetFile.length(),
                    progressPercent = 100,
                    status = DownloadStatus.COMPLETED,
                    downloadSpeed = "0 kB/s",
                    eta = "00:00",
                    localFilePath = targetFile.absolutePath,
                    mediaStoreUri = mediaStoreUri?.toString(),
                    completedAt = System.currentTimeMillis()
                )
            )

            // Notify user with sound and direct Open/Share actions
            notificationHelper.showCompletedNotification(
                downloadId = downloadId,
                title = safeTitle,
                file = targetFile,
                mediaTypeIsAudio = currentItem.mediaType == com.example.data.model.MediaType.AUDIO,
                mediaTypeIsImage = currentItem.mediaType == com.example.data.model.MediaType.IMAGE
            )

        } catch (e: CancellationException) {
            // Task paused or cancelled cleanly
            notificationHelper.cancelNotification(downloadId)
        } catch (e: Exception) {
            val errorMsg = e.localizedMessage ?: "Network or stream connection error"
            downloadDao.update(
                currentItem.copy(
                    status = DownloadStatus.FAILED,
                    errorMessage = errorMsg,
                    downloadSpeed = "0 kB/s",
                    eta = "--:--"
                )
            )
            notificationHelper.showFailedNotification(
                downloadId = downloadId,
                title = currentItem.title,
                reason = errorMsg
            )
        } finally {
            activeJobs.remove(downloadId)
            if (activeJobs.isEmpty()) {
                DownloadForegroundService.stop(context)
            }
        }
    }

    private suspend fun resolveYouTubeStreamJob(
        item: MediaDownload,
        localTargetPath: String
    ): String {
        downloadDao.update(
            item.copy(
                progressPercent = 8,
                status = DownloadStatus.DOWNLOADING,
                downloadSpeed = "Preparing HD...",
                eta = "00:02",
                localFilePath = localTargetPath
            )
        )

        val resolved = SaveTubeYouTubeEngine.resolveYouTubeStreamForDownload(
            streamUrl = item.downloadUrl,
            sourceUrl = item.sourceUrl,
            isAudio = item.mediaType == MediaType.AUDIO,
            preferredQuality = item.quality
        )

        if (!resolved.isNullOrBlank()) {
            return resolved
        }

        throw IllegalStateException("تعذر استخراج رابط التحميل المباشر من يوتيوب، يرجى المحاولة مرة أخرى")
    }

    private suspend fun resolveCloudStreamJob(
        item: MediaDownload,
        downloadId: Long,
        localTargetPath: String
    ): String {
        // 1. First try SaveTubeYouTubeEngine if the URL is a YouTube link
        val maybeYt = SaveTubeYouTubeEngine.resolveYouTubeStreamForDownload(
            streamUrl = item.downloadUrl,
            sourceUrl = item.sourceUrl,
            isAudio = item.mediaType == MediaType.AUDIO,
            preferredQuality = item.quality
        )
        if (!maybeYt.isNullOrBlank()) {
            return maybeYt
        }

        // 2. Try direct MediaExtractor resolution for Facebook, OK.ru, Instagram, etc.
        if (item.sourceUrl.startsWith("http", true)) {
            val freshMeta = com.example.engine.extractor.MediaExtractor.extract(item.sourceUrl).getOrNull()
            val directFmt = freshMeta?.formats?.firstOrNull { !it.streamUrl.contains("loader.to", true) }
            if (directFmt != null && directFmt.streamUrl.startsWith("http", true)) {
                return directFmt.streamUrl
            }
        }

        val ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        val initReq = Request.Builder()
            .url(item.downloadUrl)
            .header("User-Agent", ua)
            .header("Referer", "https://en.loader.to/")
            .header("Origin", "https://en.loader.to")
            .header("Accept", "application/json")
            .build()

        val initResp = httpClient.newCall(initReq).execute()
        val initBody = initResp.body?.string() ?: ""
        initResp.close()

        if (!initResp.isSuccessful || !initBody.startsWith("{")) {
            throw IllegalStateException("Failed to initialize cloud stream job (HTTP ${initResp.code})")
        }

        val initJson = org.json.JSONObject(initBody)
        val jobId = initJson.optString("id")
        val progressUrl = initJson.optString("progress_url").ifBlank {
            if (jobId.isNotBlank()) "https://lto2.affadaffa.com/api/progress?id=$jobId" else ""
        }

        if (progressUrl.isBlank()) {
            throw IllegalStateException("Cloud stream server did not return a valid job ID")
        }

        // Poll progress_url until download_url is ready (typically 2-5 seconds)
        for (attempt in 1..25) {
            kotlinx.coroutines.delay(1200L)

            val pollProgress = (attempt * 2).coerceIn(2, 18)
            downloadDao.update(
                item.copy(
                    progressPercent = pollProgress,
                    status = DownloadStatus.DOWNLOADING,
                    downloadSpeed = "Preparing...",
                    eta = "00:0${(6 - (attempt / 2)).coerceAtLeast(1)}",
                    localFilePath = localTargetPath
                )
            )

            val pollReq = Request.Builder()
                .url(progressUrl)
                .header("User-Agent", ua)
                .header("Accept", "application/json")
                .build()

            val pollResp = httpClient.newCall(pollReq).execute()
            val pollBody = pollResp.body?.string() ?: ""
            pollResp.close()

            if (pollResp.isSuccessful && pollBody.startsWith("{")) {
                val pollJson = org.json.JSONObject(pollBody)
                val dlUrl = pollJson.optString("download_url")
                val text = pollJson.optString("text")

                if (dlUrl.startsWith("http", ignoreCase = true)) {
                    return dlUrl
                }

                // Check alternative_download_urls if provided
                val altUrls = pollJson.optJSONArray("alternative_download_urls")
                if (altUrls != null && altUrls.length() > 0 && pollJson.optInt("progress", 0) >= 1000) {
                    val firstAlt = altUrls.getJSONObject(0).optString("url")
                    if (firstAlt.startsWith("http", ignoreCase = true)) {
                        return firstAlt
                    }
                }

                if (text.equals("Failed", ignoreCase = true) || pollJson.optString("message").contains("failed", ignoreCase = true)) {
                    throw IllegalStateException("Cloud stream conversion failed for this format. Try another quality or use the built-in Browser.")
                }
            }
        }

        throw IllegalStateException("Timed out waiting for cloud stream preparation")
    }

    private fun selectMatchingFormatUrl(
        freshMeta: com.example.data.model.MediaMetadata?,
        item: MediaDownload
    ): String? {
        if (freshMeta == null) return null
        val digits = Regex("(\\d{3,4})").find(item.quality)?.groupValues?.get(1) ?: "720"
        val chosen = if (item.mediaType == MediaType.AUDIO) {
            freshMeta.formats.firstOrNull { it.mediaType == MediaType.AUDIO }
                ?: freshMeta.formats.firstOrNull()
        } else {
            freshMeta.formats.filter { it.mediaType == MediaType.VIDEO }.firstOrNull {
                it.resolutionOrQuality.contains(digits, true) || it.label.contains(digits, true)
            } ?: freshMeta.formats.firstOrNull { it.mediaType == MediaType.VIDEO }
        } ?: return null
        return if (!chosen.audioStreamUrl.isNullOrBlank()) {
            "${chosen.streamUrl}${MediaMuxerHelper.MUX_SEPARATOR}${chosen.audioStreamUrl}"
        } else {
            chosen.streamUrl
        }
    }

    private suspend fun executeMuxedDashDownload(
        downloadId: Long,
        currentItem: MediaDownload,
        videoUrl: String,
        audioUrl: String,
        targetFile: File,
        safeTitle: String
    ) {
        val tempVideo = File(safeDownloadDir, "${safeTitle}_v_${downloadId}.mp4")
        val tempAudio = File(safeDownloadDir, "${safeTitle}_a_${downloadId}.m4a")
        try {
            downloadSingleTrackToFile(videoUrl, tempVideo, currentItem.sourceUrl) { pct ->
                val scaled = (pct * 0.70).toInt().coerceIn(1, 70)
                downloadDao.update(
                    currentItem.copy(
                        progressPercent = scaled,
                        status = DownloadStatus.DOWNLOADING,
                        downloadSpeed = "DASH Video...",
                        eta = "00:05",
                        localFilePath = targetFile.absolutePath
                    )
                )
                notificationHelper.showProgressNotification(downloadId, currentItem.title, scaled, "DASH Video", "00:05")
            }
            downloadSingleTrackToFile(audioUrl, tempAudio, currentItem.sourceUrl) { pct ->
                val scaled = 70 + (pct * 0.25).toInt().coerceIn(1, 25)
                downloadDao.update(
                    currentItem.copy(
                        progressPercent = scaled,
                        status = DownloadStatus.DOWNLOADING,
                        downloadSpeed = "DASH Audio...",
                        eta = "00:02",
                        localFilePath = targetFile.absolutePath
                    )
                )
                notificationHelper.showProgressNotification(downloadId, currentItem.title, scaled, "DASH Audio", "00:02")
            }

            downloadDao.update(
                currentItem.copy(
                    progressPercent = 96,
                    status = DownloadStatus.DOWNLOADING,
                    downloadSpeed = "Muxing...",
                    eta = "00:01"
                )
            )

            val muxed = MediaMuxerHelper.muxVideoAndAudio(tempVideo, tempAudio, targetFile)
            if (!muxed) {
                throw IllegalStateException("Failed to mux DASH video and audio tracks.")
            }
            if (!MediaMuxerHelper.verifyMediaFilePlayable(targetFile, false)) {
                targetFile.delete()
                throw IllegalStateException("Muxed video file failed playability verification.")
            }

            val mediaStoreUri = publishToMediaStore(targetFile, safeTitle, currentItem.containerFormat)
            downloadDao.update(
                currentItem.copy(
                    downloadedBytes = targetFile.length(),
                    totalBytes = targetFile.length(),
                    progressPercent = 100,
                    status = DownloadStatus.COMPLETED,
                    downloadSpeed = "0 kB/s",
                    eta = "00:00",
                    localFilePath = targetFile.absolutePath,
                    mediaStoreUri = mediaStoreUri?.toString(),
                    completedAt = System.currentTimeMillis()
                )
            )
            notificationHelper.showCompletedNotification(
                downloadId = downloadId,
                title = safeTitle,
                file = targetFile,
                mediaTypeIsAudio = false
            )
        } finally {
            if (tempVideo.exists()) tempVideo.delete()
            if (tempAudio.exists()) tempAudio.delete()
            activeJobs.remove(downloadId)
        }
    }

    private suspend fun downloadSingleTrackToFile(
        urlToFetch: String,
        destFile: File,
        sourceUrl: String,
        onProgress: suspend (Int) -> Unit
    ) {
        val req = Request.Builder()
            .url(urlToFetch)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
            .header("Referer", if (sourceUrl.contains("facebook.com", true)) "https://www.facebook.com/" else sourceUrl)
            .header("Accept", "*/*")
            .build()
        val resp = httpClient.newCall(req).execute()
        if (!resp.isSuccessful) {
            val code = resp.code
            resp.close()
            throw IllegalStateException("DASH track HTTP $code")
        }
        val body = resp.body ?: throw IllegalStateException("Empty DASH track body")
        val total = body.contentLength().coerceAtLeast(1L)
        var written = 0L
        var lastPct = -1
        FileOutputStream(destFile, false).use { out ->
            body.byteStream().use { inp ->
                val buf = ByteArray(32 * 1024)
                var read: Int
                while (inp.read(buf).also { read = it } != -1) {
                    out.write(buf, 0, read)
                    written += read
                    val pct = ((written * 100) / total).toInt().coerceIn(0, 100)
                    if (pct >= lastPct + 10) {
                        lastPct = pct
                        onProgress(pct)
                    }
                }
            }
        }
        resp.close()
    }

    private suspend fun executeHlsDownload(
        downloadId: Long,
        currentItem: MediaDownload,
        playlistUrl: String,
        targetFile: File,
        safeTitle: String
    ) {
        val partFile = File("${targetFile.absolutePath}.hls.part")
        try {
            val playlistReq = Request.Builder()
                .url(playlistUrl)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
                .header("Referer", if (currentItem.sourceUrl.contains("ok.ru", true)) "https://ok.ru/" else currentItem.sourceUrl)
                .build()
            val playlistResp = httpClient.newCall(playlistReq).execute()
            val playlistBody = if (playlistResp.isSuccessful) playlistResp.body?.string().orEmpty() else ""
            playlistResp.close()
            if (playlistBody.isBlank()) {
                throw IllegalStateException("Empty HLS playlist")
            }

            // If master playlist, pick best variant matching quality (skipping I-FRAME-STREAM-INF)
            var mediaPlaylistUrl = playlistUrl
            var mediaPlaylistBody = playlistBody
            if (playlistBody.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
                val lines = playlistBody.lines()
                var bestVariantUrl: String? = null
                var bestBandwidth = -1L
                val desiredHeight = Regex("""(\d{3,4})""").find(currentItem.quality)?.groupValues?.get(1)?.toIntOrNull()
                for (i in lines.indices) {
                    val line = lines[i].trim()
                    if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                        val nextUrl = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.trim()
                            ?: continue
                        val bw = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                        val h = Regex("""RESOLUTION=\d+x(\d+)""").find(line)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                        if (desiredHeight != null && h == desiredHeight) {
                            bestVariantUrl = nextUrl
                            break
                        }
                        if (bw > bestBandwidth) {
                            bestBandwidth = bw
                            bestVariantUrl = nextUrl
                        }
                    }
                }
                if (!bestVariantUrl.isNullOrBlank()) {
                    mediaPlaylistUrl = resolveHlsUrl(playlistUrl, bestVariantUrl)
                    val varReq = playlistReq.newBuilder().url(mediaPlaylistUrl).build()
                    val varResp = httpClient.newCall(varReq).execute()
                    mediaPlaylistBody = if (varResp.isSuccessful) varResp.body?.string().orEmpty() else ""
                    varResp.close()
                }
            }

            val basePrefix = mediaPlaylistUrl
            val segments = mutableListOf<String>()
            // Prepend fMP4 init segment (#EXT-X-MAP:URI="...") if present
            Regex("""#EXT-X-MAP:URI=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(mediaPlaylistBody)?.groupValues?.getOrNull(1)?.let { initUri ->
                    segments.add(resolveHlsUrl(basePrefix, initUri))
                }
            mediaPlaylistBody.lines()
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .forEach { segments.add(resolveHlsUrl(basePrefix, it)) }

            if (segments.isEmpty()) {
                throw IllegalStateException("No media segments found in HLS playlist")
            }

            var totalBytes = 0L
            FileOutputStream(partFile, false).use { out ->
                segments.forEachIndexed { index, segUrl ->
                    var segSuccess = false
                    var lastSegError: Throwable? = null
                    for (segAttempt in 1..4) {
                        if (!kotlinx.coroutines.currentCoroutineContext().isActive) {
                            throw CancellationException("HLS download cancelled")
                        }
                        try {
                            val segReq = playlistReq.newBuilder().url(segUrl).build()
                            val segResp = httpClient.newCall(segReq).execute()
                            if (!segResp.isSuccessful) {
                                val code = segResp.code
                                segResp.close()
                                throw IOException("HLS segment HTTP $code")
                            }
                            segResp.body?.byteStream()?.use { inp ->
                                val buf = ByteArray(32 * 1024)
                                var r: Int
                                while (inp.read(buf).also { r = it } != -1) {
                                    out.write(buf, 0, r)
                                    totalBytes += r
                                }
                            }
                            segResp.close()
                            segSuccess = true
                            break
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            lastSegError = t
                            if (segAttempt < 4) {
                                delay(800L * segAttempt)
                            }
                        }
                    }
                    if (!segSuccess) {
                        throw (lastSegError ?: IOException("Failed to download HLS segment $index"))
                    }

                    val pct = (((index + 1) * 100) / segments.size).coerceIn(1, 99)
                    downloadDao.update(
                        currentItem.copy(
                            downloadedBytes = totalBytes,
                            totalBytes = totalBytes,
                            progressPercent = pct,
                            status = DownloadStatus.DOWNLOADING,
                            downloadSpeed = "HLS ${index + 1}/${segments.size}",
                            eta = "--:--",
                            localFilePath = targetFile.absolutePath
                        )
                    )
                    notificationHelper.showProgressNotification(downloadId, currentItem.title, pct, "HLS", "--:--")
                }
            }

            if (targetFile.exists()) targetFile.delete()
            partFile.renameTo(targetFile)

            if (!MediaMuxerHelper.verifyMediaFilePlayable(targetFile, currentItem.mediaType == MediaType.AUDIO)) {
                targetFile.delete()
                throw IllegalStateException("Downloaded HLS file failed integrity check.")
            }

            val mediaStoreUri = publishToMediaStore(targetFile, safeTitle, currentItem.containerFormat)
            downloadDao.update(
                currentItem.copy(
                    downloadedBytes = targetFile.length(),
                    totalBytes = targetFile.length(),
                    progressPercent = 100,
                    status = DownloadStatus.COMPLETED,
                    downloadSpeed = "0 kB/s",
                    eta = "00:00",
                    localFilePath = targetFile.absolutePath,
                    mediaStoreUri = mediaStoreUri?.toString(),
                    completedAt = System.currentTimeMillis()
                )
            )
            notificationHelper.showCompletedNotification(
                downloadId = downloadId,
                title = safeTitle,
                file = targetFile,
                mediaTypeIsAudio = currentItem.mediaType == MediaType.AUDIO
            )
        } finally {
            if (partFile.exists()) partFile.delete()
            activeJobs.remove(downloadId)
            if (activeJobs.isEmpty()) {
                DownloadForegroundService.stop(context)
            }
        }
    }

    private fun resolveHlsUrl(baseUrl: String, relativeOrAbsolute: String): String {
        return when {
            relativeOrAbsolute.startsWith("http", true) -> relativeOrAbsolute
            relativeOrAbsolute.startsWith("/") -> {
                val origin = Regex("""^(https?://[^/]+)""").find(baseUrl)?.groupValues?.getOrNull(1) ?: ""
                "$origin$relativeOrAbsolute"
            }
            else -> "${baseUrl.substringBeforeLast("/")}/$relativeOrAbsolute"
        }
    }

    private fun publishToMediaStore(sourceFile: File, title: String, ext: String): Uri? {
        return try {
            val isAudio = ext.equals("mp3", true) || ext.equals("m4a", true) || ext.equals("wav", true)
            val isImage = ext.equals("jpg", true) || ext.equals("jpeg", true) || ext.equals("png", true) || ext.equals("webp", true)
            val mimeType = when {
                isImage -> if (ext.equals("png", true)) "image/png" else if (ext.equals("webp", true)) "image/webp" else "image/jpeg"
                isAudio -> "audio/$ext"
                else -> "video/$ext"
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collection = when {
                    isImage -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    isAudio -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    else -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }

                val relPath = when {
                    isImage -> "Pictures/IRQ Download"
                    isAudio -> "Music/MediaFlowPro"
                    else -> "Movies/MediaFlowPro"
                }

                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, sourceFile.name)
                    put(MediaStore.MediaColumns.TITLE, title)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }

                val uri = context.contentResolver.insert(collection, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        FileInputStream(sourceFile).use { inp ->
                            inp.copyTo(out)
                        }
                    }
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                    return uri
                }
            } else {
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(sourceFile.absolutePath),
                    arrayOf(mimeType),
                    null
                )
            }
            null
        } catch (e: Exception) {
            null
        }
    }
}
