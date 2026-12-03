package com.irq.torrent.core.model

import kotlinx.serialization.Serializable

/**
 * 15 granular, real operational states for every torrent task.
 */
enum class TorrentStatus {
  INITIALIZING,
  BOOTSTRAPPING_DHT,
  FINDING_PEERS,
  FETCHING_METADATA,
  WAITING_FOR_PEERS,
  CHECKING_FILES,
  QUEUED,
  DOWNLOADING,
  STALLED,
  PAUSED,
  WAITING_FOR_NETWORK,
  DISK_ERROR,
  COMPLETED,
  SEEDING,
  FAILED;

  val isActiveTransfer: Boolean
    get() =
        this == INITIALIZING ||
            this == BOOTSTRAPPING_DHT ||
            this == FETCHING_METADATA ||
            this == FINDING_PEERS ||
            this == WAITING_FOR_PEERS ||
            this == CHECKING_FILES ||
            this == DOWNLOADING ||
            this == STALLED ||
            this == SEEDING

  val isErrorState: Boolean
    get() = this == DISK_ERROR || this == FAILED

  companion object {
    fun fromPersisted(raw: String?): TorrentStatus =
        when (raw?.trim()?.uppercase()) {
          "CHECKING", "CHECKING_FILES" -> CHECKING_FILES
          "ERROR", "FAILED" -> FAILED
          null, "" -> QUEUED
          else -> runCatching { valueOf(raw.trim().uppercase()) }.getOrDefault(QUEUED)
        }
  }
}

enum class StallReason {
  NONE,
  NO_NETWORK,
  WAITING_DHT_BOOTSTRAP,
  TRACKER_ACCESS_DENIED,
  TRACKERS_UNREACHABLE,
  ZERO_SEEDS_AVAILABLE,
  PEERS_CHOKED,
  DISK_IO_SLOW,
  METADATA_TIMEOUT,
  VERIFICATION_REQUIRED,
}

enum class EngineBackendPreference {
  AUTO_PREFER_RUST,
  RUST_LIBRQBIT,
  LEGACY_LIBTORRENT4J,
}

enum class EngineBackendId {
  RUST_LIBRQBIT,
  LEGACY_LIBTORRENT4J,
}

enum class TorrentSpecVersion {
  V1,
  V2,
  HYBRID,
  UNKNOWN,
}

enum class TaskPriority {
  LOW,
  NORMAL,
  HIGH,
}

@Serializable
enum class FilePriority(val weight: Int) {
  IGNORE(0),
  LOW(1),
  NORMAL(4),
  HIGH(7),
}

@Serializable
data class TorrentFileItem(
    val index: Int,
    val path: String,
    val name: String,
    val size: Long,
    val downloadedBytes: Long = 0L,
    val priority: FilePriority = FilePriority.NORMAL,
) {
  val progress: Float
    get() = if (size <= 0L) 1f else (downloadedBytes.toFloat() / size.toFloat()).coerceIn(0f, 1f)
}

enum class TrackerErrorClassification {
  NONE,
  HTTP_401_403,
  HTTP_404,
  HTTP_429,
  HTTP_5XX,
  DNS_RESOLUTION_FAILURE,
  CONNECTION_TIMEOUT,
  NETWORK_UNREACHABLE,
  TRACKER_AUTHENTICATION_REQUIRED,
  ALL_TRACKERS_FAILED,
  PARTIAL_TRACKER_FAILURE,
  NO_AVAILABLE_PEERS,
  OTHER_TRACKER_ERROR,
}

enum class SourceAvailabilityStatus {
  SEARCHING_SOURCES,
  NO_AVAILABLE_SOURCES,
  TRACKER_ACCESS_DENIED,
  ALL_TRACKERS_UNAVAILABLE,
  NETWORK_UNAVAILABLE,
  PRIVATE_ACCESS_REQUIRED,
  METADATA_READY_AWAITING_START,
  SOURCES_AVAILABLE,
  COMPLETED,
}

data class TrackerInfo(
    val url: String,
    val tier: Int = 0,
    val status: TrackerStatus = TrackerStatus.UPDATING,
    val message: String = "",
    val peersCount: Int = 0,
    val failsCount: Int = 0,
    val nextAnnounceSec: Long = 0L,
    val minAnnounceSec: Long = 0L,
    val lastSuccessMs: Long? = null,
    val lastFailureMs: Long? = null,
    val errorClassification: TrackerErrorClassification = TrackerErrorClassification.NONE,
    val errorCode: Int? = null,
    val isAuthRejected: Boolean = false,
)

