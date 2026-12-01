package com.example.ui.viewmodel

import android.app.Application
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.PlayerSettings
import com.example.data.local.SettingsDataStore
import com.example.data.model.MediaItemEntity
import com.example.data.model.PlaybackProgressEntity
import com.example.data.model.PlaylistEntity
import com.example.data.repository.MediaRepository
import com.example.service.AudioConverterManager
import com.example.service.ConversionState
import com.example.service.MediaContentMonitorJobService
import com.example.service.MediaScanManager
import com.example.service.MediaScanProgress
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class MediaSortOrder {
    DATE_DESC,
    TITLE_ASC,
    SIZE_DESC,
    DURATION_DESC
}

enum class MediaFilterType {
    ALL,
    VIDEOS,
    AUDIOS
}

data class VideoFolder(
    val folderPath: String,
    val folderName: String,
    val originalName: String,
    val videoCount: Int,
    val videos: List<MediaItemEntity>,
    val thumbnailUriString: String? = null
)

class MediaViewModel(application: Application) : AndroidViewModel(application) {

    val repository = MediaRepository(application)
    val settingsDataStore = SettingsDataStore(application)

    val settings: StateFlow<PlayerSettings> = settingsDataStore.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = PlayerSettings()
    )

    val scanProgress: StateFlow<MediaScanProgress> = MediaScanManager.scanProgress
    val conversionState: StateFlow<ConversionState> = AudioConverterManager.conversionState

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _sortOrder = MutableStateFlow(MediaSortOrder.DATE_DESC)
    val sortOrder: StateFlow<MediaSortOrder> = _sortOrder.asStateFlow()

    private val _filterType = MutableStateFlow(MediaFilterType.ALL)
    val filterType: StateFlow<MediaFilterType> = _filterType.asStateFlow()

    val allMediaItems: StateFlow<List<MediaItemEntity>> = repository.allMediaItems.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val allVideos: StateFlow<List<MediaItemEntity>> = repository.allVideos.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val allAudios: StateFlow<List<MediaItemEntity>> = repository.allAudios.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val allFavorites = repository.allFavorites.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val allPlaylists: StateFlow<List<PlaylistEntity>> = repository.allPlaylists.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val playbackHistory: StateFlow<List<PlaybackProgressEntity>> = repository.allPlaybackProgress.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // Group videos into system folders (sorted by latest video timestamp so newly downloaded folders appear first)
    val videoFolders: StateFlow<List<VideoFolder>> = combine(
        allVideos,
        repository.folderCustomNames
    ) { videos, customList ->
        val customMap = customList.associate { it.folderPath to it.customName }

        val grouped = videos.groupBy { video ->
            val path = video.path.trim()
            if (path.isNotBlank() && path.contains("/")) {
                java.io.File(path).parent?.trimEnd('/') ?: "System Videos"
            } else {
                val lowerUri = video.uriString.lowercase()
                when {
                    lowerUri.contains("whatsapp") -> "WhatsApp"
                    lowerUri.contains("telegram") -> "Telegram"
                    lowerUri.contains("movies") -> "Movies"
                    lowerUri.contains("dcim") || lowerUri.contains("camera") -> "Camera"
                    lowerUri.contains("download") -> "Downloads"
                    lowerUri.contains("snaptube") -> "SnapTube"
                    lowerUri.contains("screen") -> "ScreenRecorder"
                    lowerUri.contains("facebook") -> "Facebook"
                    else -> "System Videos"
                }
            }
        }

        grouped.map { (folderPath, folderVideos) ->
            val sortedVideos = folderVideos.sortedByDescending { it.dateAdded }
            val defaultName = if (folderPath.contains("/")) java.io.File(folderPath).name else folderPath
            val cleanDefault = if (defaultName.isBlank() || defaultName == "0" || defaultName == "emulated") "System Videos" else defaultName
            val customName = customMap[folderPath] ?: cleanDefault

            VideoFolder(
                folderPath = folderPath,
                folderName = customName,
                originalName = cleanDefault,
                videoCount = sortedVideos.size,
                videos = sortedVideos,
                thumbnailUriString = sortedVideos.firstOrNull()?.uriString
            )
        }.sortedWith(
            compareByDescending<VideoFolder> { it.videos.firstOrNull()?.dateAdded ?: 0L }
                .thenByDescending { it.videoCount }
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    fun renameFolder(folderPath: String, newName: String) {
        viewModelScope.launch {
            repository.renameFolder(folderPath, newName)
        }
    }

    // Filtered & sorted videos
    val filteredVideos: StateFlow<List<MediaItemEntity>> = combine(
        allVideos,
        _searchQuery,
        _sortOrder
    ) { videos, query, sort ->
        val filtered = if (query.isBlank()) videos else videos.filter {
            it.title.contains(query, ignoreCase = true) || it.path.contains(query, ignoreCase = true)
        }
        sortMediaList(filtered, sort)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // Filtered & sorted audios
    val filteredAudios: StateFlow<List<MediaItemEntity>> = combine(
        allAudios,
        _searchQuery,
        _sortOrder
    ) { audios, query, sort ->
        val filtered = if (query.isBlank()) audios else audios.filter {
            it.title.contains(query, ignoreCase = true) ||
                    it.artist.contains(query, ignoreCase = true) ||
                    it.album.contains(query, ignoreCase = true)
        }
        sortMediaList(filtered, sort)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private var backgroundSyncDebounceJob: Job? = null
    private var lastResumeSyncTimeMs: Long = 0L

    private val mediaContentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            onChange(selfChange, null)
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            scheduleDebouncedBackgroundSync(delayMs = 1000L)
        }
    }

    init {
        val app = getApplication<Application>()
        viewModelScope.launch {
            repository.purgeAllSampleMedia()
        }
        registerMediaContentObservers(app)
        MediaContentMonitorJobService.schedule(app)

        // Immediately sync/scan if permissions are already granted
        if (MediaScanManager.hasStoragePermissions(app)) {
            scanMedia()
        }
    }

    private fun registerMediaContentObservers(app: Application) {
        try {
            val cr = app.contentResolver
            cr.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaContentObserver)
            cr.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, mediaContentObserver)
            cr.registerContentObserver(MediaStore.Files.getContentUri("external"), true, mediaContentObserver)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cr.registerContentObserver(MediaStore.Downloads.EXTERNAL_CONTENT_URI, true, mediaContentObserver)
            }
        } catch (_: Exception) {}
    }

    private fun scheduleDebouncedBackgroundSync(delayMs: Long = 1000L) {
        backgroundSyncDebounceJob?.cancel()
        backgroundSyncDebounceJob = viewModelScope.launch {
            delay(delayMs)
            val app = getApplication<Application>()
            if (MediaScanManager.hasStoragePermissions(app) && !MediaScanManager.isScanning()) {
                repository.syncMediaInBackground()
            }
        }
    }

    /**
     * Called when the user returns to the app (e.g., after downloading a video from browser,
     * Telegram, WhatsApp, or granting All Files Access).
     */
    fun onAppResumed() {
        val app = getApplication<Application>()
        if (!MediaScanManager.hasStoragePermissions(app)) return
        MediaContentMonitorJobService.schedule(app)

        val now = System.currentTimeMillis()
        if (allMediaItems.value.isEmpty() && !MediaScanManager.isScanning()) {
            lastResumeSyncTimeMs = now
            scanMedia()
        } else if ((now - lastResumeSyncTimeMs) >= 3000L && !MediaScanManager.isScanning()) {
            lastResumeSyncTimeMs = now
            scheduleDebouncedBackgroundSync(delayMs = 250L)
        }
    }

    fun triggerBackgroundSync() {
        scheduleDebouncedBackgroundSync(delayMs = 200L)
    }

    override fun onCleared() {
        backgroundSyncDebounceJob?.cancel()
        try {
            getApplication<Application>().contentResolver.unregisterContentObserver(mediaContentObserver)
        } catch (_: Exception) {}
        super.onCleared()
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSortOrder(order: MediaSortOrder) {
        _sortOrder.value = order
    }

    fun setFilterType(filter: MediaFilterType) {
        _filterType.value = filter
    }

    fun scanMedia() {
        val app = getApplication<Application>()
        MediaScanManager.startScan(app)
    }

    fun scanCustomFolder(treeUri: Uri, onComplete: (Int) -> Unit = {}) {
        viewModelScope.launch {
            try {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    treeUri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}
            val count = repository.scanFolderDocuments(treeUri)
            onComplete(count)
        }
    }

    fun stopScan() {
        val app = getApplication<Application>()
        MediaScanManager.stopScan(app)
    }

    fun dismissScanProgress() {
        MediaScanManager.resetProgress()
    }

    fun toggleFavorite(item: MediaItemEntity) {
        viewModelScope.launch {
            val isFav = allFavorites.value.any { it.mediaId == item.id }
            repository.toggleFavorite(item.id, isFav)
        }
    }

    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            repository.createPlaylist(name.trim())
        }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch {
            repository.deletePlaylist(playlistId)
        }
    }

    fun addItemToPlaylist(playlistId: Long, mediaId: String) {
        viewModelScope.launch {
            repository.addItemToPlaylist(playlistId, mediaId)
        }
    }

    fun removeItemFromPlaylist(playlistId: Long, mediaId: String) {
        viewModelScope.launch {
            repository.removeItemFromPlaylist(playlistId, mediaId)
        }
    }

    fun getItemsForPlaylist(playlistId: Long) = repository.getItemsForPlaylist(playlistId)

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
        }
    }

    fun renameMediaItem(item: MediaItemEntity, newTitle: String) {
        if (newTitle.isBlank()) return
        viewModelScope.launch {
            repository.updateMediaTitle(item.id, newTitle.trim())
        }
    }

    fun deleteMediaItem(item: MediaItemEntity, onResult: (Boolean) -> Unit = {}) {
        deleteMediaItemFromAppOnly(item, onResult)
    }

    fun deleteMediaItemFromAppOnly(item: MediaItemEntity, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val success = repository.deleteMediaItemFromAppOnly(item)
            onResult(success)
        }
    }

    fun deleteMediaItemPermanently(item: MediaItemEntity, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val success = repository.deleteMediaItemPermanently(item)
            onResult(success)
        }
    }

    private val _sharedMediaToPlay = MutableStateFlow<MediaItemEntity?>(null)
    val sharedMediaToPlay: StateFlow<MediaItemEntity?> = _sharedMediaToPlay.asStateFlow()

    fun processIncomingSharedUris(uris: List<Uri>, defaultIsVideo: Boolean) {
        viewModelScope.launch {
            var firstItem: MediaItemEntity? = null
            for (uri in uris) {
                val title = repository.getFileNameFromUri(uri)
                val isVideo = if (title.endsWith(".mp3", ignoreCase = true) ||
                    title.endsWith(".aac", ignoreCase = true) ||
                    title.endsWith(".m4a", ignoreCase = true) ||
                    title.endsWith(".flac", ignoreCase = true)
                ) {
                    false
                } else {
                    defaultIsVideo
                }
                val item = repository.addExternalMedia(uri, title, isVideo)
                if (firstItem == null) {
                    firstItem = item
                }
            }
            if (firstItem != null) {
                _sharedMediaToPlay.value = firstItem
            }
        }
    }

    fun processIncomingSharedUri(uri: Uri, defaultIsVideo: Boolean) {
        processIncomingSharedUris(listOf(uri), defaultIsVideo)
    }

    fun clearSharedMediaToPlay() {
        _sharedMediaToPlay.value = null
    }

    fun addExternalStream(url: String, isVideo: Boolean, title: String? = null, onAdded: (MediaItemEntity) -> Unit) {
        viewModelScope.launch {
            val uri = Uri.parse(url)
            val effectiveTitle = title?.ifBlank { null } ?: repository.getFileNameFromUri(uri)
            val item = repository.addExternalMedia(uri, effectiveTitle, isVideo)
            onAdded(item)
            _sharedMediaToPlay.value = item
        }
    }

    fun convertVideoToMp3(video: MediaItemEntity, onSuccess: ((MediaItemEntity) -> Unit)? = null) {
        AudioConverterManager.convertVideoToMp3(
            context = getApplication(),
            scope = viewModelScope,
            repository = repository,
            video = video,
            onSuccess = onSuccess
        )
    }

    fun cancelConversion() {
        AudioConverterManager.cancelConversion()
    }

    fun dismissConversionState() {
        AudioConverterManager.dismissState()
    }

    // Settings modifiers
    fun updateTheme(theme: String) = viewModelScope.launch { settingsDataStore.setThemeMode(theme) }
    fun updateLanguage(languageCode: String) = viewModelScope.launch { settingsDataStore.setLanguageCode(languageCode) }
    fun updateAutoPlayNext(enabled: Boolean) = viewModelScope.launch { settingsDataStore.setAutoPlayNext(enabled) }
    fun updateResumePosition(enabled: Boolean) = viewModelScope.launch { settingsDataStore.setResumePosition(enabled) }
    fun updateBackgroundPlay(enabled: Boolean) = viewModelScope.launch { settingsDataStore.setBackgroundPlay(enabled) }
    fun updateAutoPip(enabled: Boolean) = viewModelScope.launch { settingsDataStore.setAutoPip(enabled) }
    fun updateSeekDuration(seconds: Int) = viewModelScope.launch { settingsDataStore.setSeekDuration(seconds) }
    fun updateSubtitleSize(size: String) = viewModelScope.launch { settingsDataStore.setSubtitleSize(size) }
    fun updateSubtitleColor(color: String) = viewModelScope.launch { settingsDataStore.setSubtitleColor(color) }
    fun updateEnableGestures(enabled: Boolean) = viewModelScope.launch { settingsDataStore.setEnableGestures(enabled) }
    fun updateEnableVolumeGesture(enabled: Boolean) = viewModelScope.launch { settingsDataStore.setEnableVolumeGesture(enabled) }
    fun updateEnableBrightnessGesture(enabled: Boolean) = viewModelScope.launch { settingsDataStore.setEnableBrightnessGesture(enabled) }
    fun updateEnableDoubleTapSeek(enabled: Boolean) = viewModelScope.launch { settingsDataStore.setEnableDoubleTapSeek(enabled) }
    fun resetSettings() = viewModelScope.launch { settingsDataStore.resetDefaults() }

    fun exportBackupJson(onResult: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val json = JSONObject().apply {
                    put("version", 1)
                    put("timestamp", System.currentTimeMillis())
                    val favArray = JSONArray()
                    allFavorites.value.forEach { fav ->
                        favArray.put(JSONObject().apply {
                            put("mediaId", fav.mediaId)
                        })
                    }
                    put("favorites", favArray)
                }
                onResult(json.toString(2))
            } catch (e: Exception) {
                onResult(null)
            }
        }
    }

    fun importBackupJson(jsonString: String, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            try {
                val json = JSONObject(jsonString)
                val favArray = json.getJSONArray("favorites")
                for (i in 0 until favArray.length()) {
                    val obj = favArray.getJSONObject(i)
                    val mediaId = obj.optString("mediaId")
                    if (mediaId.isNotBlank()) {
                        repository.toggleFavorite(mediaId, false)
                    }
                }
                onComplete(true)
            } catch (e: Exception) {
                onComplete(false)
            }
        }
    }

    private fun sortMediaList(list: List<MediaItemEntity>, sort: MediaSortOrder): List<MediaItemEntity> {
        return when (sort) {
            MediaSortOrder.DATE_DESC -> list.sortedByDescending { it.dateAdded }
            MediaSortOrder.TITLE_ASC -> list.sortedBy { it.title.lowercase() }
            MediaSortOrder.SIZE_DESC -> list.sortedByDescending { it.sizeBytes }
            MediaSortOrder.DURATION_DESC -> list.sortedByDescending { it.durationMs }
        }
    }
}
