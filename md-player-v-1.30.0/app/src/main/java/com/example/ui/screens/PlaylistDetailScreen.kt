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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.MediaItemEntity
import com.example.ui.components.AppTopBar
import com.example.ui.components.AudioListItem
import com.example.ui.components.MediaItemCard
import com.example.ui.viewmodel.MediaViewModel

@Composable
fun PlaylistDetailScreen(
    playlistId: Long,
    playlistName: String,
    mediaViewModel: MediaViewModel,
    onBackClick: () -> Unit,
    onPlayMedia: (MediaItemEntity) -> Unit,
    onPlayAll: (List<MediaItemEntity>) -> Unit,
    onRename: (MediaItemEntity) -> Unit = {},
    onShowMediaInfo: (MediaItemEntity) -> Unit = {}
) {
    BackHandler { onBackClick() }

    val itemsFlow = mediaViewModel.getItemsForPlaylist(playlistId)
    val items by itemsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val favorites by mediaViewModel.allFavorites.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("playlist_detail_screen")
    ) {
        AppTopBar(
            title = playlistName,
            onBackClick = onBackClick,
            actions = {
                if (items.isNotEmpty()) {
                    IconButton(
                        onClick = { onPlayAll(items) },
                        modifier = Modifier.testTag("play_all_playlist_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Play All",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        )

        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "This playlist is empty. Add items from the video or audio screens.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.selected_count_format, items.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = { onPlayAll(items) },
                    modifier = Modifier.testTag("play_playlist_button")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.size(4.dp))
                    Text(stringResource(R.string.action_play))
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items, key = { it.id }) { item ->
                    if (item.isVideo) {
                        MediaItemCard(
                            item = item,
                            isFavorite = favorites.any { it.mediaId == item.id },
                            onClick = { onPlayMedia(item) },
                            onToggleFavorite = { mediaViewModel.toggleFavorite(item) },
                            onAddToPlaylist = {},
                            onRename = { onRename(item) },
                            onShowInfo = { onShowMediaInfo(item) },
                            onDelete = { mediaViewModel.removeItemFromPlaylist(playlistId, item.id) },
                            onConvertToMp3 = { mediaViewModel.convertVideoToMp3(item) }
                        )
                    } else {
                        AudioListItem(
                            item = item,
                            isPlayingThis = false,
                            isFavorite = favorites.any { it.mediaId == item.id },
                            onClick = { onPlayMedia(item) },
                            onToggleFavorite = { mediaViewModel.toggleFavorite(item) },
                            onAddToPlaylist = {},
                            onRename = { onRename(item) },
                            onShowInfo = { onShowMediaInfo(item) },
                            onDelete = { mediaViewModel.removeItemFromPlaylist(playlistId, item.id) }
                        )
                    }
                }
            }
        }
    }
}