enum class TrackerStatus {
  WORKING,
  UPDATING,
  FAILED,
  DISABLED,
}

data class PeerInfoModel(
    val ip: String,
    val port: Int,
    val client: String,
    val flags: String,
    val downloadSpeedBytesPerSec: Long,
    val uploadSpeedBytesPerSec: Long,
    val progress: Float,
    val isSeed: Boolean,
    val isUtp: Boolean,
    val isIpV6: Boolean,
    val supportsExtensions: Boolean = false,
    val isHandshakeComplete: Boolean = true,
    val totalDownloadBytes: Long = 0L,
    val totalUploadBytes: Long = 0L,
)

data class TorrentFlagsSnapshot(
    val paused: Boolean = false,
    val autoManaged: Boolean = true,
    val sequentialDownload: Boolean = false,
    val seedMode: Boolean = false,
    val uploadMode: Boolean = false,
    val superSeeding: Boolean = false,
    val stopWhenReady: Boolean = false,
    val shareMode: Boolean = false,
    val needSaveResume: Boolean = false,
)

data class TorrentSessionConfig(
    val downloadLimitKb: Int = 0,
    val uploadLimitKb: Int = 0,
    val maxConnections: Int = 200,
    val maxActiveDownloads: Int = 3,
    val dhtEnabled: Boolean = true,
    val pexEnabled: Boolean = true,
    val lsdEnabled: Boolean = true,
    val utpEnabled: Boolean = true,
    val tcpEnabled: Boolean = true,
    val ipv6Enabled: Boolean = true,
    val stopSeedingOnComplete: Boolean = true,
    val autoResumeOnBoot: Boolean = true,
    val listenPortStart: Int = 6881,
    val listenPortEnd: Int = 6891,
    val engineBackendPreference: EngineBackendPreference = EngineBackendPreference.LEGACY_LIBTORRENT4J,
)

data class SessionHealthSnapshot(
    val isRunning: Boolean = false,
    val isDhtRunning: Boolean = false,
    val dhtNodes: Long = 0L,
    val totalDownloadRateBytesPerSec: Long = 0L,
    val totalUploadRateBytesPerSec: Long = 0L,
    val hasIncomingConnections: Boolean = false,
    val listenInterfaces: String = "",
    val ipv4ListenPort: Int = 0,
    val ipv4SocketBound: Boolean = false,
    val ipv6SocketBound: Boolean = false,
    val ipv4BoundEndpoint: String? = null,
    val ipv6BoundEndpoint: String? = null,
    val ipv6Enabled: Boolean = true,
    val dhtEnabled: Boolean = true,
    val pexEnabled: Boolean = true,
    val lsdEnabled: Boolean = true,
    val tcpEnabled: Boolean = true,
    val utpEnabled: Boolean = true,
    val outgoingConnectionsEnabled: Boolean = true,
    val maxConnections: Int = 200,
    val ipFilterRuleCount: Int = 0,
    val networkBindingSummary: String = "",
    val alertListenerActive: Boolean = false,
    val dhtLookupCount: Int = 0,
    val dhtRoutingBucketsCount: Int = 0,
    val dhtStatsSummary: String? = null,
    val activeBackend: EngineBackendId = EngineBackendId.LEGACY_LIBTORRENT4J,
    val engineVersion: String = "",
    val rustNativeLoaded: Boolean = false,
    val lastSessionError: String? = null,
    val lastNativeErrorCode: Int? = null,
    val lastNativeErrorCategory: String? = null,
)

data class MagnetMetadataPreview(
    val infoHash: String,
    val name: String,
    val totalSize: Long,
    val files: List<TorrentFileItem>,
    val trackers: List<String>,
    val torrentBytes: ByteArray? = null,
    val magnetUri: String? = null,
    val specVersion: TorrentSpecVersion = TorrentSpecVersion.V1,
    val isPrivate: Boolean = false,
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is MagnetMetadataPreview) return false
    return infoHash == other.infoHash &&
        name == other.name &&
        totalSize == other.totalSize &&
        files == other.files &&
        trackers == other.trackers &&
        magnetUri == other.magnetUri &&
        specVersion == other.specVersion &&
        isPrivate == other.isPrivate &&
        (torrentBytes contentEquals other.torrentBytes)
  }

  override fun hashCode(): Int {
    var result = infoHash.hashCode()
    result = 31 * result + name.hashCode()
    result = 31 * result + totalSize.hashCode()
    result = 31 * result + files.hashCode()
    result = 31 * result + trackers.hashCode()
    result = 31 * result + (torrentBytes?.contentHashCode() ?: 0)
    result = 31 * result + (magnetUri?.hashCode() ?: 0)
    result = 31 * result + specVersion.hashCode()
    result = 31 * result + isPrivate.hashCode()
    return result
  }
}

