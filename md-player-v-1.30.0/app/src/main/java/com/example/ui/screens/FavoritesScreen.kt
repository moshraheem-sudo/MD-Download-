package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.MediaItemEntity
import com.example.ui.components.AppTopBar
import com.example.ui.components.AudioListItem
import com.example.ui.components.MediaItemCard
import com.example.ui.viewmodel.MediaViewModel

import androidx.compose.ui.platform.LocalContext
import com.example.ui.components.DeleteOptionDialog
import com.example.ui.util.ShareUtils

@Composable
fun FavoritesScreen(
    mediaViewModel: MediaViewModel,
    onBackClick: (() -> Unit)? = null,
    onPlayMedia: (MediaItemEntity) -> Unit,
    onRename: (MediaItemEntity) -> Unit = {},
    onShowMediaInfo: (MediaItemEntity) -> Unit,
    onAddToPlaylist: (MediaItemEntity) -> Unit
) {
    if (onBackClick != null) {
        BackHandler { onBackClick() }
    }

    val context = LocalContext.current
    val favorites by mediaViewModel.allFavorites.collectAsStateWithLifecycle()
    val videos by mediaViewModel.allVideos.collectAsStateWithLifecycle()
    val audios by mediaViewModel.allAudios.collectAsStateWithLifecycle()

    val allMedia = videos + audios
    val favoriteItems = favorites.mapNotNull { fav -> allMedia.find { it.id == fav.mediaId } }

    val favoriteVideos = favoriteItems.filter { it.isVideo }
    val favoriteAudios = favoriteItems.filter { !it.isVideo }

    var selectedTabIndex by remember { mutableIntStateOf(0) }
    var itemToDelete by remember { mutableStateOf<MediaItemEntity?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("favorites_screen")
    ) {
        AppTopBar(
            title = stringResource(R.string.nav_favorites),
            onBackClick = onBackClick
        )

        // 2 Category Tabs: Videos & Audio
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
                        Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            text = stringResource(R.string.filter_videos),
                            fontWeight = if (selectedTabIndex == 0) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 13.sp
                        )
                        if (favoriteVideos.isNotEmpty()) {
                            Badge(
                                containerColor = if (selectedTabIndex == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = if (selectedTabIndex == 0) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            ) {
                                Text("${favoriteVideos.size}", fontSize = 10.sp)
                            }
                        }
                    }
                },
                modifier = Modifier.testTag("tab_favorite_videos")
            )

            Tab(
                selected = selectedTabIndex == 1,
                onClick = { selectedTabIndex = 1 },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Audiotrack, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            text = stringResource(R.string.filter_audios),
                            fontWeight = if (selectedTabIndex == 1) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 13.sp
                        )
                        if (favoriteAudios.isNotEmpty()) {
                            Badge(
                                containerColor = if (selectedTabIndex == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = if (selectedTabIndex == 1) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            ) {
                                Text("${favoriteAudios.size}", fontSize = 10.sp)
                            }
                        }
                    }
                },
                modifier = Modifier.testTag("tab_favorite_audios")
            )
        }

        val currentList = if (selectedTabIndex == 0) favoriteVideos else favoriteAudios

        if (currentList.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = if (selectedTabIndex == 0) Icons.Default.Videocam else Icons.Default.Audiotrack,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        modifier = Modifier.size(54.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = if (selectedTabIndex == 0) stringResource(R.string.empty_favorite_videos) else stringResource(R.string.empty_favorite_audios),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 130.dp, top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(currentList, key = { it.id }) { item ->
                    if (item.isVideo) {
                        MediaItemCard(
                            item = item,
                            isFavorite = true,
                            onClick = { onPlayMedia(item) },
                            onToggleFavorite = { mediaViewModel.toggleFavorite(item) },
                            onAddToPlaylist = { onAddToPlaylist(item) },
                            onRename = { onRename(item) },
                            onShowInfo = { onShowMediaInfo(item) },
                            onDelete = { itemToDelete = item },
                            onShare = { ShareUtils.shareMediaItem(context, item) },
                            onConvertToMp3 = { mediaViewModel.convertVideoToMp3(item) }
                        )
                    } else {
                        AudioListItem(
                            item = item,
                            isPlayingThis = false,
                            isFavorite = true,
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

        // Single Item Delete Dialog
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
    }
}
