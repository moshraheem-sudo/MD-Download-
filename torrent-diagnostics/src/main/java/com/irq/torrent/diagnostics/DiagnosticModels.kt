package com.irq.torrent.diagnostics

import com.irq.torrent.core.model.EngineBackendId
import com.irq.torrent.core.model.SourceAvailabilityStatus
import com.irq.torrent.core.model.StallReason
import com.irq.torrent.core.model.TorrentFlagsSnapshot
import com.irq.torrent.core.model.TorrentSpecVersion
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TrackerErrorClassification
import com.irq.torrent.core.model.TrackerInfo

enum class DiagnosticLogLevel {
  INFO,
  WARN,
  ERROR,
}

enum class DiagnosticCategory {
  SESSION,
  ENGINE,
  TRACKER,
  DHT,
  PEER,
  PIECE,
  STORAGE,
  NETWORK,
  FLAGS,
  VERIFICATION,
}

data class TorrentDiagnosticLogEntry(
    val timestampMs: Long = System.currentTimeMillis(),
    val level: DiagnosticLogLevel,
    val category: DiagnosticCategory,
    val message: String,
)

data class NetworkDiagnosticInfo(
    val isConnected: Boolean = true,
    val isWifi: Boolean = false,
    val isMetered: Boolean = false,
    val hasIpv4: Boolean = true,
    val hasIpv6: Boolean = false,
    val transportLabel: String = "Unknown",
    val routeAddressesKnown: Boolean = true,
)

enum class DiagnosticIssueType {
  STUCK_AT_ZERO_NO_PEERS,
  METADATA_NOT_RECEIVED,
  NETWORK_DISCONNECTED,
  TRACKER_PARTIAL_FAILURE,
  ALL_TRACKERS_FAILED,
  TRACKER_ACCESS_DENIED,
  PRIVATE_TORRENT_RESTRICTED,
  STORAGE_WRITE_ERROR,
  DISK_SPACE_INSUFFICIENT,
  PIECE_HASH_FAILED,
  FILE_VERIFICATION_INCOMPLETE,
  IPV6_UNAVAILABLE,
}

data class DiagnosticIssue(
    val type: DiagnosticIssueType,
    val isFatal: Boolean,
    val detail: String,
)

data class TorrentDiagnosticsState(
    val infoHash: String,
    val sessionRunning: Boolean = false,
    val engineState: String = TorrentStatus.QUEUED.name,
    val activeEngineBackend: EngineBackendId = EngineBackendId.LEGACY_LIBTORRENT4J,
    val engineVersion: String = "",
    val specVersion: TorrentSpecVersion = TorrentSpecVersion.V1,
    val metadataReceived: Boolean = false,
    val metadataElapsedMs: Long = 0L,
    val stallReason: StallReason = StallReason.NONE,
    val reconnectAttempts: Int = 0,
    val dhtEnabled: Boolean = true,
    val dhtRunning: Boolean = false,
    val dhtNodes: Long = 0L,
    val listenPort: Int = 0,
    val tcpEnabled: Boolean = true,
    val utpEnabled: Boolean = true,
    val tcpPeersCount: Int = 0,
    val utpPeersCount: Int = 0,
    val connectedPeers: Int = 0,
    val knownPeers: Int = 0,
    val connectedSeeds: Int = 0,
    val knownSeeds: Int = 0,
    val trackers: List<TrackerInfo> = emptyList(),
    val lastTrackerError: String? = null,
    val lastNativeError: String? = null,
    val completedPieces: Int = 0,
    val totalPieces: Int = 0,
    val receivedBytes: Long = 0L,
    val wastedBytes: Long = 0L,
    val hashFailedBytes: Long = 0L,
    val storageError: String? = null,
    val verificationError: String? = null,
    val flags: TorrentFlagsSnapshot = TorrentFlagsSnapshot(),
    val networkInfo: NetworkDiagnosticInfo = NetworkDiagnosticInfo(),
    val issues: List<DiagnosticIssue> = emptyList(),
    val logs: List<TorrentDiagnosticLogEntry> = emptyList(),
    val firstActiveTimestampMs: Long = System.currentTimeMillis(),
    // V2 Handle Lifecycle & Cumulative Diagnostics
    val handleId: Long = 0L,
    val handleGeneration: Int = 0,
    val handleCreateCount: Int = 0,
    val handleRemoveCount: Int = 0,
    val restartReasons: List<String> = emptyList(),
    val recoveryLevel: Int = 0,
    val totalMetadataWaitMs: Long = 0L,
    // V2 Peer Extensions & Errors
    val handshakeCompletePeersCount: Int = 0,
    val extensionCapablePeersCount: Int = 0,
    val metadataRequestsCount: Int? = null,
    val metadataResponsesCount: Int? = null,
    val peerConnectionErrors: Int = 0,
    val lastPeerConnectionError: String? = null,
    val trackerLastSuccessMs: Long? = null,
    val trackerLastFailureMs: Long? = null,
    // V2 Global Session Snapshot
    val pexEnabled: Boolean = true,
    val lsdEnabled: Boolean = true,
    val outgoingConnectionsEnabled: Boolean = true,
    val maxConnections: Int = 200,
    val ipFilterRuleCount: Int = 0,
    val networkBindingSummary: String = "IPv4",
    val alertListenerActive: Boolean = false,
    val dhtLookupCount: Int = 0,
    val dhtRoutingBucketsCount: Int = 0,
    val dhtStatsSummary: String = "Unavailable",
    val lastNativeErrorCode: Int? = null,
    val lastNativeErrorCategory: String? = null,
    // V3 Tracker Intelligence, Private Flag & Source Availability
    val isPrivateTorrent: Boolean? = null,
    val authorizedTrackerRequired: Boolean? = null,
    val effectiveDhtEnabled: Boolean? = null,
    val effectivePexEnabled: Boolean? = null,
    val effectiveLsdEnabled: Boolean? = null,
    val totalRecoveryAttempts: Int = 0,
    val consecutiveRecoveryAttempts: Int = 0,
    val trackerNextAnnounceSec: Long? = null,
    val trackerMinIntervalSec: Long? = null,
    val trackerErrorClassification: TrackerErrorClassification = TrackerErrorClassification.NONE,
    val sourceAvailabilityStatus: SourceAvailabilityStatus = SourceAvailabilityStatus.SEARCHING_SOURCES,
    val networkBindingStatus: String = "Unavailable",
    val socketBindingStatus: String = "Unavailable",
    val networkRouteStatus: String = "Unavailable",
    val ipv4SocketBound: Boolean = false,
    val ipv6SocketBound: Boolean = false,
    val totalTrackerFailuresCount: Int = 0,
)
