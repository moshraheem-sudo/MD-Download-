package com.example.service

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.util.Log
import com.example.data.model.MediaItemEntity
import com.example.data.repository.MediaRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

object AudioConverterManager {
    private const val TAG = "AudioConverterManager"

    private val _conversionState = MutableStateFlow<ConversionState>(ConversionState.Idle)
    val conversionState: StateFlow<ConversionState> = _conversionState.asStateFlow()

    private var activeJob: Job? = null

    fun cancelConversion() {
        activeJob?.cancel()
        activeJob = null
        _conversionState.value = ConversionState.Idle
    }

    fun dismissState() {
        _conversionState.value = ConversionState.Idle
    }

    fun convertVideoToMp3(
        context: Context,
        scope: CoroutineScope,
        repository: MediaRepository,
        video: MediaItemEntity,
        onSuccess: ((MediaItemEntity) -> Unit)? = null
    ) {
        if (_conversionState.value is ConversionState.Converting) {
            return
        }

        activeJob = scope.launch(Dispatchers.IO) {
            _conversionState.value = ConversionState.Converting(
                mediaId = video.id,
                videoTitle = video.title,
                progress = 0.05f
            )

            try {
                val outputAudioItem = performExtractionAndMuxing(
                    context = context,
                    repository = repository,
                    video = video
                ) { currentProgress ->
                    _conversionState.value = ConversionState.Converting(
                        mediaId = video.id,
                        videoTitle = video.title,
                        progress = currentProgress
                    )
                }

                _conversionState.value = ConversionState.Completed(
                    videoTitle = video.title,
                    audioTitle = outputAudioItem.title
                )

                withContext(Dispatchers.Main) {
                    onSuccess?.invoke(outputAudioItem)
                }

                // Automatically clear completed state after 4 seconds
                delay(4000)
                if (_conversionState.value is ConversionState.Completed) {
                    _conversionState.value = ConversionState.Idle
                }
            } catch (e: CancellationException) {
                _conversionState.value = ConversionState.Idle
            } catch (e: Exception) {
                Log.e(TAG, "Conversion error: ${e.message}", e)
                _conversionState.value = ConversionState.Error(
                    videoTitle = video.title,
                    errorMessage = e.message ?: "Conversion failed"
                )
                delay(3500)
                if (_conversionState.value is ConversionState.Error) {
                    _conversionState.value = ConversionState.Idle
                }
            }
        }
    }

    private suspend fun performExtractionAndMuxing(
        context: Context,
        repository: MediaRepository,
        video: MediaItemEntity,
        onProgress: (Float) -> Unit
    ): MediaItemEntity = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        val videoUri = Uri.parse(video.uriString)

        try {
            if (videoUri.scheme == "file") {
                extractor.setDataSource(videoUri.path ?: "")
            } else {
                extractor.setDataSource(context, videoUri, null)
            }
        } catch (e: Exception) {
            // Fallback: if uri has a path
            if (video.path.isNotBlank()) {
                extractor.setDataSource(video.path)
            } else {
                throw e
            }
        }

        // Find audio track
        var audioTrackIndex = -1
        var audioFormat: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("audio/")) {
                audioTrackIndex = i
                audioFormat = format
                break
            }
        }

        if (audioTrackIndex < 0 || audioFormat == null) {
            extractor.release()
            throw IllegalStateException("No audio stream found in this video")
        }

        extractor.selectTrack(audioTrackIndex)

        val durationUs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
            audioFormat.getLong(MediaFormat.KEY_DURATION)
        } else {
            video.durationMs * 1000L
        }

        // Output file in external files/Music directory or internal cache
        val outputDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            ?: File(context.filesDir, "Music").apply { mkdirs() }
        if (!outputDir.exists()) outputDir.mkdirs()

        val cleanBaseName = video.title.replace(Regex("[^a-zA-Z0-9._\\-\\u0600-\\u06FF ]"), "_").trim()
            .ifBlank { "audio_${System.currentTimeMillis()}" }
        val outputFile = File(outputDir, "${cleanBaseName}.mp3")

        val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val muxerAudioTrack = muxer.addTrack(audioFormat)
        muxer.start()

        val maxBufferSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(64 * 1024)
        } else {
            128 * 1024
        }

        val buffer = ByteBuffer.allocateDirect(maxBufferSize)
        val bufferInfo = MediaCodec.BufferInfo()

        var lastProgressUpdateTime = 0L

        try {
            while (coroutineContext.isActive) {
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) {
                    break
                }

                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = extractor.sampleTime
                bufferInfo.flags = extractor.sampleFlags

                muxer.writeSampleData(muxerAudioTrack, buffer, bufferInfo)

                val currentTime = System.currentTimeMillis()
                if (currentTime - lastProgressUpdateTime > 100) {
                    lastProgressUpdateTime = currentTime
                    if (durationUs > 0) {
                        val progressFraction = (extractor.sampleTime.toFloat() / durationUs.toFloat()).coerceIn(0.05f, 0.98f)
                        onProgress(progressFraction)
                    }
                }

                extractor.advance()
            }
            onProgress(1.0f)
        } finally {
            try {
                muxer.stop()
            } catch (_: Exception) {}
            try {
                muxer.release()
            } catch (_: Exception) {}
            try {
                extractor.release()
            } catch (_: Exception) {}
        }

        if (!outputFile.exists() || outputFile.length() == 0L) {
            throw IllegalStateException("Converted audio file is empty")
        }

        // Add converted audio to repository database so it instantly appears in the Audios tab
        val audioTitle = if (cleanBaseName.endsWith(".mp3", ignoreCase = true)) {
            cleanBaseName.substringBeforeLast(".")
        } else {
            cleanBaseName
        }

        val audioItem = repository.addExternalMedia(
            uri = Uri.fromFile(outputFile),
            title = audioTitle,
            isVideo = false,
            mimeType = "audio/mpeg"
        )

        audioItem
    }
}
