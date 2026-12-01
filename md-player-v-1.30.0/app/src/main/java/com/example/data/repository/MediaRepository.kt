package com.example.data.repository

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.example.data.local.AppDatabase
import com.example.data.local.MediaDao
import com.example.data.model.FavoriteEntity
import com.example.data.model.MediaItemEntity
import com.example.data.model.PlaybackProgressEntity
import com.example.data.model.PlaylistEntity
import com.example.data.model.PlaylistItemCrossRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class MediaRepository(private val context: Context) {

    private val db = AppDatabase.getDatabase(context)
    private val dao: MediaDao = db.mediaDao()

    val allMediaItems: Flow<List<MediaItemEntity>> = dao.getAllMediaItems()
    val allVideos: Flow<List<MediaItemEntity>> = dao.getAllVideos()
    val allAudios: Flow<List<MediaItemEntity>> = dao.getAllAudios()
    val allPlaybackProgress: Flow<List<PlaybackProgressEntity>> = dao.getAllPlaybackProgress()
    val allFavorites: Flow<List<FavoriteEntity>> = dao.getAllFavorites()
    val allPlaylists: Flow<List<PlaylistEntity>> = dao.getAllPlaylists()
    val folderCustomNames: Flow<List<com.example.data.model.FolderCustomNameEntity>> = dao.getFolderCustomNames()

    suspend fun renameFolder(folderPath: String, newName: String) = withContext(Dispatchers.IO) {
        dao.saveFolderCustomName(com.example.data.model.FolderCustomNameEntity(folderPath, newName))
    }

    suspend fun purgeAllSampleMedia() = withContext(Dispatchers.IO) {
        try {
            // Permanently remove any default sample items
            dao.deleteMediaItemById("sample_video_1")
            dao.deleteMediaItemById("sample_video_2")
            dao.deleteMediaItemById("sample_video_3")
            dao.deleteMediaItemById("sample_audio_1")
            dao.deleteMediaItemById("sample_audio_2")
        } catch (_: Exception) {}
    }

    fun isFavorite(mediaId: String): Flow<Boolean> = dao.isFavorite(mediaId)

    suspend fun getMediaItemById(id: String): MediaItemEntity? = dao.getMediaItemById(id)

    suspend fun getProgressForMedia(id: String): PlaybackProgressEntity? = dao.getProgressForMedia(id)

    suspend fun saveProgress(mediaId: String, positionMs: Long, durationMs: Long) {
        if (positionMs >= 500L) {
            val safeDuration = durationMs.coerceAtLeast(0L)
            dao.savePlaybackProgress(
                PlaybackProgressEntity(
                    mediaId = mediaId,
                    positionMs = positionMs,
                    durationMs = safeDuration,
                    lastPlayedTime = System.currentTimeMillis()
                )
            )
            if (safeDuration > 0L) {
                dao.updateMediaDuration(mediaId, safeDuration)
            }
        }
    }

    suspend fun toggleFavorite(mediaId: String, isCurrentlyFavorite: Boolean) {
        if (isCurrentlyFavorite) {
            dao.removeFavorite(mediaId)
        } else {
            dao.addFavorite(FavoriteEntity(mediaId = mediaId))
        }
    }

    suspend fun createPlaylist(name: String): Long {
        return dao.createPlaylist(PlaylistEntity(name = name))
    }

    suspend fun deletePlaylist(playlistId: Long) {
        dao.deletePlaylist(playlistId)
    }

    suspend fun addItemToPlaylist(playlistId: Long, mediaId: String) {
        dao.addItemToPlaylist(PlaylistItemCrossRef(playlistId = playlistId, mediaId = mediaId))
    }

    suspend fun removeItemFromPlaylist(playlistId: Long, mediaId: String) {
        dao.removeItemFromPlaylist(playlistId, mediaId)
    }

    fun getItemsForPlaylist(playlistId: Long): Flow<List<MediaItemEntity>> {
        return dao.getItemsForPlaylist(playlistId)
    }

    suspend fun clearHistory() {
        dao.clearAllHistory()
    }

    suspend fun updateMediaTitle(id: String, newTitle: String) = withContext(Dispatchers.IO) {
        dao.updateMediaTitle(id, newTitle)
    }

    suspend fun deleteMediaItemFromAppOnly(item: MediaItemEntity): Boolean = withContext(Dispatchers.IO) {
        try {
            dao.deleteMediaItemById(item.id)
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun deleteMediaItemPermanently(item: MediaItemEntity): Boolean = withContext(Dispatchers.IO) {
        try {
            dao.deleteMediaItemById(item.id)
            if (item.uriString.startsWith("content://")) {
                context.contentResolver.delete(item.uri, null, null)
            } else if (item.path.isNotBlank()) {
                java.io.File(item.path).delete()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Safely queries device MediaStore for local videos and audio files.
     */
    suspend fun scanDeviceMedia(): Result<Int> = withContext(Dispatchers.IO) {
        val discoveredItems = mutableListOf<MediaItemEntity>()

        // 1. Scan Videos
        try {
            val videoProjection = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.TITLE,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DATA,
                MediaStore.Video.Media.MIME_TYPE,
                MediaStore.Video.Media.WIDTH,
                MediaStore.Video.Media.HEIGHT,
                MediaStore.Video.Media.DATE_ADDED
            )

            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                videoProjection,
                null,
                null,
                "${MediaStore.Video.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val dataCol = cursor.getColumnIndex(MediaStore.Video.Media.DATA)
                val mimeCol = cursor.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
                val widthCol = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
                val heightCol = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    val title = cursor.getString(titleCol) ?: cursor.getString(nameCol) ?: "Video $id"
                    val duration = cursor.getLong(durationCol)
                    val size = cursor.getLong(sizeCol)
                    val path = if (dataCol >= 0) cursor.getString(dataCol) ?: "" else ""
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) ?: "video/*" else "video/*"
                    val width = if (widthCol >= 0) cursor.getInt(widthCol) else 0
                    val height = if (heightCol >= 0) cursor.getInt(heightCol) else 0
                    val res = if (width > 0 && height > 0) "${width}x${height}" else ""
                    val dateAdded = cursor.getLong(dateCol) * 1000L

                    discoveredItems.add(
                        MediaItemEntity(
                            id = "video_$id",
                            uriString = contentUri.toString(),
                            title = title,
                            durationMs = duration,
                            sizeBytes = size,
                            path = path,
                            mimeType = mime,
                            isVideo = true,
                            resolution = res,
                            dateAdded = dateAdded
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Permission or security exception on scanning
        }

        // 2. Scan Audio
        try {
            val audioProjection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.DATE_ADDED
            )

            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                audioProjection,
                null,
                null,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                val mimeCol = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                    val title = cursor.getString(titleCol) ?: "Audio $id"
                    val artist = if (artistCol >= 0) cursor.getString(artistCol) ?: "Unknown Artist" else "Unknown Artist"
                    val album = if (albumCol >= 0) cursor.getString(albumCol) ?: "Unknown Album" else "Unknown Album"
                    val duration = cursor.getLong(durationCol)
                    val size = cursor.getLong(sizeCol)
                    val path = if (dataCol >= 0) cursor.getString(dataCol) ?: "" else ""
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) ?: "audio/*" else "audio/*"
                    val dateAdded = cursor.getLong(dateCol) * 1000L

                    discoveredItems.add(
                        MediaItemEntity(
                            id = "audio_$id",
                            uriString = contentUri.toString(),
                            title = title,
                            artist = artist,
                            album = album,
                            durationMs = duration,
                            sizeBytes = size,
                            path = path,
                            mimeType = mime,
                            isVideo = false,
                            dateAdded = dateAdded
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Continue
        }

        if (discoveredItems.isNotEmpty()) {
            dao.insertMediaItems(discoveredItems)
        }
        Result.success(discoveredItems.size)
    }

    /**
     * Lightweight, silent background sync triggered by ContentObserver / onResume.
     * Discovers newly downloaded videos/audios and prunes deleted files.
     */
    suspend fun syncMediaInBackground(): com.example.service.ScanSummary? = withContext(Dispatchers.IO) {
        com.example.service.MediaScannerEngine.runQuickBackgroundSync(context)
    }

    /**
     * Traverses a folder selected via Storage Access Framework (SAF)
     * e.g. Telegram or WhatsApp folder, and indexes all video and audio files incrementally.
     */
    suspend fun scanFolderDocuments(treeUri: Uri): Int = withContext(Dispatchers.IO) {
        var count = 0
        val batch = mutableListOf<MediaItemEntity>()
        try {
            val rootDoc = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext 0
            val folderDisplayName = rootDoc.name?.takeIf { it.isNotBlank() } ?: "Selected Folder"

            suspend fun flushIfNeeded(force: Boolean = false) {
                if (batch.isNotEmpty() && (force || batch.size >= 10)) {
                    dao.insertMediaItems(batch.toList())
                    count += batch.size
                    batch.clear()
                }
            }

            suspend fun traverseDoc(doc: androidx.documentfile.provider.DocumentFile, currentFolder: String, depth: Int = 4) {
                if (depth < 0) return
                val children = doc.listFiles()
                for (child in children) {
                    if (child.isDirectory) {
                        val name = child.name ?: ""
                        if (name != "cache" && name != ".cache" && name != ".thumbnails") {
                            traverseDoc(child, name.ifBlank { currentFolder }, depth - 1)
                        }
                    } else if (child.isFile) {
                        val name = child.name ?: "Media"
                        val ext = name.substringAfterLast(".", "").lowercase()
                        val mime = child.type ?: ""
                        val isVideo = mime.startsWith("video/") || com.example.service.MediaScannerEngine.SUPPORTED_VIDEO_EXTENSIONS.contains(ext)
                        val isAudio = !isVideo && (mime.startsWith("audio/") || com.example.service.MediaScannerEngine.SUPPORTED_AUDIO_EXTENSIONS.contains(ext))
                        if ((isVideo || isAudio) && child.length() >= 10 * 1024L) {
                            val itemUri = child.uri
                            val prefix = if (isVideo) "saf_video_" else "saf_audio_"
                            val id = prefix + itemUri.toString().hashCode().toString().replace("-", "n")
                            val cleanPath = child.uri.path?.takeIf { it.contains("/") }
                                ?: "/SAF/$currentFolder/$name"
                            batch.add(
                                MediaItemEntity(
                                    id = id,
                                    uriString = itemUri.toString(),
                                    title = name.substringBeforeLast(".").ifBlank { name },
                                    artist = if (isAudio) currentFolder else "",
                                    album = if (isAudio) currentFolder else "",
                                    durationMs = 0L,
                                    sizeBytes = child.length(),
                                    path = cleanPath,
                                    mimeType = when {
                                        isVideo -> if (mime.startsWith("video/")) mime else "video/${ext.ifEmpty { "mp4" }}"
                                        else -> if (mime.startsWith("audio/")) mime else "audio/${ext.ifEmpty { "mpeg" }}"
                                    },
                                    isVideo = isVideo,
                                    dateAdded = child.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                                )
                            )
                            flushIfNeeded(false)
                        }
                    }
                }
            }
            traverseDoc(rootDoc, folderDisplayName)
            flushIfNeeded(true)
        } catch (_: Exception) {}
        count
    }

    /**
     * Curated open-source streams - Empty so no unwanted live streams are added.
     */
    fun getCuratedSampleMedia(): List<MediaItemEntity> {
        return emptyList()
    }

    /**
     * Extracts display name from ContentResolver for content:// URIs (e.g. Telegram / WhatsApp / SAF)
     */
    fun getFileNameFromUri(uri: Uri): String {
        if (uri.scheme == "content") {
            try {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0) {
                            val displayName = cursor.getString(nameIdx)
                            if (!displayName.isNullOrBlank()) return displayName
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        val raw = uri.lastPathSegment ?: "Shared Media"
        return raw.substringAfterLast("/").substringBefore("?")
    }

    /**
     * Copies content:// URIs (e.g. from Telegram, WhatsApp, SAF) into local cacheDir
     * so permission is never lost, ExoPlayer can seek reliably, and no Source Error occurs.
     */
    private suspend fun copyContentUriToCacheDir(uri: Uri, titleHint: String): java.io.File? = withContext(Dispatchers.IO) {
        try {
            val inputStream = context.contentResolver.openInputStream(uri) ?: return@withContext null
            val dir = java.io.File(context.cacheDir, "shared_videos").apply { mkdirs() }
            val sanitizedTitle = titleHint.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(35).ifBlank { "shared_video" }
            val extension = if (sanitizedTitle.contains(".")) "" else ".mp4"
            val timestamp = System.currentTimeMillis()
            val targetFile = java.io.File(dir, "${timestamp}_${sanitizedTitle}$extension")

            inputStream.use { input ->
                java.io.FileOutputStream(targetFile).use { output ->
                    input.copyTo(output)
                }
            }
            if (targetFile.exists() && targetFile.length() > 0) {
                android.util.Log.d("MediaRepository", "Successfully copied shared file to: ${targetFile.absolutePath}")
                targetFile
            } else null
        } catch (e: Exception) {
            android.util.Log.e("MediaRepository", "Failed to copy content URI to cacheDir: ${e.message}", e)
            null
        }
    }

    private fun getFileSizeFromUri(uri: Uri): Long {
        if (uri.scheme == "content") {
            try {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val sizeIdx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                        if (sizeIdx >= 0) return cursor.getLong(sizeIdx)
                    }
                }
            } catch (_: Exception) {}
        } else if (uri.scheme == "file") {
            try {
                val file = java.io.File(uri.path ?: "")
                if (file.exists()) return file.length()
            } catch (_: Exception) {}
        }
        return 0L
    }

    /**
     * Adds an arbitrary external stream or SAF/Telegram URI to the library safely with stable ID.
     */
    suspend fun addExternalMedia(
        uri: Uri,
        title: String,
        isVideo: Boolean,
        mimeType: String = ""
    ): MediaItemEntity = withContext(Dispatchers.IO) {
        var effectiveUriStr = uri.toString()
        var effectivePath = effectiveUriStr
        var localCopyFile: java.io.File? = null

        // Try taking persistable URI permission if content://
        if (uri.scheme == "content") {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}

            // Copy to internal cacheDir so Telegram / external shared streams don't throw Source Error or expire
            localCopyFile = copyContentUriToCacheDir(uri, title)
            if (localCopyFile != null && localCopyFile.exists() && localCopyFile.length() > 0) {
                val fileUri = Uri.fromFile(localCopyFile)
                effectiveUriStr = fileUri.toString()
                effectivePath = localCopyFile.absolutePath
            }
        } else if (uri.scheme == "file") {
            effectivePath = uri.path ?: uri.toString()
            localCopyFile = java.io.File(effectivePath)
        }

        val calculatedSize = localCopyFile?.length()?.takeIf { it > 0 } ?: getFileSizeFromUri(uri)

        val stableId = "ext_" + effectiveUriStr.hashCode().toString().replace("-", "n")
        val existingItem = dao.getMediaItemById(stableId)

        val effectiveMime = when {
            mimeType.isNotBlank() && mimeType != "video/*" && mimeType != "audio/*" -> mimeType
            effectiveUriStr.endsWith(".m3u8", ignoreCase = true) -> "application/x-mpegURL"
            effectiveUriStr.endsWith(".mpd", ignoreCase = true) -> "application/dash+xml"
            effectiveUriStr.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
            effectiveUriStr.endsWith(".mkv", ignoreCase = true) -> "video/x-matroska"
            effectiveUriStr.endsWith(".mp3", ignoreCase = true) -> "audio/mpeg"
            else -> if (isVideo) "video/*" else "audio/*"
        }

        val cleanTitle = title.ifBlank {
            existingItem?.title ?: uri.lastPathSegment?.substringAfterLast("/")?.substringBefore("?")?.ifBlank {
                if (isVideo) "External Video" else "External Audio"
            } ?: if (isVideo) "External Video" else "External Audio"
        }

        val item = MediaItemEntity(
            id = stableId,
            uriString = effectiveUriStr,
            title = cleanTitle,
            path = effectivePath,
            sizeBytes = calculatedSize,
            mimeType = effectiveMime,
            isVideo = isVideo,
            dateAdded = existingItem?.dateAdded ?: System.currentTimeMillis()
        )
        // Add item to DB only when size > 0 or it is a web stream so 0 B invalid entries aren't saved
        if (calculatedSize > 0 || effectiveUriStr.startsWith("http")) {
            dao.insertMediaItems(listOf(item))
        }
        item
    }
}
