package com.example.service

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.example.data.local.AppDatabase
import com.example.data.local.MediaDao
import com.example.data.model.MediaItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class ScanSummary(
    val videoCount: Int,
    val audioCount: Int,
    val newlyAddedCount: Int
)

object MediaScannerEngine {

    private val scanMutex = Mutex()
    private const val MIN_MEDIA_SIZE_BYTES = 10 * 1024L // 10 KB
    private const val BATCH_FLUSH_SIZE = 10
    private const val BATCH_FLUSH_INTERVAL_MS = 280L
    private const val MAX_ENRICH_ITEMS_PER_SCAN = 40

    val SUPPORTED_VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "avi", "ts", "3gp", "3gpp", "mov",
        "m4v", "flv", "wmv", "mpg", "mpeg", "ogv", "vob", "m2ts", "mts"
    )

    val SUPPORTED_AUDIO_EXTENSIONS = setOf(
        "mp3", "aac", "flac", "wav", "ogg", "m4a", "opus", "wma", "amr", "mid", "midi"
    )

    private val PRIORITY_FOLDERS = listOf(
        "Download",
        "Downloads",
        "DCIM/Camera",
        "DCIM/ScreenRecorder",
        "DCIM/Screenshots",
        "DCIM/Facebook",
        "DCIM",
        "Movies",
        "Pictures",
        "Videos",
        "Telegram/Telegram Video",
        "Telegram/Telegram Documents",
        "Telegram/Telegram Audio",
        "Telegram",
        "Android/media/org.telegram.messenger",
        "Android/media/org.telegram.messenger.web",
        "Android/media/org.telegram.plus",
        "Android/media/nekox.messenger",
        "Android/media/org.thunderdog.challegram",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Audio",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes",
        "Android/media/com.whatsapp/WhatsApp/Media/.Statuses",
        "Android/media/com.whatsapp.w4b",
        "Android/media/com.gbwhatsapp",
        "WhatsApp/Media/WhatsApp Video",
        "WhatsApp/Media/WhatsApp Documents",
        "WhatsApp/Media/WhatsApp Audio",
        "WhatsApp/Media/WhatsApp Voice Notes",
        "WhatsApp/Media/.Statuses",
        "WhatsApp",
        "WhatsApp Business",
        "GBWhatsApp",
        "Snaptube",
        "VidMate",
        "Seal",
        "1DM",
        "ADM",
        "MIUI/Gallery",
        "Music",
        "Recordings",
        "Podcasts",
        "Audiobooks",
        "Bluetooth"
    )

    private val SKIPPED_DIR_NAMES = setOf(
        "cache", ".cache", ".thumbnails", ".trash", ".trashed",
        "lost+found", ".temp", "temp", "tmp", "thumbnails"
    )

    /**
     * Full device media scan: streams batches into Room incrementally ("أول بأول")
     * so videos, audios, and folders appear immediately without waiting for scan completion.
     */
    suspend fun runFullScan(
        context: Context,
        onProgress: (stage: ScanStage, videoCount: Int, audioCount: Int, currentFileName: String, message: String) -> Unit
    ): ScanSummary = withContext(Dispatchers.IO) {
        scanMutex.withLock {
            runScanInternal(
                context = context.applicationContext,
                quickMode = false,
                onProgress = onProgress
            )
        }
    }

    /**
     * Fast, silent background sync triggered by ContentObserver, JobService, or app resume.
     * Immediately picks up newly downloaded videos/audios and removes deleted files.
     */
    suspend fun runQuickBackgroundSync(context: Context): ScanSummary? = withContext(Dispatchers.IO) {
        if (!MediaScanManager.hasStoragePermissions(context)) return@withContext null
        // If a full foreground scan is already running, don't compete with it
        if (!scanMutex.tryLock()) return@withContext null
        try {
            runScanInternal(
                context = context.applicationContext,
                quickMode = true,
                onProgress = null
            )
        } finally {
            scanMutex.unlock()
        }
    }

    private suspend fun runScanInternal(
        context: Context,
        quickMode: Boolean,
        onProgress: ((ScanStage, Int, Int, String, String) -> Unit)?
    ): ScanSummary {
        val appContext = context.applicationContext
        val dao = AppDatabase.getDatabase(appContext).mediaDao()
        val isAr = Locale.getDefault().language.startsWith("ar")

        // Pre-load existing items for deduplication and preserving user metadata/durations
        val existingItems = try {
            dao.getAllMediaItemsOnce()
        } catch (_: Exception) {
            emptyList()
        }

        val existingById = HashMap<String, MediaItemEntity>(existingItems.size * 2)
        val existingByPath = HashMap<String, MediaItemEntity>(existingItems.size * 2)
        val existingByUri = HashMap<String, MediaItemEntity>(existingItems.size * 2)

        for (item in existingItems) {
            existingById[item.id] = item
            if (item.path.isNotBlank()) {
                existingByPath[normalizePath(item.path)] = item
            }
            if (item.uriString.isNotBlank()) {
                existingByUri[item.uriString] = item
            }
        }

        val seenPathKeys = HashSet<String>(existingItems.size + 256)
        val seenUriKeys = HashSet<String>(existingItems.size + 256)
        val seenIds = HashSet<String>(existingItems.size + 256)

        val pendingBatch = ArrayList<MediaItemEntity>(BATCH_FLUSH_SIZE * 2)
        val filesToIndexInMediaStore = ArrayList<String>(64)
        val itemsNeedingDurationEnrichment = ArrayList<MediaItemEntity>(MAX_ENRICH_ITEMS_PER_SCAN)

        var videoCount = 0
        var audioCount = 0
        var newlyAddedCount = 0
        var lastFlushTimeMs = System.currentTimeMillis()
        var lastProgressEmitMs = 0L

        suspend fun flushBatch(force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (pendingBatch.isEmpty()) return
            if (force || pendingBatch.size >= BATCH_FLUSH_SIZE || (now - lastFlushTimeMs) >= BATCH_FLUSH_INTERVAL_MS) {
                val batchCopy = pendingBatch.toList()
                pendingBatch.clear()
                lastFlushTimeMs = now
                try {
                    dao.insertMediaItems(batchCopy)
                } catch (_: Exception) {}
            }
        }

        fun emitProgress(stage: ScanStage, fileName: String, force: Boolean = false) {
            if (onProgress == null) return
            val now = System.currentTimeMillis()
            if (!force && (now - lastProgressEmitMs) < 180L) return
            lastProgressEmitMs = now
            val msg = when (stage) {
                ScanStage.SCANNING_VIDEOS -> if (isAr) {
                    "تم العثور على $videoCount فيديو • $audioCount صوت"
                } else {
                    "Found $videoCount videos • $audioCount audios"
                }
                ScanStage.SCANNING_AUDIO -> if (isAr) {
                    "جاري الفحص: $videoCount فيديو • $audioCount صوت"
                } else {
                    "Scanning: $videoCount videos • $audioCount audios"
                }
                ScanStage.SAVING_DATABASE -> if (isAr) {
                    "جاري تحديث المكتبة ($videoCount فيديو، $audioCount صوت)…"
                } else {
                    "Updating library ($videoCount videos, $audioCount audios)…"
                }
                else -> ""
            }
            onProgress(stage, videoCount, audioCount, fileName, msg)
        }

        suspend fun acceptDiscovered(
            candidate: MediaItemEntity,
            stage: ScanStage,
            isFromFilesystem: Boolean = false
        ) {
            val normPath = if (candidate.path.isNotBlank()) normalizePath(candidate.path) else ""
            if (normPath.isNotEmpty() && seenPathKeys.contains(normPath)) return
            if (seenUriKeys.contains(candidate.uriString)) return

            // Find matching pre-existing record to prevent duplicates and preserve custom title/duration/favorites
            val existing = existingById[candidate.id]
                ?: (if (normPath.isNotEmpty()) existingByPath[normPath] else null)
                ?: existingByUri[candidate.uriString]

            val finalId = existing?.id ?: candidate.id
            if (seenIds.contains(finalId)) return

            seenIds.add(finalId)
            seenUriKeys.add(candidate.uriString)
            if (normPath.isNotEmpty()) seenPathKeys.add(normPath)
            if (existing != null) {
                if (existing.uriString.isNotBlank()) seenUriKeys.add(existing.uriString)
                if (existing.path.isNotBlank()) seenPathKeys.add(normalizePath(existing.path))
            }

            // Prefer content:// URI over file:// URI when available
            val preferredUri = when {
                candidate.uriString.startsWith("content://") -> candidate.uriString
                existing?.uriString?.startsWith("content://") == true -> existing.uriString
                else -> candidate.uriString
            }

            val preferredPath = candidate.path.ifBlank { existing?.path ?: "" }
            val preferredDuration = if (candidate.durationMs > 0L) candidate.durationMs else (existing?.durationMs ?: 0L)
            val preferredResolution = candidate.resolution.ifBlank { existing?.resolution ?: "" }
            val preferredArtist = when {
                candidate.artist.isNotBlank() && candidate.artist != "Local File" && candidate.artist != "Unknown Artist" -> candidate.artist
                existing != null && existing.artist.isNotBlank() -> existing.artist
                else -> candidate.artist
            }
            val preferredAlbum = when {
                candidate.album.isNotBlank() && candidate.album != "Storage" && candidate.album != "Unknown Album" -> candidate.album
                existing != null && existing.album.isNotBlank() -> existing.album
                else -> candidate.album
            }

            // Keep user-renamed title if existing item already exists and has a non-empty title
            val preferredTitle = if (existing != null && existing.title.isNotBlank()) {
                existing.title
            } else {
                candidate.title
            }

            val merged = candidate.copy(
                id = finalId,
                uriString = preferredUri,
                title = preferredTitle,
                artist = preferredArtist,
                album = preferredAlbum,
                durationMs = preferredDuration,
                sizeBytes = if (candidate.sizeBytes > 0L) candidate.sizeBytes else (existing?.sizeBytes ?: 0L),
                path = preferredPath,
                resolution = preferredResolution,
                dateAdded = if (candidate.dateAdded > 0L) candidate.dateAdded else (existing?.dateAdded ?: System.currentTimeMillis()),
                isFavorite = existing?.isFavorite ?: false
            )

            if (merged.isVideo) videoCount++ else audioCount++

            // Only write to Room if new or meaningfully changed
            val hasChanged = existing == null ||
                existing.uriString != merged.uriString ||
                existing.path != merged.path ||
                existing.sizeBytes != merged.sizeBytes ||
                existing.durationMs != merged.durationMs ||
                existing.resolution != merged.resolution ||
                existing.dateAdded != merged.dateAdded

            if (hasChanged) {
                if (existing == null) newlyAddedCount++
                pendingBatch.add(merged)
                flushBatch(force = false)
            }

            if (isFromFilesystem && existing == null && merged.path.isNotBlank() && filesToIndexInMediaStore.size < 50) {
                filesToIndexInMediaStore.add(merged.path)
            }

            if (merged.durationMs <= 0L && merged.path.isNotBlank() && itemsNeedingDurationEnrichment.size < MAX_ENRICH_ITEMS_PER_SCAN) {
                itemsNeedingDurationEnrichment.add(merged)
            }

            emitProgress(stage, merged.title, force = (videoCount + audioCount) <= 5)
        }

        // =========================================================================
        // LAYER 1: MediaStore.Video.Media (Fastest, ordered newest first)
        // =========================================================================
        if (currentCoroutineContext().isActive) {
            emitProgress(ScanStage.SCANNING_VIDEOS, "", force = true)
            queryMediaStoreVideos(appContext) { item ->
                acceptDiscovered(item, ScanStage.SCANNING_VIDEOS)
            }
            flushBatch(force = true)
        }

        // =========================================================================
        // LAYER 2: MediaStore.Audio.Media (Fastest audio discovery)
        // =========================================================================
        if (currentCoroutineContext().isActive) {
            emitProgress(ScanStage.SCANNING_AUDIO, "", force = true)
            queryMediaStoreAudios(appContext) { item ->
                acceptDiscovered(item, ScanStage.SCANNING_AUDIO)
            }
            flushBatch(force = true)
        }

        // =========================================================================
        // LAYER 3: MediaStore.Downloads (API 29+) & MediaStore.Files
        // Catches browser downloads, Telegram/WhatsApp docs, uncategorized media
        // =========================================================================
        if (currentCoroutineContext().isActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryMediaStoreDownloads(appContext) { item ->
                acceptDiscovered(
                    item,
                    if (item.isVideo) ScanStage.SCANNING_VIDEOS else ScanStage.SCANNING_AUDIO
                )
            }
            flushBatch(force = true)
        }

        if (currentCoroutineContext().isActive) {
            queryMediaStoreFiles(appContext) { item ->
                acceptDiscovered(
                    item,
                    if (item.isVideo) ScanStage.SCANNING_VIDEOS else ScanStage.SCANNING_AUDIO
                )
            }
            flushBatch(force = true)
        }

        // =========================================================================
        // LAYER 4: Unified Single-Pass Filesystem Scan (Videos + Audios together)
        // Zero duplicate folder visits, zero blocking MediaMetadataRetriever!
        // =========================================================================
        if (currentCoroutineContext().isActive) {
            val storageRoots = getStorageRoots(appContext)
            val visitedCanonicalDirs = HashSet<String>(256)

            suspend fun walkDirectory(dir: File, maxDepth: Int) {
                if (!currentCoroutineContext().isActive) return
                if (!dir.exists() || !dir.isDirectory) return

                val canonical = try {
                    dir.canonicalPath
                } catch (_: Exception) {
                    dir.absolutePath
                }
                if (!visitedCanonicalDirs.add(canonical)) return

                val lowerCanonical = canonical.lowercase(Locale.ROOT)
                if (lowerCanonical.contains("/android/data") || lowerCanonical.contains("/android/obb")) return

                val children = try {
                    dir.listFiles()
                } catch (_: Exception) {
                    null
                } ?: return

                // Process files in this directory sorted newest-first so latest downloads show up immediately
                val subDirs = ArrayList<File>()
                val mediaFiles = ArrayList<File>()
                for (child in children) {
                    if (child.isDirectory) {
                        val dirNameLower = child.name.lowercase(Locale.ROOT)
                        if (maxDepth > 0 && dirNameLower !in SKIPPED_DIR_NAMES) {
                            subDirs.add(child)
                        }
                    } else if (child.isFile) {
                        mediaFiles.add(child)
                    }
                }

                if (mediaFiles.size > 1) {
                    mediaFiles.sortByDescending { it.lastModified() }
                }

                for (file in mediaFiles) {
                    if (!currentCoroutineContext().isActive) return
                    val ext = file.extension.lowercase(Locale.ROOT)
                    if (ext.isEmpty()) continue

                    val isVideo = ext in SUPPORTED_VIDEO_EXTENSIONS
                    val isAudio = !isVideo && ext in SUPPORTED_AUDIO_EXTENSIONS
                    if (!isVideo && !isAudio) continue

                    val fileSize = try { file.length() } catch (_: Exception) { 0L }
                    if (fileSize < MIN_MEDIA_SIZE_BYTES) continue

                    val absPath = file.absolutePath
                    val fileUri = Uri.fromFile(file).toString()
                    val hashKey = absPath.hashCode().toString().replace("-", "n")
                    val title = file.nameWithoutExtension.ifBlank { file.name }
                    val lastModified = file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()

                    val entity = if (isVideo) {
                        MediaItemEntity(
                            id = "fs_video_$hashKey",
                            uriString = fileUri,
                            title = title,
                            durationMs = 0L,
                            sizeBytes = fileSize,
                            path = absPath,
                            mimeType = "video/$ext",
                            isVideo = true,
                            resolution = "",
                            dateAdded = lastModified
                        )
                    } else {
                        MediaItemEntity(
                            id = "fs_audio_$hashKey",
                            uriString = fileUri,
                            title = title,
                            artist = "Local File",
                            album = file.parentFile?.name ?: "Storage",
                            durationMs = 0L,
                            sizeBytes = fileSize,
                            path = absPath,
                            mimeType = "audio/$ext",
                            isVideo = false,
                            dateAdded = lastModified
                        )
                    }

                    acceptDiscovered(
                        candidate = entity,
                        stage = if (isVideo) ScanStage.SCANNING_VIDEOS else ScanStage.SCANNING_AUDIO,
                        isFromFilesystem = true
                    )
                }

                for (subDir in subDirs) {
                    if (!currentCoroutineContext().isActive) return
                    walkDirectory(subDir, maxDepth - 1)
                }
            }

            for (root in storageRoots) {
                if (!currentCoroutineContext().isActive) break

                // Pass A: High-priority folders (Downloads, Camera, Movies, Telegram, WhatsApp, etc.)
                for (relPath in PRIORITY_FOLDERS) {
                    if (!currentCoroutineContext().isActive) break
                    val target = File(root, relPath)
                    if (target.exists() && target.isDirectory) {
                        walkDirectory(target, if (quickMode) 3 else 5)
                    }
                }
                flushBatch(force = true)

                if (!quickMode) {
                    // Pass B: All remaining Android/media app folders
                    val androidMediaDir = File(root, "Android/media")
                    if (androidMediaDir.exists() && androidMediaDir.isDirectory) {
                        walkDirectory(androidMediaDir, 5)
                    }
                    flushBatch(force = true)

                    // Pass C: All remaining top-level folders on storage (excluding Android)
                    val topDirs = try {
                        root.listFiles()?.filter { it.isDirectory && it.name != "Android" }
                    } catch (_: Exception) {
                        null
                    } ?: emptyList()

                    for (topDir in topDirs) {
                        if (!currentCoroutineContext().isActive) break
                        walkDirectory(topDir, 5)
                    }
                    flushBatch(force = true)
                }
            }
        }

        // Final batch flush
        flushBatch(force = true)

        // =========================================================================
        // LAYER 5: Prune Deleted Local Items from Room
        // =========================================================================
        if (currentCoroutineContext().isActive) {
            emitProgress(ScanStage.SAVING_DATABASE, "", force = true)
            val idsToDelete = ArrayList<String>()

            for (existing in existingItems) {
                if (!isLocalManagedId(existing.id)) continue
                if (seenIds.contains(existing.id)) continue

                if (quickMode) {
                    // In quick mode, only delete if we have a concrete path and confirm the file is gone
                    if (existing.path.isNotBlank() && existing.path.startsWith("/")) {
                        val file = File(existing.path)
                        if (!file.exists()) {
                            idsToDelete.add(existing.id)
                        }
                    }
                } else {
                    // In full scan, confirm file is truly missing on disk / MediaStore before deleting
                    val fileStillExists = existing.path.isNotBlank() &&
                        existing.path.startsWith("/") &&
                        try { File(existing.path).exists() } catch (_: Exception) { false }

                    if (!fileStillExists) {
                        idsToDelete.add(existing.id)
                    }
                }
            }

            if (idsToDelete.isNotEmpty()) {
                // Chunk deletions to stay well below SQLite 999 bind parameter limit
                idsToDelete.chunked(200).forEach { chunk ->
                    try {
                        dao.deleteMediaItemsByIds(chunk)
                    } catch (_: Exception) {}
                }
            }
        }

        // =========================================================================
        // LAYER 6: Async MediaStore Registration & Lightweight Duration Enrichment
        // (All videos, audios, and folders are ALREADY visible in UI!)
        // =========================================================================
        if (filesToIndexInMediaStore.isNotEmpty()) {
            try {
                MediaScannerConnection.scanFile(
                    appContext,
                    filesToIndexInMediaStore.toTypedArray(),
                    null,
                    null
                )
            } catch (_: Exception) {}
        }

        if (!quickMode && itemsNeedingDurationEnrichment.isNotEmpty() && currentCoroutineContext().isActive) {
            enrichMissingMetadata(dao, itemsNeedingDurationEnrichment)
        }

        return ScanSummary(
            videoCount = videoCount,
            audioCount = audioCount,
            newlyAddedCount = newlyAddedCount
        )
    }

    private suspend fun queryMediaStoreVideos(
        context: Context,
        onItem: suspend (MediaItemEntity) -> Unit
    ) {
        val projection = buildList {
            add(MediaStore.Video.Media._ID)
            add(MediaStore.Video.Media.TITLE)
            add(MediaStore.Video.Media.DISPLAY_NAME)
            add(MediaStore.Video.Media.DURATION)
            add(MediaStore.Video.Media.SIZE)
            add(MediaStore.Video.Media.DATA)
            add(MediaStore.Video.Media.MIME_TYPE)
            add(MediaStore.Video.Media.WIDTH)
            add(MediaStore.Video.Media.HEIGHT)
            add(MediaStore.Video.Media.DATE_ADDED)
            add(MediaStore.Video.Media.DATE_MODIFIED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Video.Media.RELATIVE_PATH)
                add(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            }
        }.toTypedArray()

        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC, ${MediaStore.Video.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Video.Media._ID)
                val titleCol = cursor.getColumnIndex(MediaStore.Video.Media.TITLE)
                val nameCol = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val durationCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                val sizeCol = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
                val dataCol = cursor.getColumnIndex(MediaStore.Video.Media.DATA)
                val mimeCol = cursor.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
                val widthCol = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
                val heightCol = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
                val dateAddedCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
                val dateModCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH) else -1
                val bucketCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME) else -1

                while (cursor.moveToNext() && currentCoroutineContext().isActive) {
                    if (idCol < 0) continue
                    val id = cursor.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    val displayName = if (nameCol >= 0) cursor.getString(nameCol) else null
                    val rawTitle = if (titleCol >= 0) cursor.getString(titleCol) else null
                    val title = rawTitle?.takeIf { it.isNotBlank() }
                        ?: displayName?.substringBeforeLast(".")?.takeIf { it.isNotBlank() }
                        ?: "Video $id"

                    val duration = if (durationCol >= 0) cursor.getLong(durationCol).coerceAtLeast(0L) else 0L
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol).coerceAtLeast(0L) else 0L
                    val dataPath = if (dataCol >= 0) cursor.getString(dataCol) ?: "" else ""
                    val relPath = if (relPathCol >= 0) cursor.getString(relPathCol) ?: "" else ""
                    val bucketName = if (bucketCol >= 0) cursor.getString(bucketCol) ?: "" else ""
                    val resolvedPath = resolveEffectivePath(dataPath, relPath, bucketName, displayName ?: title)

                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) ?: "video/mp4" else "video/mp4"
                    val width = if (widthCol >= 0) cursor.getInt(widthCol) else 0
                    val height = if (heightCol >= 0) cursor.getInt(heightCol) else 0
                    val res = if (width > 0 && height > 0) "${width}x${height}" else ""

                    val dateAddedSec = if (dateAddedCol >= 0) cursor.getLong(dateAddedCol) else 0L
                    val dateModSec = if (dateModCol >= 0) cursor.getLong(dateModCol) else 0L
                    val timestampMs = resolveTimestampMs(dateAddedSec, dateModSec)

                    if (size == 0L && resolvedPath.isNotBlank()) {
                        val f = File(resolvedPath)
                        if (f.exists() && f.length() < MIN_MEDIA_SIZE_BYTES) continue
                    }

                    onItem(
                        MediaItemEntity(
                            id = "video_$id",
                            uriString = contentUri.toString(),
                            title = title,
                            durationMs = duration,
                            sizeBytes = size,
                            path = resolvedPath,
                            mimeType = mime,
                            isVideo = true,
                            resolution = res,
                            dateAdded = timestampMs
                        )
                    )
                }
            }
        } catch (_: Exception) {}
    }

    private suspend fun queryMediaStoreAudios(
        context: Context,
        onItem: suspend (MediaItemEntity) -> Unit
    ) {
        val projection = buildList {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.TITLE)
            add(MediaStore.Audio.Media.DISPLAY_NAME)
            add(MediaStore.Audio.Media.ARTIST)
            add(MediaStore.Audio.Media.ALBUM)
            add(MediaStore.Audio.Media.DURATION)
            add(MediaStore.Audio.Media.SIZE)
            add(MediaStore.Audio.Media.DATA)
            add(MediaStore.Audio.Media.MIME_TYPE)
            add(MediaStore.Audio.Media.DATE_ADDED)
            add(MediaStore.Audio.Media.DATE_MODIFIED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Audio.Media.RELATIVE_PATH)
            }
        }.toTypedArray()

        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Audio.Media.DATE_MODIFIED} DESC, ${MediaStore.Audio.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val nameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val artistCol = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                val durationCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
                val sizeCol = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
                val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                val mimeCol = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
                val dateAddedCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATE_ADDED)
                val dateModCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATE_MODIFIED)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH) else -1

                while (cursor.moveToNext() && currentCoroutineContext().isActive) {
                    if (idCol < 0) continue
                    val id = cursor.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                    val displayName = if (nameCol >= 0) cursor.getString(nameCol) else null
                    val rawTitle = if (titleCol >= 0) cursor.getString(titleCol) else null
                    val title = rawTitle?.takeIf { it.isNotBlank() }
                        ?: displayName?.substringBeforeLast(".")?.takeIf { it.isNotBlank() }
                        ?: "Audio $id"

                    val artist = if (artistCol >= 0) cursor.getString(artistCol)?.takeIf { it != "<unknown>" && it.isNotBlank() } ?: "Unknown Artist" else "Unknown Artist"
                    val album = if (albumCol >= 0) cursor.getString(albumCol)?.takeIf { it != "<unknown>" && it.isNotBlank() } ?: "Unknown Album" else "Unknown Album"
                    val duration = if (durationCol >= 0) cursor.getLong(durationCol).coerceAtLeast(0L) else 0L
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol).coerceAtLeast(0L) else 0L
                    val dataPath = if (dataCol >= 0) cursor.getString(dataCol) ?: "" else ""
                    val relPath = if (relPathCol >= 0) cursor.getString(relPathCol) ?: "" else ""
                    val resolvedPath = resolveEffectivePath(dataPath, relPath, "", displayName ?: title)

                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) ?: "audio/mpeg" else "audio/mpeg"
                    val dateAddedSec = if (dateAddedCol >= 0) cursor.getLong(dateAddedCol) else 0L
                    val dateModSec = if (dateModCol >= 0) cursor.getLong(dateModCol) else 0L
                    val timestampMs = resolveTimestampMs(dateAddedSec, dateModSec)

                    onItem(
                        MediaItemEntity(
                            id = "audio_$id",
                            uriString = contentUri.toString(),
                            title = title,
                            artist = artist,
                            album = album,
                            durationMs = duration,
                            sizeBytes = size,
                            path = resolvedPath,
                            mimeType = mime,
                            isVideo = false,
                            dateAdded = timestampMs
                        )
                    )
                }
            }
        } catch (_: Exception) {}
    }

    private suspend fun queryMediaStoreDownloads(
        context: Context,
        onItem: suspend (MediaItemEntity) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.DATA,
            MediaStore.Downloads.RELATIVE_PATH,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.MIME_TYPE,
            MediaStore.Downloads.DATE_ADDED,
            MediaStore.Downloads.DATE_MODIFIED
        )

        try {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Downloads.DATE_MODIFIED} DESC, ${MediaStore.Downloads.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Downloads._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
                val dataCol = cursor.getColumnIndex(MediaStore.Downloads.DATA)
                val relPathCol = cursor.getColumnIndex(MediaStore.Downloads.RELATIVE_PATH)
                val sizeCol = cursor.getColumnIndex(MediaStore.Downloads.SIZE)
                val mimeCol = cursor.getColumnIndex(MediaStore.Downloads.MIME_TYPE)
                val dateAddedCol = cursor.getColumnIndex(MediaStore.Downloads.DATE_ADDED)
                val dateModCol = cursor.getColumnIndex(MediaStore.Downloads.DATE_MODIFIED)

                while (cursor.moveToNext() && currentCoroutineContext().isActive) {
                    if (idCol < 0) continue
                    val id = cursor.getLong(idCol)
                    val displayName = if (nameCol >= 0) cursor.getString(nameCol) ?: "" else ""
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) ?: "" else ""
                    val ext = displayName.substringAfterLast(".", "").lowercase(Locale.ROOT)

                    val isVideo = mime.startsWith("video/") || ext in SUPPORTED_VIDEO_EXTENSIONS
                    val isAudio = !isVideo && (mime.startsWith("audio/") || ext in SUPPORTED_AUDIO_EXTENSIONS)
                    if (!isVideo && !isAudio) continue

                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol).coerceAtLeast(0L) else 0L
                    if (size in 1 until MIN_MEDIA_SIZE_BYTES) continue

                    val dataPath = if (dataCol >= 0) cursor.getString(dataCol) ?: "" else ""
                    val relPath = if (relPathCol >= 0) cursor.getString(relPathCol) ?: "Download/" else "Download/"
                    val resolvedPath = resolveEffectivePath(dataPath, relPath, "Download", displayName.ifBlank { "download_$id" })
                    val contentUri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)

                    val title = displayName.substringBeforeLast(".").ifBlank {
                        if (isVideo) "Download $id" else "Audio $id"
                    }
                    val dateAddedSec = if (dateAddedCol >= 0) cursor.getLong(dateAddedCol) else 0L
                    val dateModSec = if (dateModCol >= 0) cursor.getLong(dateModCol) else 0L
                    val timestampMs = resolveTimestampMs(dateAddedSec, dateModSec)

                    onItem(
                        MediaItemEntity(
                            id = if (isVideo) "dl_video_$id" else "dl_audio_$id",
                            uriString = contentUri.toString(),
                            title = title,
                            artist = if (isAudio) "Downloads" else "",
                            album = if (isAudio) "Download" else "",
                            durationMs = 0L,
                            sizeBytes = size,
                            path = resolvedPath,
                            mimeType = mime.ifBlank { if (isVideo) "video/mp4" else "audio/mpeg" },
                            isVideo = isVideo,
                            dateAdded = timestampMs
                        )
                    )
                }
            }
        } catch (_: Exception) {}
    }

    private suspend fun queryMediaStoreFiles(
        context: Context,
        onItem: suspend (MediaItemEntity) -> Unit
    ) {
        val projection = buildList {
            add(MediaStore.Files.FileColumns._ID)
            add(MediaStore.Files.FileColumns.DISPLAY_NAME)
            add(MediaStore.Files.FileColumns.TITLE)
            add(MediaStore.Files.FileColumns.DATA)
            add(MediaStore.Files.FileColumns.SIZE)
            add(MediaStore.Files.FileColumns.MIME_TYPE)
            add(MediaStore.Files.FileColumns.MEDIA_TYPE)
            add(MediaStore.Files.FileColumns.DATE_ADDED)
            add(MediaStore.Files.FileColumns.DATE_MODIFIED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.RELATIVE_PATH)
                add(MediaStore.MediaColumns.DURATION)
            }
        }.toTypedArray()

        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO}, ${MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO}) OR " +
            "${MediaStore.Files.FileColumns.MIME_TYPE} LIKE 'video/%' OR " +
            "${MediaStore.Files.FileColumns.MIME_TYPE} LIKE 'audio/%'"

        try {
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                projection,
                selection,
                null,
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC, ${MediaStore.Files.FileColumns.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val titleCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.TITLE)
                val dataCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                val sizeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                val mimeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
                val mediaTypeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val dateAddedCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_ADDED)
                val dateModCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) else -1
                val durCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) cursor.getColumnIndex(MediaStore.MediaColumns.DURATION) else -1

                while (cursor.moveToNext() && currentCoroutineContext().isActive) {
                    if (idCol < 0) continue
                    val id = cursor.getLong(idCol)
                    val displayName = if (nameCol >= 0) cursor.getString(nameCol) ?: "" else ""
                    val dataPath = if (dataCol >= 0) cursor.getString(dataCol) ?: "" else ""
                    val relPath = if (relPathCol >= 0) cursor.getString(relPathCol) ?: "" else ""
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) ?: "" else ""
                    val mediaType = if (mediaTypeCol >= 0) cursor.getInt(mediaTypeCol) else 0

                    val ext = (displayName.ifBlank { dataPath }).substringAfterLast(".", "").lowercase(Locale.ROOT)
                    val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO ||
                        mime.startsWith("video/") ||
                        ext in SUPPORTED_VIDEO_EXTENSIONS
                    val isAudio = !isVideo && (
                        mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO ||
                            mime.startsWith("audio/") ||
                            ext in SUPPORTED_AUDIO_EXTENSIONS
                        )
                    if (!isVideo && !isAudio) continue

                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol).coerceAtLeast(0L) else 0L
                    if (size in 1 until MIN_MEDIA_SIZE_BYTES) continue

                    val resolvedPath = resolveEffectivePath(dataPath, relPath, "", displayName.ifBlank { "media_$id" })
                    val contentUri = ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), id)
                    val rawTitle = if (titleCol >= 0) cursor.getString(titleCol) else null
                    val title = displayName.substringBeforeLast(".").takeIf { it.isNotBlank() }
                        ?: rawTitle?.takeIf { it.isNotBlank() }
                        ?: if (isVideo) "Video $id" else "Audio $id"

                    val duration = if (durCol >= 0) cursor.getLong(durCol).coerceAtLeast(0L) else 0L
                    val dateAddedSec = if (dateAddedCol >= 0) cursor.getLong(dateAddedCol) else 0L
                    val dateModSec = if (dateModCol >= 0) cursor.getLong(dateModCol) else 0L
                    val timestampMs = resolveTimestampMs(dateAddedSec, dateModSec)

                    onItem(
                        MediaItemEntity(
                            id = if (isVideo) "file_video_$id" else "file_audio_$id",
                            uriString = contentUri.toString(),
                            title = title,
                            artist = if (isAudio) "Local File" else "",
                            album = if (isAudio) File(resolvedPath).parentFile?.name ?: "Storage" else "",
                            durationMs = duration,
                            sizeBytes = size,
                            path = resolvedPath,
                            mimeType = mime.ifBlank { if (isVideo) "video/mp4" else "audio/mpeg" },
                            isVideo = isVideo,
                            dateAdded = timestampMs
                        )
                    )
                }
            }
        } catch (_: Exception) {}
    }

    private suspend fun enrichMissingMetadata(dao: MediaDao, items: List<MediaItemEntity>) {
        for (item in items) {
            if (!currentCoroutineContext().isActive) break
            val file = File(item.path)
            if (!file.exists() || !file.canRead()) continue

            var retriever: MediaMetadataRetriever? = null
            try {
                retriever = MediaMetadataRetriever()
                retriever.setDataSource(file.absolutePath)
                val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                if (item.isVideo) {
                    val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    val res = if (!w.isNullOrBlank() && !h.isNullOrBlank()) "${w}x${h}" else ""
                    if (dur > 0L || res.isNotEmpty()) {
                        dao.updateVideoMetadata(item.id, dur, res)
                    }
                } else {
                    val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() } ?: ""
                    val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() } ?: ""
                    if (dur > 0L || artist.isNotEmpty() || album.isNotEmpty()) {
                        dao.updateAudioMetadata(item.id, dur, artist, album)
                    }
                }
            } catch (_: Exception) {
                // Skip unreadable/corrupt container cleanly
            } finally {
                try { retriever?.release() } catch (_: Exception) {}
            }
        }
    }

    private fun resolveEffectivePath(
        dataPath: String,
        relativePath: String,
        bucketName: String,
        fileName: String
    ): String {
        if (dataPath.isNotBlank()) return dataPath
        val primaryRoot = try {
            Environment.getExternalStorageDirectory()?.absolutePath ?: "/storage/emulated/0"
        } catch (_: Exception) {
            "/storage/emulated/0"
        }
        val cleanName = fileName.trim().trimStart('/')
        if (relativePath.isNotBlank()) {
            val cleanRel = relativePath.trim().trimStart('/').trimEnd('/')
            return if (cleanRel.isNotEmpty()) {
                "$primaryRoot/$cleanRel/$cleanName"
            } else {
                "$primaryRoot/$cleanName"
            }
        }
        if (bucketName.isNotBlank()) {
            val cleanBucket = bucketName.trim().trim('/')
            return "$primaryRoot/$cleanBucket/$cleanName"
        }
        return ""
    }

    private fun resolveTimestampMs(dateAddedRaw: Long, dateModifiedRaw: Long): Long {
        fun toMs(v: Long): Long = when {
            v <= 0L -> 0L
            v < 10_000_000_000L -> v * 1000L // Unix seconds -> millis
            else -> v
        }
        val added = toMs(dateAddedRaw)
        val mod = toMs(dateModifiedRaw)
        return maxOf(added, mod).takeIf { it > 0L } ?: System.currentTimeMillis()
    }

    private fun normalizePath(path: String): String {
        return path
            .trim()
            .replace("/sdcard/", "/storage/emulated/0/", ignoreCase = true)
            .trimEnd('/')
            .lowercase(Locale.ROOT)
    }

    private fun isLocalManagedId(id: String): Boolean {
        return id.startsWith("video_") ||
            id.startsWith("audio_") ||
            id.startsWith("file_video_") ||
            id.startsWith("file_audio_") ||
            id.startsWith("dl_video_") ||
            id.startsWith("dl_audio_") ||
            id.startsWith("fs_video_") ||
            id.startsWith("fs_audio_")
    }

    fun getStorageRoots(context: Context): List<File> {
        val roots = ArrayList<File>()
        val seen = HashSet<String>()

        fun addRoot(file: File?) {
            if (file == null || !file.exists() || !file.isDirectory) return
            val key = try { file.canonicalPath } catch (_: Exception) { file.absolutePath }
            if (seen.add(key)) roots.add(file)
        }

        try {
            addRoot(Environment.getExternalStorageDirectory())
        } catch (_: Exception) {}

        try {
            val externalDirs = ContextCompat.getExternalFilesDirs(context, null)
            for (dir in externalDirs) {
                var parent: File? = dir
                while (parent != null && parent.name != "Android") {
                    parent = parent.parentFile
                }
                addRoot(parent?.parentFile)
            }
        } catch (_: Exception) {}

        return roots
    }
}
