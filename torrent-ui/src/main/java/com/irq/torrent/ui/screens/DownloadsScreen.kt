package com.irq.torrent.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.irq.torrent.core.model.SessionHealthSnapshot
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TorrentTask
import com.irq.torrent.ui.R
import com.irq.torrent.ui.components.DeleteTorrentDialog
import com.irq.torrent.ui.components.TelemetryHeaderCard
import com.irq.torrent.ui.components.TorrentTaskCard
import com.irq.torrent.ui.viewmodel.TorrentFilter

@Composable
fun DownloadsScreen(
    tasks: List<TorrentTask>,
    sessionHealth: SessionHealthSnapshot,
    selectedFilter: TorrentFilter,
    onSelectFilter: (TorrentFilter) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onTogglePause: (TorrentTask) -> Unit,
    onOpenLocation: (TorrentTask) -> Unit,
    onOpenDetails: (TorrentTask) -> Unit,
    onDeleteTask: (TorrentTask, Boolean) -> Unit,
    onNavigateAdd: () -> Unit,
    onOpenTechnicalDetails: (TorrentTask) -> Unit = {},
    onCopyDiagnostics: (TorrentTask) -> Unit = {},
    modifier: Modifier = Modifier,
) {
  var pendingDeleteTask by remember { mutableStateOf<TorrentTask?>(null) }

  val activeCount = tasks.count { it.status.isActiveTransfer }
  val totalDl = tasks.sumOf { it.downloadSpeedBytesPerSec }
  val totalUl = tasks.sumOf { it.uploadSpeedBytesPerSec }

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().widthIn(max = 760.dp),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      item {
        TelemetryHeaderCard(
            sessionHealth = sessionHealth,
            activeCount = activeCount,
            totalDownloadRate = totalDl,
            totalUploadRate = totalUl,
            onPauseAll = onPauseAll,
            onResumeAll = onResumeAll,
        )
      }

      item {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          val filters =
              listOf(
                  TorrentFilter.ALL to R.string.filter_all,
                  TorrentFilter.ACTIVE to R.string.filter_active,
                  TorrentFilter.PAUSED to R.string.filter_paused,
                  TorrentFilter.ERROR to R.string.filter_error,
              )
          items(filters) { (filterItem, labelRes) ->
            FilterChip(
                selected = selectedFilter == filterItem,
                onClick = { onSelectFilter(filterItem) },
                label = { Text(stringResource(labelRes)) },
                modifier = Modifier.testTag("filter_${filterItem.name.lowercase()}"),
            )
          }
        }
      }

      if (tasks.isEmpty()) {
        item {
          Column(
              modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 16.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_torrents),
                contentDescription = stringResource(R.string.empty_downloads_title),
                modifier =
                    Modifier.fillMaxWidth(0.68f)
                        .height(136.dp)
                        .clip(RoundedCornerShape(20.dp)),
                contentScale = ContentScale.Crop,
            )
            Text(
                text = stringResource(R.string.empty_downloads_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.empty_downloads_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onNavigateAdd,
                modifier = Modifier.testTag("empty_add_torrent_button"),
            ) {
              Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.size(6.dp))
              Text(stringResource(R.string.add_torrent_title))
            }
          }
        }
      } else {
        items(tasks, key = { it.infoHash }) { task ->
          TorrentTaskCard(
              task = task,
              onPauseResume = { onTogglePause(task) },
              onOpenLocation = { onOpenLocation(task) },
              onOpenDetails = { onOpenDetails(task) },
              onDelete = { pendingDeleteTask = task },
              onTechnicalDetails = { onOpenTechnicalDetails(task) },
              onCopyDiagnostics = { onCopyDiagnostics(task) },
          )
        }
      }

      item { Spacer(modifier = Modifier.height(72.dp)) }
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
