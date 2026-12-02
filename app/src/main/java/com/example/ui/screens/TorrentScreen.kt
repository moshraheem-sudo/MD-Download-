@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.example.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.MediaDownload
import com.example.engine.torrent.TorrentSessionEngine
import com.example.engine.torrent.TorrentSettingsManager
import com.example.engine.torrent.TorrentViewModel
import com.example.util.FormatUtils
import java.io.File

@Composable
fun TorrentScreen(
    torrentViewModel: TorrentViewModel,
    onOpenMedia: (MediaDownload) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var activeTab by remember { mutableIntStateOf(0) }
    val torrents by torrentViewModel.allTorrents.collectAsState()
    val settings by torrentViewModel.settings.collectAsState()
    val isFetching by torrentViewModel.isFetchingPreview.collectAsState()
    val isStarting by torrentViewModel.isStartingTorrent.collectAsState()
    val previewInfo by torrentViewModel.previewInfo.collectAsState()
    val previewError by torrentViewModel.previewError.collectAsState()
    val actionMessage by torrentViewModel.actionMessage.collectAsState()
    val pendingUri by torrentViewModel.pendingInputUri.collectAsState()
    val pendingBytes by torrentViewModel.pendingTorrentBytes.collectAsState()

    var inputText by remember { mutableStateOf("") }
    var pickedTorrentBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pickedDisplayName by remember { mutableStateOf<String?>(null) }
    var savePath by remember(settings.savePath) {
        mutableStateOf(settings.savePath.ifBlank { TorrentSettingsManager.getDefaultSaveDir(context).absolutePath })
    }
    var sequentialMode by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    val selectedFiles = remember { mutableStateMapOf<Int, Boolean>() }

    LaunchedEffect(pendingUri, pendingBytes) {
        if (pendingBytes != null && pendingBytes!!.isNotEmpty()) {
            pickedTorrentBytes = pendingBytes
            pickedDisplayName = "shared.torrent"
            inputText = "shared.torrent"
            activeTab = 0
            torrentViewModel.fetchPreview(null, pendingBytes)
            torrentViewModel.clearPendingTorrent()
        } else if (!pendingUri.isNullOrBlank()) {
            pickedTorrentBytes = null
            pickedDisplayName = null
            inputText = pendingUri!!
            activeTab = 0
            torrentViewModel.fetchPreview(pendingUri)
            torrentViewModel.clearPendingTorrent()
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

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val resolvedDir = resolveTreeUriToAppPath(context, treeUri)
            savePath = resolvedDir
            torrentViewModel.updateSettings { it.copy(savePath = resolvedDir) }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("torrent_screen")
    ) {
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
            val availableBytes = remember(savePath, previewInfo) {
                TorrentSessionEngine.getAvailableStorageBytes(savePath)
            }
            var filesExpanded by remember(previewInfo?.infoHash) { mutableStateOf(false) }

            Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .testTag("torrent_add_list"),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Input Card
                    item {
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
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
                                }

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
                                        modifier = Modifier.weight(1f).height(40.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp)
                                    ) {
                                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(stringResource(R.string.btn_paste), fontSize = 12.sp, maxLines = 1)
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            torrentPicker.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*"))
                                        },
                                        modifier = Modifier.weight(1f).height(40.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp)
                                    ) {
                                        Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(stringResource(R.string.torrent_pick_file), fontSize = 12.sp, maxLines = 1)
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
                                    modifier = Modifier.fillMaxWidth().height(44.dp)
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
                        val sharedPrefix = if (info.files.size > 1 && info.files.all { it.relativePath.startsWith(info.name + "/") }) {
                            info.name + "/"
                        } else {
                            ""
                        }
                        val selCountInCard = info.files.count { selectedFiles[it.fileIndex] != false }

                        item {
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                        Text(
                                            text = info.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                            Text(
                                                text = if (info.totalBytes > 0) "${FormatUtils.formatBytes(info.totalBytes)} • ${info.files.size} files" else "Magnet Metadata Pending",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        TextButton(
                                            onClick = { showAdvanced = !showAdvanced },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(if (showAdvanced) "إخفاء Hash" else "تفاصيل متقدمة", fontSize = 11.sp)
                                        }
                                    }

                                    AnimatedVisibility(visible = showAdvanced) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text("Info Hash: ${info.infoHash}", style = MaterialTheme.typography.labelSmall, fontSize = 10.5.sp)
                                                    Text("Trackers: ${info.trackers.size}", style = MaterialTheme.typography.labelSmall, fontSize = 10.5.sp)
                                                }
                                            }
                                        }
                                    }

                                    // Save Folder + Storage Check
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                            Text(
                                                text = savePath,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        TextButton(
                                            onClick = { folderPicker.launch(null) },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text("تغيير المجلد", fontSize = 11.sp)
                                        }
                                    }

                                    if (availableBytes > 0L) {
                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                            Text(
                                                text = "Available storage: ${FormatUtils.formatBytes(availableBytes)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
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

                                    if (info.files.isEmpty()) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "قائمة الملفات غير متوفرة بعد في رابط Magnet. اضغط «بدء التحميل الآن» لبدء جلب البيانات الوصفية والملفات تلقائياً عبر DHT والأقران.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.padding(10.dp)
                                            )
                                        }
                                    } else {
                                        HorizontalDivider()
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { filesExpanded = !filesExpanded }
                                                .padding(vertical = 6.dp)
                                                .testTag("torrent_files_toggle"),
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

                                        if (filesExpanded) {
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
                                        }
                                    }
                                }
                            }
                        }

                        if (info.files.isNotEmpty() && filesExpanded) {
                            items(info.files, key = { it.fileIndex }) { file ->
                                val checked = selectedFiles[file.fileIndex] != false
                                val displayRelPath = if (sharedPrefix.isNotEmpty()) {
                                    file.relativePath.removePrefix(sharedPrefix)
                                } else {
                                    file.relativePath
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { selectedFiles[file.fileIndex] = !checked }
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { selectedFiles[file.fileIndex] = it },
                                            modifier = Modifier.size(30.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Icon(
                                            imageVector = when (file.mimeCategory) {
                                                "VIDEO" -> Icons.Default.Videocam
                                                "AUDIO" -> Icons.Default.Audiotrack
                                                "IMAGE" -> Icons.Default.Image
                                                else -> Icons.AutoMirrored.Filled.InsertDriveFile
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        // 2 Separate Lines: Line 1 = Relative Filename (LTR), Line 2 = Size (LTR)
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                                Text(
                                                    text = displayRelPath,
                                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${FormatUtils.formatBytes(file.sizeBytes)} • ${file.mimeCategory}",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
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

                // Sticky Bottom Download Action Bar (Pinned above MediaFlowNavBar)
                previewInfo?.let { info ->
                    val selectedCount = if (info.files.isEmpty()) 1 else info.files.count { selectedFiles[it.fileIndex] != false }
                    val selectedBytes = if (info.files.isEmpty()) info.totalBytes else info.files.filter { selectedFiles[it.fileIndex] != false }.sumOf { it.sizeBytes }
                    val notEnoughSpace = selectedBytes > 0L && availableBytes in 1L until selectedBytes

                    Surface(
                        tonalElevation = 6.dp,
                        shadowElevation = 8.dp,
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (info.files.isNotEmpty()) {
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Text(
                                        text = "Selected: ${FormatUtils.formatBytes(selectedBytes)} / ${FormatUtils.formatBytes(info.totalBytes)} ($selectedCount/${info.files.size})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (notEnoughSpace) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (notEnoughSpace) {
                                Text(
                                    text = "تحذير: مساحة التخزين المتوفرة أقل من حجم الملفات المحددة.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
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
                                enabled = !isStarting && (info.files.isEmpty() || selectedCount > 0) && !notEnoughSpace,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .testTag("torrent_start_download_btn"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                if (isStarting) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(8.dp))
                                } else {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                }
                                Text("بدء التحميل الآن", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
        } else {
            TorrentDownloadsScreen(
                torrents = torrents,
                torrentViewModel = torrentViewModel,
                onOpenMedia = onOpenMedia,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        }
    }
}

private fun resolveTreeUriToAppPath(context: Context, treeUri: Uri): String {
    return runCatching {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val split = docId.split(":")
        if (split.size >= 2 && split[0].equals("primary", ignoreCase = true)) {
            val candidate = File(Environment.getExternalStorageDirectory(), split[1])
            if (candidate.exists() && candidate.canWrite()) return candidate.absolutePath
        }
        TorrentSettingsManager.getDefaultSaveDir(context).absolutePath
    }.getOrDefault(TorrentSettingsManager.getDefaultSaveDir(context).absolutePath)
}
