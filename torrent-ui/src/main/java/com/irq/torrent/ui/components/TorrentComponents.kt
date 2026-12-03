package com.irq.torrent.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.irq.torrent.core.model.EngineBackendId
import com.irq.torrent.core.model.SessionHealthSnapshot
import com.irq.torrent.core.model.SourceAvailabilityStatus
import com.irq.torrent.core.model.StallReason
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TorrentTask
import com.irq.torrent.ui.R
import com.irq.torrent.ui.theme.TorrentPalette
import java.util.Locale

object TorrentFormatters {
  fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
      bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
      bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
      bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
      else -> "$bytes B"
    }
  }

  fun formatSpeed(bytesPerSec: Long): String = "${formatBytes(bytesPerSec)}/s"

  fun formatEta(seconds: Long, unknownLabel: String): String {
    if (seconds < 0L) return unknownLabel
    if (seconds == 0L) return "0s"
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return when {
      h > 0 -> "${h}h ${m}m"
      m > 0 -> "${m}m ${s}s"
      else -> "${s}s"
    }
  }
}

@Composable
fun statusLabel(status: TorrentStatus): String =
    when (status) {
      TorrentStatus.INITIALIZING -> stringResource(R.string.status_initializing)
      TorrentStatus.BOOTSTRAPPING_DHT -> stringResource(R.string.status_bootstrapping_dht)
      TorrentStatus.FETCHING_METADATA -> stringResource(R.string.status_fetching_metadata)
      TorrentStatus.FINDING_PEERS -> stringResource(R.string.status_finding_peers)
      TorrentStatus.WAITING_FOR_PEERS -> stringResource(R.string.status_waiting_peers)
      TorrentStatus.CHECKING_FILES -> stringResource(R.string.status_checking)
      TorrentStatus.QUEUED -> stringResource(R.string.status_queued)
      TorrentStatus.DOWNLOADING -> stringResource(R.string.status_downloading)
      TorrentStatus.STALLED -> stringResource(R.string.status_stalled)
      TorrentStatus.PAUSED -> stringResource(R.string.status_paused)
      TorrentStatus.WAITING_FOR_NETWORK -> stringResource(R.string.status_waiting_network)
      TorrentStatus.DISK_ERROR -> stringResource(R.string.status_disk_error)
      TorrentStatus.COMPLETED -> stringResource(R.string.status_completed)
      TorrentStatus.SEEDING -> stringResource(R.string.status_seeding)
      TorrentStatus.FAILED -> stringResource(R.string.status_error)
    }

