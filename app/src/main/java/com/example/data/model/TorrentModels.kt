package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class TorrentState {
    INITIALIZING,
    QUEUED,
    FETCHING_METADATA,
    FINDING_PEERS,
    CONNECTING,
    DOWNLOADING,
    STALLED,
    PAUSED,
    SEEDING,
    CHECKING,
    CHECKING_FILES,
    COMPLETED,
    FAILED,
    ERROR,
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

data class TorrentTrackerStatus(
    val url: String,
    val status: String,
    val peers: Int = 0,
    val lastError: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class TorrentDiagnosticsSnapshot(
    val sessionRunning: Boolean = false,
    val libtorrentVersion: String = "N/A",
    val dhtRunning: Boolean = false,
    val dhtNodes: Long = 0L,
    val listenError: String? = null,
    val lastSuccessfulContactMs: Long = 0L,
    val handleState: String = "NONE",
    val handleValid: Boolean = false,
    val connectedPeers: Int = 0,
    val availableSeeds: Int = 0,
    val actualPayloadDownloadSpeedBytesPerSec: Int = 0,
    val totalPayloadDownloadedBytes: Long = 0L,
    val totalWantedBytes: Long = 0L,
    val totalWantedDoneBytes: Long = 0L,
    val completedPieces: Int = 0,
    val totalPieces: Int = 0,
    val requestedPieces: Int = 0,
    val requestedBlocks: Int = 0,
    val pendingBlocks: Int = 0,
    val metadataStatus: String = "غير متاح",
    val handshakePeers: Int = 0,
    val peersRemoteChoked: Int = 0,
    val peersRemoteUnchoked: Int = 0,
    val peersInterestedInUs: Int = 0,
    val peersWeAreInterestedIn: Int = 0,
    val activeDownloadingPeers: Int = 0,
    val filePriorities: List<String> = emptyList(),
    val piecePrioritySummary: String = "",
    val effectiveTorrentFlags: List<String> = emptyList(),
    val globalDownloadLimitBytesPerSec: Int = 0,
    val globalUploadLimitBytesPerSec: Int = 0,
    val torrentDownloadLimitBytesPerSec: Int = 0,
    val torrentUploadLimitBytesPerSec: Int = 0,
    val diskWriteErrors: Long = 0L,
    val hashFailures: Long = 0L,
    val availableDiskSpaceBytes: Long = -1L,
    val lastSuccessfulPieceDownloadMs: Long = 0L,
    val lastPayloadReceivedMs: Long = 0L,
    val blockFinishedEvents: Long = 0L,
    val actualListenEndpoints: List<String> = emptyList(),
    val socketProtocolErrors: List<String> = emptyList(),
    val resumeDataStatus: String = "غير متاح",
    val savePath: String = "",
    val savePathWritable: Boolean = false,
    val trackerStatuses: List<TorrentTrackerStatus> = emptyList(),
    val recentAlerts: List<String> = emptyList(),
    val stopOrStallReason: String? = null
)
