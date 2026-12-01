package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.MediaItemEntity
import com.example.ui.components.AppTopBar
import com.example.ui.components.AudioListItem
import com.example.ui.components.MediaItemCard
import com.example.ui.components.VideoPhotoCard
import com.example.ui.viewmodel.MediaViewModel

import androidx.compose.ui.platform.LocalContext
import com.example.ui.components.DeleteOptionDialog
import com.example.ui.util.ShareUtils

@Composable
fun HistoryScreen(
    mediaViewModel: MediaViewModel,
    onBackClick: (() -> Unit)? = null,
    onPlayMedia: (MediaItemEntity) -> Unit,
    onRename: (MediaItemEntity) -> Unit = {},
    onShowMediaInfo: (MediaItemEntity) -> Unit = {},
    onAddToPlaylist: (MediaItemEntity) -> Unit = {}
) {
    if (onBackClick != null) {
        BackHandler { onBackClick() }
    }

    val context = LocalContext.current
    val history by mediaViewModel.playbackHistory.collectAsStateWithLifecycle()
    val allMedia by mediaViewModel.allMediaItems.collectAsStateWithLifecycle()
    val favorites by mediaViewModel.allFavorites.collectAsStateWithLifecycle()

    val historyItems = history.mapNotNull { progress ->
        allMedia.find { it.id == progress.mediaId }?.let { item ->
            Pair(item, progress.positionMs)
        }
    }

    val videoHistory = historyItems.filter { it.first.isVideo }
    val audioHistory = historyItems.filter { !it.first.isVideo }

    var selectedTabIndex by remember { mutableIntStateOf(0) }
    var isGridView by rememberSaveable { mutableStateOf(true) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var itemToDelete by remember { mutableStateOf<MediaItemEntity?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("history_screen")
    ) {
        AppTopBar(
            title = stringResource(R.string.nav_history),
            onBackClick = onBackClick,
            actions = {
                if (selectedTabIndex == 0 && videoHistory.isNotEmpty()) {
                    IconButton(
                        onClick = { isGridView = !isGridView },
                        modifier = Modifier.testTag("toggle_history_grid_view")
                    ) {
                        Icon(
                            imageVector = if (isGridView) Icons.Default.ViewList else Icons.Default.GridView,
                            contentDescription = if (isGridView) "List view" else "Grid view",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (history.isNotEmpty()) {
                    IconButton(
                        onClick = { showClearConfirmDialog = true },
                        modifier = Modifier.testTag("clear_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = stringResource(R.string.clear_history_confirm_title),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        )

        // 2 Category Tabs: Videos & Audios
        TabRow(
            selectedTabIndex = selectedTabIndex,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.primary,
            indicator = { tabPositions ->
                TabRowDefaults.SecondaryIndicator(
                    modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTabIndex]),
                    color = MaterialTheme.colorScheme.primary
                )
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Tab(
                selected = selectedTabIndex == 0,
                onClick = { selectedTabIndex = 0 },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Videocam,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.nav_videos),
                            fontWeight = if (selectedTabIndex == 0) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 13.5.sp
                        )
                        if (videoHistory.isNotEmpty()) {
                            Badge(
                                containerColor = if (selectedTabIndex == 0)
                                    MaterialTheme.colorScheme.primary
                                else
                                    MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = if (selectedTabIndex == 0)
                                    MaterialTheme.colorScheme.onPrimary
                                else
                                    MaterialTheme.colorScheme.onSurfaceVariant
                            ) {
                                Text(
                                    text = "${videoHistory.size}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.testTag("tab_history_videos")
            )

            Tab(
                selected = selectedTabIndex == 1,
                onClick = { selectedTabIndex = 1 },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Audiotrack,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.nav_audios),
                            fontWeight = if (selectedTabIndex == 1) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 13.5.sp
                        )
                        if (audioHistory.isNotEmpty()) {
                            Badge(
                                containerColor = if (selectedTabIndex == 1)
                                    MaterialTheme.colorScheme.primary
                                else
                                    MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = if (selectedTabIndex == 1)
                                    MaterialTheme.colorScheme.onPrimary
                                else
                                    MaterialTheme.colorScheme.onSurfaceVariant
                            ) {
                                Text(
                                    text = "${audioHistory.size}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.testTag("tab_history_audios")
            )
        }

        // Subheader Bar: Video item count & Segmented View Toggle (شبكة vs قائمة)
        if (selectedTabIndex == 0 && videoHistory.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Videocam,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "${videoHistory.size} " + stringResource(R.string.nav_videos),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Segmented View Toggle: Grid (شبكة) vs List (قائمة)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                ) {
                    Row(
                        modifier = Modifier.padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Grid option (شبكة)
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = if (isGridView) MaterialTheme.colorScheme.primary else Color.Transparent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .clickable { isGridView = true }
                                .testTag("history_view_grid_option")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.GridView,
                                    contentDescription = null,
                                    tint = if (isGridView) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = stringResource(R.string.view_grid),
                                    fontSize = 12.sp,
                                    fontWeight = if (isGridView) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isGridView) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // List option (قائمة)
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = if (!isGridView) MaterialTheme.colorScheme.primary else Color.Transparent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .clickable { isGridView = false }
                                .testTag("history_view_list_option")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ViewList,
                                    contentDescription = null,
                                    tint = if (!isGridView) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = stringResource(R.string.view_list),
                                    fontSize = 12.sp,
                                    fontWeight = if (!isGridView) FontWeight.Bold else FontWeight.Normal,
                                    color = if (!isGridView) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // Tab Content
        if (selectedTabIndex == 0) {
            // Videos History
            if (videoHistory.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Videocam,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.empty_history_videos),
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                AnimatedContent(
                    targetState = isGridView,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "history_view_mode_animation",
                    modifier = Modifier.fillMaxSize()
                ) { inGrid ->
                    if (inGrid) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 150.dp),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 130.dp, top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(videoHistory, key = { it.first.id }) { (item, posMs) ->
                                VideoPhotoCard(
                                    item = item,
                                    isFavorite = favorites.any { it.mediaId == item.id },
                                    playbackPositionMs = posMs,
                                    onClick = { onPlayMedia(item) },
                                    onToggleFavorite = { mediaViewModel.toggleFavorite(item) },
                                    onAddToPlaylist = { onAddToPlaylist(item) },
                                    onRename = { onRename(item) },
                                    onShowInfo = { onShowMediaInfo(item) },
                                    onDelete = { itemToDelete = item },
                                    onShare = { ShareUtils.shareMediaItem(context, item) },
                                    onConvertToMp3 = { mediaViewModel.convertVideoToMp3(item) }
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 130.dp, top = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(videoHistory, key = { it.first.id }) { (item, posMs) ->
                                MediaItemCard(
                                    item = item,
                                    isFavorite = favorites.any { it.mediaId == item.id },
                                    progressMs = posMs,
                                    onClick = { onPlayMedia(item) },
                                    onToggleFavorite = { mediaViewModel.toggleFavorite(item) },
                                    onAddToPlaylist = { onAddToPlaylist(item) },
                                    onRename = { onRename(item) },
                                    onShowInfo = { onShowMediaInfo(item) },
                                    onDelete = { itemToDelete = item },
                                    onShare = { ShareUtils.shareMediaItem(context, item) },
                                    onConvertToMp3 = { mediaViewModel.convertVideoToMp3(item) }
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Audios History
            if (audioHistory.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Audiotrack,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.empty_history_audios),
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 130.dp, top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(audioHistory, key = { it.first.id }) { (item, posMs) ->
                        AudioListItem(
                            item = item,
                            isPlayingThis = false,
                            isFavorite = favorites.any { it.mediaId == item.id },
                            progressMs = posMs,
                            onClick = { onPlayMedia(item) },
                            onToggleFavorite = { mediaViewModel.toggleFavorite(item) },
                            onAddToPlaylist = { onAddToPlaylist(item) },
                            onRename = { onRename(item) },
                            onShowInfo = { onShowMediaInfo(item) },
                            onDelete = { itemToDelete = item },
                            onShare = { ShareUtils.shareMediaItem(context, item) }
                        )
                    }
                }
            }
        }
    }

    // Delete Option Dialog
    itemToDelete?.let { item ->
        DeleteOptionDialog(
            itemCount = 1,
            onDeleteFromAppOnly = {
                mediaViewModel.deleteMediaItemFromAppOnly(item)
                itemToDelete = null
            },
            onDeletePermanentlyDevice = {
                mediaViewModel.deleteMediaItemPermanently(item)
                itemToDelete = null
            },
            onDismiss = { itemToDelete = null }
        )
    }

    // Confirmation dialog to clear history
    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.clear_history_confirm_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(text = stringResource(R.string.clear_history_confirm_msg))
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirmDialog = false
                        mediaViewModel.clearHistory()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}