@Composable
fun statusColor(status: TorrentStatus): Color =
    when (status) {
      TorrentStatus.DOWNLOADING, TorrentStatus.INITIALIZING -> MaterialTheme.colorScheme.primary
      TorrentStatus.SEEDING, TorrentStatus.COMPLETED -> TorrentPalette.Emerald
      TorrentStatus.BOOTSTRAPPING_DHT,
      TorrentStatus.FETCHING_METADATA,
      TorrentStatus.FINDING_PEERS,
      TorrentStatus.WAITING_FOR_PEERS,
      TorrentStatus.CHECKING_FILES,
      TorrentStatus.STALLED,
      TorrentStatus.WAITING_FOR_NETWORK,
      TorrentStatus.PAUSED -> TorrentPalette.Amber
      TorrentStatus.DISK_ERROR, TorrentStatus.FAILED -> MaterialTheme.colorScheme.error
      TorrentStatus.QUEUED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

@Composable
fun stallReasonLabel(reason: StallReason): String? =
    when (reason) {
      StallReason.NONE -> null
      StallReason.NO_NETWORK -> stringResource(R.string.stall_no_network)
      StallReason.WAITING_DHT_BOOTSTRAP -> stringResource(R.string.stall_waiting_dht)
      StallReason.TRACKER_ACCESS_DENIED -> stringResource(R.string.src_tracker_access_denied)
      StallReason.TRACKERS_UNREACHABLE -> stringResource(R.string.stall_trackers_unreachable)
      StallReason.ZERO_SEEDS_AVAILABLE -> stringResource(R.string.stall_zero_seeds)
      StallReason.PEERS_CHOKED -> stringResource(R.string.stall_peers_choked)
      StallReason.DISK_IO_SLOW -> stringResource(R.string.stall_disk_slow)
      StallReason.METADATA_TIMEOUT -> stringResource(R.string.stall_metadata_timeout)
      StallReason.VERIFICATION_REQUIRED -> stringResource(R.string.stall_verification_required)
    }

@Composable
fun sourceAvailabilityMessage(status: SourceAvailabilityStatus): String =
    when (status) {
      SourceAvailabilityStatus.SEARCHING_SOURCES -> stringResource(R.string.src_searching_sources)
      SourceAvailabilityStatus.NO_AVAILABLE_SOURCES -> stringResource(R.string.src_no_available_sources)
      SourceAvailabilityStatus.TRACKER_ACCESS_DENIED -> stringResource(R.string.src_tracker_access_denied)
      SourceAvailabilityStatus.ALL_TRACKERS_UNAVAILABLE -> stringResource(R.string.src_all_trackers_unavailable)
      SourceAvailabilityStatus.NETWORK_UNAVAILABLE -> stringResource(R.string.src_network_unavailable)
      SourceAvailabilityStatus.PRIVATE_ACCESS_REQUIRED -> stringResource(R.string.src_private_access_required)
      SourceAvailabilityStatus.METADATA_READY_AWAITING_START ->
          stringResource(R.string.src_metadata_ready_awaiting_start)
      SourceAvailabilityStatus.SOURCES_AVAILABLE -> stringResource(R.string.src_sources_available)
      SourceAvailabilityStatus.COMPLETED -> stringResource(R.string.status_completed)
    }

@Composable
fun sourceAvailabilityColor(status: SourceAvailabilityStatus): Color =
    when (status) {
      SourceAvailabilityStatus.TRACKER_ACCESS_DENIED,
      SourceAvailabilityStatus.ALL_TRACKERS_UNAVAILABLE,
      SourceAvailabilityStatus.PRIVATE_ACCESS_REQUIRED -> MaterialTheme.colorScheme.error
      SourceAvailabilityStatus.SEARCHING_SOURCES,
      SourceAvailabilityStatus.NO_AVAILABLE_SOURCES,
      SourceAvailabilityStatus.NETWORK_UNAVAILABLE,
      SourceAvailabilityStatus.METADATA_READY_AWAITING_START -> TorrentPalette.Amber
      SourceAvailabilityStatus.SOURCES_AVAILABLE,
      SourceAvailabilityStatus.COMPLETED -> TorrentPalette.Emerald
    }

@Composable
fun TelemetryHeaderCard(
    sessionHealth: SessionHealthSnapshot,
    activeCount: Int,
    totalDownloadRate: Long,
    totalUploadRate: Long,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val backendBadge =
      if (sessionHealth.activeBackend == EngineBackendId.RUST_LIBRQBIT) "Rust librqbit"
      else "libtorrent4j"

  Surface(
      modifier = modifier.fillMaxWidth(),
      shape = MaterialTheme.shapes.large,
      tonalElevation = 4.dp,
      color = MaterialTheme.colorScheme.surface,
  ) {
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors =
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.08f),
                            )
                    )
                )
                .padding(16.dp)
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier =
                    Modifier.size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (sessionHealth.isRunning) TorrentPalette.Emerald
                            else MaterialTheme.colorScheme.error
                        )
            )
            Text(
                text =
                    if (sessionHealth.isDhtRunning) {
                      "${stringResource(R.string.dht_nodes_format, sessionHealth.dhtNodes)} • $backendBadge"
                    } else {
                      "${stringResource(R.string.dht_disabled)} • $backendBadge"
                    },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
          }
          Surface(
              shape = RoundedCornerShape(999.dp),
              color = MaterialTheme.colorScheme.primaryContainer,
          ) {
            Text(
                text = stringResource(R.string.active_count_format, activeCount),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
          }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              Icon(
                  imageVector = Icons.Default.ArrowDownward,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(18.dp),
              )
              Text(
                  text = TorrentFormatters.formatSpeed(totalDownloadRate),
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.primary,
              )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              Icon(
                  imageVector = Icons.Default.ArrowUpward,
                  contentDescription = null,
                  tint = TorrentPalette.Emerald,
                  modifier = Modifier.size(18.dp),
              )
              Text(
                  text = TorrentFormatters.formatSpeed(totalUploadRate),
                  style = MaterialTheme.typography.titleMedium,
                  color = TorrentPalette.Emerald,
              )
            }
          }

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalIconButton(
                onClick = onPauseAll,
                modifier = Modifier.size(48.dp).testTag("pause_all_button"),
            ) {
              Icon(
                  imageVector = Icons.Default.Pause,
                  contentDescription = stringResource(R.string.pause_all),
              )
            }
            FilledTonalIconButton(
                onClick = onResumeAll,
                modifier = Modifier.size(48.dp).testTag("resume_all_button"),
            ) {
              Icon(
                  imageVector = Icons.Default.PlayArrow,
                  contentDescription = stringResource(R.string.resume_all),
              )
            }
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TorrentTaskCard(
    task: TorrentTask,
    onPauseResume: () -> Unit,
    onOpenLocation: () -> Unit,
    onOpenDetails: () -> Unit,
    onDelete: () -> Unit,
    onTechnicalDetails: () -> Unit = {},
    onCopyDiagnostics: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
  val animatedProgress by
      animateFloatAsState(
          targetValue = task.progress.coerceIn(0f, 1f),
          animationSpec = spring(),
          label = "progress",
      )
  val isRunning = task.status.isActiveTransfer
  val effectiveSourceStatus =
      when {
        task.status == TorrentStatus.WAITING_FOR_NETWORK -> SourceAvailabilityStatus.NETWORK_UNAVAILABLE
        task.status == TorrentStatus.COMPLETED || task.status == TorrentStatus.SEEDING ->
            SourceAvailabilityStatus.COMPLETED
        task.stallReason == StallReason.TRACKER_ACCESS_DENIED ->
            SourceAvailabilityStatus.TRACKER_ACCESS_DENIED
        else -> task.sourceAvailabilityStatus
      }
  val isAccessDenied =
      effectiveSourceStatus == SourceAvailabilityStatus.TRACKER_ACCESS_DENIED ||
          effectiveSourceStatus == SourceAvailabilityStatus.PRIVATE_ACCESS_REQUIRED ||
          task.stallReason == StallReason.TRACKER_ACCESS_DENIED
  val tint = if (isAccessDenied) MaterialTheme.colorScheme.error else statusColor(task.status)
  val awaitingMetadata =
      !task.metadataReceived &&
          task.totalSize <= 0L &&
          !isAccessDenied &&
          task.status != TorrentStatus.FAILED &&
          task.status != TorrentStatus.DISK_ERROR
  val badgeLabel =
      when {
        isAccessDenied -> stringResource(R.string.status_access_denied)
        awaitingMetadata &&
            (task.status == TorrentStatus.FETCHING_METADATA ||
                task.status == TorrentStatus.BOOTSTRAPPING_DHT ||
                task.status == TorrentStatus.INITIALIZING ||
                task.status == TorrentStatus.FINDING_PEERS ||
                task.status == TorrentStatus.WAITING_FOR_PEERS) ->
            stringResource(R.string.status_fetching_metadata)
        else -> statusLabel(task.status)
      }

  ElevatedCard(
      onClick = onOpenDetails,
      modifier = modifier.fillMaxWidth().testTag("torrent_card_${task.infoHash}"),
      shape = MaterialTheme.shapes.medium,
  ) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.Top,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
          Text(
              text = task.name,
              style = MaterialTheme.typography.titleMedium,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
          )
          Spacer(modifier = Modifier.height(4.dp))
          FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = tint.copy(alpha = 0.16f),
            ) {
              Text(
                  text = badgeLabel,
                  style = MaterialTheme.typography.labelMedium,
                  color = tint,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
              )
            }
            if (task.isPrivateTorrent == true) {
              Surface(
                  shape = RoundedCornerShape(8.dp),
                  color = MaterialTheme.colorScheme.secondaryContainer,
              ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                  Icon(
                      imageVector = Icons.Default.Lock,
                      contentDescription = stringResource(R.string.label_private_torrent),
                      tint = MaterialTheme.colorScheme.onSecondaryContainer,
                      modifier = Modifier.size(12.dp),
                  )
                  Text(
                      text = stringResource(R.string.label_private_torrent),
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSecondaryContainer,
                  )
                }
              }
            }
            if (task.verifiedOnDisk) {
              Icon(
                  imageVector = Icons.Default.CheckCircle,
                  contentDescription = stringResource(R.string.label_verified),
                  tint = TorrentPalette.Emerald,
                  modifier = Modifier.size(16.dp),
              )
            }
            if (!awaitingMetadata) {
              Text(
                  text =
                      "${TorrentFormatters.formatBytes(task.downloadedBytes)} / ${TorrentFormatters.formatBytes(task.totalSize)}",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        Text(
            text =
                if (awaitingMetadata || isAccessDenied) "--"
                else String.format(Locale.US, "%.1f%%", animatedProgress * 100f),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = tint,
        )
      }

      if (awaitingMetadata && isRunning && !isAccessDenied) {
        LinearProgressIndicator(
            modifier =
                Modifier.fillMaxWidth()
                    .height(7.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .testTag("indeterminate_progress_${task.infoHash}"),
            color = tint,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
      } else {
        LinearProgressIndicator(
            progress = { if (awaitingMetadata || isAccessDenied) 0f else animatedProgress },
            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(99.dp)),
            color = tint,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
      }

      FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
            text = "↓ ${TorrentFormatters.formatSpeed(task.downloadSpeedBytesPerSec)}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = "↑ ${TorrentFormatters.formatSpeed(task.uploadSpeedBytesPerSec)}",
            style = MaterialTheme.typography.labelMedium,
            color = TorrentPalette.Emerald,
        )
        Text(
            text =
                "${stringResource(R.string.label_eta)}: ${
                  TorrentFormatters.formatEta(task.etaSeconds, stringResource(R.string.label_eta_unknown))
                }",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "${stringResource(R.string.label_seeds)}: ${task.seeds} (${task.totalSeeds})",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "${stringResource(R.string.label_peers)}: ${task.peers} (${task.totalPeers})",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      if (task.status == TorrentStatus.DISK_ERROR && !task.errorMessage.isNullOrBlank()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
              imageVector = Icons.Default.ErrorOutline,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(16.dp),
          )
          Text(
              text = task.errorMessage!!,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.error,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
          )
        }
      } else if (effectiveSourceStatus != SourceAvailabilityStatus.COMPLETED &&
          effectiveSourceStatus != SourceAvailabilityStatus.SOURCES_AVAILABLE) {
        // Clear user-friendly Arabic source availability message instead of raw technical error strings
        val msgColor = sourceAvailabilityColor(effectiveSourceStatus)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            color = msgColor.copy(alpha = 0.10f),
        ) {
          Text(
              text = sourceAvailabilityMessage(effectiveSourceStatus),
              style = MaterialTheme.typography.labelMedium,
              color = msgColor,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
          )
        }
      }

      FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        OutlinedButton(
            onClick = onTechnicalDetails,
            modifier = Modifier.testTag("technical_details_${task.infoHash}"),
        ) {
          Icon(
              imageVector = Icons.Default.BugReport,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text(
              text = stringResource(R.string.action_technical_details),
              style = MaterialTheme.typography.labelMedium,
          )
        }
        OutlinedButton(
            onClick = onCopyDiagnostics,
            modifier = Modifier.testTag("copy_diag_report_${task.infoHash}"),
        ) {
          Icon(
              imageVector = Icons.Default.ContentCopy,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text(
              text = stringResource(R.string.action_copy_diag_report),
              style = MaterialTheme.typography.labelMedium,
          )
        }
      }

      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilledTonalButton(
              onClick = onPauseResume,
              modifier = Modifier.testTag("toggle_pause_${task.infoHash}"),
          ) {
            Icon(
                imageVector = if (isRunning) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text =
                    if (isRunning) stringResource(R.string.action_pause)
                    else stringResource(R.string.action_resume)
            )
          }

          OutlinedButton(
              onClick = onOpenLocation,
              modifier = Modifier.testTag("open_location_${task.infoHash}"),
          ) {
            Icon(
                imageVector = Icons.Default.FolderOpen,
                contentDescription = stringResource(R.string.action_open_location),
                modifier = Modifier.size(18.dp),
            )
          }
        }

        Row {
          IconButton(
              onClick = onOpenDetails,
              modifier = Modifier.size(48.dp).testTag("details_button_${task.infoHash}"),
          ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = stringResource(R.string.action_details),
            )
          }
          IconButton(
              onClick = onDelete,
              modifier = Modifier.size(48.dp).testTag("delete_button_${task.infoHash}"),
          ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = stringResource(R.string.action_delete),
                tint = MaterialTheme.colorScheme.error,
            )
          }
        }
      }
    }
  }
}

@Composable
fun DeleteTorrentDialog(
    torrentName: String,
    onDismiss: () -> Unit,
    onConfirm: (deleteFiles: Boolean) -> Unit,
) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text(stringResource(R.string.delete_dialog_title)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
              text = torrentName,
              style = MaterialTheme.typography.titleMedium,
          )
          Text(
              text = stringResource(R.string.delete_dialog_message),
              style = MaterialTheme.typography.bodyMedium,
          )
        }
      },
      confirmButton = {
        Button(
            onClick = { onConfirm(true) },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.testTag("confirm_delete_with_files"),
        ) {
          Text(stringResource(R.string.delete_with_files))
        }
      },
      dismissButton = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
          TextButton(
              onClick = { onConfirm(false) },
              modifier = Modifier.testTag("confirm_delete_keep_files"),
          ) {
            Text(stringResource(R.string.delete_keep_files))
          }
        }
      },
  )
}
