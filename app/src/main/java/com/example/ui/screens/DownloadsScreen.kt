package com.example.ui.screens

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaDownload
import com.example.data.model.MediaType
import com.example.ui.theme.CyanStream
import com.example.ui.theme.PurplePrimaryDark
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.viewmodel.MediaFlowViewModel
import com.example.util.FormatUtils
import com.example.util.StorageUtils
import com.example.util.getLocalizedName

@Composable
fun DownloadsScreen(
    viewModel: MediaFlowViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val currentTab by viewModel.downloadsTab.collectAsState()
    val allDownloads by viewModel.allDownloads.collectAsState()
    val activeDownloads by viewModel.activeDownloads.collectAsState()
    val completedDownloads by viewModel.completedDownloads.collectAsState()
    val failedDownloads by viewModel.failedDownloads.collectAsState()
    val selectedMediaFilter by viewModel.libraryFilter.collectAsState()

    val tabs = listOf(
        stringResource(R.string.tab_all) to allDownloads.size,
        stringResource(R.string.tab_active) to activeDownloads.size,
        stringResource(R.string.tab_failed) to failedDownloads.size
    )

    val safeTab = currentTab.coerceIn(0, tabs.lastIndex)
    val statusFilteredList = when (safeTab) {
        1 -> activeDownloads
        2 -> failedDownloads
        else -> allDownloads
    }
    val currentList = if (selectedMediaFilter == null) {
        statusFilteredList
    } else {
        statusFilteredList.filter { it.mediaType == selectedMediaFilter }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Top Header - compact and clean
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 0.dp, end = 14.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.downloads_title),
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                fontWeight = FontWeight.Bold
            )

            if (completedDownloads.isNotEmpty()) {
                OutlinedButton(
                    onClick = { viewModel.clearCompleted() },
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier
                        .height(30.dp)
                        .testTag("clear_completed_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.clear_completed),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp)
                    )
                }
            }
        }

        // Tab Row
        TabRow(
            selectedTabIndex = safeTab,
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth()
        ) {
            tabs.forEachIndexed { index, (title, count) ->
                Tab(
                    selected = safeTab == index,
                    onClick = { viewModel.setDownloadsTab(index) },
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = if (safeTab == index) FontWeight.Bold else FontWeight.Normal
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (count > 0) {
                                Spacer(modifier = Modifier.width(3.dp))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (safeTab == index) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Text(
                                        text = count.toString(),
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 0.5.dp),
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .height(38.dp)
                        .testTag("downloads_tab_$index")
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Media Type Filter Chips (All / Videos / Photos / Audio) for clear categorization & full history
        val videoCount = statusFilteredList.count { it.mediaType == MediaType.VIDEO }
        val imageCount = statusFilteredList.count { it.mediaType == MediaType.IMAGE }
        val audioCount = statusFilteredList.count { it.mediaType == MediaType.AUDIO }
        val mediaFilters = listOf(
            Triple(null, "${stringResource(R.string.filter_all)} (${statusFilteredList.size})", Icons.Default.Download),
            Triple(MediaType.VIDEO, "${stringResource(R.string.filter_video)} ($videoCount)", Icons.Default.Videocam),
            Triple(MediaType.IMAGE, "${stringResource(R.string.filter_image)} ($imageCount)", Icons.Default.Image),
            Triple(MediaType.AUDIO, "${stringResource(R.string.filter_audio)} ($audioCount)", Icons.Default.MusicNote)
        )
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(mediaFilters) { (typeFilter, label, icon) ->
                FilterChip(
                    selected = selectedMediaFilter == typeFilter,
                    onClick = { viewModel.setLibraryFilter(typeFilter) },
                    modifier = Modifier.height(30.dp),
                    leadingIcon = {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp)
                        )
                    },
                    label = {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Content List
        if (currentList.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        modifier = Modifier.size(56.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.no_downloads),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(currentList, key = { it.id }) { item ->
                    DownloadTaskCard(
                        item = item,
                        context = context,
                        onPlay = { viewModel.playMedia(item) },
                        onPause = { viewModel.pauseDownload(item.id) },
                        onResume = { viewModel.resumeDownload(item.id) },
                        onCancel = { viewModel.cancelDownload(item.id) },
                        onRetry = { viewModel.retryDownload(item.id) },
                        onDelete = { viewModel.deleteDownload(item) }
                    )
                }
            }
        }
    }
}

@Composable
fun DownloadTaskCard(
    item: MediaDownload,
    context: Context,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit
) {
    val animatedProgress by animateFloatAsState(
        targetValue = item.progressPercent / 100f,
        label = "progress"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("task_card_${item.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            // Title & Format Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(
                            when (item.mediaType) {
                                MediaType.VIDEO -> Color(0xFF1E3A8A)
                                MediaType.IMAGE -> Color(0xFF0F766E)
                                MediaType.AUDIO -> Color(0xFF581C87)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = when (item.mediaType) {
                            MediaType.VIDEO -> Icons.Default.Videocam
                            MediaType.IMAGE -> Icons.Default.Image
                            MediaType.AUDIO -> Icons.Default.MusicNote
                        },
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = "${item.quality} • ${item.containerFormat.uppercase()}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 9.8.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = MaterialTheme.colorScheme.primary
                        )

                        // Status pill inline below title so it never collides with long titles
                        Surface(
                            shape = RoundedCornerShape(5.dp),
                            color = when (item.status) {
                                DownloadStatus.COMPLETED -> StatusSuccess.copy(alpha = 0.15f)
                                DownloadStatus.DOWNLOADING -> CyanStream.copy(alpha = 0.15f)
                                DownloadStatus.PAUSED -> Color(0xFFF59E0B).copy(alpha = 0.15f)
                                DownloadStatus.FAILED -> StatusError.copy(alpha = 0.15f)
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Text(
                                text = item.status.getLocalizedName(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = when (item.status) {
                                    DownloadStatus.COMPLETED -> StatusSuccess
                                    DownloadStatus.DOWNLOADING -> CyanStream
                                    DownloadStatus.PAUSED -> Color(0xFFF59E0B)
                                    DownloadStatus.FAILED -> StatusError
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }

                        Text(
                            text = FormatUtils.formatDate(item.completedAt ?: item.createdAt),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.2.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Progress bar for active / paused states
            if (item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.PAUSED || item.status == DownloadStatus.QUEUED) {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = if (item.status == DownloadStatus.PAUSED) Color(0xFFF59E0B) else CyanStream,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )

                Spacer(modifier = Modifier.height(6.dp))

                // Stacked / multi-line non-overlapping progress info + action buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${item.progressPercent}% • ${FormatUtils.formatBytes(item.downloadedBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (item.status == DownloadStatus.DOWNLOADING) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Speed,
                                    contentDescription = null,
                                    modifier = Modifier.size(11.dp),
                                    tint = CyanStream
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = "${item.downloadSpeed}  •  المتبقي: ${item.eta}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = CyanStream,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Active Task Actions (Pause / Resume / Cancel)
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (item.status == DownloadStatus.DOWNLOADING) {
                            IconButton(
                                onClick = onPause,
                                modifier = Modifier
                                    .size(32.dp)
                                    .testTag("pause_btn_${item.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Pause,
                                    contentDescription = "Pause",
                                    tint = Color(0xFFF59E0B),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else if (item.status == DownloadStatus.PAUSED) {
                            IconButton(
                                onClick = onResume,
                                modifier = Modifier
                                    .size(32.dp)
                                    .testTag("resume_btn_${item.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Resume",
                                    tint = StatusSuccess,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(2.dp))

                        IconButton(
                            onClick = onCancel,
                            modifier = Modifier
                                .size(32.dp)
                                .testTag("cancel_btn_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Cancel,
                                contentDescription = "Cancel",
                                tint = StatusError,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            } else if (item.status == DownloadStatus.COMPLETED) {
                // Completed Task Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = FormatUtils.formatBytes(item.totalBytes),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row {
                        // Play / View button using in-app built-in Media Player & Image Viewer
                        IconButton(
                            onClick = onPlay,
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("play_btn_${item.id}")
                        ) {
                            Icon(
                                imageVector = if (item.mediaType == MediaType.IMAGE) Icons.Default.Image else Icons.Default.PlayArrow,
                                contentDescription = if (item.mediaType == MediaType.IMAGE) "عرض الصورة" else "Play",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        // Share button (Uses StorageUtils.shareMediaItem with multi-fallback)
                        IconButton(
                            onClick = {
                                StorageUtils.shareMediaItem(context, item)
                            },
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("share_btn_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = "Share",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        // Delete button
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("delete_btn_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            } else if (item.status == DownloadStatus.FAILED) {
                val diagContext = LocalContext.current
                var showDiagDialog by remember { mutableStateOf(false) }

                // Failed Task Details & Actions
                if (!item.errorMessage.isNullOrBlank()) {
                    Text(
                        text = item.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusError,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { showDiagDialog = true }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = { showDiagDialog = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.BugReport,
                                contentDescription = "تفاصيل الخلل",
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "تفاصيل الخلل",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        IconButton(
                            onClick = {
                                val report = com.example.util.ErrorDiagnosticsHelper.formatDownloadBugReport(item)
                                com.example.util.ErrorDiagnosticsHelper.copyReportToClipboard(
                                    diagContext,
                                    "IRQ Download Bug Report",
                                    report
                                )
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "نسخ الخلل",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onRetry,
                            modifier = Modifier.testTag("retry_btn_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Retry",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }

                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag("delete_failed_btn_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                if (showDiagDialog) {
                    val fullReport = remember(item.id, item.errorMessage, item.downloadUrl) {
                        com.example.util.ErrorDiagnosticsHelper.formatDownloadBugReport(item)
                    }
                    AlertDialog(
                        onDismissRequest = { showDiagDialog = false },
                        title = {
                            Text(
                                text = "تقرير تشخيص الخلل",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            SelectionContainer {
                                Text(
                                    text = fullReport,
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                    modifier = Modifier.verticalScroll(rememberScrollState())
                                )
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    com.example.util.ErrorDiagnosticsHelper.copyReportToClipboard(
                                        diagContext,
                                        "IRQ Download Bug Report",
                                        fullReport
                                    )
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("نسخ الخلل")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showDiagDialog = false }) {
                                Text("إغلاق")
                            }
                        }
                    )
                }
            }
        }
    }
}
