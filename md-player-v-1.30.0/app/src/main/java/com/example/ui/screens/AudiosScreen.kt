package com.example.ui.screens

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.Button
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.MediaItemEntity
import com.example.ui.components.AppTopBar
import com.example.ui.components.AudioListItem
import com.example.ui.viewmodel.MediaSortOrder
import com.example.ui.viewmodel.MediaViewModel
import com.example.ui.viewmodel.PlayerViewModel

import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.platform.LocalContext
import com.example.ui.components.DeleteOptionDialog
import com.example.ui.util.ShareUtils

@Composable
fun AudiosScreen(
    mediaViewModel: MediaViewModel,
    playerViewModel: PlayerViewModel,
    onBackClick: (() -> Unit)? = null,
    onPlayAudio: (MediaItemEntity) -> Unit,
    onRename: (MediaItemEntity) -> Unit = {},
    onShowMediaInfo: (MediaItemEntity) -> Unit,
    onAddToPlaylist: (MediaItemEntity) -> Unit
) {
    val context = LocalContext.current
    val audios by mediaViewModel.filteredAudios.collectAsStateWithLifecycle()
    val searchQuery by mediaViewModel.searchQuery.collectAsStateWithLifecycle()
    val favorites by mediaViewModel.allFavorites.collectAsStateWithLifecycle()
    val currentPlayingMedia by playerViewModel.currentMediaItem.collectAsStateWithLifecycle()
    val scanProgress by mediaViewModel.scanProgress.collectAsStateWithLifecycle()

    var showSortMenu by remember { mutableStateOf(false) }

    // Multi-selection state
    var isSelectionMode by remember { mutableStateOf(false) }
    val selectedIds = remember { mutableStateListOf<String>() }

    // Deletion states
    var itemToDelete by remember { mutableStateOf<MediaItemEntity?>(null) }
    var showBatchDeleteDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("audios_screen")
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
                        if (selectedIds.size == audios.size) {
                            selectedIds.clear()
                        } else {
                            selectedIds.clear()
                            selectedIds.addAll(audios.map { it.id })
                        }
                    }) {
                        Icon(
                            imageVector = if (selectedIds.size == audios.size) Icons.Default.Deselect else Icons.Default.SelectAll,
                            contentDescription = stringResource(R.string.action_select_all)
                        )
                    }
                    // Share selected
                    IconButton(
                        enabled = selectedIds.isNotEmpty(),
                        onClick = {
                            val selectedItems = audios.filter { it.id in selectedIds }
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
                title = stringResource(R.string.nav_audios),
                onBackClick = null,
                actions = {
                    IconButton(
                        onClick = { isSelectionMode = true },
                        modifier = Modifier.testTag("enable_audio_selection_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Checklist,
                            contentDescription = "Select Audios",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    IconButton(
                        onClick = { mediaViewModel.scanMedia() },
                        modifier = Modifier.testTag("refresh_audios_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.action_refresh)
                        )
                    }
                }
            )
        }

        // Search & Sort row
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
                    .testTag("audio_search_input"),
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
                    modifier = Modifier.testTag("sort_audios_button")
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
                        text = { Text(stringResource(R.string.sort_duration)) },
                        onClick = {
                            mediaViewModel.setSortOrder(MediaSortOrder.DURATION_DESC)
                            showSortMenu = false
                        }
                    )
                }
            }
        }

        // Counter
        Text(
            text = stringResource(R.string.audios_count_formatted, audios.size),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
        )

        if (audios.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.empty_audios),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = { mediaViewModel.scanMedia() }) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(stringResource(R.string.action_refresh))
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 130.dp, top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(audios, key = { it.id }) { audio ->
                    val isFav = favorites.any { it.mediaId == audio.id }
                    val isPlayingThis = currentPlayingMedia?.id == audio.id
                    val isSelected = selectedIds.contains(audio.id)
                    AudioListItem(
                        item = audio,
                        isPlayingThis = isPlayingThis,
                        isFavorite = isFav,
                        onClick = { onPlayAudio(audio) },
                        onToggleFavorite = { mediaViewModel.toggleFavorite(audio) },
                        onAddToPlaylist = { onAddToPlaylist(audio) },
                        onRename = { onRename(audio) },
                        onShowInfo = { onShowMediaInfo(audio) },
                        onDelete = { itemToDelete = audio },
                        onShare = { ShareUtils.shareMediaItem(context, audio) },
                        isSelected = isSelected,
                        isSelectionMode = isSelectionMode,
                        onSelectionToggle = {
                            if (isSelected) selectedIds.remove(audio.id) else selectedIds.add(audio.id)
                        }
                    )
                }
            }
        }

        // Single Item Delete Dialog
        itemToDelete?.let { audio ->
            DeleteOptionDialog(
                itemCount = 1,
                onDeleteFromAppOnly = {
                    mediaViewModel.deleteMediaItemFromAppOnly(audio)
                    itemToDelete = null
                },
                onDeletePermanentlyDevice = {
                    mediaViewModel.deleteMediaItemPermanently(audio)
                    itemToDelete = null
                },
                onDismiss = { itemToDelete = null }
            )
        }

        // Batch Delete Dialog
        if (showBatchDeleteDialog) {
            val itemsToDelete = audios.filter { it.id in selectedIds }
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
    }
}
