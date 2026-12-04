package com.example.engine.downloader

import android.content.Context
import com.example.data.model.MediaDownload
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.extractor.multi.YtDlpFallbackEngine
import com.example.util.BrowserSessionManager
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object YtDlpDownloadEngine {
    data class Progress(val percent: Int, val etaSeconds: Long, val statusLine: String)
    data class FormatSelection(val selector: String, val videoFormatId: String?, val audioFormatId: String?)

    class FormatUnavailableException(message: String) : IllegalStateException(message)

    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "irq-ytdlp-download").apply { isDaemon = true }
    }

    fun selectFormats(item: MediaDownload, metadata: MediaMetadata): FormatSelection {
        val validId = item.selectedFormatId.takeIf { it.matches(Regex("[A-Za-z0-9._-]+")) }
        return when (item.mediaType) {
            MediaType.AUDIO -> {
                val audioFormats = metadata.formats.filter { it.mediaType == MediaType.AUDIO && it.hasAudio }
                val selected = audioFormats.firstOrNull { it.formatId == validId }
                    ?: audioFormats.firstOrNull {
                        it.containerFormat.equals(item.containerFormat, true)
                    }
                    ?: audioFormats.firstOrNull()
                    ?: throw FormatUnavailableException("No downloadable audio format is available.")
                FormatSelection(selected.formatId, null, selected.formatId)
            }
            MediaType.VIDEO -> {
                val height = Regex("""(\d{3,4})""").find(item.quality)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val videoFormats = metadata.formats.filter {
                    it.mediaType == MediaType.VIDEO && it.hasVideo && !it.isCoverOnly
                }
                val exactHeight = if (height == null) videoFormats else videoFormats.filter { it.height == height }
                val exactContainer = exactHeight.filter {
                    it.containerFormat.equals(item.containerFormat, true)
                }
                val compatible = if (item.containerFormat.equals("mp4", true)) {
                    exactContainer
                } else {
                    exactContainer.ifEmpty { exactHeight }
                }
                val selectedVideo = compatible.firstOrNull { it.formatId == validId }
                    ?: compatible.firstOrNull {
                        item.containerFormat.equals("mp4", true) &&
                            it.videoCodec?.startsWith("avc1", true) == true
                    }
                    ?: compatible.firstOrNull()
                if (selectedVideo == null) {
                    val available = videoFormats.mapNotNull { it.height.takeIf { h -> h > 0 } }
                        .distinct().sortedDescending().joinToString(", ") { "${it}p" }
                    val availableContainers = exactHeight.map { it.containerFormat }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .joinToString(", ")
                    throw FormatUnavailableException(
                        "Requested ${height?.let { "${it}p " }.orEmpty()}${item.containerFormat} format is unavailable. " +
                            "Available video qualities: ${available.ifBlank { "none" }}. " +
                            "Available containers at the requested quality: ${availableContainers.ifBlank { "none" }}."
                    )
                }
                if (selectedVideo.hasAudio) {
                    FormatSelection(selectedVideo.formatId, selectedVideo.formatId, null)
                } else {
                    val audioFormats = metadata.formats.filter {
                        it.mediaType == MediaType.AUDIO && it.hasAudio &&
                            (!item.containerFormat.equals("mp4", true) ||
                                it.containerFormat.equals("m4a", true) ||
                                it.containerFormat.equals("mp4", true))
                    }
                    val selectedAudio = audioFormats.firstOrNull {
                        it.containerFormat.equals("m4a", true) || it.containerFormat.equals("mp4", true)
                    } ?: audioFormats.firstOrNull()
                    if (selectedAudio == null) {
                        throw FormatUnavailableException(
                            "No audio format compatible with ${item.containerFormat} is available."
                        )
                    }
                    FormatSelection(
                        selector = "${selectedVideo.formatId}+${selectedAudio.formatId}",
                        videoFormatId = selectedVideo.formatId,
                        audioFormatId = selectedAudio.formatId
                    )
                }
            }
            MediaType.IMAGE -> throw IllegalArgumentException("yt-dlp download engine does not accept image media.")
        }
    }

    fun partialBytes(directory: File, downloadId: Long): Long {
        return directory.listFiles()
            .orEmpty()
            .filter { it.name.startsWith(".irq-ytdlp-$downloadId.") && it.isFile }
            .sumOf(File::length)
    }

    fun deletePartialOutput(directory: File, downloadId: Long) {
        directory.listFiles()
            .orEmpty()
            .filter { it.name.startsWith(".irq-ytdlp-$downloadId.") && it.isFile }
            .forEach { file ->
                if (!file.delete()) throw IllegalStateException("Unable to remove a cancelled yt-dlp partial file.")
            }
    }

    suspend fun download(
        context: Context,
        item: MediaDownload,
        outputFile: File,
        processId: String,
        onProgress: suspend (Progress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        require(item.sourceUrl.startsWith("https://", true) || item.sourceUrl.startsWith("http://", true)) {
            "INVALID_MEDIA_URL"
        }
        if (!YtDlpFallbackEngine.isRuntimeInitialized) {
            throw IllegalStateException("yt-dlp runtime is not initialized (${YtDlpFallbackEngine.getStatusSummary()}).")
        }
        val sourceUrl = YtDlpFallbackEngine.canonicalYouTubeWatchUrl(item.sourceUrl)
        val quickJs = File(context.applicationInfo.nativeLibraryDir, "libqjs.so")
        val requiresFfmpeg = item.mediaType == MediaType.AUDIO ||
            item.downloadUrl.contains(MediaMuxerHelper.MUX_SEPARATOR) ||
            item.containerFormat.equals("mp4", true)
        if (requiresFfmpeg && !YtDlpFallbackEngine.isFfmpegAvailable()) {
            throw IllegalStateException("FFmpeg is required for the selected format but is unavailable.")
        }

        val outputDirectory = outputFile.parentFile
            ?: throw IllegalStateException("Download output directory is missing.")
        if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
            throw IllegalStateException("Unable to create download output directory.")
        }
        val outputTemplate = File(outputDirectory, ".irq-ytdlp-${item.id}.%(ext)s").absolutePath
        val cookieFile = YtDlpFallbackEngine.writeTempNetscapeCookieFile(
            cacheDir = context.cacheDir,
            domain = ".youtube.com",
            cookies = BrowserSessionManager.getCookieMapForDomain(item.sourceUrl)
        )
        try {
            val metadataRequest = YoutubeDLRequest(sourceUrl).apply {
                addOption("--dump-single-json")
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("--remote-components", "ejs:github")
                if (quickJs.canExecute()) addOption("--js-runtimes", "quickjs:${quickJs.absolutePath}")
                addOption("--socket-timeout", "12")
                addOption("--retries", "1")
                cookieFile?.let { addOption("--cookies", it.absolutePath) }
            }
            val metadataResponse = executeCancellable(
                metadataRequest,
                "$processId-formats",
                null
            )
            val metadata = YtDlpFallbackEngine.parseYtDlpJson(metadataResponse.out, item.sourceUrl).getOrThrow()
            val selectedFormats = selectFormats(item, metadata)
            val request = YoutubeDLRequest(sourceUrl).apply {
                addOption("--format", selectedFormats.selector)
                addOption("--output", outputTemplate)
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("--no-mtime")
                addOption("--no-overwrites")
                addOption("--no-write-thumbnail")
                addOption("--no-write-info-json")
                addOption("--no-write-subs")
                addOption("--continue")
                addOption("--newline")
                addOption("--progress")
                addOption("--retries", "2")
                addOption("--fragment-retries", "2")
                addOption("--remote-components", "ejs:github")
                if (quickJs.canExecute()) addOption("--js-runtimes", "quickjs:${quickJs.absolutePath}")
                if (selectedFormats.audioFormatId != null &&
                    item.mediaType == MediaType.VIDEO &&
                    item.containerFormat.equals("mp4", true)
                ) {
                    addOption("--merge-output-format", "mp4")
                }
                if (item.mediaType == MediaType.AUDIO &&
                    item.containerFormat.lowercase() in setOf("mp3", "m4a")
                ) {
                    addOption("--extract-audio")
                    addOption("--audio-format", item.containerFormat.lowercase())
                }
                cookieFile?.let { addOption("--cookies", it.absolutePath) }
            }

            val response = coroutineScope {
                val progressEvents = Channel<Progress>(Channel.CONFLATED)
                val collector = launch {
                    for (event in progressEvents) onProgress(event)
                }
                try {
                    currentCoroutineContext().ensureActive()
                    executeCancellable(request, processId) { percent, eta, line ->
                        progressEvents.trySend(
                            Progress(
                                percent = percent.toInt().coerceIn(0, 100),
                                etaSeconds = eta.coerceAtLeast(0L),
                                statusLine = line.take(180)
                            )
                        )
                    }
                } finally {
                    progressEvents.close()
                    collector.join()
                }
            }
            if (response.exitCode != 0) {
                throw IllegalStateException(response.err.take(320).ifBlank { "yt-dlp exited with ${response.exitCode}." })
            }

            val completed = outputDirectory.listFiles()
                .orEmpty()
                .filter { file ->
                    file.name.startsWith(".irq-ytdlp-${item.id}.") &&
                        !file.name.endsWith(".part", true) &&
                        file.isFile
                }
                .maxByOrNull(File::lastModified)
                ?: throw IllegalStateException("yt-dlp reported success but no completed output file was found.")

            if (outputFile.exists() && !outputFile.delete()) {
                throw IllegalStateException("Unable to replace the previous output file.")
            }
            if (!completed.renameTo(outputFile)) {
                completed.copyTo(outputFile, overwrite = true)
                if (!completed.delete()) {
                    throw IllegalStateException("Unable to clean up the temporary yt-dlp output.")
                }
            }
            outputFile
        } catch (cancelled: CancellationException) {
            YoutubeDL.getInstance().destroyProcessById(processId)
            throw cancelled
        } finally {
            cookieFile?.delete()
        }
    }

    private suspend fun executeCancellable(
        request: YoutubeDLRequest,
        processId: String,
        onProgress: ((Float, Long, String) -> Unit)?
    ): YoutubeDLResponse = suspendCancellableCoroutine { continuation ->
        val task = executor.submit {
            try {
                val response = YoutubeDL.getInstance().execute(request, processId, false, onProgress)
                if (continuation.isActive) continuation.resume(response)
            } catch (error: Throwable) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        }
        continuation.invokeOnCancellation {
            YoutubeDL.getInstance().destroyProcessById(processId)
            task.cancel(true)
        }
    }
}
