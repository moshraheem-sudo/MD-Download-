package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.data.model.FavoriteEntity
import com.example.data.model.MediaItemEntity
import com.example.data.model.PlaybackProgressEntity
import com.example.data.model.PlaylistEntity
import com.example.data.model.PlaylistItemCrossRef
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaDao {

    // Cached Media Items
    @Query("SELECT * FROM media_items ORDER BY dateAdded DESC")
    fun getAllMediaItems(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE isVideo = 1 ORDER BY dateAdded DESC")
    fun getAllVideos(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE isVideo = 0 ORDER BY dateAdded DESC")
    fun getAllAudios(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items ORDER BY dateAdded DESC")
    suspend fun getAllMediaItemsOnce(): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE id = :id LIMIT 1")
    suspend fun getMediaItemById(id: String): MediaItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMediaItems(items: List<MediaItemEntity>)

    @Query("DELETE FROM media_items WHERE id = :id")
    suspend fun deleteMediaItemById(id: String)

    @Query("DELETE FROM media_items WHERE id IN (:ids)")
    suspend fun deleteMediaItemsByIds(ids: List<String>)

    @Query("UPDATE media_items SET title = :newTitle WHERE id = :id")
    suspend fun updateMediaTitle(id: String, newTitle: String)

    @Query("UPDATE media_items SET durationMs = :durationMs WHERE id = :id AND (durationMs <= 0 OR durationMs IS NULL)")
    suspend fun updateMediaDuration(id: String, durationMs: Long)

    @Query("UPDATE media_items SET durationMs = CASE WHEN :durationMs > 0 THEN :durationMs ELSE durationMs END, resolution = CASE WHEN resolution = '' AND :resolution != '' THEN :resolution ELSE resolution END WHERE id = :id")
    suspend fun updateVideoMetadata(id: String, durationMs: Long, resolution: String)

    @Query("UPDATE media_items SET durationMs = CASE WHEN :durationMs > 0 THEN :durationMs ELSE durationMs END, artist = CASE WHEN (artist = '' OR artist = 'Local File' OR artist = 'Unknown Artist') AND :artist != '' THEN :artist ELSE artist END, album = CASE WHEN (album = '' OR album = 'Storage' OR album = 'Unknown Album') AND :album != '' THEN :album ELSE album END WHERE id = :id")
    suspend fun updateAudioMetadata(id: String, durationMs: Long, artist: String, album: String)

    // Playback Progress & History
    @Query("SELECT * FROM playback_progress ORDER BY lastPlayedTime DESC")
    fun getAllPlaybackProgress(): Flow<List<PlaybackProgressEntity>>

    @Query("SELECT * FROM playback_progress WHERE mediaId = :mediaId LIMIT 1")
    suspend fun getProgressForMedia(mediaId: String): PlaybackProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePlaybackProgress(progress: PlaybackProgressEntity)

    @Query("DELETE FROM playback_progress WHERE mediaId = :mediaId")
    suspend fun clearProgressForMedia(mediaId: String)

    @Query("DELETE FROM playback_progress")
    suspend fun clearAllHistory()

    // Favorites
    @Query("SELECT * FROM favorites ORDER BY addedAt DESC")
    fun getAllFavorites(): Flow<List<FavoriteEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE mediaId = :mediaId)")
    fun isFavorite(mediaId: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addFavorite(favorite: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE mediaId = :mediaId")
    suspend fun removeFavorite(mediaId: String)

    // Playlists
    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun getAllPlaylists(): Flow<List<PlaylistEntity>>

    // Custom Folder Names
    @Query("SELECT * FROM folder_custom_names")
    fun getFolderCustomNames(): Flow<List<com.example.data.model.FolderCustomNameEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveFolderCustomName(folderCustomName: com.example.data.model.FolderCustomNameEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun createPlaylist(playlist: PlaylistEntity): Long

    @Query("DELETE FROM playlists WHERE playlistId = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addItemToPlaylist(crossRef: PlaylistItemCrossRef)

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId AND mediaId = :mediaId")
    suspend fun removeItemFromPlaylist(playlistId: Long, mediaId: String)

    @Query("""
        SELECT m.* FROM media_items m
        INNER JOIN playlist_items p ON m.id = p.mediaId
        WHERE p.playlistId = :playlistId
        ORDER BY p.orderIndex ASC
    """)
    fun getItemsForPlaylist(playlistId: Long): Flow<List<MediaItemEntity>>
}
