package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.MediaItemEntity
import com.example.ui.components.AppTopBar
import com.example.ui.components.MediaItemCard
import com.example.ui.components.VideoPhotoCard
import com.example.ui.viewmodel.MediaSortOrder
import com.example.ui.viewmodel.MediaViewModel

import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.OutlinedButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateListOf
import android.os.Build
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import android.widget.Toast
import com.example.service.MediaScanManager
import com.example.ui.components.DeleteOptionDialog
import com.example.ui.components.FolderVideosDialog
import com.example.ui.components.RenameFolderDialog
import com.example.ui.components.VideoFolderCard
import com.example.ui.util.ShareUtils
import com.example.ui.viewmodel.VideoFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.mutableIntStateOf

@Composable
fun VideosScreen(
    mediaViewModel: MediaViewModel,
    onBackClick: (() -> Unit)? = null,
    onPlayVideo: (MediaItemEntity) -> Unit,
    onRename: (MediaItemEntity) -> Unit = {},
    onShowMediaInfo: (MediaItemEntity) -> Unit,
    onAddToPlaylist: (MediaItemEntity) -> Unit
) {
    val context = LocalContext.current
    val videos by mediaViewModel.filteredVideos.collectAsStateWithLifecycle()
    val searchQuery by mediaViewModel.searchQuery.collectAsStateWithLifecycle()
    val sortOrder by mediaViewModel.sortOrder.collectAsStateWithLifecycle()
    val favorites by mediaViewModel.allFavorites.collectAsStateWithLifecycle()
    val scanProgress by mediaViewModel.scanProgress.collectAsStateWithLifecycle()
    val videoFolders by mediaViewModel.videoFolders.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0 = All Videos, 1 = System Folders
    var selectedFolderForDialog by remember { mutableStateOf<VideoFolder?>(null) }
    var folderToRename by remember { mutableStateOf<VideoFolder?>(null) }

    var isAllFilesGranted by remember {
        mutableStateOf(MediaScanManager.isAllFilesAccessGranted())
    }

    LifecycleResumeEffect(Unit) {
        val granted = MediaScanManager.isAllFilesAccessGranted()
        if (granted != isAllFilesGranted) {
            isAllFilesGranted = granted
            if (granted) {
                mediaViewModel.scanMedia()
            }
        }
        onPauseOrDispose {}
    }

    var showSortMenu by remember { mutableStateOf(false) }
    var isGalleryView by rememberSaveable { mutableStateOf(true) }

    // Multi-selection state
    var isSelectionMode by rememberSaveable { mutableStateOf(false) }
    val selectedIds = remember { mutableStateListOf<String>() }

    // Folder Picker for scanning custom Telegram, WhatsApp, or any storage directory
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        treeUri?.let { uri ->
            mediaViewModel.scanCustomFolder(uri) { count ->
                Toast.makeText(
                    context,
                    context.getString(R.string.folder_scanned_count, count),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    // Deletion states
    var itemToDelete by remember { mutableStateOf<MediaItemEntity?>(null) }
    var showBatchDeleteDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("videos_screen")
    ) {
        if (isSelectionMode) {
            AppTopBar(
                title = stringResource(R.string.selected_count_format, selectedIds.size),
                onBackClick = {
                    isSelectionMode = false
                    selectedIds.clear()
                },
                actions = {
                    // Select All / Deselect All
                    IconButton(onClick = {
                        if (selectedIds.size == videos.size) {
                            selectedIds.clear()
                        } else {
                            selectedIds.clear()
                            selectedIds.addAll(videos.map { it.id })
                        }
                    }) {
                        Icon(
                            imageVector = if (selectedIds.size == videos.size) Icons.Default.Deselect else Icons.Default.SelectAll,
                            contentDescription = stringResource(R.string.action_select_all)
                        )
                    }
                    // Share selected
                    IconButton(
                        enabled = selectedIds.isNotEmpty(),
                        onClick = {
                            val selectedItems = videos.filter { it.id in selectedIds }
                            ShareUtils.shareMultipleMediaItems(context, selectedItems)
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = stringResource(R.string.action_share)
                        )
                    }
                    // Delete selected
                    IconButton(
                        enabled = selectedIds.isNotEmpty(),
                        onClick = { showBatchDeleteDialog = true }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = stringResource(R.string.action_delete),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            )
        } else {
            AppTopBar(
                title = stringResource(R.string.nav_videos),
                onBackClick = null,
                actions = {
                    // Multi-select toggle button
                    IconButton(
                        onClick = { isSelectionMode = true },
                        modifier = Modifier.testTag("enable_video_selection_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Checklist,
                            contentDescription = "Select Videos",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    // Scan Folder (Telegram, WhatsApp, Downloads, etc.)
                    IconButton(
                        onClick = { folderPickerLauncher.launch(null) },
                        modifier = Modifier.testTag("scan_folder_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = stringResource(R.string.action_scan_folder),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    // Toggle between Gallery Photo Grid and Detailed List
                    IconButton(
                        onClick = { isGalleryView = !isGalleryView },
                        modifier = Modifier.testTag("toggle_gallery_view_button")
                    ) {
                        Icon(
                            imageVector = if (isGalleryView) Icons.Default.ViewList else Icons.Default.GridView,
                            contentDescription = if (isGalleryView) stringResource(R.string.view_mode_list) else stringResource(R.string.view_mode_gallery),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    IconButton(
                        onClick = { mediaViewModel.scanMedia() },
                        modifier = Modifier.testTag("refresh_videos_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.action_refresh)
                        )
                    }
                }
            )
        }

        // Search & Sort bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { mediaViewModel.setSearchQuery(it) },
                placeholder = {
                    Text(
                        text = stringResource(R.string.search_hint),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("video_search_input"),
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                singleLine = true,
                maxLines = 1,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotBlank()) {
                        IconButton(
                            onClick = { mediaViewModel.setSearchQuery("") },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = "Clear",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                ),
                shape = RoundedCornerShape(18.dp)
            )

            Box {
                IconButton(
                    onClick = { showSortMenu = true },
                    modifier = Modifier.testTag("sort_videos_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Sort,
                        contentDescription = stringResource(R.string.sort_by),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.sort_date)) },
                        onClick = {
                            mediaViewModel.setSortOrder(MediaSortOrder.DATE_DESC)
                            showSortMenu = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.sort_name)) },
                        onClick = {
                            mediaViewModel.setSortOrder(MediaSortOrder.TITLE_ASC)
                            showSortMenu = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.sort_size)) },
                        onClick = {
                            mediaViewModel.setSortOrder(MediaSortOrder.SIZE_DESC)
                            showSortMenu = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.sort_duration)) },
                        onClick = {
                            mediaViewModel.setSortOrder(MediaSortOrder.DURATION_DESC)
                            showSortMenu = false
                        }
                    )
                }
            }
        }

        // View Mode Filter Tabs (All Videos vs System Folders) with count centered directly underneath the name
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Card(
                onClick = { selectedTab = 0 },
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (selectedTab == 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                ),
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = if (selectedTab == 0) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("tab_all_videos")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Videocam,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (selectedTab == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.tab_all_videos),
                            fontSize = 12.5.sp,
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Medium,
                            color = if (selectedTab == 0) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "(${videos.size})",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selectedTab == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }

            Card(
                onClick = { selectedTab = 1 },
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (selectedTab == 1) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                ),
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = if (selectedTab == 1) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("tab_video_folders")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (selectedTab == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.tab_system_folders),
                            fontSize = 12.5.sp,
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Medium,
                            color = if (selectedTab == 1) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "(${videoFolders.size})",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selectedTab == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }

        // Space before list content
        Spacer(modifier = Modifier.height(2.dp))

        // Full Storage Access Banner for scanning Telegram, WhatsApp and all system folders
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !isAllFilesGranted) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f),
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("all_files_permission_banner_videos")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.all_files_banner_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.all_files_banner_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                        )
                    }
                    Button(
                        onClick = {
                            val intent = MediaScanManager.getAllFilesAccessIntent(context)
                            context.startActivity(intent)
                        },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.grant_permission_btn),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }

        if (selectedTab == 1) {
            if (videoFolders.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.empty_video_folders),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 130.dp, top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(videoFolders, key = { it.folderPath }) { folder ->
                        VideoFolderCard(
                            folder = folder,
                            onClick = { selectedFolderForDialog = folder },
                            onRename = { folderToRename = folder }
                        )
                    }
                }
            }
        } else if (videos.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.empty_videos),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { mediaViewModel.scanMedia() }) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.size(6.dp))
                            Text(stringResource(R.string.action_refresh))
                        }
                        OutlinedButton(onClick = { folderPickerLauncher.launch(null) }) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null)
                            Spacer(modifier = Modifier.size(6.dp))
                            Text(stringResource(R.string.action_scan_folder))
                        }
                    }
                }
            }
        } else {
            AnimatedContent(
                targetState = isGalleryView,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "view_mode_animation",
                modifier = Modifier.fillMaxSize()
            ) { inGalleryMode ->
                if (inGalleryMode) {
                    // 1. Photo Gallery Grid View (Displays videos like photos in gallery)
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 150.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 130.dp, top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(videos, key = { it.id }) { video ->
                            val isFav = favorites.any { it.mediaId == video.id }
                            val isSelected = selectedIds.contains(video.id)
                            VideoPhotoCard(
                                item = video,
                                isFavorite = isFav,
                                onClick = { onPlayVideo(video) },
                                onToggleFavorite = { mediaViewModel.toggleFavorite(video) },
                                onAddToPlaylist = { onAddToPlaylist(video) },
                                onRename = { onRename(video) },
                                onShowInfo = { onShowMediaInfo(video) },
                                onDelete = { itemToDelete = video },
                                onShare = { ShareUtils.shareMediaItem(context, video) },
                                onConvertToMp3 = { mediaViewModel.convertVideoToMp3(video) },
                                isSelected = isSelected,
                                isSelectionMode = isSelectionMode,
                                onSelectionToggle = {
                                    if (isSelected) selectedIds.remove(video.id) else selectedIds.add(video.id)
                                }
                            )
                        }
                    }
                } else {
                    // 2. Detailed List View
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 130.dp, top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(videos, key = { it.id }) { video ->
                            val isFav = favorites.any { it.mediaId == video.id }
                            val isSelected = selectedIds.contains(video.id)
                            MediaItemCard(
                                item = video,
                                isFavorite = isFav,
                                onClick = { onPlayVideo(video) },
                                onToggleFavorite = { mediaViewModel.toggleFavorite(video) },
                                onAddToPlaylist = { onAddToPlaylist(video) },
                                onRename = { onRename(video) },
                                onShowInfo = { onShowMediaInfo(video) },
                                onDelete = { itemToDelete = video },
                                onShare = { ShareUtils.shareMediaItem(context, video) },
                                onConvertToMp3 = { mediaViewModel.convertVideoToMp3(video) },
                                isSelected = isSelected,
                                isSelectionMode = isSelectionMode,
                                onSelectionToggle = {
                                    if (isSelected) selectedIds.remove(video.id) else selectedIds.add(video.id)
                                }
                            )
                        }
                    }
                }
            }
        }

        // Single Item Delete Dialog
        itemToDelete?.let { video ->
            DeleteOptionDialog(
                itemCount = 1,
                onDeleteFromAppOnly = {
                    mediaViewModel.deleteMediaItemFromAppOnly(video)
                    itemToDelete = null
                },
                onDeletePermanentlyDevice = {
                    mediaViewModel.deleteMediaItemPermanently(video)
                    itemToDelete = null
                },
                onDismiss = { itemToDelete = null }
            )
        }

        // Batch Delete Dialog
        if (showBatchDeleteDialog) {
            val itemsToDelete = videos.filter { it.id in selectedIds }
            DeleteOptionDialog(
                itemCount = itemsToDelete.size,
                onDeleteFromAppOnly = {
                    itemsToDelete.forEach { mediaViewModel.deleteMediaItemFromAppOnly(it) }
                    selectedIds.clear()
                    isSelectionMode = false
                    showBatchDeleteDialog = false
                },
                onDeletePermanentlyDevice = {
                    itemsToDelete.forEach { mediaViewModel.deleteMediaItemPermanently(it) }
                    selectedIds.clear()
                    isSelectionMode = false
                    showBatchDeleteDialog = false
                },
                onDismiss = { showBatchDeleteDialog = false }
            )
        }

        // Selected Folder Videos Dialog
        selectedFolderForDialog?.let { folder ->
            FolderVideosDialog(
                folder = folder,
                favorites = favorites,
                onPlayVideo = onPlayVideo,
                onToggleFavorite = { mediaViewModel.toggleFavorite(it) },
                onAddToPlaylist = onAddToPlaylist,
                onRenameVideo = onRename,
                onShowMediaInfo = onShowMediaInfo,
                onDeleteVideo = { itemToDelete = it },
                onShareVideo = { ShareUtils.shareMediaItem(context, it) },
                onConvertToMp3 = { mediaViewModel.convertVideoToMp3(it) },
                onDismiss = { selectedFolderForDialog = null }
            )
        }

        // Rename Folder Dialog
        folderToRename?.let { folder ->
            RenameFolderDialog(
                currentName = folder.folderName,
                onConfirm = { newName ->
                    mediaViewModel.renameFolder(folder.folderPath, newName)
                    folderToRename = null
                },
                onDismiss = { folderToRename = null }
            )
        }
    }
}
