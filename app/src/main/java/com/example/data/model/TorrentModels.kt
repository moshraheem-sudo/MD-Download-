package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class TorrentState {
    QUEUED,
    FETCHING_METADATA,
    DOWNLOADING,
    PAUSED,
    SEEDING,
    CHECKING,
    COMPLETED,
    FAILED,
    CANCELLED
}

@Entity(tableName = "torrents")
data class TorrentEntity(
    @PrimaryKey
    val infoHash: String,
    val name: String,
    val sourceUri: String,
    val saveDir: String,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val uploadedBytes: Long = 0L,
    val progressPercent: Int = 0,
    val downloadRateBytesPerSec: Long = 0L,
    val uploadRateBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val seeders: Int = 0,
    val peers: Int = 0,
    val state: String = TorrentState.QUEUED.name,
    val sequentialDownload: Boolean = false,
    val errorMessage: String? = null,
    val resumeDataPath: String? = null,
    val torrentFilePath: String? = null,
    val trackersJson: String = "[]",
    val addedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null
)

@Entity(
    tableName = "torrent_files",
    primaryKeys = ["infoHash", "fileIndex"]
)
data class TorrentFileEntity(
    val infoHash: String,
    val fileIndex: Int,
    val relativePath: String,
    val sizeBytes: Long,
    val downloadedBytes: Long = 0L,
    val priority: Int = 4, // 0=skip, 1=low, 4=normal, 7=high
    val mimeCategory: String = "OTHER" // VIDEO, AUDIO, IMAGE, OTHER
)

data class TorrentPreviewFile(
    val fileIndex: Int,
    val relativePath: String,
    val sizeBytes: Long,
    val selected: Boolean = true,
    val mimeCategory: String = "OTHER"
)

data class TorrentPreviewInfo(
    val infoHash: String,
    val name: String,
    val totalBytes: Long,
    val sourceUri: String,
    val trackers: List<String>,
    val files: List<TorrentPreviewFile>,
    val torrentFileBytes: ByteArray? = null
)

data class TorrentPeerInfo(
    val ip: String,
    val port: Int,
    val client: String,
    val downSpeedBytes: Long,
    val upSpeedBytes: Long,
    val progress: Float
)
