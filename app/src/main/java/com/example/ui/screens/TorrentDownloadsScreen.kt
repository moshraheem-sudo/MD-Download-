@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaDownload
import com.example.data.model.MediaType
import com.example.data.model.TorrentEntity
import com.example.data.model.TorrentState
import com.example.engine.torrent.TorrentViewModel
import com.example.util.FormatUtils
import org.json.JSONArray
import java.io.File

@Composable
fun TorrentDownloadsScreen(
    torrents: List<TorrentEntity>,
    torrentViewModel: TorrentViewModel,
    onOpenMedia: (MediaDownload) -> Unit,
    modifier: Modifier = Modifier
) {
    var statusFilter by remember { mutableIntStateOf(0) } // 0=All, 1=Active, 2=Paused, 3=Completed, 4=Queued, 5=Failed, 6=Seeding
    var detailTorrent by remember { mutableStateOf<TorrentEntity?>(null) }
    var deleteCandidate by remember { mutableStateOf<TorrentEntity?>(null) }

    val filtered = remember(torrents, statusFilter) {
        when (statusFilter) {
            1 -> torrents.filter { it.state == TorrentState.DOWNLOADING.name || it.state == TorrentState.FETCHING_METADATA.name }
            2 -> torrents.filter { it.state == TorrentState.PAUSED.name }
            3 -> torrents.filter { it.state == TorrentState.COMPLETED.name }
            4 -> torrents.filter { it.state == TorrentState.QUEUED.name }
            5 -> torrents.filter { it.state == TorrentState.FAILED.name }
            6 -> torrents.filter { it.state == TorrentState.SEEDING.name }
            else -> torrents
        }
    }

    val filterLabels = listOf(
        "الكل",
        "الجارية",
        "المتوقفة",
        "المكتملة",
        "قيد الانتظار",
        "الفاشلة",
        "Seeding"
    )

    Column(modifier = modifier.fillMaxSize()) {
        // Batch Controls (Pause All / Resume All)
        if (torrents.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { torrentViewModel.pauseAll() },
                    modifier = Modifier.weight(1f).height(36.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("إيقاف الكل", fontSize = 11.5.sp, maxLines = 1)
                }
                OutlinedButton(
                    onClick = { torrentViewModel.resumeAll() },
                    modifier = Modifier.weight(1f).height(36.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("استئناف الكل", fontSize = 11.5.sp, maxLines = 1)
                }
            }
        }

        // 7 Category Filter Chips
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(filterLabels.size) { idx ->
                FilterChip(
                    selected = statusFilter == idx,
                    onClick = { statusFilter = idx },
                    label = { Text(filterLabels[idx], fontSize = 11.sp, maxLines = 1) }
                )
            }
        }

        if (filtered.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Default.FolderZip,
                    contentDescription = null,
                    modifier = Modifier.size(44.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "لا توجد تنزيلات تورنت في هذا التصنيف",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filtered, key = { it.infoHash }) { item ->
                    TorrentDownloadCard(
                        item = item,
                        onPause = { torrentViewModel.pause(item.infoHash) },
                        onResume = { torrentViewModel.resume(item.infoHash) },
                        onCancel = { torrentViewModel.cancel(item.infoHash, deleteFiles = false) },
                        onRecheck = { torrentViewModel.recheckHash(item.infoHash) },
                        onOpenFiles = { detailTorrent = item },
                        onDetails = { detailTorrent = item },
                        onDeleteRequest = { deleteCandidate = item }
                    )
                }
            }
        }
    }

    detailTorrent?.let { selected ->
        val latest = torrents.firstOrNull { it.infoHash == selected.infoHash } ?: selected
        TorrentDetailsDialog(
            torrent = latest,
            torrentViewModel = torrentViewModel,
            onOpenMedia = onOpenMedia,
            onDismiss = { detailTorrent = null }
        )
    }

    deleteCandidate?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("حذف مهمة التورنت", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "هل تريد حذف «${target.name}» من القائمة فقط أم مع حذف الملفات المحملة من الجهاز؟",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        torrentViewModel.cancel(target.infoHash, deleteFiles = true)
                        deleteCandidate = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("حذف المهمة والملفات")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { deleteCandidate = null }) {
                        Text("تراجع")
                    }
                    TextButton(
                        onClick = {
                            torrentViewModel.cancel(target.infoHash, deleteFiles = false)
                            deleteCandidate = null
                        }
                    ) {
                        Text("المهمة فقط")
                    }
                }
            }
        )
    }
}

