package com.irq.torrent.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.irq.torrent.diagnostics.DiagnosticLogLevel
import com.irq.torrent.diagnostics.TorrentDiagnosticsState
import com.irq.torrent.ui.R
import com.irq.torrent.ui.components.TorrentFormatters
import com.irq.torrent.ui.theme.TorrentPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TorrentDiagnosticsTab(
    diagnostics: TorrentDiagnosticsState,
    onCopyReport: () -> Unit,
    onShareReport: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.US)

  LazyColumn(
      modifier = modifier.fillMaxSize().testTag("diagnostics_tab_list"),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilledTonalButton(
            onClick = onCopyReport,
            modifier = Modifier.weight(1f).testTag("copy_diag_report_button"),
        ) {
          Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.diag_copy_report))
        }
        OutlinedButton(
            onClick = onShareReport,
            modifier = Modifier.weight(1f).testTag("share_diag_report_button"),
        ) {
          Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.diag_share_report))
        }
      }
    }

    item {
      val workingTrackers =
          diagnostics.trackers.count { it.status == com.irq.torrent.core.model.TrackerStatus.WORKING }
      val failedTrackers =
          diagnostics.trackers.count { it.status == com.irq.torrent.core.model.TrackerStatus.FAILED }
      val trackerStatusSummary =
          if (diagnostics.trackers.isEmpty()) "None (DHT/PEX)"
          else "OK=$workingTrackers / Fail=$failedTrackers"
      val engineVersionLabel =
          diagnostics.engineVersion.ifBlank { diagnostics.activeEngineBackend.name }
      val elapsedSec =
          String.format(Locale.US, "%.1fs", diagnostics.metadataElapsedMs / 1000.0)
      val metaReqStr =
          diagnostics.metadataRequestsCount?.toString() ?: "Unavailable (not exposed by libtorrent4j)"
      val metaRespStr =
          diagnostics.metadataResponsesCount?.toString() ?: "Unavailable (not exposed by libtorrent4j)"
      val lastOkTrackerStr =
          diagnostics.trackerLastSuccessMs?.let { timeFormatter.format(Date(it)) } ?: "None"
      val lastErrTrackerStr =
          diagnostics.trackerLastFailureMs?.let { timeFormatter.format(Date(it)) } ?: "None"

      ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
              text = stringResource(R.string.diag_current_task),
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.primary,
          )
          DiagRow("Engine & Version", "${diagnostics.activeEngineBackend.name} ($engineVersionLabel)")
          DiagRow("Spec Version", diagnostics.specVersion.name)
          DiagRow(
              "Private Torrent",
              when (diagnostics.isPrivateTorrent) {
                true -> "true"
                false -> "false"
                null -> "unknown"
              },
          )
          DiagRow(
              "Authorized Tracker Req.",
              when (diagnostics.authorizedTrackerRequired) {
                true -> "true"
                false -> "false"
                null -> "unknown"
              },
          )
          DiagRow("Source Availability", diagnostics.sourceAvailabilityStatus.name)
          DiagRow(
              "Engine State",
              "${diagnostics.engineState} (Tier=${diagnostics.recoveryLevel})",
          )
          DiagRow(
              "Metadata Received",
              if (diagnostics.metadataReceived) "Yes ($elapsedSec)" else "Pending ($elapsedSec)",
          )
          DiagRow(
              "Peers & Seeds",
              "Seeds=${diagnostics.connectedSeeds} | Peers=${diagnostics.connectedPeers} (Known=${diagnostics.knownPeers})",
          )
          DiagRow(
              "Handshake / BEP-10",
              "HS=${diagnostics.handshakeCompletePeersCount} | Ext=${diagnostics.extensionCapablePeersCount}",
          )
          DiagRow("Metadata Req / Resp", "$metaReqStr / $metaRespStr")
          DiagRow("Peer Conn Errors", "${diagnostics.peerConnectionErrors}")
          if (!diagnostics.lastPeerConnectionError.isNullOrBlank()) {
            DiagRow("Last Peer Error", diagnostics.lastPeerConnectionError!!)
          }
          DiagRow("Trackers", "Count=${diagnostics.trackers.size} ($trackerStatusSummary)")
          DiagRow("Tracker Class", diagnostics.trackerErrorClassification.name)
          DiagRow(
              "Next Announce / Min Int.",
              "${diagnostics.trackerNextAnnounceSec?.let { "${it}s" } ?: "Unavailable"} / ${diagnostics.trackerMinIntervalSec?.let { "${it}s" } ?: "Unavailable"}",
          )
          DiagRow(
              "Effective Discovery",
              "DHT=${diagnostics.effectiveDhtEnabled ?: "Unavailable"} | PEX=${diagnostics.effectivePexEnabled ?: "Unavailable"} | LSD=${diagnostics.effectiveLsdEnabled ?: "Unavailable"}",
          )
          DiagRow("Tracker Last OK / Fail", "$lastOkTrackerStr / $lastErrTrackerStr")
          if (!diagnostics.lastTrackerError.isNullOrBlank()) {
            DiagRow("Tracker Error", diagnostics.lastTrackerError!!)
          }
          DiagRow(
              "Stall / Current Retries",
              "${diagnostics.stallReason} (current=${diagnostics.consecutiveRecoveryAttempts})",
          )
          DiagRow("Pieces", "${diagnostics.completedPieces} / ${diagnostics.totalPieces}")
          DiagRow(
              "Bytes",
              "RX ${TorrentFormatters.formatBytes(diagnostics.receivedBytes)} | HashFail ${TorrentFormatters.formatBytes(diagnostics.hashFailedBytes)}",
          )
          if (!diagnostics.lastNativeError.isNullOrBlank()) {
            DiagRow(
                "Last Native Error",
                "${diagnostics.lastNativeError} [${diagnostics.lastNativeErrorCategory ?: "ENGINE"} #${diagnostics.lastNativeErrorCode ?: "-"}]",
            )
          }
          if (!diagnostics.storageError.isNullOrBlank()) {
            DiagRow("Storage Error", diagnostics.storageError!!)
          }
          if (!diagnostics.verificationError.isNullOrBlank()) {
            DiagRow("Verification Error", diagnostics.verificationError!!)
          }
        }
      }
    }

    item {
      ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
              text = stringResource(R.string.diag_global_session),
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.primary,
          )
          DiagRow(
              "Session & AlertListener",
              "${if (diagnostics.sessionRunning) "Running" else "Stopped"} | Alerts=${diagnostics.alertListenerActive}",
          )
          DiagRow(
              "DHT Status",
              "Enabled=${diagnostics.dhtEnabled} | Running=${diagnostics.dhtRunning} (${diagnostics.dhtNodes} nodes)",
          )
          DiagRow(
              "DHT Lookups / Buckets",
              "Lookups=${diagnostics.dhtLookupCount} | Buckets=${diagnostics.dhtRoutingBucketsCount}",
          )
          DiagRow(
              "Discovery Protocols",
              "PEX=${diagnostics.pexEnabled} | LSD=${diagnostics.lsdEnabled} | Out=${diagnostics.outgoingConnectionsEnabled}",
          )
          DiagRow(
              "Limits & IP Filter",
              "MaxConn=${diagnostics.maxConnections} | FilterRules=${diagnostics.ipFilterRuleCount}",
          )
          DiagRow("Network Binding Status", diagnostics.networkBindingStatus)
          DiagRow("Socket Binding (IPv4/IPv6)", diagnostics.socketBindingStatus)
          DiagRow(
              "Listen Port",
              if (diagnostics.listenPort > 0) diagnostics.listenPort.toString() else "Unbound",
          )
          DiagRow(
              "TCP / uTP",
              "TCP=${if (diagnostics.tcpEnabled) "ON" else "OFF"}(${diagnostics.tcpPeersCount}) | uTP=${if (diagnostics.utpEnabled) "ON" else "OFF"}(${diagnostics.utpPeersCount})",
          )
          DiagRow("Network Routes", diagnostics.networkRouteStatus)
          DiagRow(
              "Network Type",
              if (diagnostics.networkInfo.isConnected) diagnostics.networkInfo.transportLabel else "Offline",
          )
          DiagRow(
              "Route IPv4 / IPv6",
              "IPv4=${if (diagnostics.networkInfo.hasIpv4) "Available" else "Unavailable"} | IPv6=${if (diagnostics.networkInfo.hasIpv6) "Available" else "Unavailable"}",
          )
          DiagRow("Metered", if (diagnostics.networkInfo.isMetered) "Yes" else "No")
        }
      }
    }

    item {
      val totalWaitSec = String.format(Locale.US, "%.1fs", diagnostics.totalMetadataWaitMs / 1000.0)
      ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
              text = stringResource(R.string.diag_handle_lifecycle),
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.primary,
          )
          DiagRow("Handle ID", if (diagnostics.handleId != 0L) diagnostics.handleId.toString() else "None")
          DiagRow("Handle Generation", diagnostics.handleGeneration.toString())
          DiagRow("Create / Remove Count", "${diagnostics.handleCreateCount} / ${diagnostics.handleRemoveCount}")
          DiagRow("Cumulative Meta Wait", "$totalWaitSec (${diagnostics.totalMetadataWaitMs} ms)")
          DiagRow(
              "Recovery (Total / Consecutive)",
              "${diagnostics.totalRecoveryAttempts} / ${diagnostics.consecutiveRecoveryAttempts}",
          )
          DiagRow("Total Tracker Failures", "${diagnostics.totalTrackerFailuresCount}")
          if (diagnostics.restartReasons.isEmpty()) {
            DiagRow("Lifecycle Events", "Original handle preserved")
          } else {
            diagnostics.restartReasons.takeLast(5).forEach { reason ->
              Text(
                  text = "• $reason",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }

    item {
      ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
              text = stringResource(R.string.diag_flags),
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.primary,
          )
          val flags = diagnostics.flags
          val activeFlags =
              buildList {
                if (flags.paused) add("paused")
                if (flags.autoManaged) add("auto_managed")
                if (flags.sequentialDownload) add("sequential_download")
                if (flags.seedMode) add("seed_mode")
                if (flags.uploadMode) add("upload_mode")
                if (flags.superSeeding) add("super_seeding")
                if (flags.stopWhenReady) add("stop_when_ready")
                if (flags.needSaveResume) add("need_save_resume")
              }
          FlowRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            if (activeFlags.isEmpty()) {
              AssistChip(onClick = {}, label = { Text("default") })
            } else {
              activeFlags.forEach { flag -> AssistChip(onClick = {}, label = { Text(flag) }) }
            }
          }
        }
      }
    }

    item {
      ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
              text = stringResource(R.string.diag_issues),
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.primary,
          )
          if (diagnostics.issues.isEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                  Icons.Default.CheckCircle,
                  contentDescription = null,
                  tint = TorrentPalette.Emerald,
                  modifier = Modifier.size(18.dp),
              )
              Text(stringResource(R.string.diag_no_issues), style = MaterialTheme.typography.bodyMedium)
            }
          } else {
            diagnostics.issues.forEach { issue ->
              Row(
                  verticalAlignment = Alignment.Top,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                    imageVector =
                        if (issue.isFatal) Icons.Default.ErrorOutline else Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = if (issue.isFatal) MaterialTheme.colorScheme.error else TorrentPalette.Amber,
                    modifier = Modifier.size(18.dp),
                )
                Text(text = issue.detail, style = MaterialTheme.typography.bodyMedium)
              }
            }
          }
        }
      }
    }

    item {
      Text(
          text = "${stringResource(R.string.diag_logs)} (${diagnostics.logs.size})",
          style = MaterialTheme.typography.titleMedium,
      )
    }

    items(diagnostics.logs.asReversed()) { entry ->
      val color =
          when (entry.level) {
            DiagnosticLogLevel.ERROR -> MaterialTheme.colorScheme.error
            DiagnosticLogLevel.WARN -> TorrentPalette.Amber
            DiagnosticLogLevel.INFO -> MaterialTheme.colorScheme.primary
          }
      Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
      ) {
        Column(modifier = Modifier.padding(10.dp)) {
          Text(
              text = "${timeFormatter.format(Date(entry.timestampMs))} • [${entry.category}]",
              style = MaterialTheme.typography.labelSmall,
              color = color,
          )
          Text(
              text = entry.message,
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }
    }
  }
}

@Composable
private fun DiagRow(label: String, value: String) {
  Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        text = value,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
  }
}
