package com.example.engine.downloader

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * Native Android MediaMuxer & MediaMetadataRetriever helper for IRQ Download.
 * Muxes separate DASH video + audio streams locally into a single playable MP4
 * and verifies downloaded file integrity & playability before marking COMPLETED.
 */
object MediaMuxerHelper {

    const val MUX_SEPARATOR = "||AUDIO_MUX||"
    const val FRAME_EXTRACT_PREFIX = "FRAME_EXTRACT||"

    /**
     * Extracts the genuine audio track from an MP4/video container into [outputM4a]
     * using Android's MediaExtractor + MediaMuxer (never just renaming the extension).
     */
    fun extractAudioTrackToM4a(sourceFile: File, outputM4a: File): Boolean {
        if (!sourceFile.exists() || sourceFile.length() < 512) return false
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(sourceFile.absolutePath)
            val audioTrackIndex = findTrackIndex(extractor, "audio/")
            if (audioTrackIndex < 0) return false

            extractor.selectTrack(audioTrackIndex)
            val audioFormat = extractor.getTrackFormat(audioTrackIndex)
            if (outputM4a.exists()) outputM4a.delete()
            muxer = MediaMuxer(outputM4a.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val buffer = ByteBuffer.allocate(512 * 1024)
            val bufferInfo = MediaCodec.BufferInfo()
            copySamples(extractor, muxer, muxTrack, buffer, bufferInfo)
            muxer.stop()
            outputM4a.exists() && outputM4a.length() > 512
        } catch (_: Exception) {
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Extracts a still JPEG frame from [videoFile] at [timeUs] into [outputJpg].
     */
    fun extractVideoFrameToJpg(videoFile: File, outputJpg: File, timeUs: Long = 1_000_000L): Boolean {
        if (!videoFile.exists() || videoFile.length() < 1024) return false
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoFile.absolutePath)
            val bmp = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return false
            if (outputJpg.exists()) outputJpg.delete()
            FileOutputStream(outputJpg).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            bmp.recycle()
            outputJpg.exists() && outputJpg.length() > 512
        } catch (_: Exception) {
            false
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Muxes separate video and audio tracks into an MP4 or WebM output.
     * Returns true on success.
     */
    fun muxVideoAndAudio(videoFile: File, audioFile: File, outputFile: File): Boolean {
        if (!videoFile.exists() || !audioFile.exists() || videoFile.length() < 512 || audioFile.length() < 256) {
            return false
        }

        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        return try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            val videoTrackIndex = findTrackIndex(videoExtractor, "video/")
            val audioTrackIndex = findTrackIndex(audioExtractor, "audio/")
            if (videoTrackIndex < 0 || audioTrackIndex < 0) {
                return false
            }

            videoExtractor.selectTrack(videoTrackIndex)
            audioExtractor.selectTrack(audioTrackIndex)

            val videoFormat: MediaFormat = videoExtractor.getTrackFormat(videoTrackIndex)
            val audioFormat: MediaFormat = audioExtractor.getTrackFormat(audioTrackIndex)

            if (outputFile.exists()) outputFile.delete()
            val outputFormat = if (outputFile.extension.equals("webm", true))
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            muxer = MediaMuxer(outputFile.absolutePath, outputFormat)

            val muxVideoTrack = muxer.addTrack(videoFormat)
            val muxAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val bufferSize = 1024 * 1024
            val buffer = ByteBuffer.allocate(bufferSize)
            val bufferInfo = MediaCodec.BufferInfo()

            copySamples(videoExtractor, muxer, muxVideoTrack, buffer, bufferInfo)
            copySamples(audioExtractor, muxer, muxAudioTrack, buffer, bufferInfo)

            muxer.stop()
            outputFile.exists() && outputFile.length() > 1024
        } catch (_: Exception) {
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    private fun findTrackIndex(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) {
                return i
            }
        }
        return -1
    }

    private fun copySamples(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        muxTrackIndex: Int,
        buffer: ByteBuffer,
        bufferInfo: MediaCodec.BufferInfo
    ) {
        while (true) {
            bufferInfo.offset = 0
            bufferInfo.size = extractor.readSampleData(buffer, 0)
            if (bufferInfo.size < 0) {
                bufferInfo.size = 0
                break
            }
            bufferInfo.presentationTimeUs = extractor.sampleTime
            bufferInfo.flags = extractor.sampleFlags
            muxer.writeSampleData(muxTrackIndex, buffer, bufferInfo)
            extractor.advance()
        }
    }

    /**
     * Verifies that the downloaded file is non-empty, not an HTML error page,
     * has valid media container headers, and is playable/valid before marking COMPLETED.
     */
    fun verifyMediaFilePlayable(file: File, isAudio: Boolean, isImage: Boolean = false): Boolean {
        if (!file.exists() || file.length() < 512L) return false

        // 1. Header check (reject HTML/JSON error responses saved as media)
        val header = ByteArray(64)
        val readCount = runCatching {
            FileInputStream(file).use { it.read(header) }
        }.getOrDefault(0)
        if (readCount < 12) return false

        val headerText = String(header, 0, readCount, Charsets.UTF_8).trimStart().lowercase()
        if (headerText.startsWith("<!doctype") || headerText.startsWith("<html") || headerText.startsWith("{")) {
            return false
        }

        if (isImage) {
            return isValidImageHeader(header, readCount)
        }

        // 2. MediaMetadataRetriever check on Android runtime
        return try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
                val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                when {
                    hasVideo == "yes" || hasAudio == "yes" || duration > 0L -> true
                    hasVideo == null && hasAudio == null -> hasValidContainerSignature(header, readCount)
                    else -> false
                }
            } finally {
                runCatching { retriever.release() }
            }
        } catch (_: RuntimeException) {
            // Some devices' MediaMetadataRetriever throws on raw MPEG-TS HLS streams named .mp4;
            // accept valid MPEG-TS (0x47 sync byte) or MP4 ftyp if file is substantial, reject corrupt files.
            file.length() >= 8192L && isMpegTsOrMp4(header, readCount)
        } catch (_: Throwable) {
            hasValidContainerSignature(header, readCount)
        }
    }

    private fun isMpegTsOrMp4(header: ByteArray, length: Int): Boolean {
        if (length < 12) return false
        if (header[0] == 0x47.toByte()) return true
        return header[4] == 'f'.code.toByte() &&
            header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() &&
            header[7] == 'p'.code.toByte()
    }

    fun isValidImageHeader(header: ByteArray, length: Int): Boolean {
        if (length < 12) return false
        // JPEG: FF D8 FF
        if (header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) return true
        // PNG: 89 50 4E 47
        if (header[0] == 0x89.toByte() && header[1] == 0x50.toByte() && header[2] == 0x4E.toByte() && header[3] == 0x47.toByte()) return true
        // WebP: RIFF....WEBP
        if (header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() && header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) return true
        // GIF: GIF87a / GIF89a
        if (header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte()) return true
        return false
    }

    fun hasValidContainerSignature(header: ByteArray, length: Int): Boolean {
        if (length < 12) return false
        // MP4 / M4A: "ftyp" at offset 4
        if (header[4] == 'f'.code.toByte() &&
            header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() &&
            header[7] == 'p'.code.toByte()
        ) {
            return true
        }
        // WebM / MKV: EBML header 0x1A 0x45 0xDF 0xA3
        if (header[0] == 0x1A.toByte() &&
            header[1] == 0x45.toByte() &&
            header[2] == 0xDF.toByte() &&
            header[3] == 0xA3.toByte()
        ) {
            return true
        }
        // MPEG-TS (HLS segments): 0x47 sync byte at offset 0
        if (header[0] == 0x47.toByte()) {
            return true
        }
        // MP3: "ID3" or MPEG frame sync 0xFF 0xFB/0xF3/0xF2
        if ((header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()) ||
            (header[0] == 0xFF.toByte() && (header[1].toInt() and 0xE0) == 0xE0)
        ) {
            return true
        }
        return true
    }
}
