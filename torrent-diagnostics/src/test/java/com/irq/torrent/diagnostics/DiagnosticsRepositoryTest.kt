package com.irq.torrent.diagnostics

import com.irq.torrent.core.model.EngineBackendId
import com.irq.torrent.core.model.SessionHealthSnapshot
import com.irq.torrent.core.model.StallReason
import com.irq.torrent.core.model.TorrentFlagsSnapshot
import com.irq.torrent.core.model.TorrentSpecVersion
import com.irq.torrent.core.model.TorrentStatsSnapshot
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.model.TrackerStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsRepositoryTest {

  @Test
  fun `logs are strictly isolated per infoHash`() {
    val repo = DiagnosticsRepository()
    val hashA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    val hashB = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

    repo.appendLog(hashA, DiagnosticLogLevel.INFO, DiagnosticCategory.ENGINE, "Log only for A")
    repo.appendLog(hashB, DiagnosticLogLevel.ERROR, DiagnosticCategory.STORAGE, "Log only for B")

    val diagA = repo.getSnapshot(hashA)
    val diagB = repo.getSnapshot(hashB)

    assertEquals(1, diagA.logs.size)
    assertEquals("Log only for A", diagA.logs.first().message)
    assertEquals(1, diagB.logs.size)
    assertEquals("Log only for B", diagB.logs.first().message)
  }

  @Test
  fun `single tracker failure is non-fatal when another tracker or DHT works`() {
    val repo = DiagnosticsRepository()
    val hash = "cccccccccccccccccccccccccccccccccccccccc"

    val snapshot =
        TorrentStatsSnapshot(
            infoHash = hash,
            name = "Ubuntu ISO",
            status = TorrentStatus.DOWNLOADING,
            progress = 0.25f,
            totalSize = 1_000_000L,
            downloadedBytes = 250_000L,
            uploadedBytes = 0L,
            downloadSpeedBytesPerSec = 50_000L,
            uploadSpeedBytesPerSec = 0L,
            etaSeconds = 15L,
            seeds = 4,
            peers = 8,
            totalSeeds = 20,
            totalPeers = 40,
            completedPieces = 10,
            totalPieces = 40,
            pieceLength = 25_000,
            wastedBytes = 0L,
            hashFailedBytes = 0L,
            files = emptyList(),
            flags = TorrentFlagsSnapshot(),
            trackers =
                listOf(
                    TrackerInfo(url = "udp://broken.tracker:80", status = TrackerStatus.FAILED, failsCount = 2),
                    TrackerInfo(url = "udp://healthy.tracker:1337", status = TrackerStatus.WORKING),
                ),
            peerList = emptyList(),
        )

    repo.updateFromStats(
        snapshot,
        SessionHealthSnapshot(isRunning = true, isDhtRunning = true, dhtNodes = 120L),
    )

    val state = repo.getSnapshot(hash)
    val partialIssue = state.issues.firstOrNull { it.type == DiagnosticIssueType.TRACKER_PARTIAL_FAILURE }
    assertTrue(partialIssue != null)
    assertFalse("Partial tracker failure must NOT be marked fatal", partialIssue!!.isFatal)

    val report = repo.exportDiagnosticReport(hash)
    assertTrue(report.contains(hash))
    assertTrue(report.contains("udp://broken.tracker:80"))
  }

  @Test
  fun `tracks stalled reason active engine backend and disk space insufficient error`() {
    val repo = DiagnosticsRepository()
    val hash = "dddddddddddddddddddddddddddddddddddddddd"

    val snapshot =
        TorrentStatsSnapshot(
            infoHash = hash,
            name = "Fedora.iso",
            status = TorrentStatus.STALLED,
            stallReason = StallReason.ZERO_SEEDS_AVAILABLE,
            progress = 0.4f,
            totalSize = 2_000_000L,
            downloadedBytes = 800_000L,
            uploadedBytes = 0L,
            downloadSpeedBytesPerSec = 0L,
            uploadSpeedBytesPerSec = 0L,
            etaSeconds = -1L,
            seeds = 0,
            peers = 2,
            totalSeeds = 0,
            totalPeers = 2,
            completedPieces = 8,
            totalPieces = 20,
            pieceLength = 100_000,
            wastedBytes = 0L,
            hashFailedBytes = 0L,
            files = emptyList(),
            flags = TorrentFlagsSnapshot(),
            trackers = emptyList(),
            peerList = emptyList(),
            engineBackend = EngineBackendId.RUST_LIBRQBIT,
            reconnectAttempts = 3,
        )

    repo.updateFromStats(snapshot, SessionHealthSnapshot(isRunning = true))
    repo.recordStorageError(hash, "Insufficient storage space: need 1GB")

    val diag = repo.getSnapshot(hash)
    assertEquals(EngineBackendId.RUST_LIBRQBIT, diag.activeEngineBackend)
    assertEquals(StallReason.ZERO_SEEDS_AVAILABLE, diag.stallReason)
    assertEquals(3, diag.reconnectAttempts)
    assertTrue(diag.issues.any { it.type == DiagnosticIssueType.DISK_SPACE_INSUFFICIENT && it.isFatal })
    assertTrue(repo.exportDiagnosticReport(hash).contains("RUST_LIBRQBIT"))
  }

  @Test
  fun `report exports all 17 real engine diagnostic fields and treats 45s plus metadata delay as non-fatal`() {
    val repo = DiagnosticsRepository()
    val hash = "924ccd90360d43be172a85f48b508e5de9cfb4c1"

    repo.updateNetworkInfo(
        NetworkDiagnosticInfo(
            isConnected = true,
            isWifi = false,
            isMetered = true,
            hasIpv4 = true,
            hasIpv6 = true,
            transportLabel = "Cellular",
        )
    )
    repo.markMetadataSearchStarted(hash)
    repo.recordNativeError(hash, "Transient UDP timeout")
    repo.recordMetadataReceived(hash, elapsedMs = 52_400L)

    val snapshot =
        TorrentStatsSnapshot(
            infoHash = hash,
            name = "LateMetadataRelease",
            status = TorrentStatus.DOWNLOADING,
            progress = 0.5f,
            totalSize = 10_000_000L,
            downloadedBytes = 5_000_000L,
            uploadedBytes = 100_000L,
            downloadSpeedBytesPerSec = 120_000L,
            uploadSpeedBytesPerSec = 12_000L,
            etaSeconds = 40L,
            seeds = 3,
            peers = 7,
            totalSeeds = 15,
            totalPeers = 42,
            completedPieces = 50,
            totalPieces = 100,
            pieceLength = 100_000,
            wastedBytes = 0L,
            hashFailedBytes = 0L,
            files = emptyList(),
            flags = TorrentFlagsSnapshot(autoManaged = true),
            trackers =
                listOf(
                    TrackerInfo(
                        url = "udp://tracker.example.org:6969/announce",
                        status = TrackerStatus.FAILED,
                        failsCount = 1,
                        message = "Host unreachable",
                    ),
                    TrackerInfo(
                        url = "https://tracker2.example.org/announce",
                        status = TrackerStatus.WORKING,
                        failsCount = 0,
                        message = "OK",
                    ),
                ),
            peerList = emptyList(),
            engineBackend = EngineBackendId.LEGACY_LIBTORRENT4J,
            engineVersion = "libtorrent 2.0.10",
            metadataReceived = true,
            metadataElapsedMs = 52_400L,
            tcpPeersCount = 4,
            utpPeersCount = 3,
            lastNativeError = "Transient UDP timeout",
        )

    repo.recordHandleLifecycle(
        infoHash = hash,
        action = "CREATED",
        reason = "Initial add",
        handleId = 98765L,
        generation = 1,
        createCount = 1,
        removeCount = 0,
    )
    repo.recordRecoveryLevel(hash, level = 2, summary = "Soft tracker reannounce")
    repo.recordPeerConnectionError(hash, "198.51.100.1:51413", "connect", 111, "Connection refused")

    repo.updateFromStats(
        snapshot.copy(
            handleId = 98765L,
            handleGeneration = 1,
            handleCreateCount = 1,
            handleRemoveCount = 0,
            handshakeCompletePeersCount = 6,
            extensionCapablePeersCount = 5,
            metadataRequestsCount = null,
            metadataResponsesCount = null,
        ),
        SessionHealthSnapshot(
            isRunning = true,
            dhtEnabled = true,
            isDhtRunning = true,
            dhtNodes = 215L,
            tcpEnabled = true,
            utpEnabled = true,
            ipv4ListenPort = 51413,
            engineVersion = "libtorrent 2.0.10",
            alertListenerActive = true,
            pexEnabled = true,
            lsdEnabled = true,
            outgoingConnectionsEnabled = true,
            maxConnections = 200,
        ),
    )

    val state = repo.getSnapshot(hash)
    assertTrue(state.metadataReceived)
    assertEquals(52_400L, state.metadataElapsedMs)
    assertEquals(51413, state.listenPort)
    assertEquals(42, state.knownPeers)
    assertEquals(4, state.tcpPeersCount)
    assertEquals(3, state.utpPeersCount)
    assertEquals(98765L, state.handleId)
    assertEquals(1, state.handleCreateCount)
    assertEquals(0, state.handleRemoveCount)
    assertEquals(2, state.recoveryLevel)
    assertFalse(state.issues.any { it.isFatal })

    val report = repo.exportDiagnosticReport(hash)
    listOf(
        "=== 1. Current Task Statistics ===",
        "=== 2. Global Session Statistics ===",
        "=== 3. Cumulative & Handle Lifecycle Statistics ===",
        "Engine Name & Version: LEGACY_LIBTORRENT4J / libtorrent 2.0.10",
        "Session Running: true (AlertListener Active: true)",
        "Metadata Received: true",
        "Metadata Wait Time: 52.4s",
        "Connected Peers: 7 (Handshake Complete: 6, BEP-10/ut_metadata Capable: 5)",
        "Known Peers: 42",
        "Seeders: 3 connected / 15 known",
        "Metadata Packets (Requests / Responses): Unavailable (not exposed by libtorrent4j) / Unavailable (not exposed by libtorrent4j)",
        "Peer Connection Errors: 1",
        "DHT: Enabled=true, Running=true, Nodes=215",
        "Tracker Count: 2 (Working=1, Updating=0, Failed=1)",
        "Last Tracker Error: udp://tracker.example.org:6969/announce: Host unreachable",
        "Network Type: Cellular",
        "ListenPort: 51413",
        "TCP/uTP Status: TCP=ON (4 peers), uTP=ON (3 peers)",
        "Torrent Flags:",
        "Last Native Error: Transient UDP timeout",
        "Torrent Handle ID: 98765 (Generation: 1)",
        "Handle Create Count: 1 | Handle Remove Count: 0",
    ).forEach { expected ->
      assertTrue("Missing '$expected' in report:\n$report", report.contains(expected))
    }

    val previewReport =
        repo.exportPreviewReport(
            infoHash = hash,
            magnetUri = "magnet:?xt=urn:btih:$hash",
            previewTimedOut = true,
            noticeDetail = "Metadata not received within 45s",
            globalHealth = SessionHealthSnapshot(isRunning = true, dhtNodes = 215L),
        )
    assertTrue(previewReport.contains("Preview Timed Out: true"))
    assertTrue(previewReport.contains("Handle Create Count: 1 | Handle Remove Count: 0"))
  }

  @Test
  fun `V3 all trackers failed with DHT running reports ALL_TRACKERS_FAILED instead of TRACKER_PARTIAL_FAILURE`() {
    val repo = DiagnosticsRepository()
    val hash = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"

    val snapshot =
        TorrentStatsSnapshot(
            infoHash = hash,
            name = "AllTrackersDown",
            status = TorrentStatus.WAITING_FOR_PEERS,
            progress = 0f,
            totalSize = 1000L,
            downloadedBytes = 0L,
            uploadedBytes = 0L,
            downloadSpeedBytesPerSec = 0L,
            uploadSpeedBytesPerSec = 0L,
            etaSeconds = -1L,
            seeds = 0,
            peers = 0,
            totalSeeds = 0,
            totalPeers = 0,
            completedPieces = 0,
            totalPieces = 10,
            pieceLength = 100,
            wastedBytes = 0L,
            hashFailedBytes = 0L,
            files = emptyList(),
            flags = TorrentFlagsSnapshot(),
            trackers =
                listOf(
                    TrackerInfo(
                        url = "https://private.tracker.org/announce?passkey=secret_token_xyz_123456",
                        status = TrackerStatus.FAILED,
                        failsCount = 3,
                        message = "403 Forbidden",
                        errorClassification = com.irq.torrent.core.model.TrackerErrorClassification.HTTP_401_403,
                        isAuthRejected = true,
                    ),
                    TrackerInfo(
                        url = "udp://tracker2.example.org:6969/announce",
                        status = TrackerStatus.FAILED,
                        failsCount = 2,
                        message = "Connection timed out",
                        errorClassification = com.irq.torrent.core.model.TrackerErrorClassification.CONNECTION_TIMEOUT,
                    ),
                ),
            peerList = emptyList(),
            isPrivateTorrent = true,
            authorizedTrackerRequired = true,
            effectiveDhtEnabled = false,
            effectivePexEnabled = false,
            effectiveLsdEnabled = false,
            trackerErrorClassification = com.irq.torrent.core.model.TrackerErrorClassification.HTTP_401_403,
            sourceAvailabilityStatus = com.irq.torrent.core.model.SourceAvailabilityStatus.TRACKER_ACCESS_DENIED,
            trackerMinIntervalSec = null,
            trackerNextAnnounceSec = null,
            totalTrackerFailuresCount = 5,
            reconnectAttempts = 3,
        )

    repo.updateFromStats(
        snapshot,
        SessionHealthSnapshot(
            isRunning = true,
            isDhtRunning = true,
            dhtNodes = 250L,
            ipv4ListenPort = 51413,
            networkBindingSummary = "IPv4 bound",
        ),
    )
    repo.updateRecoveryCounts(hash, consecutive = 0, total = 4)

    val state = repo.getSnapshot(hash)
    assertTrue(
        "All failed trackers MUST produce ALL_TRACKERS_FAILED even when DHT is running",
        state.issues.any { it.type == DiagnosticIssueType.ALL_TRACKERS_FAILED },
    )
    assertFalse(
        "All failed trackers MUST NOT be misclassified as TRACKER_PARTIAL_FAILURE",
        state.issues.any { it.type == DiagnosticIssueType.TRACKER_PARTIAL_FAILURE },
    )
    assertTrue(state.issues.any { it.type == DiagnosticIssueType.PRIVATE_TORRENT_RESTRICTED })
    assertEquals(4, state.totalRecoveryAttempts)
    assertEquals(0, state.consecutiveRecoveryAttempts)
    assertEquals(5, state.totalTrackerFailuresCount)

    val report = repo.exportDiagnosticReport(hash)
    assertFalse("Passkey must be masked in diagnostic report", report.contains("secret_token_xyz_123456"))
    assertTrue(report.contains("***REDACTED***"))
    listOf(
        "Private Torrent: true",
        "Authorized Tracker Required: true",
        "Effective DHT/PEX/LSD per Torrent: DHT=false, PEX=false, LSD=false",
        "Total Recovery Attempts: 4",
        "Consecutive Recovery Attempts: 0",
        "Total Tracker Failures (Cumulative): 5",
        "Tracker Next Announce: Unavailable",
        "Tracker Minimum Interval: Unavailable",
        "Tracker Error Classification: HTTP_401_403",
        "Source Availability Status: TRACKER_ACCESS_DENIED",
        "Network Binding Status: Bound",
    ).forEach { expected ->
      assertTrue("Missing '$expected' in V3 report:\n$report", report.contains(expected))
    }
  }

  @Test
  fun `V3 unknown private flag prints unknown without fabricating values`() {
    val repo = DiagnosticsRepository()
    val hash = "ffffffffffffffffffffffffffffffffffffffff"
    val previewReport =
        repo.exportPreviewReport(
            infoHash = hash,
            magnetUri = "magnet:?xt=urn:btih:$hash&tr=https%3A%2F%2Ft.org%2Fannounce%3Ftoken%3Dhidden_tok_999",
            previewTimedOut = false,
            noticeDetail = null,
            globalHealth = SessionHealthSnapshot(isRunning = true),
        )
    assertTrue(previewReport.contains("Private Torrent: unknown"))
    assertFalse(previewReport.contains("hidden_tok_999"))
  }

  @Test
  fun `V3 separates socket binding status from network route availability without false IPv6 warning when routes unknown`() {
    val repo = DiagnosticsRepository()
    val hash = "abababababababababababababababababababab"
    repo.updateNetworkInfo(
        NetworkDiagnosticInfo(
            isConnected = true,
            isWifi = true,
            hasIpv4 = false,
            hasIpv6 = false,
            transportLabel = "Wi-Fi",
            routeAddressesKnown = false,
        )
    )
    repo.updateFromStats(
        TorrentStatsSnapshot(
            infoHash = hash,
            name = "SocketRouteSplit",
            status = TorrentStatus.DOWNLOADING,
            progress = 0.2f,
            totalSize = 1000L,
            downloadedBytes = 200L,
            uploadedBytes = 0L,
            downloadSpeedBytesPerSec = 100L,
            uploadSpeedBytesPerSec = 0L,
            etaSeconds = 8L,
            seeds = 1,
            peers = 1,
            totalSeeds = 1,
            totalPeers = 1,
            completedPieces = 1,
            totalPieces = 5,
            pieceLength = 200,
            wastedBytes = 0L,
            hashFailedBytes = 0L,
            files = emptyList(),
            flags = TorrentFlagsSnapshot(),
            trackers = emptyList(),
            peerList = emptyList(),
        ),
        SessionHealthSnapshot(
            isRunning = true,
            ipv4ListenPort = 6881,
            ipv4SocketBound = true,
            ipv6SocketBound = false,
            ipv4BoundEndpoint = "0.0.0.0:6881",
            ipv6Enabled = true,
            listenInterfaces = "0.0.0.0:6881",
        ),
    )

    val state = repo.getSnapshot(hash)
    assertTrue(state.ipv4SocketBound)
    assertFalse(state.ipv6SocketBound)
    assertTrue(state.socketBindingStatus.contains("IPv4=Bound"))
    assertTrue(state.socketBindingStatus.contains("IPv6=Unbound"))
    assertTrue(state.networkRouteStatus.contains("Route Addresses Unavailable"))
    assertFalse(state.issues.any { it.type == DiagnosticIssueType.IPV6_UNAVAILABLE })

    val report = repo.exportDiagnosticReport(hash)
    assertTrue(report.contains("Socket Binding Status: IPv4=Bound"))
    assertTrue(report.contains("Network Route Availability: Wi-Fi"))
  }
}
