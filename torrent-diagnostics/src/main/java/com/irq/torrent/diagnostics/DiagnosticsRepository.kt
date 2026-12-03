package com.irq.torrent.diagnostics

import com.irq.torrent.core.model.SessionHealthSnapshot
import com.irq.torrent.core.model.SourceAvailabilityStatus
import com.irq.torrent.core.model.StallReason
import com.irq.torrent.core.model.TorrentStatsSnapshot
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TrackerErrorClassification
import com.irq.torrent.core.model.TrackerStatus
import com.irq.torrent.core.tracker.TrackerPrivacySanitizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Isolated per-torrent diagnostics store.
 * Every torrent has its own independent [StateFlow] and ring-buffer log list keyed by infoHash.
 * Logs and errors from one torrent never pollute another torrent.
 */
class DiagnosticsRepository(
    private val maxLogsPerTorrent: Int = 200,
    private val stallThresholdMs: Long = 15_000L,
) {

  private val states = ConcurrentHashMap<String, MutableStateFlow<TorrentDiagnosticsState>>()
  private val globalNetworkState = MutableStateFlow(NetworkDiagnosticInfo())
  private val metadataStartMs = ConcurrentHashMap<String, Long>()
  @Volatile private var latestListenPort: Int = 0

  fun observeDiagnostics(infoHash: String): StateFlow<TorrentDiagnosticsState> =
      getOrCreateFlow(infoHash).asStateFlow()

  fun getSnapshot(infoHash: String): TorrentDiagnosticsState =
      getOrCreateFlow(infoHash).value

  fun updateListenPort(port: Int) {
    if (port <= 0) return
    latestListenPort = port
    states.forEach { (_, flow) ->
      flow.update { current -> current.copy(listenPort = port) }
    }
  }

  fun markMetadataSearchStarted(infoHash: String) {
    val key = infoHash.lowercase(Locale.ROOT)
    metadataStartMs.putIfAbsent(key, System.currentTimeMillis())
  }

  fun setSpecVersion(infoHash: String, specVersion: com.irq.torrent.core.model.TorrentSpecVersion) {
    getOrCreateFlow(infoHash).update { it.copy(specVersion = specVersion) }
  }

  fun recordMetadataReceived(infoHash: String, elapsedMs: Long) {
    val key = infoHash.lowercase(Locale.ROOT)
    val start = metadataStartMs.remove(key)
    val computedElapsed =
        when {
          elapsedMs > 0L -> elapsedMs
          start != null -> (System.currentTimeMillis() - start).coerceAtLeast(0L)
          else -> 0L
        }
    getOrCreateFlow(key).update { current ->
      val next =
          current.copy(
              metadataReceived = true,
              metadataElapsedMs =
                  if (computedElapsed > 0L) computedElapsed else current.metadataElapsedMs,
          )
      next.copy(issues = evaluateHealthIssues(next, current.engineState))
    }
  }

  fun recordNativeError(
      infoHash: String?,
      category: String,
      message: String,
      errorCode: Int? = null,
  ) {
    if (message.isBlank()) return
    val sanitizedMessage = TrackerPrivacySanitizer.sanitizeText(message)
    if (infoHash.isNullOrBlank()) {
      states.forEach { (hash, flow) ->
        flow.update {
          it.copy(
              lastNativeError = sanitizedMessage,
              lastNativeErrorCode = errorCode ?: it.lastNativeErrorCode,
              lastNativeErrorCategory = category.ifBlank { it.lastNativeErrorCategory },
          )
        }
        appendLog(
            hash,
            DiagnosticLogLevel.WARN,
            DiagnosticCategory.ENGINE,
            "Session error [$category${errorCode?.let { " #$it" }.orEmpty()}]: $sanitizedMessage",
        )
      }
      return
    }
    val key = infoHash.lowercase(Locale.ROOT)
    getOrCreateFlow(key).update {
      it.copy(
          lastNativeError = sanitizedMessage,
          lastNativeErrorCode = errorCode ?: it.lastNativeErrorCode,
          lastNativeErrorCategory = category.ifBlank { it.lastNativeErrorCategory },
      )
    }
    appendLog(
        key,
        DiagnosticLogLevel.WARN,
        DiagnosticCategory.ENGINE,
        "Native error [$category${errorCode?.let { " #$it" }.orEmpty()}]: $sanitizedMessage",
    )
  }

  fun recordNativeError(infoHash: String?, message: String) {
    recordNativeError(infoHash, "ENGINE", message, null)
  }

  fun recordHandleLifecycle(
      infoHash: String,
      action: String,
      reason: String,
      handleId: Long,
      generation: Int,
      createCount: Int,
      removeCount: Int,
  ) {
    val key = infoHash.lowercase(Locale.ROOT)
    val sdf = SimpleDateFormat("HH:mm:ss", Locale.US)
    val reasonEntry = "${sdf.format(Date())} [$action] $reason (id=$handleId, gen=$generation)"
    getOrCreateFlow(key).update { current ->
      val updatedReasons =
          if (action == "CREATED" || action == "REMOVED_FOR_RESTART" || action == "SOFT_RECOVERED" || action == "REMOVED") {
            (current.restartReasons + reasonEntry).takeLast(30)
          } else {
            current.restartReasons
          }
      current.copy(
          handleId = if (handleId != 0L) handleId else current.handleId,
          handleGeneration = maxOf(current.handleGeneration, generation),
          handleCreateCount = maxOf(current.handleCreateCount, createCount),
          handleRemoveCount = maxOf(current.handleRemoveCount, removeCount),
          restartReasons = updatedReasons,
      )
    }
    appendLog(
        infoHash = key,
        level = DiagnosticLogLevel.INFO,
        category = DiagnosticCategory.SESSION,
        message = "Handle $action: $reason (handleId=$handleId, gen=$generation, creates=$createCount, removes=$removeCount)",
    )
  }

  fun recordRecoveryLevel(infoHash: String, level: Int, summary: String) {
    val key = infoHash.lowercase(Locale.ROOT)
    getOrCreateFlow(key).update { current ->
      current.copy(recoveryLevel = level)
    }
    appendLog(
        infoHash = key,
        level = DiagnosticLogLevel.INFO,
        category = DiagnosticCategory.TRACKER,
        message = "Recovery Tier-$level: $summary",
    )
  }

  fun recordPeerConnectionError(
      infoHash: String,
      endpoint: String,
      operation: String,
      errorCode: Int,
      message: String,
  ) {
    val key = infoHash.lowercase(Locale.ROOT)
    val detail = "$endpoint [$operation #$errorCode]: $message"
    getOrCreateFlow(key).update { current ->
      current.copy(
          peerConnectionErrors = current.peerConnectionErrors + 1,
          lastPeerConnectionError = detail,
          lastNativeErrorCode = errorCode,
          lastNativeErrorCategory = "PEER:$operation",
      )
    }
    appendLog(
        infoHash = key,
        level = DiagnosticLogLevel.WARN,
        category = DiagnosticCategory.PEER,
        message = "Peer error $detail",
    )
  }

  fun updateNetworkInfo(networkInfo: NetworkDiagnosticInfo) {
    globalNetworkState.value = networkInfo
    states.forEach { (hash, flow) ->
      flow.update { current ->
        val updated = current.copy(networkInfo = networkInfo)
        updated.copy(issues = evaluateHealthIssues(updated, current.engineState))
      }
      appendLog(
          infoHash = hash,
          level = if (networkInfo.isConnected) DiagnosticLogLevel.INFO else DiagnosticLogLevel.WARN,
          category = DiagnosticCategory.NETWORK,
          message =
              "Network=${networkInfo.transportLabel}, connected=${networkInfo.isConnected}, IPv4=${networkInfo.hasIpv4}, IPv6=${networkInfo.hasIpv6}",
      )
    }
  }

  fun appendLog(
      infoHash: String,
      level: DiagnosticLogLevel,
      category: DiagnosticCategory,
      message: String,
  ) {
    val flow = getOrCreateFlow(infoHash)
    val sanitizedMessage = TrackerPrivacySanitizer.sanitizeText(message)
    val entry =
        TorrentDiagnosticLogEntry(
            timestampMs = System.currentTimeMillis(),
            level = level,
            category = category,
            message = sanitizedMessage,
        )
    flow.update { current ->
      val nextLogs = (current.logs + entry).takeLast(maxLogsPerTorrent)
      current.copy(logs = nextLogs)
    }
  }

  fun updateEngineState(infoHash: String, engineStateName: String) {
    val flow = getOrCreateFlow(infoHash)
    flow.update { current ->
      val updated = current.copy(engineState = engineStateName)
      updated.copy(issues = evaluateHealthIssues(updated, engineStateName))
    }
    appendLog(infoHash, DiagnosticLogLevel.INFO, DiagnosticCategory.ENGINE, "State -> $engineStateName")
  }

  fun updateReconnectAttempts(infoHash: String, attempts: Int) {
    val flow = getOrCreateFlow(infoHash)
    flow.update { current ->
      current.copy(
          reconnectAttempts = attempts,
          consecutiveRecoveryAttempts = attempts,
          totalRecoveryAttempts = maxOf(current.totalRecoveryAttempts, attempts),
      )
    }
  }

  fun updateRecoveryCounts(infoHash: String, consecutive: Int, total: Int) {
    val key = infoHash.lowercase(Locale.ROOT)
    getOrCreateFlow(key).update { current ->
      val nextConsecutive = consecutive.coerceAtLeast(0)
      val nextTotal = maxOf(current.totalRecoveryAttempts, total.coerceAtLeast(0))
      current.copy(
          reconnectAttempts = nextConsecutive,
          consecutiveRecoveryAttempts = nextConsecutive,
          totalRecoveryAttempts = nextTotal,
      )
    }
  }

  fun updateFromStats(
      snapshot: TorrentStatsSnapshot,
      sessionHealth: SessionHealthSnapshot,
  ) {
    val key = snapshot.infoHash.lowercase(Locale.ROOT)
    val flow = getOrCreateFlow(key)
    flow.update { current ->
      val metadataDone = snapshot.metadataReceived || current.metadataReceived || snapshot.totalSize > 0L
      val startedAt = metadataStartMs[key] ?: current.firstActiveTimestampMs
      val snapElapsed = snapshot.metadataElapsedMs ?: 0L
      val elapsed =
          when {
            snapElapsed > 0L -> snapElapsed
            metadataDone && current.metadataElapsedMs > 0L -> current.metadataElapsedMs
            !metadataDone -> (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
            else -> current.metadataElapsedMs
          }
      val sanitizedTrackers =
          snapshot.trackers.map { t ->
            t.copy(
                url = TrackerPrivacySanitizer.sanitizeUrl(t.url),
                message = TrackerPrivacySanitizer.sanitizeText(t.message),
            )
          }
      val trackerErrFromList =
          sanitizedTrackers
              .firstOrNull { it.status == TrackerStatus.FAILED && it.message.isNotBlank() }
              ?.let { "${it.url}: ${it.message}" }
      val resolvedPort =
          if (sessionHealth.ipv4ListenPort > 0) sessionHealth.ipv4ListenPort
          else maxOf(current.listenPort, latestListenPort)
      val latestOkMs = sanitizedTrackers.mapNotNull { it.lastSuccessMs }.maxOrNull() ?: current.trackerLastSuccessMs
      val latestFailMs = sanitizedTrackers.mapNotNull { it.lastFailureMs }.maxOrNull() ?: current.trackerLastFailureMs
      val nextTotalWaitMs =
          if (metadataDone && current.totalMetadataWaitMs > 0L) current.totalMetadataWaitMs
          else maxOf(current.totalMetadataWaitMs, elapsed)
      val effectivePrivate = snapshot.isPrivateTorrent ?: current.isPrivateTorrent
      val effectiveAuthReq =
          snapshot.authorizedTrackerRequired ?: effectivePrivate ?: current.authorizedTrackerRequired
      val effectiveDht =
          snapshot.effectiveDhtEnabled
              ?: if (effectivePrivate == true) false else current.effectiveDhtEnabled
      val effectivePex =
          snapshot.effectivePexEnabled
              ?: if (effectivePrivate == true) false else current.effectivePexEnabled
      val effectiveLsd =
          snapshot.effectiveLsdEnabled
              ?: if (effectivePrivate == true) false else current.effectiveLsdEnabled
      val nextAnnounceSec =
          snapshot.trackerNextAnnounceSec
              ?: sanitizedTrackers.map { it.nextAnnounceSec }.filter { it > 0L }.minOrNull()
      val minIntervalSec =
          snapshot.trackerMinIntervalSec
              ?: sanitizedTrackers.map { it.minAnnounceSec }.filter { it > 0L }.maxOrNull()
      val bindingStatus =
          when {
            !sessionHealth.isRunning -> "Unavailable (session stopped)"
            resolvedPort > 0 && sessionHealth.listenInterfaces.isNotBlank() ->
                "Bound (${sessionHealth.listenInterfaces} | port=$resolvedPort)"
            resolvedPort > 0 ->
                "Bound (${sessionHealth.networkBindingSummary.ifBlank { "IPv4" }} | port=$resolvedPort)"
            sessionHealth.listenInterfaces.isNotBlank() ->
                "Interfaces=${sessionHealth.listenInterfaces} (Port Unbound)"
            else -> "Unavailable"
          }
      val effIpv4Bound =
          sessionHealth.ipv4SocketBound ||
              (sessionHealth.isRunning &&
                  sessionHealth.ipv4BoundEndpoint == null &&
                  sessionHealth.ipv6BoundEndpoint == null &&
                  resolvedPort > 0 &&
                  sessionHealth.networkBindingSummary.contains("IPv4", ignoreCase = true))
      val effIpv6Bound =
          sessionHealth.ipv6SocketBound ||
              (sessionHealth.isRunning &&
                  sessionHealth.ipv6BoundEndpoint != null)
      val socketStatusStr =
          when {
            !sessionHealth.isRunning -> "Unavailable (session stopped)"
            else -> {
              val v4Label =
                  if (effIpv4Bound) {
                    "Bound" + (sessionHealth.ipv4BoundEndpoint?.let { " ($it)" } ?: if (resolvedPort > 0) " (:$resolvedPort)" else "")
                  } else {
                    "Unbound"
                  }
              val v6Label =
                  if (!sessionHealth.ipv6Enabled) {
                    "Disabled"
                  } else if (effIpv6Bound) {
                    "Bound" + (sessionHealth.ipv6BoundEndpoint?.let { " ($it)" } ?: if (resolvedPort > 0) " (:$resolvedPort)" else "")
                  } else {
                    "Unbound"
                  }
              "IPv4=$v4Label | IPv6=$v6Label"
            }
          }
      val netInfoNow = globalNetworkState.value
      val routeStatusStr =
          when {
            !netInfoNow.isConnected -> "Offline (${netInfoNow.transportLabel})"
            !netInfoNow.routeAddressesKnown ->
                "${netInfoNow.transportLabel} (Connected, Route Addresses Unavailable)"
            else ->
                "${netInfoNow.transportLabel} (IPv4 Route=${netInfoNow.hasIpv4}, IPv6 Route=${netInfoNow.hasIpv6})"
          }
      val next =
          current.copy(
              sessionRunning = sessionHealth.isRunning,
              engineState = snapshot.status.name,
              activeEngineBackend = snapshot.engineBackend,
              engineVersion =
                  snapshot.engineVersion.ifBlank {
                    sessionHealth.engineVersion.ifBlank { snapshot.engineBackend.name }
                  },
              metadataReceived = metadataDone,
              metadataElapsedMs = elapsed,
              totalMetadataWaitMs = nextTotalWaitMs,
              stallReason = snapshot.stallReason,
              reconnectAttempts = snapshot.reconnectAttempts,
              consecutiveRecoveryAttempts = snapshot.reconnectAttempts,
              totalRecoveryAttempts = maxOf(current.totalRecoveryAttempts, snapshot.reconnectAttempts),
              dhtEnabled = sessionHealth.dhtEnabled,
              dhtRunning = sessionHealth.isDhtRunning,
              dhtNodes = sessionHealth.dhtNodes,
              listenPort = resolvedPort,
              tcpEnabled = sessionHealth.tcpEnabled,
              utpEnabled = sessionHealth.utpEnabled,
              tcpPeersCount = snapshot.tcpPeersCount,
              utpPeersCount = snapshot.utpPeersCount,
              connectedPeers = snapshot.peers,
              knownPeers = maxOf(snapshot.totalPeers, snapshot.peers),
              connectedSeeds = snapshot.seeds,
              knownSeeds = maxOf(snapshot.totalSeeds, snapshot.seeds),
              trackers = sanitizedTrackers,
              lastTrackerError =
                  trackerErrFromList ?: current.lastTrackerError?.let { TrackerPrivacySanitizer.sanitizeText(it) },
              lastNativeError =
                  (snapshot.lastNativeError ?: sessionHealth.lastSessionError ?: current.lastNativeError)
                      ?.let { TrackerPrivacySanitizer.sanitizeText(it) },
              completedPieces = snapshot.completedPieces,
              totalPieces = snapshot.totalPieces,
              receivedBytes = snapshot.downloadedBytes,
              wastedBytes = snapshot.wastedBytes,
              hashFailedBytes = snapshot.hashFailedBytes,
              flags = snapshot.flags,
              networkInfo = globalNetworkState.value,
              handleId = if (snapshot.handleId != 0L) snapshot.handleId else current.handleId,
              handleGeneration = maxOf(current.handleGeneration, snapshot.handleGeneration),
              handleCreateCount = maxOf(current.handleCreateCount, snapshot.handleCreateCount),
              handleRemoveCount = maxOf(current.handleRemoveCount, snapshot.handleRemoveCount),
              recoveryLevel = maxOf(current.recoveryLevel, snapshot.recoveryLevel),
              handshakeCompletePeersCount = snapshot.handshakeCompletePeersCount,
              extensionCapablePeersCount = snapshot.extensionCapablePeersCount,
              metadataRequestsCount = snapshot.metadataRequestsCount,
              metadataResponsesCount = snapshot.metadataResponsesCount,
              trackerLastSuccessMs = latestOkMs,
              trackerLastFailureMs = latestFailMs,
              pexEnabled = sessionHealth.pexEnabled,
              lsdEnabled = sessionHealth.lsdEnabled,
              outgoingConnectionsEnabled = sessionHealth.outgoingConnectionsEnabled,
              maxConnections = sessionHealth.maxConnections,
              ipFilterRuleCount = sessionHealth.ipFilterRuleCount,
              networkBindingSummary = sessionHealth.networkBindingSummary,
              alertListenerActive = sessionHealth.alertListenerActive,
              dhtLookupCount = sessionHealth.dhtLookupCount,
              dhtRoutingBucketsCount = sessionHealth.dhtRoutingBucketsCount,
              dhtStatsSummary = sessionHealth.dhtStatsSummary ?: current.dhtStatsSummary,
              lastNativeErrorCode =
                  snapshot.lastNativeErrorCode ?: sessionHealth.lastNativeErrorCode ?: current.lastNativeErrorCode,
              lastNativeErrorCategory =
                  snapshot.lastNativeErrorCategory
                      ?: sessionHealth.lastNativeErrorCategory
                      ?: current.lastNativeErrorCategory,
              isPrivateTorrent = effectivePrivate,
              authorizedTrackerRequired = effectiveAuthReq,
              effectiveDhtEnabled = effectiveDht,
              effectivePexEnabled = effectivePex,
              effectiveLsdEnabled = effectiveLsd,
              trackerNextAnnounceSec = nextAnnounceSec,
              trackerMinIntervalSec = minIntervalSec,
              trackerErrorClassification = snapshot.trackerErrorClassification,
              sourceAvailabilityStatus = snapshot.sourceAvailabilityStatus,
              networkBindingStatus = bindingStatus,
              socketBindingStatus = socketStatusStr,
              networkRouteStatus = routeStatusStr,
              ipv4SocketBound = effIpv4Bound,
              ipv6SocketBound = effIpv6Bound,
              totalTrackerFailuresCount =
                  maxOf(current.totalTrackerFailuresCount, snapshot.totalTrackerFailuresCount),
          )
      next.copy(issues = evaluateHealthIssues(next, snapshot.status.name))
    }
  }

  fun recordTrackerResult(
      infoHash: String,
      trackerUrl: String,
      success: Boolean,
      detail: String,
  ) {
    val key = infoHash.lowercase(Locale.ROOT)
    val safeUrl = TrackerPrivacySanitizer.sanitizeUrl(trackerUrl)
    val safeDetail = TrackerPrivacySanitizer.sanitizeText(detail)
    if (!success) {
      getOrCreateFlow(key).update { current ->
        current.copy(
            lastTrackerError = "$safeUrl -> $safeDetail",
            totalTrackerFailuresCount = current.totalTrackerFailuresCount + 1,
        )
      }
    }
    appendLog(
        infoHash = key,
        level = if (success) DiagnosticLogLevel.INFO else DiagnosticLogLevel.WARN,
        category = DiagnosticCategory.TRACKER,
        message = "$safeUrl -> $safeDetail",
    )
  }

  fun recordStorageError(infoHash: String, message: String) {
    val flow = getOrCreateFlow(infoHash)
    flow.update { current ->
      val next = current.copy(storageError = message)
      next.copy(issues = evaluateHealthIssues(next, current.engineState))
    }
    appendLog(infoHash, DiagnosticLogLevel.ERROR, DiagnosticCategory.STORAGE, message)
  }

  fun recordVerificationResult(infoHash: String, success: Boolean, reason: String?) {
    val flow = getOrCreateFlow(infoHash)
    flow.update { current ->
      val next = current.copy(verificationError = if (success) null else reason)
      next.copy(issues = evaluateHealthIssues(next, current.engineState))
    }
    appendLog(
        infoHash = infoHash,
        level = if (success) DiagnosticLogLevel.INFO else DiagnosticLogLevel.ERROR,
        category = DiagnosticCategory.VERIFICATION,
        message = if (success) "Disk & piece verification passed" else "Verification failed: $reason",
    )
  }

  fun recordHashFailed(infoHash: String, pieceIndex: Int) {
    appendLog(
        infoHash = infoHash,
        level = DiagnosticLogLevel.WARN,
        category = DiagnosticCategory.PIECE,
        message = "Piece #$pieceIndex failed SHA-1/SHA-256 verification and will be re-downloaded",
    )
  }

  fun clearTask(infoHash: String) {
    val key = infoHash.lowercase(Locale.ROOT)
    states.remove(key)
    metadataStartMs.remove(key)
  }

  fun exportDiagnosticReport(infoHash: String): String {
    val state = getSnapshot(infoHash)
    val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    val workingTrackers = state.trackers.count { it.status == TrackerStatus.WORKING }
    val updatingTrackers = state.trackers.count { it.status == TrackerStatus.UPDATING }
    val failedTrackers = state.trackers.count { it.status == TrackerStatus.FAILED }
    val trackerStatusSummary =
        if (state.trackers.isEmpty()) "None (DHT/PEX/LSD)"
        else "Working=$workingTrackers, Updating=$updatingTrackers, Failed=$failedTrackers"
    val versionStr = state.engineVersion.ifBlank { state.activeEngineBackend.name }
    val elapsedSec = String.format(Locale.US, "%.1fs", state.metadataElapsedMs / 1000.0)
    val totalWaitSec = String.format(Locale.US, "%.1fs", state.totalMetadataWaitMs / 1000.0)
    val tcpUtpStatus =
        "TCP=${if (state.tcpEnabled) "ON" else "OFF"} (${state.tcpPeersCount} peers), " +
            "uTP=${if (state.utpEnabled) "ON" else "OFF"} (${state.utpPeersCount} peers)"
    val metaReqStr = state.metadataRequestsCount?.toString() ?: "Unavailable (not exposed by libtorrent4j)"
    val metaRespStr = state.metadataResponsesCount?.toString() ?: "Unavailable (not exposed by libtorrent4j)"
    val lastOkTrackerStr = state.trackerLastSuccessMs?.let { sdf.format(Date(it)) } ?: "None"
    val lastErrTrackerStr = state.trackerLastFailureMs?.let { sdf.format(Date(it)) } ?: "None"

    val privateStr =
        when (state.isPrivateTorrent) {
          true -> "true"
          false -> "false"
          null -> "unknown"
        }
    val authRequiredStr =
        when (state.authorizedTrackerRequired) {
          true -> "true"
          false -> "false"
          null -> "unknown"
        }
    val nextAnnounceStr = state.trackerNextAnnounceSec?.let { "${it}s" } ?: "Unavailable"
    val minIntervalStr = state.trackerMinIntervalSec?.let { "${it}s" } ?: "Unavailable"
    val effDhtStr = state.effectiveDhtEnabled?.toString() ?: "Unavailable"
    val effPexStr = state.effectivePexEnabled?.toString() ?: "Unavailable"
    val effLsdStr = state.effectiveLsdEnabled?.toString() ?: "Unavailable"

    return buildString {
      appendLine("=== IRQ Torrent Diagnostic Report ===")
      appendLine()
      appendLine("=== 1. Current Task Statistics ===")
      appendLine("InfoHash: ${state.infoHash}")
      appendLine("Engine Name & Version: ${state.activeEngineBackend.name} / $versionStr (Spec: ${state.specVersion.name})")
      appendLine("Engine State: ${state.engineState} (StallReason: ${state.stallReason}, RecoveryTier: ${state.recoveryLevel})")
      appendLine("Private Torrent: $privateStr")
      appendLine("Authorized Tracker Required: $authRequiredStr")
      appendLine("Source Availability Status: ${state.sourceAvailabilityStatus}")
      appendLine("Metadata Received: ${state.metadataReceived}")
      appendLine("Metadata Wait Time: $elapsedSec (${state.metadataElapsedMs} ms)")
      appendLine("Connected Peers: ${state.connectedPeers} (Handshake Complete: ${state.handshakeCompletePeersCount}, BEP-10/ut_metadata Capable: ${state.extensionCapablePeersCount})")
      appendLine("Known Peers: ${state.knownPeers}")
      appendLine("Seeders: ${state.connectedSeeds} connected / ${state.knownSeeds} known")
      appendLine("Metadata Packets (Requests / Responses): $metaReqStr / $metaRespStr")
      appendLine("Peer Connection Errors: ${state.peerConnectionErrors} (Last: ${state.lastPeerConnectionError ?: "None"})")
      appendLine("Tracker Count: ${state.trackers.size} ($trackerStatusSummary)")
      appendLine("Tracker Error Classification: ${state.trackerErrorClassification}")
      appendLine("Tracker Next Announce: $nextAnnounceStr")
      appendLine("Tracker Minimum Interval: $minIntervalStr")
      appendLine("Tracker Last Success / Failure: $lastOkTrackerStr / $lastErrTrackerStr")
      appendLine("Last Tracker Error: ${state.lastTrackerError?.let { TrackerPrivacySanitizer.sanitizeText(it) } ?: "None"}")
      appendLine("Effective DHT/PEX/LSD per Torrent: DHT=$effDhtStr, PEX=$effPexStr, LSD=$effLsdStr")
      appendLine("Consecutive Recovery Attempts: ${state.consecutiveRecoveryAttempts}")
      appendLine(
          "Torrent Flags: paused=${state.flags.paused}, autoManaged=${state.flags.autoManaged}, " +
              "sequential=${state.flags.sequentialDownload}, seedMode=${state.flags.seedMode}, " +
              "uploadMode=${state.flags.uploadMode}, stopWhenReady=${state.flags.stopWhenReady}"
      )
      appendLine("Last Native Error: ${state.lastNativeError?.let { TrackerPrivacySanitizer.sanitizeText(it) } ?: "None"} (code=${state.lastNativeErrorCode ?: "N/A"}, category=${state.lastNativeErrorCategory ?: "N/A"})")
      appendLine("Pieces: ${state.completedPieces}/${state.totalPieces}")
      appendLine("Received: ${state.receivedBytes} B | Wasted: ${state.wastedBytes} B | HashFailed: ${state.hashFailedBytes} B")
      if (!state.storageError.isNullOrBlank()) appendLine("Storage Error: ${state.storageError}")
      if (!state.verificationError.isNullOrBlank()) appendLine("Verification Error: ${state.verificationError}")
      appendLine()
      appendLine("=== 2. Global Session Statistics ===")
      appendLine("Session Running: ${state.sessionRunning} (AlertListener Active: ${state.alertListenerActive})")
      appendLine("DHT: Enabled=${state.dhtEnabled}, Running=${state.dhtRunning}, Nodes=${state.dhtNodes}, ActiveLookups=${state.dhtLookupCount}, RoutingBuckets=${state.dhtRoutingBucketsCount}")
      appendLine("DHT Summary: ${state.dhtStatsSummary}")
      appendLine("Discovery Protocols (Session): PEX=${state.pexEnabled}, LSD=${state.lsdEnabled}, Outgoing=${state.outgoingConnectionsEnabled}")
      appendLine("Limits & Filtering: MaxConnections=${state.maxConnections}, IPFilterRules=${state.ipFilterRuleCount}")
      appendLine("Network Binding Status: ${state.networkBindingStatus}")
      appendLine("Socket Binding Status: ${state.socketBindingStatus} | ListenPort: ${if (state.listenPort > 0) state.listenPort else "Unbound (0)"}")
      appendLine("Network Route Availability: ${state.networkRouteStatus}")
      appendLine("Network Binding: ${state.networkBindingSummary} | ListenPort: ${if (state.listenPort > 0) state.listenPort else "Unbound (0)"}")
      appendLine("TCP/uTP Status: $tcpUtpStatus")
      appendLine("Network Type: ${state.networkInfo.transportLabel} (Connected=${state.networkInfo.isConnected}, IPv4=${state.networkInfo.hasIpv4}, IPv6=${state.networkInfo.hasIpv6})")
      appendLine()
      appendLine("=== 3. Cumulative & Handle Lifecycle Statistics ===")
      appendLine("Torrent Handle ID: ${state.handleId} (Generation: ${state.handleGeneration})")
      appendLine("Handle Create Count: ${state.handleCreateCount} | Handle Remove Count: ${state.handleRemoveCount}")
      appendLine("Total Metadata Wait Time (Cumulative): $totalWaitSec (${state.totalMetadataWaitMs} ms)")
      appendLine("Total Recovery Attempts: ${state.totalRecoveryAttempts}")
      appendLine("Consecutive Recovery Attempts (Current): ${state.consecutiveRecoveryAttempts}")
      appendLine("Total Tracker Failures (Cumulative): ${state.totalTrackerFailuresCount}")
      appendLine("Reconnect / Smart Retry Attempts: ${state.reconnectAttempts}")
      appendLine("Restart / Recovery Reasons (${state.restartReasons.size}):")
      if (state.restartReasons.isEmpty()) {
        appendLine("  None (original handle preserved)")
      } else {
        state.restartReasons.forEach { appendLine("  - ${TrackerPrivacySanitizer.sanitizeText(it)}") }
      }
      appendLine()
      appendLine("--- Trackers (${state.trackers.size}) ---")
      state.trackers.forEach { t ->
        val safeUrl = TrackerPrivacySanitizer.sanitizeUrl(t.url)
        val safeMsg = TrackerPrivacySanitizer.sanitizeText(t.message)
        val okStr = t.lastSuccessMs?.let { sdf.format(Date(it)) } ?: "Never"
        val failStr = t.lastFailureMs?.let { sdf.format(Date(it)) } ?: "Never"
        val tNextStr = if (t.nextAnnounceSec > 0L) "${t.nextAnnounceSec}s" else "Unavailable"
        val tMinStr = if (t.minAnnounceSec > 0L) "${t.minAnnounceSec}s" else "Unavailable"
        appendLine("[${t.status}] $safeUrl (class=${t.errorClassification}, tier=${t.tier}, fails=${t.failsCount}, next=$tNextStr, min=$tMinStr, lastOk=$okStr, lastFail=$failStr) $safeMsg")
      }
      appendLine()
      appendLine("--- Health Issues (${state.issues.size}) ---")
      state.issues.forEach { issue ->
        appendLine("[${if (issue.isFatal) "FATAL" else "WARN"}] ${issue.type}: ${TrackerPrivacySanitizer.sanitizeText(issue.detail)}")
      }
      appendLine()
      appendLine("--- Isolated Logs (${state.logs.size}) ---")
      state.logs.forEach { log ->
        appendLine("${sdf.format(Date(log.timestampMs))} [${log.level}/${log.category}] ${TrackerPrivacySanitizer.sanitizeText(log.message)}")
      }
    }
  }

  fun exportPreviewReport(
      infoHash: String,
      magnetUri: String?,
      previewTimedOut: Boolean,
      noticeDetail: String?,
      globalHealth: SessionHealthSnapshot,
  ): String {
    val safeMagnet = magnetUri?.let { TrackerPrivacySanitizer.sanitizeText(it) }
    val existing = if (infoHash.isNotBlank()) exportDiagnosticReport(infoHash) else null
    if (!existing.isNullOrBlank() && infoHash.isNotBlank() && states.containsKey(infoHash.lowercase(Locale.ROOT))) {
      return buildString {
        appendLine(existing)
        appendLine()
        appendLine("=== Preview Status ===")
        appendLine("Preview Timed Out: $previewTimedOut")
        if (!noticeDetail.isNullOrBlank()) appendLine("Preview Notice: ${TrackerPrivacySanitizer.sanitizeText(noticeDetail)}")
        if (!safeMagnet.isNullOrBlank()) appendLine("Magnet URI: $safeMagnet")
      }
    }
    val net = globalNetworkState.value
    return buildString {
      appendLine("=== IRQ Torrent Magnet Preview Diagnostic Report ===")
      appendLine("InfoHash: ${infoHash.ifBlank { "Unknown" }}")
      appendLine("Private Torrent: unknown")
      appendLine("Preview Timed Out: $previewTimedOut")
      if (!noticeDetail.isNullOrBlank()) appendLine("Preview Notice: ${TrackerPrivacySanitizer.sanitizeText(noticeDetail)}")
      appendLine("Session Running: ${globalHealth.isRunning} (AlertListener: ${globalHealth.alertListenerActive})")
      appendLine("Engine Version: ${globalHealth.engineVersion}")
      appendLine("DHT: Enabled=${globalHealth.dhtEnabled}, Running=${globalHealth.isDhtRunning}, Nodes=${globalHealth.dhtNodes}, Lookups=${globalHealth.dhtLookupCount}, Buckets=${globalHealth.dhtRoutingBucketsCount}")
      appendLine("Discovery: PEX=${globalHealth.pexEnabled}, LSD=${globalHealth.lsdEnabled}, TCP=${globalHealth.tcpEnabled}, uTP=${globalHealth.utpEnabled}")
      appendLine("Socket Binding Status: IPv4=${if (globalHealth.ipv4SocketBound) "Bound" else "Unbound"}, IPv6=${if (!globalHealth.ipv6Enabled) "Disabled" else if (globalHealth.ipv6SocketBound) "Bound" else "Unbound"} | ListenPort: ${globalHealth.ipv4ListenPort}")
      appendLine("Network Route Availability: ${net.transportLabel} (RouteKnown=${net.routeAddressesKnown}, IPv4=${net.hasIpv4}, IPv6=${net.hasIpv6})")
      appendLine("Network Binding: ${globalHealth.networkBindingSummary} | ListenPort: ${globalHealth.ipv4ListenPort}")
      appendLine("Network: ${net.transportLabel} (Connected=${net.isConnected}, IPv4=${net.hasIpv4}, IPv6=${net.hasIpv6})")
      appendLine("Last Session Error: ${globalHealth.lastSessionError?.let { TrackerPrivacySanitizer.sanitizeText(it) } ?: "None"}")
      if (!safeMagnet.isNullOrBlank()) appendLine("Magnet URI: $safeMagnet")
    }
  }

  private fun evaluateHealthIssues(
      state: TorrentDiagnosticsState,
      engineStateName: String,
  ): List<DiagnosticIssue> {
    val issues = mutableListOf<DiagnosticIssue>()
    val elapsed = System.currentTimeMillis() - state.firstActiveTimestampMs

    if (!state.networkInfo.isConnected) {
      issues.add(
          DiagnosticIssue(
              type = DiagnosticIssueType.NETWORK_DISCONNECTED,
              isFatal = false,
              detail = "No active network connection. Waiting for connectivity.",
          )
      )
    } else if (state.networkInfo.routeAddressesKnown && !state.networkInfo.hasIpv6 && state.networkInfo.hasIpv4) {
      issues.add(
          DiagnosticIssue(
              type = DiagnosticIssueType.IPV6_UNAVAILABLE,
              isFatal = false,
              detail = "IPv4 route active; IPv6 route not available on current network.",
          )
      )
    }

    if (state.storageError != null) {
      val isSpace = state.storageError.contains("Insufficient", ignoreCase = true) ||
          state.storageError.contains("space", ignoreCase = true)
      issues.add(
          DiagnosticIssue(
              type =
                  if (isSpace) DiagnosticIssueType.DISK_SPACE_INSUFFICIENT
                  else DiagnosticIssueType.STORAGE_WRITE_ERROR,
              isFatal = true,
              detail = state.storageError,
          )
      )
    }

    if (state.verificationError != null) {
      issues.add(
          DiagnosticIssue(
              type = DiagnosticIssueType.FILE_VERIFICATION_INCOMPLETE,
              isFatal = true,
              detail = state.verificationError,
          )
      )
    }

    if (state.hashFailedBytes > 0L) {
      issues.add(
          DiagnosticIssue(
              type = DiagnosticIssueType.PIECE_HASH_FAILED,
              isFatal = false,
              detail = "${state.hashFailedBytes} bytes failed hash check and were discarded.",
          )
      )
    }

    val failedTrackers = state.trackers.count { it.status == TrackerStatus.FAILED }
    val workingTrackers = state.trackers.count { it.status == TrackerStatus.WORKING }
    val authRejectedTrackers =
        state.trackers.count {
          it.status == TrackerStatus.FAILED &&
              (it.isAuthRejected ||
                  it.errorClassification == TrackerErrorClassification.HTTP_401_403 ||
                  it.errorClassification == TrackerErrorClassification.TRACKER_AUTHENTICATION_REQUIRED)
        }

    if (state.trackers.isNotEmpty() && authRejectedTrackers == state.trackers.size) {
      issues.add(
          DiagnosticIssue(
              type = DiagnosticIssueType.TRACKER_ACCESS_DENIED,
              isFatal = false,
              detail = "Tracker rejected access (HTTP 401/403 or authentication required); futile retries suppressed.",
          )
      )
    }

    if (state.isPrivateTorrent == true && (state.trackers.isEmpty() || failedTrackers == state.trackers.size)) {
      issues.add(
          DiagnosticIssue(
              type = DiagnosticIssueType.PRIVATE_TORRENT_RESTRICTED,
              isFatal = false,
              detail = "Private torrent requires authorized tracker access; DHT/PEX/LSD are disabled.",
          )
      )
    }

    // Bug fix: When ALL trackers fail, classify as ALL_TRACKERS_FAILED regardless of dhtRunning!
    if (state.trackers.isNotEmpty() && failedTrackers == state.trackers.size) {
      val dhtNote =
          if (state.effectiveDhtEnabled == true && state.dhtRunning) " (session DHT running)"
          else ""
      issues.add(
          DiagnosticIssue(
              type = DiagnosticIssueType.ALL_TRACKERS_FAILED,
              isFatal = false,
              detail = "All ${state.trackers.size} trackers reported failures$dhtNote [${state.trackerErrorClassification}].",
          )
      )
    } else if (failedTrackers in 1 until state.trackers.size &&
        (workingTrackers > 0 ||
            state.trackers.any { it.status == TrackerStatus.UPDATING } ||
            (state.effectiveDhtEnabled ?: state.dhtEnabled) && state.dhtRunning)) {
      issues.add(
          DiagnosticIssue(
              type = DiagnosticIssueType.TRACKER_PARTIAL_FAILURE,
              isFatal = false,
              detail = "$failedTrackers/${state.trackers.size} trackers failed; download continues via remaining trackers/DHT.",
          )
      )
    }

    val isDownloadingOrStalled =
        engineStateName == TorrentStatus.DOWNLOADING.name ||
            engineStateName == TorrentStatus.FINDING_PEERS.name ||
            engineStateName == TorrentStatus.WAITING_FOR_PEERS.name ||
            engineStateName == TorrentStatus.STALLED.name

    val isSearchingMetadata =
        engineStateName == TorrentStatus.FETCHING_METADATA.name ||
            engineStateName == TorrentStatus.BOOTSTRAPPING_DHT.name

    if (isSearchingMetadata && !state.metadataReceived && elapsed > stallThresholdMs && state.connectedPeers == 0) {
      issues.add(
          DiagnosticIssue(
              type = DiagnosticIssueType.METADATA_NOT_RECEIVED,
              isFatal = false,
              detail =
                  "Searching swarm for metadata (${elapsed / 1000}s elapsed, DHT nodes=${state.dhtNodes}); retrying automatically.",
          )
      )
    } else if (
        isDownloadingOrStalled &&
        state.receivedBytes == 0L &&
        state.connectedPeers == 0 &&
        (elapsed > stallThresholdMs || state.stallReason != StallReason.NONE)
    ) {
      issues.add(
          DiagnosticIssue(
              type = DiagnosticIssueType.STUCK_AT_ZERO_NO_PEERS,
              isFatal = false,
              detail = "Waiting for active peers/seeds (reason=${state.stallReason}, DHT nodes=${state.dhtNodes}, retries=${state.reconnectAttempts}).",
          )
      )
    }

    return issues
  }

  private fun getOrCreateFlow(infoHash: String): MutableStateFlow<TorrentDiagnosticsState> {
    val key = infoHash.lowercase(Locale.ROOT)
    return states.getOrPut(key) {
      MutableStateFlow(
          TorrentDiagnosticsState(
              infoHash = key,
              listenPort = latestListenPort,
              networkInfo = globalNetworkState.value,
          )
      )
    }
  }
}
