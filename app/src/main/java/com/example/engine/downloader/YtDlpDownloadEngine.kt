package com.example.engine.downloader

import android.content.Context
import android.media.MediaMetadataRetriever
import android.system.Os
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
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object YtDlpDownloadEngine {
    private const val FINAL_PATH_MARKER = "IRQ_FINAL_PATH:"
    data class Progress(val percent: Int, val etaSeconds: Long, val statusLine: String)
    data class FormatSelection(val selector: String, val videoFormatId: String?, val audioFormatId: String?)

    class FormatUnavailableException(message: String) : IllegalStateException(message)

    private fun rankedAudio(formats: List<com.example.data.model.MediaFormatOption>, container: String) =
        formats.filter { it.mediaType == MediaType.AUDIO && it.hasAudio &&
            (container != "mp4" || it.containerFormat in setOf("m4a", "mp4")) &&
            (container != "webm" || it.containerFormat == "webm") }
            .sortedWith(compareByDescending<com.example.data.model.MediaFormatOption> {
                if (container == "webm") it.audioCodec?.startsWith("opus", true) == true
                else it.audioCodec?.startsWith("mp4a", true) == true
            }.thenByDescending { it.audioBitrateKbps }
                .thenByDescending { it.estimatedSizeBytes }
                .thenBy { it.formatId })

    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "irq-ytdlp-download").apply { isDaemon = true }
    }

    fun selectFormats(item: MediaDownload, metadata: MediaMetadata): FormatSelection {
        val validId = item.selectedFormatId.takeIf { it.matches(Regex("[A-Za-z0-9._-]+")) }
        return when (item.mediaType) {
            MediaType.AUDIO -> {
                val audioFormats = rankedAudio(metadata.formats, item.containerFormat.lowercase())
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
                val compatible = exactContainer
                val rankedVideo = compatible.sortedWith(
                    compareByDescending<com.example.data.model.MediaFormatOption> {
                        item.containerFormat.equals("mp4", true) && it.videoCodec?.startsWith("avc1", true) == true
                    }.thenByDescending { it.frameRate }
                        .thenByDescending { it.estimatedSizeBytes }
                        .thenBy { it.formatId }
                )
                if (validId != null && videoFormats.any { it.formatId == validId } &&
                    rankedVideo.none { it.formatId == validId }) {
                    throw FormatUnavailableException("Selected format $validId does not match the requested quality and container.")
                }
                val selectedVideo = rankedVideo.firstOrNull { it.formatId == validId }
                    ?: rankedVideo.firstOrNull()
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
                    val audioFormats = rankedAudio(metadata.formats, item.containerFormat.lowercase())
                    val selectedAudio = audioFormats.firstOrNull()
                    if (selectedAudio == null) {
                        if (metadata.formats.size == 1 && selectedVideo.streamUrl == item.sourceUrl &&
                            selectedVideo.containerFormat.equals("mp4", true)) {
                            // Generic direct-file metadata can omit the audio codec; verify both tracks after download.
                            return FormatSelection(selectedVideo.formatId, selectedVideo.formatId, null)
                        }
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
        withTimeout(30 * 60_000L) {
        require(item.sourceUrl.startsWith("https://", true) || item.sourceUrl.startsWith("http://", true)) {
            "INVALID_MEDIA_URL"
        }
        if (!YtDlpFallbackEngine.isRuntimeInitialized) {
            throw IllegalStateException("yt-dlp runtime is not initialized (${YtDlpFallbackEngine.getStatusSummary()}).")
        }
        val sourceUrl = YtDlpFallbackEngine.canonicalYouTubeWatchUrl(item.sourceUrl)
        val quickJs = File(context.applicationInfo.nativeLibraryDir, "libqjs.so")
        val ffmpeg = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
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
            domain = java.net.URI(sourceUrl).host.orEmpty(),
            cookies = BrowserSessionManager.getCookieMapForDomain(sourceUrl)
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
                addOption("--no-write-thumbnail")
                addOption("--no-write-info-json")
                addOption("--no-write-subs")
                addOption("--continue")
                addOption("--newline")
                addOption("--progress")
                addOption("--print", "after_move:${FINAL_PATH_MARKER}%(filepath)s")
                addOption("--retries", "2")
                addOption("--fragment-retries", "2")
                addOption("--remote-components", "ejs:github")
                if (quickJs.canExecute()) addOption("--js-runtimes", "quickjs:${quickJs.absolutePath}")
                if (ffmpeg.canExecute()) addOption("--ffmpeg-location", ffmpeg.absolutePath)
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

            val completed = runCatching { resolveCompletedOutput(response.out, outputDirectory, item.id) }
                .getOrElse { error ->
                    if (selectedFormats.audioFormatId == null ||
                        item.containerFormat.lowercase() !in setOf("mp4", "webm")) throw error
                    val videoExt = item.containerFormat.lowercase()
                    val audioExt = if (videoExt == "webm") "webm" else "m4a"
                    val video = File(outputDirectory,
                        ".irq-ytdlp-${item.id}.f${selectedFormats.videoFormatId}.$videoExt")
                    val audio = File(outputDirectory,
                        ".irq-ytdlp-${item.id}.f${selectedFormats.audioFormatId}.$audioExt")
                    val merged = File(outputDirectory, ".irq-ytdlp-${item.id}.$videoExt")
                    require(MediaMuxerHelper.muxVideoAndAudio(video, audio, merged)) {
                        "yt-dlp downloaded separate tracks but could not merge the selected $videoExt."
                    }
                    video.delete()
                    audio.delete()
                    merged
                }
            verifyCompletedOutput(completed, item, metadata)
            // Both files are in the same directory; POSIX rename replaces the destination atomically.
            // A failed rename leaves the previous completed file untouched.
            Os.rename(completed.absolutePath, outputFile.absolutePath)
            outputFile
        } catch (cancelled: CancellationException) {
            YoutubeDL.getInstance().destroyProcessById(processId)
            throw cancelled
        } finally {
            cookieFile?.delete()
        }
        }
    }

    internal fun resolveCompletedOutput(stdout: String, directory: File, downloadId: Long): File {
        val rawPath = stdout.lineSequence().map(String::trim)
            .lastOrNull { it.startsWith(FINAL_PATH_MARKER) }
            ?.removePrefix(FINAL_PATH_MARKER)?.trim()
            ?: throw IllegalStateException("yt-dlp finished without reporting its final output path.")
        val file = File(rawPath).canonicalFile
        require(file.parentFile == directory.canonicalFile &&
            file.name.startsWith(".irq-ytdlp-$downloadId.") &&
            !file.name.endsWith(".part", true) && file.isFile && file.length() >= 512L
        ) { "yt-dlp did not create a complete output file." }
        return file
    }

    private fun verifyCompletedOutput(file: File, item: MediaDownload, metadata: MediaMetadata) {
        require(file.extension.equals(item.containerFormat, true)) { "yt-dlp output container differs from the selected format." }
        require(MediaMuxerHelper.verifyMediaFilePlayable(file, item.mediaType == MediaType.AUDIO)) {
            "yt-dlp output is not a playable media file."
        }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            require(durationMs > 0L) { "yt-dlp output has no verifiable duration." }
            if (metadata.durationSeconds > 0L) {
                val expectedMs = metadata.durationSeconds * 1000L
                val toleranceMs = maxOf(10_000L, expectedMs / 10L)
                require(kotlin.math.abs(durationMs - expectedMs) <= toleranceMs) {
                    "yt-dlp output duration differs from the source."
                }
            }
            if (item.mediaType == MediaType.VIDEO) {
                require(hasVideo && hasAudio) { "Downloaded video is missing its video or audio track." }
                val desiredHeight = Regex("""(\d{3,4})""").find(item.quality)?.value?.toIntOrNull()
                val actualHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                if (desiredHeight != null && actualHeight != null) {
                    require(actualHeight == desiredHeight) { "Downloaded video resolution differs from the selected quality." }
                }
            } else if (item.mediaType == MediaType.AUDIO) {
                require(hasAudio && !hasVideo) { "Downloaded audio output contains the wrong tracks." }
            }
        } finally {
            retriever.release()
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
