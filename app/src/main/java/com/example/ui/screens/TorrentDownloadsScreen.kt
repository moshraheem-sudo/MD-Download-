@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import com.example.data.model.TorrentDiagnosticsSnapshot
import com.example.data.model.TorrentEntity
import com.example.data.model.TorrentState
import com.example.engine.torrent.TorrentViewModel
import com.example.util.FormatUtils
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TorrentDownloadsScreen(
    torrents: List<TorrentEntity>,
    torrentViewModel: TorrentViewModel,
    onOpenMedia: (MediaDownload) -> Unit,
    modifier: Modifier = Modifier
) {
    var statusFilter by remember { mutableIntStateOf(0) } // 0=All, 1=Active, 2=Paused, 3=Completed, 4=Queued, 5=Failed/Error, 6=Seeding
    var detailTorrent by remember { mutableStateOf<TorrentEntity?>(null) }
    var deleteCandidate by remember { mutableStateOf<TorrentEntity?>(null) }
    var diagnosticsTargetHash by remember { mutableStateOf<String?>(null) }
    var showDiagnostics by remember { mutableStateOf(false) }
    val diagnosticsSnapshot by torrentViewModel.diagnostics.collectAsState()

    LaunchedEffect(showDiagnostics, diagnosticsTargetHash) {
        if (showDiagnostics) torrentViewModel.watchDiagnostics(diagnosticsTargetHash)
        else torrentViewModel.stopWatchingDiagnostics()
    }

    val filtered = remember(torrents, statusFilter) {
        when (statusFilter) {
            1 -> torrents.filter {
                it.state == TorrentState.DOWNLOADING.name ||
                    it.state == TorrentState.FETCHING_METADATA.name ||
                    it.state == TorrentState.FINDING_PEERS.name ||
                    it.state == TorrentState.CONNECTING.name ||
                    it.state == TorrentState.CHECKING_FILES.name ||
                    it.state == TorrentState.STALLED.name
            }
            2 -> torrents.filter { it.state == TorrentState.PAUSED.name }
            3 -> torrents.filter { it.state == TorrentState.COMPLETED.name }
            4 -> torrents.filter { it.state == TorrentState.QUEUED.name || it.state == TorrentState.INITIALIZING.name }
            5 -> torrents.filter { it.state == TorrentState.FAILED.name || it.state == TorrentState.ERROR.name }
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
        "الأخطاء",
        "Seeding"
    )

    Column(modifier = modifier.fillMaxSize()) {
        // Batch Controls + Engine Diagnostics Button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (torrents.isNotEmpty()) {
                OutlinedButton(
                    onClick = { torrentViewModel.pauseAll() },
                    modifier = Modifier.weight(1f).height(36.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("إيقاف الكل", fontSize = 11.sp, maxLines = 1)
                }
                OutlinedButton(
                    onClick = { torrentViewModel.resumeAll() },
                    modifier = Modifier.weight(1f).height(36.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("استئناف الكل", fontSize = 11.sp, maxLines = 1)
                }
            }
            OutlinedButton(
                onClick = {
                    diagnosticsTargetHash = torrents.firstOrNull()?.infoHash
                    showDiagnostics = true
                },
                modifier = Modifier.height(36.dp).testTag("torrent_diagnostics_btn"),
                contentPadding = PaddingValues(horizontal = 10.dp)
            ) {
                Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("التشخيص", fontSize = 11.sp, maxLines = 1)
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
                        onReannounce = { torrentViewModel.reannounce(item.infoHash) },
                        onOpenFiles = { detailTorrent = item },
                        onDetails = { detailTorrent = item },
                        onDiagnostics = {
                            diagnosticsTargetHash = item.infoHash
                            showDiagnostics = true
                        },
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
            onOpenDiagnostics = {
                diagnosticsTargetHash = latest.infoHash
                showDiagnostics = true
            },
            onDismiss = { detailTorrent = null }
        )
    }

    if (showDiagnostics) {
        TorrentDiagnosticsDialog(
            snapshot = diagnosticsSnapshot ?: TorrentDiagnosticsSnapshot(),
            onDismiss = { showDiagnostics = false }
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
    onReannounce: () -> Unit,
    onOpenFiles: () -> Unit,
    onDetails: () -> Unit,
    onDiagnostics: () -> Unit,
    onDeleteRequest: () -> Unit
) {
    val stateMeta = when (item.state) {
        TorrentState.INITIALIZING.name -> "جاري التهيئة" to MaterialTheme.colorScheme.secondary
        TorrentState.FETCHING_METADATA.name -> "جلب البيانات الوصفية" to MaterialTheme.colorScheme.primary
        TorrentState.FINDING_PEERS.name -> "البحث عن المصادر" to MaterialTheme.colorScheme.primary
        TorrentState.CONNECTING.name -> "جاري الاتصال بالأقران" to MaterialTheme.colorScheme.primary
        TorrentState.CHECKING_FILES.name, TorrentState.CHECKING.name -> "فحص الملفات" to MaterialTheme.colorScheme.secondary
        TorrentState.DOWNLOADING.name -> "جاري التنزيل" to MaterialTheme.colorScheme.primary
        TorrentState.STALLED.name -> "متوقف عن النقل (Stalled)" to Color(0xFFF59E0B)
        TorrentState.PAUSED.name -> "متوقف مؤقتاً" to Color(0xFFF59E0B)
        TorrentState.QUEUED.name -> "في قائمة الانتظار" to MaterialTheme.colorScheme.secondary
        TorrentState.COMPLETED.name -> "مكتمل" to Color(0xFF10B981)
        TorrentState.SEEDING.name -> "مشاركة (Seeding)" to Color(0xFF10B981)
        TorrentState.FAILED.name, TorrentState.ERROR.name -> "خطأ في التنزيل" to MaterialTheme.colorScheme.error
        TorrentState.CANCELLED.name -> "ملغي" to MaterialTheme.colorScheme.onSurfaceVariant
        else -> item.state to MaterialTheme.colorScheme.primary
    }

    val isSearchingOrConnecting = item.state == TorrentState.FINDING_PEERS.name ||
        item.state == TorrentState.CONNECTING.name ||
        item.state == TorrentState.FETCHING_METADATA.name ||
        item.state == TorrentState.CHECKING_FILES.name ||
        item.state == TorrentState.INITIALIZING.name

    val isActiveState = isSearchingOrConnecting ||
        item.state == TorrentState.DOWNLOADING.name ||
        item.state == TorrentState.SEEDING.name

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onDetails() }
            .testTag("torrent_card_${item.infoHash}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            // Line 1: Filename (LTR) separated cleanly from Status Badge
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
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp),
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Line 2: Separate Status Badge + Optional Waiting Indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = stateMeta.second.copy(alpha = 0.16f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (isSearchingOrConnecting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(10.dp),
                                strokeWidth = 1.5.dp,
                                color = stateMeta.second
                            )
                        }
                        Text(
                            text = stateMeta.first,
                            color = stateMeta.second,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1
                        )
                    }
                }

                Text(
                    text = "البذور (Seeds): ${item.seeders} • الأقران (Peers): ${item.peers}",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1
                )
            }

            // Line 3: Strictly truthful Progress Bar (empty at 0%)
            LinearProgressIndicator(
                progress = { (item.progressPercent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = stateMeta.second,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            // Line 4: Progress %, Completed / Total, Speed, ETA
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        text = "${item.progressPercent}% • ${FormatUtils.formatBytes(item.downloadedBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    val etaText = if (item.etaSeconds >= 0) "${item.etaSeconds / 60}m ${item.etaSeconds % 60}s" else "--:--"
                    Text(
                        text = "↓${item.downloadRateBytesPerSec / 1024}KB/s ↑${item.uploadRateBytesPerSec / 1024}KB/s • $etaText",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }

            // Reason banner if stalled or error
            val stallOrError = when {
                !item.errorMessage.isNullOrBlank() -> item.errorMessage
                item.state == TorrentState.STALLED.name -> "لا تتوفر بيانات من الأقران حالياً. تحقق من الشبكة أو اضغط «إعادة الاتصال»."
                else -> null
            }
            if (!stallOrError.isNullOrBlank()) {
                Text(
                    text = stallOrError,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    color = if (item.state == TorrentState.STALLED.name) Color(0xFFF59E0B) else MaterialTheme.colorScheme.error,
                    maxLines = 2
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // Uniform Action Buttons (Pause/Resume with icon + text, Reconnect, Details, Delete)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isActiveState) {
                    OutlinedButton(
                        onClick = onPause,
                        modifier = Modifier.weight(1f).height(34.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("إيقاف مؤقت", fontSize = 10.sp, maxLines = 1)
                    }
                } else if (item.state != TorrentState.COMPLETED.name) {
                    OutlinedButton(
                        onClick = onResume,
                        modifier = Modifier.weight(1f).height(34.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(if (item.state == TorrentState.ERROR.name || item.state == TorrentState.FAILED.name) "إعادة" else "استئناف", fontSize = 10.sp, maxLines = 1)
                    }
                }

                OutlinedButton(
                    onClick = onReannounce,
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("إعادة الاتصال", fontSize = 10.sp, maxLines = 1)
                }

                IconButton(onClick = onOpenFiles, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.FolderOpen, contentDescription = "Files", modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onDiagnostics, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.BugReport, contentDescription = "Diagnostics", modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onDeleteRequest, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
fun TorrentDiagnosticsDialog(
    snapshot: TorrentDiagnosticsSnapshot,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lastContact = if (snapshot.lastSuccessfulContactMs > 0L) {
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(snapshot.lastSuccessfulContactMs))
    } else {
        "لم يتم الاتصال بعد"
    }
    val lastPiece = snapshot.lastSuccessfulPieceDownloadMs.takeIf { it > 0L }?.let {
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(it))
    } ?: "لم تُكتمل قطعة بعد"
    val lastPayload = snapshot.lastPayloadReceivedMs.takeIf { it > 0L }?.let {
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(it))
    } ?: "لم يُستقبل Payload بعد"
    val formatLimit: (Int) -> String = { limit ->
        if (limit <= 0) "غير محدود" else "${FormatUtils.formatBytes(limit.toLong())}/s"
    }
    val availableDiskSpace = if (snapshot.availableDiskSpaceBytes < 0L) {
        "غير متاح"
    } else {
        FormatUtils.formatBytes(snapshot.availableDiskSpaceBytes)
    }

    val reportText = buildString {
        appendLine("=== IRQ Torrent Diagnostics ===")
        appendLine("Session Running: ${snapshot.sessionRunning} | libtorrent: ${snapshot.libtorrentVersion}")
        appendLine("Handle Valid: ${snapshot.handleValid} | Handle State: ${snapshot.handleState}")
        appendLine("Connected Peers: ${snapshot.connectedPeers} | Available Seeds: ${snapshot.availableSeeds}")
        appendLine("Payload Speed: ${FormatUtils.formatBytes(snapshot.actualPayloadDownloadSpeedBytesPerSec.toLong())}/s")
        appendLine("Payload Downloaded: ${FormatUtils.formatBytes(snapshot.totalPayloadDownloadedBytes)}")
        appendLine("Wanted Done: ${snapshot.totalWantedDoneBytes} / ${snapshot.totalWantedBytes} bytes")
        appendLine("Pieces: ${snapshot.completedPieces} / ${snapshot.totalPieces} | Requested Pieces: ${snapshot.requestedPieces}")
        appendLine("Requested Blocks: ${snapshot.requestedBlocks} | Pending Blocks: ${snapshot.pendingBlocks}")
        appendLine("Metadata: ${snapshot.metadataStatus} | Handshakes: ${snapshot.handshakePeers}")
        appendLine("Choked/Unchoked: ${snapshot.peersRemoteChoked}/${snapshot.peersRemoteUnchoked}")
        appendLine("Interested Peers: ${snapshot.peersInterestedInUs} | Active Downloaders: ${snapshot.activeDownloadingPeers}")
        appendLine("DHT Running: ${snapshot.dhtRunning} | DHT Nodes: ${snapshot.dhtNodes}")
        appendLine("Limits (global): DL ${formatLimit(snapshot.globalDownloadLimitBytesPerSec)}, UL ${formatLimit(snapshot.globalUploadLimitBytesPerSec)}")
        appendLine("Limits (torrent): DL ${formatLimit(snapshot.torrentDownloadLimitBytesPerSec)}, UL ${formatLimit(snapshot.torrentUploadLimitBytesPerSec)}")
        appendLine("Completed pieces: $lastPiece | Last payload: $lastPayload")
        appendLine("Disk write errors: ${snapshot.diskWriteErrors} | Hash failures: ${snapshot.hashFailures}")
        appendLine("Available disk: $availableDiskSpace")
        appendLine("Effective flags: ${snapshot.effectiveTorrentFlags.joinToString().ifBlank { "none" }}")
        appendLine("Piece priorities: ${snapshot.piecePrioritySummary.ifBlank { "not available" }}")
        appendLine("File priorities: ${snapshot.filePriorities.joinToString("; ")}")
        appendLine("Listen endpoints: ${snapshot.actualListenEndpoints.joinToString()}")
        appendLine("Fast resume: ${snapshot.resumeDataStatus}")
        appendLine("Save Path: ${snapshot.savePath} (Writable: ${snapshot.savePathWritable})")
        appendLine("Last Contact: $lastContact")
        snapshot.listenError?.let { appendLine("Listen Error: $it") }
        snapshot.stopOrStallReason?.let { appendLine("Reason: $it") }
        appendLine("Trackers (${snapshot.trackerStatuses.size}):")
        snapshot.trackerStatuses.forEach { tr ->
            appendLine(" - ${tr.url}: ${tr.status} ${tr.lastError ?: ""}")
        }
        appendLine("Recent Alerts (${snapshot.recentAlerts.size}):")
        snapshot.recentAlerts.take(15).forEach { appendLine(" * $it") }
        appendLine("Socket/Protocol Errors (${snapshot.socketProtocolErrors.size}):")
        snapshot.socketProtocolErrors.forEach { appendLine(" * $it") }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("تشخيص محرك التورنت", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(380.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item {
                    DiagRow("حالة الجلسة (Session)", if (snapshot.sessionRunning) "تعمل (${snapshot.libtorrentVersion})" else "متوقفة")
                    DiagRow("حالة المهمة (Handle)", "${snapshot.handleState} (صالح: ${snapshot.handleValid})")
                    DiagRow("الأقران / البذور", "Peers: ${snapshot.connectedPeers} | Seeds: ${snapshot.availableSeeds}")
                    DiagRow("سرعة Payload الفعلية", "${FormatUtils.formatBytes(snapshot.actualPayloadDownloadSpeedBytesPerSec.toLong())}/s")
                    DiagRow("Payload المستلم", FormatUtils.formatBytes(snapshot.totalPayloadDownloadedBytes))
                    DiagRow("البيانات المطلوبة", "${FormatUtils.formatBytes(snapshot.totalWantedDoneBytes)} / ${FormatUtils.formatBytes(snapshot.totalWantedBytes)}")
                    DiagRow("القطع", "${snapshot.completedPieces} / ${snapshot.totalPieces} مكتملة | ${snapshot.requestedPieces} مطلوبة")
                    DiagRow("الكتل", "${snapshot.requestedBlocks} مطلوبة | ${snapshot.pendingBlocks} معلقة")
                    DiagRow("Metadata / Handshake", "${snapshot.metadataStatus} | ${snapshot.handshakePeers}")
                    DiagRow("Choked / Unchoked", "${snapshot.peersRemoteChoked} / ${snapshot.peersRemoteUnchoked}")
                    DiagRow("Peers مهتمة / تنزيل نشط", "${snapshot.peersInterestedInUs} / ${snapshot.activeDownloadingPeers}")
                    DiagRow("آخر قطعة مكتملة", lastPiece)
                    DiagRow("آخر Payload مستلم", lastPayload)
                    DiagRow("أخطاء الكتابة / Hash", "${snapshot.diskWriteErrors} / ${snapshot.hashFailures}")
                    DiagRow("المساحة المتاحة", availableDiskSpace)
                    DiagRow("أعلام المهمة", snapshot.effectiveTorrentFlags.joinToString().ifBlank { "none" })
                    DiagRow("أولويات القطع", snapshot.piecePrioritySummary.ifBlank { "غير متاحة" })
                    DiagRow("أولويات الملفات", snapshot.filePriorities.take(12).joinToString("; "))
                    DiagRow("حدود السرعة العامة", "DL ${formatLimit(snapshot.globalDownloadLimitBytesPerSec)} | UL ${formatLimit(snapshot.globalUploadLimitBytesPerSec)}")
                    DiagRow("حدود سرعة المهمة", "DL ${formatLimit(snapshot.torrentDownloadLimitBytesPerSec)} | UL ${formatLimit(snapshot.torrentUploadLimitBytesPerSec)}")
                    DiagRow("نقاط الاستماع", snapshot.actualListenEndpoints.joinToString().ifBlank { "غير متاحة" })
                    DiagRow("Fast Resume", snapshot.resumeDataStatus)
                    DiagRow("DHT", if (snapshot.dhtRunning) "نشط (${snapshot.dhtNodes} عقدة)" else "غير نشط")
                    DiagRow("آخر اتصال ناجح", lastContact)
                    DiagRow("مجلد الحفظ", "${snapshot.savePath} (قابل للكتابة: ${snapshot.savePathWritable})")
                    snapshot.listenError?.let { DiagRow("خطأ الاستماع", it, isError = true) }
                    snapshot.stopOrStallReason?.let { DiagRow("سبب التوقف/الانتظار", it, isError = true) }
                }

                item {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text("حالة المتتبعات (${snapshot.trackerStatuses.size})", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                if (snapshot.trackerStatuses.isEmpty()) {
                    item {
                        Text("لا توجد استجابات متتبعات مسجلة حتى الآن.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    items(snapshot.trackerStatuses) { tr ->
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = "${tr.url}\n${tr.status}${if (tr.lastError != null) " (${tr.lastError})" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (tr.lastError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                item {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text("آخر التنبيهات (${snapshot.recentAlerts.size})", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                items(snapshot.recentAlerts.take(20)) { alertMsg ->
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(alertMsg, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (snapshot.socketProtocolErrors.isNotEmpty()) {
                    item {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text("أخطاء الشبكة والبروتوكول", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    items(snapshot.socketProtocolErrors) { error ->
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(error, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("TorrentDiagnostics", reportText))
                        Toast.makeText(context, "تم نسخ تقرير التشخيص", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("نسخ التقرير")
                }
                TextButton(onClick = onDismiss) {
                    Text("إغلاق")
                }
            }
        }
    )
}

@Composable
private fun DiagRow(label: String, value: String, isError: Boolean = false) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun TorrentDetailsDialog(
    torrent: TorrentEntity,
    torrentViewModel: TorrentViewModel,
    onOpenMedia: (MediaDownload) -> Unit,
    onOpenDiagnostics: () -> Unit,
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
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { onDismiss(); onOpenDiagnostics() }) {
                    Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("التشخيص")
                }
                TextButton(onClick = { torrentViewModel.recheckHash(torrent.infoHash) }) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("تحقق")
                }
                TextButton(onClick = onDismiss) {
                    Text("إغلاق")
                }
            }
        }
    )
}
