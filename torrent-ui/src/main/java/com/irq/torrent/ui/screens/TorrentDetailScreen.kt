package com.irq.torrent.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.PeerInfoModel
import com.irq.torrent.core.model.SourceAvailabilityStatus
import com.irq.torrent.core.model.StallReason
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TorrentTask
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.model.TrackerStatus
import com.irq.torrent.core.tracker.TrackerPrivacySanitizer
import com.irq.torrent.diagnostics.TorrentDiagnosticsState
import com.irq.torrent.ui.R
import com.irq.torrent.ui.components.TorrentFormatters
import com.irq.torrent.ui.components.sourceAvailabilityColor
import com.irq.torrent.ui.components.sourceAvailabilityMessage
import com.irq.torrent.ui.components.statusColor
import com.irq.torrent.ui.components.statusLabel
import com.irq.torrent.ui.theme.TorrentPalette
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TorrentDetailScreen(
    task: TorrentTask?,
    diagnostics: TorrentDiagnosticsState,
    trackers: List<TrackerInfo>,
    peers: List<PeerInfoModel>,
    onBack: () -> Unit,
    onTogglePause: (TorrentTask) -> Unit,
    onRestartTask: (String) -> Unit,
    onForceRecheck: (String) -> Unit,
    onForceReannounce: (String) -> Unit,
    onAddTracker: (String, String) -> Unit,
    onSetFilePriorities: (String, List<FilePriority>) -> Unit,
    onToggleSequential: (String, Boolean) -> Unit,
    onSetSpeedLimits: (String, Int, Int) -> Unit,
    onOpenLocation: (TorrentTask) -> Unit,
    onCopyHash: (String) -> Unit,
    onCopyReport: () -> Unit,
    onShareReport: () -> Unit,
    initialTab: Int = 0,
    modifier: Modifier = Modifier,
) {
  var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 3)) }
  var showSpeedDialog by remember { mutableStateOf(false) }

  Scaffold(
      modifier = modifier.fillMaxSize(),
      topBar = {
        TopAppBar(
            title = {
              Text(
                  text = task?.name ?: stringResource(R.string.details_title),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
              )
            },
            navigationIcon = {
              IconButton(onClick = onBack, modifier = Modifier.testTag("detail_back_button")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
              }
            },
        )
      },
  ) { innerPadding ->
    if (task == null) {
      Box(
          modifier = Modifier.fillMaxSize().padding(innerPadding),
          contentAlignment = Alignment.Center,
      ) {
        Text(stringResource(R.string.status_error))
      }
      return@Scaffold
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      val tabs =
          listOf(
              R.string.tab_overview,
              R.string.tab_files,
              R.string.tab_trackers_peers,
              R.string.tab_diagnostics,
          )
      PrimaryScrollableTabRow(selectedTabIndex = selectedTab) {
        tabs.forEachIndexed { index, titleRes ->
          Tab(
              selected = selectedTab == index,
              onClick = { selectedTab = index },
              text = { Text(stringResource(titleRes)) },
              modifier = Modifier.testTag("detail_tab_$index"),
          )
        }
      }

      Box(modifier = Modifier.fillMaxSize().widthIn(max = 760.dp)) {
        when (selectedTab) {
          0 -> {
            val isRunning = task.status.isActiveTransfer
            val effectiveSourceOverview =
                when {
                  task.status == TorrentStatus.WAITING_FOR_NETWORK ->
                      SourceAvailabilityStatus.NETWORK_UNAVAILABLE
                  task.status == TorrentStatus.COMPLETED || task.status == TorrentStatus.SEEDING ->
                      SourceAvailabilityStatus.COMPLETED
                  task.stallReason == StallReason.TRACKER_ACCESS_DENIED ->
                      SourceAvailabilityStatus.TRACKER_ACCESS_DENIED
                  else -> task.sourceAvailabilityStatus
                }
            val isAccessDenied =
                effectiveSourceOverview == SourceAvailabilityStatus.TRACKER_ACCESS_DENIED ||
                    effectiveSourceOverview == SourceAvailabilityStatus.PRIVATE_ACCESS_REQUIRED ||
                    task.stallReason == StallReason.TRACKER_ACCESS_DENIED
            val tint = if (isAccessDenied) MaterialTheme.colorScheme.error else statusColor(task.status)
            val awaitingMetadata =
                !task.metadataReceived &&
                    task.totalSize <= 0L &&
                    !isAccessDenied &&
                    task.status != TorrentStatus.FAILED &&
                    task.status != TorrentStatus.DISK_ERROR

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                  Column(
                      modifier = Modifier.fillMaxWidth().padding(16.dp),
                      verticalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                      Text(
                          text =
                              when {
                                isAccessDenied -> stringResource(R.string.status_access_denied)
                                awaitingMetadata -> stringResource(R.string.status_fetching_metadata)
                                else -> statusLabel(task.status)
                              },
                          style = MaterialTheme.typography.titleMedium,
                          color = tint,
                      )
                      Text(
                          text =
                              if (awaitingMetadata || isAccessDenied) "--"
                              else String.format(Locale.US, "%.1f%%", task.progress * 100f),
                          style = MaterialTheme.typography.titleMedium,
                          color = tint,
                      )
                    }
                    if (awaitingMetadata && isRunning && !isAccessDenied) {
                      LinearProgressIndicator(
                          modifier = Modifier.fillMaxWidth().height(8.dp),
                          color = tint,
                      )
                    } else {
                      LinearProgressIndicator(
                          progress = {
                            if (awaitingMetadata || isAccessDenied) 0f else task.progress.coerceIn(0f, 1f)
                          },
                          modifier = Modifier.fillMaxWidth().height(8.dp),
                          color = tint,
                      )
                    }
                    Text(
                        text =
                            when {
                              isAccessDenied -> sourceAvailabilityMessage(effectiveSourceOverview)
                              awaitingMetadata -> stringResource(R.string.status_fetching_metadata)
                              else ->
                                  "${TorrentFormatters.formatBytes(task.downloadedBytes)} / ${TorrentFormatters.formatBytes(task.totalSize)} • ${stringResource(R.string.label_pieces_format, task.completedPieces, task.totalPieces)}"
                            },
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text =
                            "↓ ${TorrentFormatters.formatSpeed(task.downloadSpeedBytesPerSec)}  •  ↑ ${TorrentFormatters.formatSpeed(task.uploadSpeedBytesPerSec)}  •  ${stringResource(R.string.label_eta)}: ${TorrentFormatters.formatEta(task.etaSeconds, stringResource(R.string.label_eta_unknown))}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Text(
                          text = "SHA-1: ${task.infoHash}",
                          style =
                              MaterialTheme.typography.labelSmall.copy(
                                  textDirection = androidx.compose.ui.text.style.TextDirection.Ltr
                              ),
                          modifier = Modifier.weight(1f),
                      )
                      IconButton(onClick = { onCopyHash(task.infoHash) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.action_copy_hash))
                      }
                    }
                    Text(
                        text = task.publicDisplayPath ?: task.savePath,
                        style =
                            MaterialTheme.typography.labelSmall.copy(
                                textDirection = androidx.compose.ui.text.style.TextDirection.Ltr
                            ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }

              item {
                val effectiveSource =
                    when {
                      task.status == TorrentStatus.WAITING_FOR_NETWORK ->
                          SourceAvailabilityStatus.NETWORK_UNAVAILABLE
                      task.status == TorrentStatus.COMPLETED || task.status == TorrentStatus.SEEDING ->
                          SourceAvailabilityStatus.COMPLETED
                      task.stallReason == StallReason.TRACKER_ACCESS_DENIED ->
                          SourceAvailabilityStatus.TRACKER_ACCESS_DENIED
                      else -> task.sourceAvailabilityStatus
                    }
                val sourceColor = sourceAvailabilityColor(effectiveSource)
                val privacyText =
                    when (task.isPrivateTorrent ?: diagnostics.isPrivateTorrent) {
                      true -> stringResource(R.string.label_private_torrent)
                      false -> stringResource(R.string.label_public_torrent)
                      null -> stringResource(R.string.label_unknown_privacy)
                    }
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                  Column(
                      modifier = Modifier.fillMaxWidth().padding(16.dp),
                      verticalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Text(
                          text = stringResource(R.string.diag_source_availability),
                          style = MaterialTheme.typography.titleSmall,
                          color = MaterialTheme.colorScheme.primary,
                      )
                      Text(
                          text = privacyText,
                          style = MaterialTheme.typography.labelMedium,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                    Text(
                        text = sourceAvailabilityMessage(effectiveSource),
                        style = MaterialTheme.typography.bodyMedium,
                        color = sourceColor,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                      OutlinedButton(
                          onClick = { selectedTab = 3 },
                          modifier = Modifier.testTag("detail_technical_details_button"),
                      ) {
                        Text(stringResource(R.string.action_technical_details))
                      }
                      FilledTonalButton(
                          onClick = onCopyReport,
                          modifier = Modifier.testTag("detail_copy_diag_report_button"),
                      ) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_copy_diag_report))
                      }
                    }
                  }
                }
              }

              item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                  Column(
                      modifier = Modifier.fillMaxWidth().padding(16.dp),
                      verticalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                      FilledTonalButton(onClick = { onTogglePause(task) }) {
                        Icon(if (isRunning) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (isRunning) stringResource(R.string.action_pause) else stringResource(R.string.action_resume))
                      }
                      OutlinedButton(
                          onClick = { onRestartTask(task.infoHash) },
                          modifier = Modifier.testTag("detail_restart_button"),
                      ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_restart))
                      }
                      OutlinedButton(onClick = { onForceRecheck(task.infoHash) }) {
                        Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_recheck))
                      }
                      OutlinedButton(onClick = { onForceReannounce(task.infoHash) }) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_reannounce))
                      }
                      OutlinedButton(onClick = { onOpenLocation(task) }) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_open_location))
                      }
                      OutlinedButton(onClick = { showSpeedDialog = true }) {
                        Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.speed_limits_btn))
                      }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Text(stringResource(R.string.add_sequential), style = MaterialTheme.typography.bodyLarge)
                      Switch(
                          checked = task.isSequential,
                          onCheckedChange = { onToggleSequential(task.infoHash, it) },
                      )
                    }
                  }
                }
              }
            }
          }

          1 -> {
            val priorities = task.files.map { it.priority }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              itemsIndexed(task.files, key = { idx, f -> "${idx}_${f.path}" }) { index, file ->
                val selected = file.priority != FilePriority.IGNORE
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                  Row(
                      modifier = Modifier.fillMaxWidth().padding(12.dp),
                      verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = { checked ->
                          val updated = priorities.toMutableList()
                          if (index in updated.indices) {
                            updated[index] = if (checked) FilePriority.NORMAL else FilePriority.IGNORE
                            onSetFilePriorities(task.infoHash, updated)
                          }
                        },
                    )
                    Column(modifier = Modifier.weight(1f)) {
                      Text(file.path, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                      Text(
                          text =
                              "${TorrentFormatters.formatBytes(file.downloadedBytes)} / ${TorrentFormatters.formatBytes(file.size)} (${(file.progress * 100).toInt()}%)",
                          style = MaterialTheme.typography.labelSmall,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                    if (selected) {
                      TextButton(
                          onClick = {
                            val updated = priorities.toMutableList()
                            if (index in updated.indices) {
                              updated[index] =
                                  when (file.priority) {
                                    FilePriority.NORMAL -> FilePriority.HIGH
                                    FilePriority.HIGH -> FilePriority.LOW
                                    else -> FilePriority.NORMAL
                                  }
                              onSetFilePriorities(task.infoHash, updated)
                            }
                          }
                      ) {
                        Text(
                            when (file.priority) {
                              FilePriority.HIGH -> stringResource(R.string.priority_high)
                              FilePriority.LOW -> stringResource(R.string.priority_low)
                              else -> stringResource(R.string.priority_normal)
                            }
                        )
                      }
                    }
                  }
                }
              }
            }
          }

          2 -> {
            var newTrackerUrl by remember { mutableStateOf("") }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                  OutlinedTextField(
                      value = newTrackerUrl,
                      onValueChange = { newTrackerUrl = it },
                      placeholder = { Text(stringResource(R.string.add_tracker_hint)) },
                      textStyle =
                          androidx.compose.material3.LocalTextStyle.current.copy(
                              textDirection = androidx.compose.ui.text.style.TextDirection.Ltr
                          ),
                      modifier = Modifier.weight(1f),
                      singleLine = true,
                  )
                  Button(
                      onClick = {
                        if (newTrackerUrl.isNotBlank()) {
                          onAddTracker(task.infoHash, newTrackerUrl.trim())
                          newTrackerUrl = ""
                        }
                      }
                  ) {
                    Text(stringResource(R.string.add_tracker_btn))
                  }
                }
              }

              item {
                Text(
                    text = "${stringResource(R.string.tab_trackers_peers)} (${trackers.size})",
                    style = MaterialTheme.typography.titleMedium,
                )
              }

              if (trackers.isEmpty()) {
                item {
                  Text(stringResource(R.string.no_trackers), style = MaterialTheme.typography.bodyMedium)
                }
              } else {
                items(trackers) { tracker ->
                  val color =
                      when (tracker.status) {
                        TrackerStatus.WORKING -> TorrentPalette.Emerald
                        TrackerStatus.FAILED -> TorrentPalette.Amber
                        TrackerStatus.UPDATING -> MaterialTheme.colorScheme.primary
                        TrackerStatus.DISABLED -> MaterialTheme.colorScheme.onSurfaceVariant
                      }
                  val safeUrl = TrackerPrivacySanitizer.sanitizeUrl(tracker.url)
                  val safeMsg = TrackerPrivacySanitizer.sanitizeText(tracker.message)
                  ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                      Text(
                          text = safeUrl,
                          style =
                              MaterialTheme.typography.labelMedium.copy(
                                  textDirection = androidx.compose.ui.text.style.TextDirection.Ltr
                              ),
                      )
                      val minAnnounceStr =
                          if (tracker.minAnnounceSec > 0) "min=${tracker.minAnnounceSec}s" else "min=-"
                      val nextAnnounceStr =
                          if (tracker.nextAnnounceSec > 0) "next=${tracker.nextAnnounceSec}s" else "next=-"
                      Text(
                          text =
                              "${tracker.status} • ${tracker.errorClassification} • ${safeMsg.ifBlank { "Tier ${tracker.tier}" }} • $nextAnnounceStr • $minAnnounceStr • fails=${tracker.failsCount}",
                          style = MaterialTheme.typography.labelSmall,
                          color = color,
                      )
                    }
                  }
                }
              }

              item {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "${stringResource(R.string.label_peers)} (${peers.size})",
                    style = MaterialTheme.typography.titleMedium,
                )
              }

              if (peers.isEmpty()) {
                item {
                  Text(stringResource(R.string.no_peers), style = MaterialTheme.typography.bodyMedium)
                }
              } else {
                items(peers) { peer ->
                  ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                      Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${peer.ip} • ${if (peer.isUtp) "uTP" else "TCP"} • ${if (peer.isIpV6) "IPv6" else "IPv4"}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        val extLabel = if (peer.supportsExtensions) "BEP-10/ut_metadata" else "No Ext"
                        val hsLabel = if (peer.isHandshakeComplete) "Handshake OK" else "Handshaking"
                        Text(
                            text = "${peer.client.ifBlank { "Unknown client" }} • $hsLabel • $extLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                      }
                      Column(horizontalAlignment = Alignment.End) {
                        Text(
                            "↓ ${TorrentFormatters.formatSpeed(peer.downloadSpeedBytesPerSec)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            "↑ ${TorrentFormatters.formatSpeed(peer.uploadSpeedBytesPerSec)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TorrentPalette.Emerald,
                        )
                      }
                    }
                  }
                }
              }
            }
          }

          3 -> {
            TorrentDiagnosticsTab(
                diagnostics = diagnostics,
                onCopyReport = onCopyReport,
                onShareReport = onShareReport,
            )
          }
        }
      }
    }
  }

  if (showSpeedDialog && task != null) {
    var dlInput by remember { mutableStateOf("0") }
    var ulInput by remember { mutableStateOf("0") }
    AlertDialog(
        onDismissRequest = { showSpeedDialog = false },
        title = { Text(stringResource(R.string.speed_limits_btn)) },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = dlInput,
                onValueChange = { dlInput = it.filter { ch -> ch.isDigit() } },
                label = { Text(stringResource(R.string.settings_dl_limit)) },
                singleLine = true,
            )
            OutlinedTextField(
                value = ulInput,
                onValueChange = { ulInput = it.filter { ch -> ch.isDigit() } },
                label = { Text(stringResource(R.string.settings_ul_limit)) },
                singleLine = true,
            )
          }
        },
        confirmButton = {
          Button(
              onClick = {
                onSetSpeedLimits(task.infoHash, dlInput.toIntOrNull() ?: 0, ulInput.toIntOrNull() ?: 0)
                showSpeedDialog = false
              }
          ) {
            Text(stringResource(R.string.save))
          }
        },
        dismissButton = {
          TextButton(onClick = { showSpeedDialog = false }) { Text(stringResource(R.string.cancel)) }
        },
    )
  }
}
