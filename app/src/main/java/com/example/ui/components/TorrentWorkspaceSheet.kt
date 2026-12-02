@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.example.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaDownload
import com.example.data.model.MediaType
import com.example.data.model.TorrentEntity
import com.example.data.model.TorrentState
import com.example.engine.torrent.TorrentSettingsManager
import com.example.engine.torrent.TorrentViewModel
import com.example.util.FormatUtils
import org.json.JSONArray
import java.io.File

@Composable
fun TorrentWorkspaceDialog(
    torrentViewModel: TorrentViewModel,
    initialUri: String? = null,
    initialBytes: ByteArray? = null,
    initialTab: Int = 0,
    onOpenMedia: (MediaDownload) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var activeTab by remember { mutableIntStateOf(initialTab) }
    val torrents by torrentViewModel.allTorrents.collectAsState()
    val settings by torrentViewModel.settings.collectAsState()
    val isFetching by torrentViewModel.isFetchingPreview.collectAsState()
    val previewInfo by torrentViewModel.previewInfo.collectAsState()
    val previewError by torrentViewModel.previewError.collectAsState()
    val actionMessage by torrentViewModel.actionMessage.collectAsState()

    var inputText by remember(initialUri) { mutableStateOf(initialUri.orEmpty()) }
    var pickedTorrentBytes by remember(initialBytes) { mutableStateOf(initialBytes) }
    var pickedDisplayName by remember { mutableStateOf<String?>(null) }
    var savePath by remember(settings.savePath) {
        mutableStateOf(settings.savePath.ifBlank { TorrentSettingsManager.getDefaultSaveDir(context).absolutePath })
    }
    var sequentialMode by remember { mutableStateOf(false) }
    val selectedFiles = remember { mutableStateMapOf<Int, Boolean>() }
    var detailTorrent by remember { mutableStateOf<TorrentEntity?>(null) }

    LaunchedEffect(initialUri, initialBytes) {
        if (initialBytes != null && initialBytes.isNotEmpty()) {
            pickedTorrentBytes = initialBytes
            torrentViewModel.fetchPreview(null, initialBytes)
        } else if (!initialUri.isNullOrBlank()) {
            torrentViewModel.fetchPreview(initialUri)
        }
    }

    LaunchedEffect(previewInfo) {
        selectedFiles.clear()
        previewInfo?.files?.forEach { f ->
            selectedFiles[f.fileIndex] = f.selected
        }
    }

    LaunchedEffect(actionMessage) {
        actionMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            torrentViewModel.clearActionMessage()
        }
    }

    val torrentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val resolvedName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() && !it.startsWith("msf:") }
                ?: "local.torrent"

            runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()?.let { bytes ->
                pickedTorrentBytes = bytes
                pickedDisplayName = resolvedName
                inputText = resolvedName
                torrentViewModel.fetchPreview(null, bytes)
            } ?: Toast.makeText(context, "تعذر قراءة ملف .torrent", Toast.LENGTH_SHORT).show()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("torrent_workspace_dialog"),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.torrent_workspace_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                SecondaryTabRow(selectedTabIndex = activeTab) {
                    Tab(
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        text = { Text(stringResource(R.string.torrent_tab_add), fontSize = 12.5.sp) }
                    )
                    Tab(
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        text = { Text("${stringResource(R.string.torrent_tab_manager)} (${torrents.size})", fontSize = 12.5.sp) }
                    )
                }

                if (activeTab == 0) {
                    // Add & Preview Torrent
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item {
                                Card(
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(
                                            value = inputText,
                                            onValueChange = {
                                                inputText = it
                                                if (it != pickedDisplayName) {
                                                    pickedTorrentBytes = null
                                                    pickedDisplayName = null
                                                }
                                            },
                                            label = { Text(stringResource(R.string.torrent_input_hint), fontSize = 12.sp) },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("torrent_uri_input")
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                    val clip = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                                    if (clip.isNotBlank()) {
                                                        pickedTorrentBytes = null
                                                        pickedDisplayName = null
                                                        inputText = clip
                                                    }
                                                },
                                                modifier = Modifier.weight(1f).height(38.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp)
                                            ) {
                                                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(stringResource(R.string.btn_paste), fontSize = 12.sp)
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    torrentPicker.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*"))
                                                },
                                                modifier = Modifier.weight(1f).height(38.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp)
                                            ) {
                                                Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(stringResource(R.string.torrent_pick_file), fontSize = 12.sp)
                                            }
                                        }

                                        Button(
                                            onClick = {
                                                val bytesToUse = if (pickedTorrentBytes != null && inputText == pickedDisplayName) {
                                                    pickedTorrentBytes
                                                } else {
                                                    null
                                                }
                                                torrentViewModel.fetchPreview(
                                                    if (bytesToUse != null) null else inputText,
                                                    bytesToUse
                                                )
                                            },
                                            enabled = inputText.isNotBlank() && !isFetching,
                                            modifier = Modifier.fillMaxWidth().height(42.dp)
                                        ) {
                                        if (isFetching) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(stringResource(R.string.torrent_fetching_meta), fontSize = 12.5.sp)
                                        } else {
                                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(stringResource(R.string.torrent_preview_btn), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }

                        if (!previewError.isNullOrBlank()) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = previewError.orEmpty(),
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        }

                        previewInfo?.let { info ->
                            item {
                                Card(
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = info.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "${FormatUtils.formatBytes(info.totalBytes)} • ${info.files.size} ملفات • Hash: ${info.infoHash.take(12)}...",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )

                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = savePath,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = stringResource(R.string.torrent_sequential),
                                                style = MaterialTheme.typography.bodySmall,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Switch(checked = sequentialMode, onCheckedChange = { sequentialMode = it })
                                        }

                                        if (info.files.isNotEmpty()) {
                                            var filesExpanded by remember(info.infoHash) { mutableStateOf(false) }
                                            val selCountInCard = info.files.count { selectedFiles[it.fileIndex] != false }
                                            HorizontalDivider()
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { filesExpanded = !filesExpanded }
                                                    .padding(vertical = 6.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "${stringResource(R.string.torrent_select_files)} ($selCountInCard/${info.files.size})",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.weight(1f),
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Icon(
                                                    imageVector = if (filesExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            AnimatedVisibility(visible = filesExpanded) {
                                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.End
                                                    ) {
                                                        TextButton(
                                                            onClick = {
                                                                val allSelected = selectedFiles.values.all { it }
                                                                info.files.forEach { selectedFiles[it.fileIndex] = !allSelected }
                                                            },
                                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                                        ) {
                                                            Text(stringResource(R.string.torrent_toggle_all), fontSize = 11.5.sp, maxLines = 1)
                                                        }
                                                    }
                                                    info.files.forEach { file ->
                                                        val checked = selectedFiles[file.fileIndex] != false
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .clickable { selectedFiles[file.fileIndex] = !checked }
                                                                .padding(vertical = 3.dp),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Checkbox(
                                                                checked = checked,
                                                                onCheckedChange = { selectedFiles[file.fileIndex] = it },
                                                                modifier = Modifier.size(30.dp)
                                                            )
                                                            Spacer(modifier = Modifier.width(4.dp))
                                                            Icon(
                                                                imageVector = when (file.mimeCategory) {
                                                                    "VIDEO" -> Icons.Default.Videocam
                                                                    "AUDIO" -> Icons.Default.Audiotrack
                                                                    "IMAGE" -> Icons.Default.Image
                                                                    else -> Icons.AutoMirrored.Filled.InsertDriveFile
                                                                },
                                                                contentDescription = null,
                                                                modifier = Modifier.size(16.dp),
                                                                tint = MaterialTheme.colorScheme.primary
                                                            )
                                                            Spacer(modifier = Modifier.width(6.dp))
                                                            Text(
                                                                text = file.relativePath,
                                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.weight(1f)
                                                            )
                                                            Spacer(modifier = Modifier.width(8.dp))
                                                            Text(
                                                                text = FormatUtils.formatBytes(file.sizeBytes),
                                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1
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
                        }

                        previewInfo?.let { info ->
                            val selectedCount = if (info.files.isEmpty()) 1 else info.files.count { selectedFiles[it.fileIndex] != false }
                            val selectedBytes = if (info.files.isEmpty()) info.totalBytes else info.files.filter { selectedFiles[it.fileIndex] != false }.sumOf { it.sizeBytes }
                            Surface(
                                tonalElevation = 4.dp,
                                shadowElevation = 8.dp,
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (info.files.isNotEmpty()) {
                                        Text(
                                            text = "المحدد: ${FormatUtils.formatBytes(selectedBytes)} من ${FormatUtils.formatBytes(info.totalBytes)} ($selectedCount/${info.files.size})",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            val selSet = if (info.files.isEmpty()) null else selectedFiles.filterValues { it }.keys
                                            torrentViewModel.startTorrent(
                                                preview = info,
                                                saveDirPath = savePath,
                                                selectedFileIndices = selSet,
                                                sequential = sequentialMode,
                                                onStarted = { activeTab = 1 }
                                            )
                                        },
                                        enabled = info.files.isEmpty() || selectedCount > 0,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(46.dp),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(stringResource(R.string.btn_start_download), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Torrent Manager Tab
                    var statusFilter by remember { mutableIntStateOf(0) } // 0=All, 1=Active, 2=Paused, 3=Completed, 4=Queued, 5=Failed
                    val filtered = remember(torrents, statusFilter) {
                        when (statusFilter) {
                            1 -> torrents.filter { it.state in listOf(TorrentState.DOWNLOADING.name, TorrentState.FETCHING_METADATA.name, TorrentState.SEEDING.name, TorrentState.CHECKING.name) }
                            2 -> torrents.filter { it.state == TorrentState.PAUSED.name }
                            3 -> torrents.filter { it.state == TorrentState.COMPLETED.name }
                            4 -> torrents.filter { it.state == TorrentState.QUEUED.name }
                            5 -> torrents.filter { it.state == TorrentState.FAILED.name }
                            else -> torrents
                        }
                    }

                    Column(modifier = Modifier.fillMaxSize()) {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val chips = listOf(
                                0 to "الكل (${torrents.size})",
                                1 to "نشط",
                                2 to "متوقف",
                                3 to "مكتمل",
                                4 to "منتظر",
                                5 to "فاشل"
                            )
                            items(chips) { (idx, label) ->
                                FilterChip(
                                    selected = statusFilter == idx,
                                    onClick = { statusFilter = idx },
                                    label = { Text(label, fontSize = 11.sp) },
                                    modifier = Modifier.height(30.dp)
                                )
                            }
                        }

                        if (filtered.isEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.torrent_empty_list),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                                contentPadding = PaddingValues(bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(filtered, key = { it.infoHash }) { item ->
                                    TorrentManagerCard(
                                        item = item,
                                        onPause = { torrentViewModel.pause(item.infoHash) },
                                        onResume = { torrentViewModel.resume(item.infoHash) },
                                        onStopSeed = { torrentViewModel.stopSeeding(item.infoHash) },
                                        onCancel = { torrentViewModel.cancel(item.infoHash, deleteFiles = false) },
                                        onDetails = { detailTorrent = item }
                                    )
                                }
                            }
                        }
                    }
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
}

@Composable
private fun TorrentManagerCard(
    item: TorrentEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStopSeed: () -> Unit,
    onCancel: () -> Unit,
    onDetails: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onDetails() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.5.sp),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                val stateLabel = when (item.state) {
                    TorrentState.DOWNLOADING.name -> "جاري التنزيل"
                    TorrentState.FETCHING_METADATA.name -> "جلب البيانات"
                    TorrentState.PAUSED.name -> "متوقف مؤقتاً"
                    TorrentState.COMPLETED.name -> "مكتمل"
                    TorrentState.SEEDING.name -> "مكتمل (مشاركة)"
                    TorrentState.QUEUED.name -> "في الانتظار"
                    TorrentState.FAILED.name -> "فشل"
                    TorrentState.CANCELLED.name -> "ملغي"
                    else -> item.state
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                ) {
                    Text(
                        text = stateLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            val isActiveConnecting = item.progressPercent == 0 &&
                (item.state == TorrentState.DOWNLOADING.name || item.state == TorrentState.FETCHING_METADATA.name)
            if (isActiveConnecting) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp)
                )
            } else {
                LinearProgressIndicator(
                    progress = { (item.progressPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${item.progressPercent}% من الكل • ${FormatUtils.formatBytes(item.downloadedBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}",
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val etaText = if (item.etaSeconds >= 0) "${item.etaSeconds / 60}m ${item.etaSeconds % 60}s" else "--:--"
                Text(
                    text = "↓ ${item.downloadRateBytesPerSec / 1024} KB/s  ↑ ${item.uploadRateBytesPerSec / 1024} KB/s  • $etaText",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.state == TorrentState.DOWNLOADING.name || item.state == TorrentState.FETCHING_METADATA.name) {
                        IconButton(onClick = onPause, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.Pause, contentDescription = "Pause", modifier = Modifier.size(18.dp))
                        }
                    } else if (item.state == TorrentState.PAUSED.name || item.state == TorrentState.FAILED.name) {
                        IconButton(onClick = onResume, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Resume", modifier = Modifier.size(18.dp), tint = Color(0xFF10B981))
                        }
                    } else if (item.state == TorrentState.SEEDING.name) {
                        IconButton(onClick = onStopSeed, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.StopCircle, contentDescription = "Stop Seeding", modifier = Modifier.size(18.dp), tint = Color(0xFFF59E0B))
                        }
                    }

                    IconButton(onClick = onDetails, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Info, contentDescription = "Details", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onCancel, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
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
private fun TorrentDetailsDialog(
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
            Text(
                text = torrent.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth().height(360.dp)) {
                SecondaryTabRow(selectedTabIndex = detailTab) {
                    Tab(selected = detailTab == 0, onClick = { detailTab = 0 }, text = { Text("الملفات", fontSize = 11.sp) })
                    Tab(selected = detailTab == 1, onClick = { detailTab = 1 }, text = { Text("المتتبعات", fontSize = 11.sp) })
                    Tab(selected = detailTab == 2, onClick = { detailTab = 2 }, text = { Text("الأقران", fontSize = 11.sp) })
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
                                        Text(f.relativePath, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(FormatUtils.formatBytes(f.sizeBytes), style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    val nextPrio = when (f.priority) {
                                        0 -> 4
                                        4 -> 7
                                        else -> 0
                                    }
                                    val prioLabel = when (f.priority) {
                                        0 -> "تخطي"
                                        7 -> "عالي"
                                        else -> "عادي"
                                    }
                                    TextButton(
                                        onClick = { torrentViewModel.setFilePriority(torrent.infoHash, f.fileIndex, nextPrio) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(prioLabel, fontSize = 10.5.sp)
                                    }
                                    if (f.mimeCategory in listOf("VIDEO", "AUDIO", "IMAGE")) {
                                        val localFile = File(torrent.saveDir, f.relativePath)
                                        if (localFile.exists() && localFile.length() > 0L) {
                                            IconButton(
                                                onClick = {
                                                    val mt = when (f.mimeCategory) {
                                                        "AUDIO" -> MediaType.AUDIO
                                                        "IMAGE" -> MediaType.IMAGE
                                                        else -> MediaType.VIDEO
                                                    }
                                                    onOpenMedia(
                                                        MediaDownload(
                                                            id = (torrent.infoHash.hashCode() + f.fileIndex).toLong(),
                                                            title = localFile.nameWithoutExtension,
                                                            sourceUrl = torrent.sourceUri,
                                                            downloadUrl = localFile.absolutePath,
                                                            mediaType = mt,
                                                            quality = "Torrent",
                                                            containerFormat = localFile.extension.lowercase().ifBlank { "mp4" },
                                                            thumbnailUrl = null,
                                                            localFilePath = localFile.absolutePath,
                                                            totalBytes = localFile.length(),
                                                            downloadedBytes = localFile.length(),
                                                            progressPercent = 100,
                                                            status = DownloadStatus.COMPLETED
                                                        )
                                                    )
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(Icons.Default.PlayArrow, contentDescription = "Open", modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(trackers) { tr ->
                                Text(tr, style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp))
                                HorizontalDivider()
                            }
                        }
                    }

                    2 -> {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            item {
                                Text("InfoHash: ${torrent.infoHash}", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp))
                                Text("Downloaded: ${FormatUtils.formatBytes(torrent.downloadedBytes)} | Uploaded: ${FormatUtils.formatBytes(torrent.uploadedBytes)}", style = MaterialTheme.typography.labelSmall)
                                Text("Seeders: ${torrent.seeders} | Peers: ${torrent.peers}", style = MaterialTheme.typography.labelSmall)
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(stringResource(R.string.torrent_sequential), style = MaterialTheme.typography.bodySmall)
                                    Switch(
                                        checked = torrent.sequentialDownload,
                                        onCheckedChange = { torrentViewModel.setSequential(torrent.infoHash, it) }
                                    )
                                }
                                OutlinedButton(
                                    onClick = { torrentViewModel.recheckHash(torrent.infoHash) },
                                    modifier = Modifier.fillMaxWidth().height(34.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("إعادة التحقق (Hash Recheck)", fontSize = 11.sp)
                                }
                            }
                            items(livePeers) { peer ->
                                Text(
                                    text = "${peer.ip} • ${peer.client} (${(peer.progress * 100).toInt()}%)",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("إغلاق")
            }
        }
    )
}