data class AddTorrentRequest(
    val infoHash: String,
    val name: String,
    val magnetUri: String? = null,
    val torrentBytes: ByteArray? = null,
    val resumeDataBytes: ByteArray? = null,
    val saveDirectoryPath: String,
    val filePriorities: List<FilePriority> = emptyList(),
    val isSequential: Boolean = false,
    val startPaused: Boolean = false,
    val priority: TaskPriority = TaskPriority.NORMAL,
    val stopSeedingOnComplete: Boolean = true,
    val specVersion: TorrentSpecVersion = TorrentSpecVersion.UNKNOWN,
    val isPrivateHint: Boolean? = null,
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is AddTorrentRequest) return false
    return infoHash == other.infoHash && name == other.name && saveDirectoryPath == other.saveDirectoryPath
  }

  override fun hashCode(): Int = infoHash.hashCode()
}

data class TorrentTask(
    val id: String,
    val infoHash: String,
    val name: String,
    val magnetUri: String? = null,
    val sourceUri: String? = null,
    val savePath: String,
    val exportedPublicUri: String? = null,
    val publicDisplayPath: String? = null,
    val totalSize: Long = 0L,
    val downloadedBytes: Long = 0L,
    val uploadedBytes: Long = 0L,
    val progress: Float = 0f,
    val downloadSpeedBytesPerSec: Long = 0L,
    val uploadSpeedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val seeds: Int = 0,
    val peers: Int = 0,
    val totalSeeds: Int = 0,
    val totalPeers: Int = 0,
    val status: TorrentStatus = TorrentStatus.QUEUED,
    val stallReason: StallReason = StallReason.NONE,
    val priority: TaskPriority = TaskPriority.NORMAL,
    val isSequential: Boolean = false,
    val stopSeedingOnComplete: Boolean = true,
    val files: List<TorrentFileItem> = emptyList(),
    val completedPieces: Int = 0,
    val totalPieces: Int = 0,
    val pieceLength: Int = 0,
    val wastedBytes: Long = 0L,
    val hashFailedBytes: Long = 0L,
    val errorMessage: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val verifiedOnDisk: Boolean = false,
    val engineBackend: EngineBackendId = EngineBackendId.LEGACY_LIBTORRENT4J,
    val specVersion: TorrentSpecVersion = TorrentSpecVersion.V1,
    val reconnectAttempts: Int = 0,
    val metadataReceived: Boolean = false,
    val isPrivateTorrent: Boolean? = null,
    val authorizedTrackerRequired: Boolean? = null,
    val sourceAvailabilityStatus: SourceAvailabilityStatus = SourceAvailabilityStatus.SEARCHING_SOURCES,
    val trackerErrorClassification: TrackerErrorClassification = TrackerErrorClassification.NONE,
) {
  val isFinishedOrSeeding: Boolean
    get() = status == TorrentStatus.COMPLETED || status == TorrentStatus.SEEDING
}

data class VerificationResult(
    val isValid: Boolean,
    val missingFiles: List<String> = emptyList(),
    val sizeMismatches: List<String> = emptyList(),
    val reason: String? = null,
)

