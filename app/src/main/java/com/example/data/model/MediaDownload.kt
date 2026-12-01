package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class MediaType {
    VIDEO,
    AUDIO,
    IMAGE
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
    val audioStreamUrl: String? = null
)

data class MediaMetadata(
    val url: String,
    val title: String,
    val author: String,
    val durationSeconds: Long,
    val thumbnailUrl: String?,
    val formats: List<MediaFormatOption>,
    val publisherId: String? = null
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
    val completedAt: Long? = null
)
