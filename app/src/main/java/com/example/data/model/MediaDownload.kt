package com.example.data.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

enum class MediaType {
    VIDEO,
    AUDIO,
    IMAGE
}

enum class MediaIntentType {
    VIDEO,
    AUDIO,
    IMAGE,
    GALLERY,
    CAROUSEL,
    PLAYLIST,
    LIVE_STREAM,
    DIRECT_FILE,
    UNKNOWN
}

enum class ExtractionStatus {
    SUCCESS,
    PARTIAL_SUCCESS,
    VIDEO_NOT_RESOLVED,
    ACCESS_RESTRICTED,
    FAILED
}

enum class DownloadStatus {
    PENDING,
    ANALYZING,
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class MediaFormatOption(
    val formatId: String,
    val mediaType: MediaType,
    val label: String, // e.g. "1080p FHD", "720p HD", "320 kbps MP3"
    val resolutionOrQuality: String,
    val containerFormat: String, // e.g. "mp4", "mp3", "m4a", "webm"
    val estimatedSizeBytes: Long,
    val streamUrl: String,
    val hasAudio: Boolean = true,
    val hasVideo: Boolean = true,
    val audioStreamUrl: String? = null,
    val isCoverOnly: Boolean = false,
    val backupUrls: List<String> = emptyList(),
    val expiresAtMs: Long? = null,
    val requestHeaders: Map<String, String> = emptyMap(),
    val extractorName: String = "",
    val protocol: String = "https",
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val frameRate: Double = 0.0,
    val audioBitrateKbps: Double = 0.0
)

data class MediaMetadata(
    val url: String,
    val title: String,
    val author: String,
    val durationSeconds: Long,
    val thumbnailUrl: String?,
    val formats: List<MediaFormatOption>,
    val publisherId: String? = null,
    val canonicalUrl: String = url,
    val mediaId: String? = null,
    val intentType: MediaIntentType = MediaIntentType.UNKNOWN,
    val extractionStatus: ExtractionStatus = ExtractionStatus.SUCCESS,
    val coverFormat: MediaFormatOption? = null,
    val extractorName: String = "KotlinPrimary",
    val validationStatus: String = "VALID",
    val statusMessage: String? = null
)

@Entity(tableName = "downloads")
data class MediaDownload(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val sourceUrl: String,
    val downloadUrl: String,
    val mediaType: MediaType,
    val quality: String,
    val containerFormat: String,
    val thumbnailUrl: String?,
    val localFilePath: String? = null,
    val mediaStoreUri: String? = null,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val progressPercent: Int = 0,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val downloadSpeed: String = "0 kB/s",
    val eta: String = "--:--",
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    @ColumnInfo(defaultValue = "''")
    val requestHeadersJson: String = "",
    @ColumnInfo(defaultValue = "''")
    val selectedFormatId: String = "",
    @ColumnInfo(defaultValue = "''")
    val extractionEngine: String = "",
    @ColumnInfo(defaultValue = "''")
    val selectedProtocol: String = ""
)