@Composable
private fun TorrentDownloadCard(
    item: TorrentEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRecheck: () -> Unit,
    onOpenFiles: () -> Unit,
    onDetails: () -> Unit,
    onDeleteRequest: () -> Unit
) {
    val stateMeta = when (item.state) {
        TorrentState.DOWNLOADING.name -> "جاري التنزيل" to MaterialTheme.colorScheme.primary
        TorrentState.FETCHING_METADATA.name -> "جلب البيانات" to MaterialTheme.colorScheme.primary
        TorrentState.PAUSED.name -> "متوقف مؤقتاً" to Color(0xFFF59E0B)
        TorrentState.COMPLETED.name -> "مكتمل" to Color(0xFF10B981)
        TorrentState.SEEDING.name -> "مشاركة (Seeding)" to Color(0xFF10B981)
        TorrentState.QUEUED.name -> "قيد الانتظار" to MaterialTheme.colorScheme.secondary
        TorrentState.FAILED.name -> "فشل" to MaterialTheme.colorScheme.error
        TorrentState.CANCELLED.name -> "ملغي" to MaterialTheme.colorScheme.onSurfaceVariant
        else -> item.state to MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onDetails() }
            .testTag("torrent_card_${item.infoHash}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.FolderZip,
                    contentDescription = null,
                    tint = stateMeta.second,
                    modifier = Modifier.size(20.dp)
                )
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.5.sp),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = stateMeta.second.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = stateMeta.first,
                        color = stateMeta.second,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        maxLines = 1
                    )
                }
            }

            val isConnecting = item.progressPercent == 0 &&
                (item.state == TorrentState.DOWNLOADING.name || item.state == TorrentState.FETCHING_METADATA.name)
            if (isConnecting) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = stateMeta.second
                )
            } else {
                LinearProgressIndicator(
                    progress = { (item.progressPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = stateMeta.second
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        text = "${item.progressPercent}% • ${FormatUtils.formatBytes(item.downloadedBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "S:${item.seeders} • P:${item.peers}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val etaText = if (item.etaSeconds >= 0) "${item.etaSeconds / 60}m ${item.etaSeconds % 60}s" else "--:--"
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        text = "↓ ${item.downloadRateBytesPerSec / 1024} KB/s  ↑ ${item.uploadRateBytesPerSec / 1024} KB/s  • $etaText",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // Direct Action Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.state == TorrentState.DOWNLOADING.name || item.state == TorrentState.FETCHING_METADATA.name || item.state == TorrentState.SEEDING.name) {
                        IconButton(onClick = onPause, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Pause, contentDescription = "Pause", modifier = Modifier.size(18.dp))
                        }
                    } else if (item.state == TorrentState.PAUSED.name || item.state == TorrentState.FAILED.name || item.state == TorrentState.QUEUED.name) {
                        IconButton(onClick = onResume, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Resume/Retry", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    IconButton(onClick = onRecheck, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "Recheck", modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = onOpenFiles, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "Open Files", modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = onDetails, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Info, contentDescription = "Details", modifier = Modifier.size(17.dp))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.state != TorrentState.COMPLETED.name && item.state != TorrentState.SEEDING.name) {
                        IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Cancel, contentDescription = "Cancel", modifier = Modifier.size(17.dp))
                        }
                    }
                    IconButton(onClick = onDeleteRequest, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }

            if (!item.errorMessage.isNullOrBlank()) {
                Text(
                    text = item.errorMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2
                )
            }
        }
    }
}