data class TorrentStatsSnapshot(
    val infoHash: String,
    val name: String,
    val status: TorrentStatus,
    val progress: Float,
    val totalSize: Long,
    val downloadedBytes: Long,
    val uploadedBytes: Long,
    val downloadSpeedBytesPerSec: Long,
    val uploadSpeedBytesPerSec: Long,
    val etaSeconds: Long,
    val seeds: Int,
    val peers: Int,
    val totalSeeds: Int,
    val totalPeers: Int,
    val completedPieces: Int,
    val totalPieces: Int,
    val pieceLength: Int,
    val wastedBytes: Long,
    val hashFailedBytes: Long,
    val files: List<TorrentFileItem>,
    val flags: TorrentFlagsSnapshot,
    val trackers: List<TrackerInfo>,
    val peerList: List<PeerInfoModel>,
    val errorMessage: String? = null,
    val stallReason: StallReason = StallReason.NONE,
    val engineBackend: EngineBackendId = EngineBackendId.LEGACY_LIBTORRENT4J,
    val engineVersion: String = "",
    val reconnectAttempts: Int = 0,
    val metadataReceived: Boolean = false,
    val metadataElapsedMs: Long? = null,
    val tcpPeersCount: Int = 0,
    val utpPeersCount: Int = 0,
    val lastNativeError: String? = null,
    val lastNativeErrorCode: Int? = null,
    val lastNativeErrorCategory: String? = null,
    val handleId: Long = 0L,
    val handleGeneration: Int = 0,
    val handleCreateCount: Int = 0,
    val handleRemoveCount: Int = 0,
    val handshakeCompletePeersCount: Int = 0,
    val extensionCapablePeersCount: Int = 0,
    val metadataRequestsCount: Int? = null,
    val metadataResponsesCount: Int? = null,
    val recoveryLevel: Int = 0,
    val isPrivateTorrent: Boolean? = null,
    val authorizedTrackerRequired: Boolean? = null,
    val effectiveDhtEnabled: Boolean? = null,
    val effectivePexEnabled: Boolean? = null,
    val effectiveLsdEnabled: Boolean? = null,
    val trackerErrorClassification: TrackerErrorClassification = TrackerErrorClassification.NONE,
    val sourceAvailabilityStatus: SourceAvailabilityStatus = SourceAvailabilityStatus.SEARCHING_SOURCES,
    val trackerMinIntervalSec: Long? = null,
    val trackerNextAnnounceSec: Long? = null,
    val totalTrackerFailuresCount: Int = 0,
)

sealed interface EngineEvent {
  data class SessionStarted(val listenInterfaces: String) : EngineEvent
  data class SessionStopped(val reason: String = "Stopped") : EngineEvent
  data class SessionStatsUpdated(val snapshot: SessionHealthSnapshot) : EngineEvent
  data class DhtBootstrapped(val dhtNodes: Long) : EngineEvent
  data class ListenPortChanged(val listenInterface: String, val port: Int) : EngineEvent
  data class TorrentAdded(
      val infoHash: String,
      val name: String,
      val handleId: Long = 0L,
      val generation: Int = 0,
  ) : EngineEvent
  data class HandleLifecycleEvent(
      val infoHash: String,
      val action: String,
      val reason: String,
      val handleId: Long = 0L,
      val generation: Int = 0,
      val createCount: Int = 0,
      val removeCount: Int = 0,
  ) : EngineEvent
  data class MetadataReceived(
      val infoHash: String,
      val name: String,
      val totalSize: Long,
      val files: List<TorrentFileItem>,
      val torrentBytes: ByteArray?,
      val elapsedMs: Long? = null,
  ) : EngineEvent
  data class MetadataFailed(val infoHash: String, val reason: String) : EngineEvent
  data class StateChanged(val infoHash: String, val status: TorrentStatus, val engineStateName: String) : EngineEvent
  data class PieceFinished(val infoHash: String, val pieceIndex: Int, val completedPieces: Int, val totalPieces: Int) : EngineEvent
  data class TorrentFinished(val infoHash: String) : EngineEvent
  data class TorrentChecked(val infoHash: String, val progress: Float) : EngineEvent
  data class SaveResumeData(val infoHash: String, val resumeDataBytes: ByteArray) : EngineEvent
  data class CorruptResumeData(val infoHash: String, val reason: String) : EngineEvent
  data class TrackerWarning(val infoHash: String, val trackerUrl: String, val message: String) : EngineEvent
  data class TrackerError(
      val infoHash: String,
      val trackerUrl: String,
      val message: String,
      val fails: Int,
      val errorCode: Int? = null,
      val classification: TrackerErrorClassification = TrackerErrorClassification.OTHER_TRACKER_ERROR,
  ) : EngineEvent
  data class TrackerReply(val infoHash: String, val trackerUrl: String, val peersCount: Int) : EngineEvent
  data class PeerConnectionError(
      val infoHash: String,
      val endpoint: String,
      val operation: String,
      val errorCode: Int,
      val message: String,
  ) : EngineEvent
  data class StorageError(val infoHash: String, val operation: String, val message: String) : EngineEvent
  data class HashFailed(val infoHash: String, val pieceIndex: Int) : EngineEvent
  data class NativeError(
      val infoHash: String?,
      val category: String,
      val message: String,
      val errorCode: Int? = null,
  ) : EngineEvent
  data class TorrentRemoved(val infoHash: String) : EngineEvent
  data class EngineLog(
      val infoHash: String?,
      val level: String,
      val category: String,
      val message: String,
  ) : EngineEvent
}
