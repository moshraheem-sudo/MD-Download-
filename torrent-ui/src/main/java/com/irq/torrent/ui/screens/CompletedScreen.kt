package com.irq.torrent.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TorrentTask
import com.irq.torrent.ui.R
import com.irq.torrent.ui.components.DeleteTorrentDialog
import com.irq.torrent.ui.components.TorrentFormatters
import com.irq.torrent.ui.theme.TorrentPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CompletedScreen(
    completedTasks: List<TorrentTask>,
    onOpenFile: (TorrentTask) -> Unit,
    onOpenLocation: (TorrentTask) -> Unit,
    onShareFile: (TorrentTask) -> Unit,
    onCopyPath: (TorrentTask) -> Unit,
    onToggleSeeding: (TorrentTask, Boolean) -> Unit,
    onOpenDetails: (TorrentTask) -> Unit,
    onDeleteTask: (TorrentTask, Boolean) -> Unit,
    defaultSaveFolderLabel: String = "Download/IRQ Torrent/",
    modifier: Modifier = Modifier,
) {
  var pendingDeleteTask by remember { mutableStateOf<TorrentTask?>(null) }

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    if (completedTasks.isEmpty()) {
      Column(
          modifier = Modifier.fillMaxSize().widthIn(max = 520.dp).padding(32.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
      ) {
        Icon(
            imageVector = Icons.Default.TaskAlt,
            contentDescription = null,
            tint = TorrentPalette.Emerald,
            modifier = Modifier.size(64.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.empty_completed_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.empty_completed_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
      }
    } else {
      LazyColumn(
          modifier = Modifier.fillMaxSize().widthIn(max = 760.dp),
          contentPadding = PaddingValues(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        items(completedTasks, key = { it.infoHash }) { task ->
          var expanded by remember { mutableStateOf(false) }
          val isSeeding = task.status == TorrentStatus.SEEDING
          val selectedFiles = task.files.filter { it.priority != FilePriority.IGNORE }

          ElevatedCard(
              modifier = Modifier.fillMaxWidth().testTag("completed_card_${task.infoHash}"),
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
                Column(modifier = Modifier.weight(1f)) {
                  Row(
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = stringResource(R.string.label_verified),
                        tint = TorrentPalette.Emerald,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = task.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                  }
                  Spacer(modifier = Modifier.height(4.dp))
                  Text(
                      text =
                          "${TorrentFormatters.formatBytes(task.totalSize)} • ${task.publicDisplayPath ?: defaultSaveFolderLabel}",
                      style = MaterialTheme.typography.labelMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      maxLines = 2,
                      overflow = TextOverflow.Ellipsis,
                  )
                }
                IconButton(
                    onClick = { onOpenDetails(task) },
                    modifier = Modifier.size(48.dp),
                ) {
                  Icon(Icons.Default.Info, contentDescription = stringResource(R.string.action_details))
                }
              }

              FlowRow(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                FilledTonalButton(
                    onClick = { onOpenFile(task) },
                    modifier = Modifier.testTag("completed_open_file_${task.infoHash}"),
                ) {
                  Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(stringResource(R.string.action_open_file))
                }
                OutlinedButton(
                    onClick = { onOpenLocation(task) },
                    modifier = Modifier.testTag("completed_open_location_${task.infoHash}"),
                ) {
                  Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(stringResource(R.string.action_open_location))
                }
                OutlinedButton(
                    onClick = { onShareFile(task) },
                    modifier = Modifier.testTag("completed_share_${task.infoHash}"),
                ) {
                  Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(stringResource(R.string.action_share))
                }
                OutlinedButton(
                    onClick = { onCopyPath(task) },
                    modifier = Modifier.testTag("completed_copy_path_${task.infoHash}"),
                ) {
                  Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(stringResource(R.string.action_copy_path))
                }
              }

              HorizontalDivider()

              Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
              ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Switch(
                      checked = isSeeding,
                      onCheckedChange = { onToggleSeeding(task, it) },
                  )
                  Text(
                      text =
                          if (isSeeding) stringResource(R.string.status_seeding)
                          else stringResource(R.string.action_seed_off),
                      style = MaterialTheme.typography.bodyMedium,
                  )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                  if (selectedFiles.size > 1) {
                    IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(48.dp)) {
                      Icon(
                          imageVector =
                              if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                          contentDescription = stringResource(R.string.tab_files),
                      )
                    }
                  }
                  IconButton(
                      onClick = { pendingDeleteTask = task },
                      modifier = Modifier.size(48.dp),
                  ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = MaterialTheme.colorScheme.error,
                    )
                  }
                }
              }

              AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  selectedFiles.forEach { file ->
                    Text(
                        text = "• ${file.path} (${TorrentFormatters.formatBytes(file.size)})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  pendingDeleteTask?.let { task ->
    DeleteTorrentDialog(
        torrentName = task.name,
        onDismiss = { pendingDeleteTask = null },
        onConfirm = { deleteFiles ->
          onDeleteTask(task, deleteFiles)
          pendingDeleteTask = null
        },
    )
  }
}