@Composable
fun TorrentDetailsDialog(
    torrent: TorrentEntity,
    torrentViewModel: TorrentViewModel,
    onOpenMedia: (MediaDownload) -> Unit,
    onDismiss: () -> Unit
) {
    val files by torrentViewModel.observeFiles(torrent.infoHash).collectAsState(initial = emptyList())
    var detailTab by remember { mutableIntStateOf(0) }
    val trackers = remember(torrent.trackersJson) {
        runCatching {
            val arr = JSONArray(torrent.trackersJson)
            (0 until arr.length()).map { arr.getString(it) }
        }.getOrDefault(emptyList())
    }
    val livePeers = remember(torrent.infoHash, torrent.peers, detailTab) {
        if (detailTab == 2) torrentViewModel.getLivePeers(torrent.infoHash) else emptyList()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(
                    text = torrent.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth().height(360.dp)) {
                SecondaryTabRow(selectedTabIndex = detailTab) {
                    Tab(selected = detailTab == 0, onClick = { detailTab = 0 }, text = { Text("الملفات (${files.size})", fontSize = 11.sp) })
                    Tab(selected = detailTab == 1, onClick = { detailTab = 1 }, text = { Text("المتتبعات (${trackers.size})", fontSize = 11.sp) })
                    Tab(selected = detailTab == 2, onClick = { detailTab = 2 }, text = { Text("الأقران (${livePeers.size})", fontSize = 11.sp) })
                }

                Spacer(modifier = Modifier.height(8.dp))

                when (detailTab) {
                    0 -> {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(files, key = { it.fileIndex }) { f ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                            Text(
                                                text = f.relativePath,
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = FormatUtils.formatBytes(f.sizeBytes),
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    val nextPrio = when (f.priority) {
                                        0 -> 4
                                        4 -> 7
                                        else -> 0
                                    }
                                    val prioLabel = when (f.priority) {
                                        0 -> "تخطي"
                                        7 -> "عالية"
                                        else -> "عادي"
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.clickable {
                                            torrentViewModel.setFilePriority(torrent.infoHash, f.fileIndex, nextPrio)
                                        }
                                    ) {
                                        Text(prioLabel, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                    }

                                    val localFile = File(torrent.saveDir, f.relativePath)
                                    if (localFile.exists() && localFile.length() > 0L && (f.mimeCategory == "VIDEO" || f.mimeCategory == "AUDIO" || f.mimeCategory == "IMAGE")) {
                                        IconButton(
                                            onClick = {
                                                val mt = when (f.mimeCategory) {
                                                    "AUDIO" -> MediaType.AUDIO
                                                    "IMAGE" -> MediaType.IMAGE
                                                    else -> MediaType.VIDEO
                                                }
                                                onOpenMedia(
                                                    MediaDownload(
                                                        title = localFile.nameWithoutExtension,
                                                        sourceUrl = torrent.sourceUri,
                                                        downloadUrl = localFile.absolutePath,
                                                        mediaType = mt,
                                                        quality = "Torrent",
                                                        containerFormat = localFile.extension.ifBlank { "mp4" },
                                                        thumbnailUrl = null,
                                                        localFilePath = localFile.absolutePath,
                                                        totalBytes = localFile.length(),
                                                        downloadedBytes = localFile.length(),
                                                        progressPercent = 100,
                                                        status = DownloadStatus.COMPLETED
                                                    )
                                                )
                                                onDismiss()
                                            },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "Open", modifier = Modifier.size(18.dp), tint = Color(0xFF10B981))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        if (trackers.isEmpty()) {
                            Text("لا توجد متتبعات مسجلة — يعتمد على DHT/PEX", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(trackers) { tr ->
                                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                        Text(tr, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        if (livePeers.isEmpty()) {
                            Text("لا يوجد أقران متصلون حالياً", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(livePeers) { p ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                            Text("${p.ip} (${p.client})", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("↓${p.downSpeedBytes / 1024}KB/s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { torrentViewModel.recheckHash(torrent.infoHash) }) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("تحقق")
                }
                TextButton(onClick = onDismiss) {
                    Text("إغلاق")
                }
            }
        }
    )
}
