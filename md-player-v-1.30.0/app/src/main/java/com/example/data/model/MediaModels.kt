package com.example.data.model

import android.net.Uri
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Represents a media item in the local library or streaming source.
 */
@Entity(tableName = "media_items")
data class MediaItemEntity(
    @PrimaryKey val id: String, // MediaStore ID or URI string
    val uriString: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val path: String = "",
    val mimeType: String = "",
    val isVideo: Boolean = true,
    val resolution: String = "", // e.g. "1920x1080"
    val dateAdded: Long = System.currentTimeMillis(),
    val isFavorite: Boolean = false
) {
    val uri: Uri
        get() = Uri.parse(uriString)
}

/**
 * Tracks resume playback position for videos and audios.
 */
@Entity(tableName = "playback_progress")
data class PlaybackProgressEntity(
    @PrimaryKey val mediaId: String,
    val positionMs: Long,
    val durationMs: Long,
    val lastPlayedTime: Long = System.currentTimeMillis()
)

/**
 * User-created playlists.
 */
@Entity(tableName = "folder_custom_names")
data class FolderCustomNameEntity(
    @PrimaryKey val folderPath: String,
    val customName: String
)

/**
 * User-created playlists.
 */
@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val playlistId: Long = 0L,
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Cross-reference for media items in playlists.
 */
@Entity(
    tableName = "playlist_items",
    primaryKeys = ["playlistId", "mediaId"]
)
data class PlaylistItemCrossRef(
    val playlistId: Long,
    val mediaId: String,
    val orderIndex: Int = 0
)

/**
 * Favorites entity for quick querying.
 */
@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val mediaId: String,
    val addedAt: Long = System.currentTimeMillis()
)

/**
 * UI model representing track options (audio, subtitle, video quality).
 */
data class MediaTrack(
    val id: String,
    val name: String,
    val language: String? = null,
    val isSelected: Boolean = false,
    val groupIndex: Int,
    val trackIndex: Int
)

/**
 * Aspect ratio resize modes for video player.
 */
enum class AspectRatioMode(val labelResId: Int) {
    FIT(1),
    FILL(2),
    ZOOM(3),
    FIXED_16_9(4),
    FIXED_4_3(5)
}

/**
 * Repeat modes for audio player.
 */
enum class PlayerRepeatMode {
    OFF,
    ONE,
    ALL
}
