package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.database.AppDatabase
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaDownload
import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.data.repository.DownloadRepository
import com.example.engine.downloader.DownloadEngine
import com.example.engine.downloader.MediaMuxerHelper
import com.example.engine.extractor.MediaExtractor
import com.example.engine.extractor.facebook.FacebookUrlResolver
import com.example.engine.extractor.multi.BrowserMediaSnifferStore
import com.example.engine.extractor.multi.ClassifiedExtractionException
import com.example.engine.extractor.multi.ExtractionErrorClassifier
import com.example.engine.extractor.multi.ExtractionErrorCode
import com.example.engine.extractor.multi.ExtractionFailureInfo
import com.example.engine.extractor.multi.MediaSessionManager
import com.example.engine.extractor.okru.OdnoklassnikiUrlResolver
import com.example.engine.extractor.playlist.PlaylistExtractionEngine
import com.example.engine.extractor.playlist.PlaylistMetadata
import com.example.util.FeatureFlags
import com.example.util.StorageSpaceInfo
import com.example.util.StorageUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppNavScreen {
    HOME,
    BROWSER,
    TORRENT,
    DOWNLOADS,
    SETTINGS
}

data class DetectedMedia(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String,
    val pageUrl: String,
    val streamUrl: String,
    val mimeType: String = "video/mp4",
    val estimatedSize: Long = 15_000_000L,
    val detectedAt: Long = System.currentTimeMillis(),
    val requestHeaders: Map<String, String> = emptyMap()
)

class MediaFlowViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getInstance(application)
    private val repository = DownloadRepository(database.downloadDao())
    val downloadEngine = DownloadEngine(application, database.downloadDao())

    // Navigation
    private val _currentScreen = MutableStateFlow(AppNavScreen.HOME)
    val currentScreen: StateFlow<AppNavScreen> = _currentScreen.asStateFlow()

    private val _pendingTorrentUri = MutableStateFlow<android.net.Uri?>(null)
    val pendingTorrentUri: StateFlow<android.net.Uri?> = _pendingTorrentUri.asStateFlow()

    // Browser & Sniffer State
    private val _browserUrl = MutableStateFlow(com.example.util.BrowserSessionManager.getLastBrowserUrl(application))
    val browserUrl: StateFlow<String> = _browserUrl.asStateFlow()

    private val _detectedMediaList = MutableStateFlow<List<DetectedMedia>>(emptyList())
    val detectedMediaList: StateFlow<List<DetectedMedia>> = _detectedMediaList.asStateFlow()

    private val _pendingAuthReturnUrl = MutableStateFlow<String?>(null)
    val pendingAuthReturnUrl: StateFlow<String?> = _pendingAuthReturnUrl.asStateFlow()

    // URL & Extraction
    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _isAnalyzing = MutableStateFlow(false)
    val isAnalyzing: StateFlow<Boolean> = _isAnalyzing.asStateFlow()

    private val _analysisMetadata = MutableStateFlow<MediaMetadata?>(null)
    val analysisMetadata: StateFlow<MediaMetadata?> = _analysisMetadata.asStateFlow()

    private val _playlistMetadata = MutableStateFlow<PlaylistMetadata?>(null)
    val playlistMetadata: StateFlow<PlaylistMetadata?> = _playlistMetadata.asStateFlow()

    private val _analysisError = MutableStateFlow<String?>(null)
    val analysisError: StateFlow<String?> = _analysisError.asStateFlow()

    private val _analysisFailureInfo = MutableStateFlow<ExtractionFailureInfo?>(null)
    val analysisFailureInfo: StateFlow<ExtractionFailureInfo?> = _analysisFailureInfo.asStateFlow()

    private val _selectedMediaType = MutableStateFlow(MediaType.VIDEO)
    val selectedMediaType: StateFlow<MediaType> = _selectedMediaType.asStateFlow()

    private val _selectedFormat = MutableStateFlow<MediaFormatOption?>(null)
    val selectedFormat: StateFlow<MediaFormatOption?> = _selectedFormat.asStateFlow()

    private val _customFileName = MutableStateFlow("")
    val customFileName: StateFlow<String> = _customFileName.asStateFlow()

    // Downloads Tab
    private val _downloadsTab = MutableStateFlow(0) // 0: All, 1: Active, 2: Completed, 3: Failed
    val downloadsTab: StateFlow<Int> = _downloadsTab.asStateFlow()

    // Library Filter & Search
    private val _librarySearchQuery = MutableStateFlow("")
    val librarySearchQuery: StateFlow<String> = _librarySearchQuery.asStateFlow()

    private val _libraryFilter = MutableStateFlow<MediaType?>(null) // null: All, VIDEO, AUDIO
    val libraryFilter: StateFlow<MediaType?> = _libraryFilter.asStateFlow()

    // Storage Info
    private val _storageInfo = MutableStateFlow(StorageUtils.getStorageSpaceInfo())
    val storageInfo: StateFlow<StorageSpaceInfo> = _storageInfo.asStateFlow()

    // Settings
    private val _selectedLanguage = MutableStateFlow("ar") // "ar", "en"
    val selectedLanguage: StateFlow<String> = _selectedLanguage.asStateFlow()

    private val _themeMode = MutableStateFlow("dark") // "dark", "light", "system"
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _maxConcurrency = MutableStateFlow(3)
    val maxConcurrency: StateFlow<Int> = _maxConcurrency.asStateFlow()

    // Feature Flag: Facebook & OK.ru Media Extraction Engines
    private val _facebookEngineEnabled = MutableStateFlow(
        FeatureFlags.isFacebookEngineEnabled(application)
    )
    val facebookEngineEnabled: StateFlow<Boolean> = _facebookEngineEnabled.asStateFlow()

    private val _okRuEngineEnabled = MutableStateFlow(
        FeatureFlags.isOkRuEngineEnabled(application)
    )
    val okRuEngineEnabled: StateFlow<Boolean> = _okRuEngineEnabled.asStateFlow()

    private val _dailymotionEngineEnabled = MutableStateFlow(
        FeatureFlags.isDailymotionEngineEnabled(application)
    )
    val dailymotionEngineEnabled: StateFlow<Boolean> = _dailymotionEngineEnabled.asStateFlow()

    // Clipboard Auto-Detection for Facebook & OK.ru Links
    private val _detectedClipboardFacebookUrl = MutableStateFlow<String?>(null)
    val detectedClipboardFacebookUrl: StateFlow<String?> = _detectedClipboardFacebookUrl.asStateFlow()
    private val _detectedClipboardOkRuUrl = MutableStateFlow<String?>(null)
    val detectedClipboardOkRuUrl: StateFlow<String?> = _detectedClipboardOkRuUrl.asStateFlow()
    private var lastHandledClipboardUrl: String? = null

    // In-App Media Player
    private val _activePlayingMedia = MutableStateFlow<MediaDownload?>(null)
    val activePlayingMedia: StateFlow<MediaDownload?> = _activePlayingMedia.asStateFlow()

    fun playMedia(media: MediaDownload) {
        _activePlayingMedia.value = media
    }

    fun stopPlayingMedia() {
        _activePlayingMedia.value = null
    }

    // Repository Flows
    val allDownloads: StateFlow<List<MediaDownload>> = repository.allDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeDownloads: StateFlow<List<MediaDownload>> = repository.activeDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val completedDownloads: StateFlow<List<MediaDownload>> = repository.completedDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val failedDownloads: StateFlow<List<MediaDownload>> = repository.failedDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeCount: StateFlow<Int> = repository.activeCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val completedCount: StateFlow<Int> = repository.completedCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val totalDownloadedBytes: StateFlow<Long> = repository.totalDownloadedBytes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    val recentDownloads: StateFlow<List<MediaDownload>> = repository.getRecentDownloads(5)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun navigateTo(screen: AppNavScreen) {
        _currentScreen.value = screen
    }

    fun openTorrentUri(uri: android.net.Uri) {
        _pendingTorrentUri.value = uri
        _currentScreen.value = AppNavScreen.TORRENT
    }

    fun consumePendingTorrentUri() {
        _pendingTorrentUri.value = null
    }

    fun setUrlInput(url: String) {
        _urlInput.value = url
    }

    fun setDownloadsTab(index: Int) {
        _downloadsTab.value = index
    }

    fun setLibrarySearchQuery(query: String) {
        _librarySearchQuery.value = query
    }

    fun setLibraryFilter(filter: MediaType?) {
        _libraryFilter.value = filter
    }

    fun setMediaType(type: MediaType) {
        _selectedMediaType.value = type
        // Pick first available format of this type or fallback to first available format
        val meta = _analysisMetadata.value ?: return
        val matching = meta.formats.firstOrNull { it.mediaType == type } ?: meta.formats.firstOrNull()
        _selectedFormat.value = matching
    }

    fun selectFormat(format: MediaFormatOption) {
        _selectedFormat.value = format
        _selectedMediaType.value = format.mediaType
    }

    fun setCustomFileName(name: String) {
        _customFileName.value = name
    }

    fun setLanguage(lang: String) {
        _selectedLanguage.value = lang
    }

    fun setThemeMode(mode: String) {
        _themeMode.value = mode
    }

    fun setMaxConcurrency(count: Int) {
        _maxConcurrency.value = count
    }

    fun setFacebookEngineEnabled(enabled: Boolean) {
        FeatureFlags.setFacebookEngineEnabled(getApplication(), enabled)
        _facebookEngineEnabled.value = enabled
    }

    fun setOkRuEngineEnabled(enabled: Boolean) {
        FeatureFlags.setOkRuEngineEnabled(getApplication(), enabled)
        _okRuEngineEnabled.value = enabled
    }

    fun setDailymotionEngineEnabled(enabled: Boolean) {
        FeatureFlags.setDailymotionEngineEnabled(getApplication(), enabled)
        _dailymotionEngineEnabled.value = enabled
    }

    fun checkClipboardForFacebookUrl(context: android.content.Context) {
        runCatching {
            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                ?: return
            val clip = cm.primaryClip ?: return
            if (clip.itemCount <= 0) return
            val rawText = clip.getItemAt(0).text?.toString() ?: return
            val extracted = MediaExtractor.sanitizeAndExtractUrl(rawText)
            if (extracted.isNotBlank() && extracted != lastHandledClipboardUrl) {
                when {
                    FacebookUrlResolver.isFacebookUrl(extracted) -> {
                        lastHandledClipboardUrl = extracted
                        _detectedClipboardFacebookUrl.value = extracted
                        if (_urlInput.value.isBlank()) _urlInput.value = extracted
                    }
                    OdnoklassnikiUrlResolver.isOkRuUrl(extracted) -> {
                        lastHandledClipboardUrl = extracted
                        _detectedClipboardOkRuUrl.value = extracted
                        if (_urlInput.value.isBlank()) _urlInput.value = extracted
                    }
                }
            }
        }
    }

    fun dismissDetectedClipboardFacebookUrl() {
        _detectedClipboardFacebookUrl.value = null
    }

    fun dismissDetectedClipboardOkRuUrl() {
        _detectedClipboardOkRuUrl.value = null
    }

    fun refreshStorageInfo() {
        _storageInfo.value = StorageUtils.getStorageSpaceInfo()
    }

    fun analyzeUrl(rawUrl: String = _urlInput.value) {
        val cleanUrl = MediaExtractor.sanitizeAndExtractUrl(rawUrl)
        if (cleanUrl.isBlank()) {
            _analysisError.value = "Please enter or paste a valid URL"
            return
        }
        _urlInput.value = cleanUrl

        _isAnalyzing.value = true
        _analysisError.value = null
        _analysisFailureInfo.value = null
        _analysisMetadata.value = null
        _playlistMetadata.value = null

        viewModelScope.launch {
            if (PlaylistExtractionEngine.isPlaylistUrl(cleanUrl)) {
                val plRes = PlaylistExtractionEngine.extractPlaylist(cleanUrl)
                val plMeta = plRes.getOrNull()
                if (plMeta != null && plMeta.items.size > 1) {
                    _isAnalyzing.value = false
                    _playlistMetadata.value = plMeta
                    _currentScreen.value = AppNavScreen.HOME
                    return@launch
                }
            }

            val result = MediaExtractor.extract(cleanUrl)
            _isAnalyzing.value = false
            result.onSuccess { meta ->
                _analysisMetadata.value = meta
                _customFileName.value = meta.title
                val defaultFmt = meta.formats.firstOrNull { it.mediaType == MediaType.VIDEO }
                    ?: meta.formats.firstOrNull()
                _selectedFormat.value = defaultFmt
                _selectedMediaType.value = defaultFmt?.mediaType ?: MediaType.VIDEO
                _currentScreen.value = AppNavScreen.HOME
            }.onFailure { err ->
                val info = (err as? ClassifiedExtractionException)?.failureInfo
                    ?: ExtractionErrorClassifier.classify(
                        sourceUrl = cleanUrl,
                        platform = if (cleanUrl.contains("tiktok", true)) "TikTok" else "Media",
                        rawSignals = listOf(err.localizedMessage ?: "EXTRACTOR_FAILED")
                    )
                _analysisFailureInfo.value = info
                _analysisError.value = info.userMessage
            }
        }
    }

    fun togglePlaylistItem(itemId: String) {
        val current = _playlistMetadata.value ?: return
        _playlistMetadata.value = current.copy(
            items = current.items.map { if (it.id == itemId) it.copy(selected = !it.selected) else it }
        )
    }

    fun selectAllPlaylistItems(selectAll: Boolean) {
        val current = _playlistMetadata.value ?: return
        _playlistMetadata.value = current.copy(
            items = current.items.map { it.copy(selected = selectAll) }
        )
    }

    fun downloadSelectedPlaylistItems(preferredQuality: String = "720p", isAudio: Boolean = false) {
        val pl = _playlistMetadata.value ?: return
        val selected = pl.items.filter { it.selected }
        if (selected.isEmpty()) return

        viewModelScope.launch {
            val qDigits = Regex("""(\d{3,4})""").find(preferredQuality)?.groupValues?.get(1) ?: "720"
            for (item in selected) {
                val downloadItem = MediaDownload(
                    title = item.title,
                    sourceUrl = item.url,
                    downloadUrl = item.url,
                    mediaType = if (isAudio) MediaType.AUDIO else MediaType.VIDEO,
                    quality = if (isAudio) "MP3" else "${qDigits}p",
                    containerFormat = if (isAudio) "mp3" else "mp4",
                    thumbnailUrl = item.thumbnailUrl,
                    totalBytes = if (isAudio) 4_000_000L else 18_000_000L,
                    downloadedBytes = 0L,
                    progressPercent = 0,
                    status = DownloadStatus.QUEUED,
                    extractionEngine = "YtDlpFallbackEngine",
                    selectedProtocol = "https"
                )
                val newId = repository.insert(downloadItem)
                downloadEngine.startDownload(newId)
            }
            _playlistMetadata.value = null
            _urlInput.value = ""
            _currentScreen.value = AppNavScreen.DOWNLOADS
            _downloadsTab.value = 1
        }
    }

    fun clearAnalysis() {
        _analysisMetadata.value = null
        _playlistMetadata.value = null
        _analysisError.value = null
        _analysisFailureInfo.value = null
        _urlInput.value = ""
    }

    fun queueDownload(
        format: MediaFormatOption? = _selectedFormat.value,
        title: String = _customFileName.value
    ) {
        val meta = _analysisMetadata.value ?: return
        val fmt = format ?: meta.formats.firstOrNull() ?: return
        val finalTitle = title.ifBlank { meta.title }

        viewModelScope.launch {
            val resolvedStreamUrl = if (!fmt.audioStreamUrl.isNullOrBlank()) {
                "${fmt.streamUrl}${MediaMuxerHelper.MUX_SEPARATOR}${fmt.audioStreamUrl}"
            } else {
                fmt.streamUrl
            }
            val downloadItem = MediaDownload(
                title = finalTitle,
                sourceUrl = meta.url,
                downloadUrl = resolvedStreamUrl,
                mediaType = fmt.mediaType,
                quality = fmt.resolutionOrQuality,
                containerFormat = fmt.containerFormat,
                thumbnailUrl = meta.thumbnailUrl,
                totalBytes = fmt.estimatedSizeBytes,
                downloadedBytes = 0L,
                progressPercent = 0,
                status = DownloadStatus.QUEUED,
                requestHeadersJson = MediaSessionManager.encodeDownloadHeaders(fmt.requestHeaders),
                selectedFormatId = fmt.formatId,
                extractionEngine = fmt.extractorName.ifBlank { meta.extractorName },
                selectedProtocol = fmt.protocol
            )

            val newId = repository.insert(downloadItem)
            downloadEngine.startDownload(newId)

            _analysisMetadata.value = null
            _urlInput.value = ""

            // Switch to Downloads screen
            _currentScreen.value = AppNavScreen.DOWNLOADS
            _downloadsTab.value = 1 // Active tab
        }
    }

    fun setBrowserUrl(url: String) {
        _browserUrl.value = url
        com.example.util.BrowserSessionManager.saveLastBrowserUrl(getApplication(), url)
    }

    fun openInBrowser(url: String) {
        var clean = url.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            clean = "https://$clean"
        }
        _browserUrl.value = clean
        com.example.util.BrowserSessionManager.saveLastBrowserUrl(getApplication(), clean)
        _currentScreen.value = AppNavScreen.BROWSER
    }

    fun openInBrowserForAuth(postUrl: String, loginUrl: String? = null) {
        val cleanPost = MediaExtractor.sanitizeAndExtractUrl(postUrl).ifBlank { postUrl.trim() }
        _pendingAuthReturnUrl.value = cleanPost
        val targetLogin = loginUrl ?: when {
            cleanPost.contains("tiktok", true) -> "https://www.tiktok.com/login"
            cleanPost.contains("instagram", true) -> "https://www.instagram.com/accounts/login/"
            cleanPost.contains("facebook", true) || cleanPost.contains("fb.", true) -> "https://m.facebook.com/login/"
            cleanPost.contains("x.com", true) || cleanPost.contains("twitter.com", true) -> "https://x.com/i/flow/login"
            else -> cleanPost
        }
        openInBrowser(targetLogin)
    }

    fun consumePendingAuthReturnUrl(): String? {
        val url = _pendingAuthReturnUrl.value
        _pendingAuthReturnUrl.value = null
        return url
    }

    fun syncDetectedMediaFromStore(pageUrl: String, mediaIdHint: String = "") {
        _detectedMediaList.value = emptyList()
        val valid = BrowserMediaSnifferStore.getValidMediaForPage(pageUrl, mediaIdHint)
        for (c in valid) {
            addDetectedMedia(
                DetectedMedia(
                    id = c.id,
                    title = c.title,
                    pageUrl = c.pageUrl,
                    streamUrl = c.streamUrl,
                    mimeType = c.mimeType,
                    estimatedSize = c.estimatedSizeBytes.coerceAtLeast(1_500_000L),
                    requestHeaders = c.requestHeaders
                )
            )
        }
    }

    fun addDetectedMedia(media: DetectedMedia) {
        val current = _detectedMediaList.value
        if (current.none { it.streamUrl == media.streamUrl }) {
            _detectedMediaList.value = listOf(media) + current
        }
    }

    fun clearDetectedMedia() {
        _detectedMediaList.value = emptyList()
    }

    fun queueDirectDownload(
        title: String,
        sourceUrl: String,
        streamUrl: String,
        mediaType: MediaType,
        quality: String = "HD",
        containerFormat: String = "mp4",
        thumbnailUrl: String? = null,
        estimatedSizeBytes: Long = 15_000_000L,
        audioStreamUrl: String? = null,
        requestHeaders: Map<String, String> = emptyMap(),
        selectedFormatId: String = "",
        extractionEngine: String = "",
        selectedProtocol: String = ""
    ) {
        viewModelScope.launch {
            val downloadItem = MediaDownload(
                title = title.ifBlank { "Media Download" },
                sourceUrl = sourceUrl,
                downloadUrl = if (audioStreamUrl.isNullOrBlank()) streamUrl else streamUrl + com.example.engine.downloader.MediaMuxerHelper.MUX_SEPARATOR + audioStreamUrl,
                mediaType = mediaType,
                quality = quality,
                containerFormat = containerFormat,
                thumbnailUrl = thumbnailUrl,
                totalBytes = estimatedSizeBytes,
                downloadedBytes = 0L,
                progressPercent = 0,
                status = DownloadStatus.QUEUED,
                requestHeadersJson = MediaSessionManager.encodeDownloadHeaders(requestHeaders),
                selectedFormatId = selectedFormatId,
                extractionEngine = extractionEngine,
                selectedProtocol = selectedProtocol
            )

            val newId = repository.insert(downloadItem)
            downloadEngine.startDownload(newId)

            _currentScreen.value = AppNavScreen.DOWNLOADS
            _downloadsTab.value = 1 // Active tab
        }
    }

    fun extractAndDownloadFromBrowser(
        pageUrl: String,
        fallbackTitle: String,
        formatType: Int // 0 = HD Video, 1 = SD Video, 2 = Audio MP3
    ) {
        val preferredQuality = when (formatType) {
            0 -> "720p"
            1 -> "480p"
            else -> "320kbps"
        }
        extractAndDownloadFromBrowserWithQuality(
            pageUrl = pageUrl,
            fallbackTitle = fallbackTitle,
            preferredQuality = preferredQuality,
            isAudio = formatType == 2
        )
    }

    fun extractAndDownloadFromBrowserWithQuality(
        pageUrl: String,
        fallbackTitle: String,
        preferredQuality: String,
        isAudio: Boolean = false
    ) {
        viewModelScope.launch {
            val result = MediaExtractor.extract(pageUrl)
            val meta = result.getOrNull()

            val digits = Regex("(\\d{3,4})").find(preferredQuality)?.groupValues?.get(1) ?: if (isAudio) "128" else "720"

            if (meta != null && meta.formats.isNotEmpty()) {
                val youtubePage = pageUrl.contains("youtube.com", true) || pageUrl.contains("youtu.be", true)
                val audioFormats = meta.formats.filter { it.mediaType == MediaType.AUDIO && it.hasAudio }
                val videoFormats = meta.formats.filter { it.mediaType == MediaType.VIDEO && it.hasVideo }
                val exactFormat = if (isAudio) {
                    audioFormats.firstOrNull {
                        it.resolutionOrQuality.contains(digits, ignoreCase = true) ||
                            it.label.contains(preferredQuality, ignoreCase = true)
                    } ?: if (youtubePage) audioFormats.maxByOrNull { it.estimatedSizeBytes } else null
                } else {
                    videoFormats.firstOrNull {
                        it.height == digits.toIntOrNull() ||
                            it.resolutionOrQuality.matches(Regex("""${digits}p?""", RegexOption.IGNORE_CASE))
                    }
                }
                val chosenFormat = exactFormat ?: if (youtubePage) {
                    val available = if (isAudio) {
                        audioFormats.map { it.label }
                    } else {
                        videoFormats.mapNotNull { it.height.takeIf { height -> height > 0 } }
                            .distinct()
                            .sortedDescending()
                            .map { "${it}p" }
                    }
                    _analysisError.value =
                        "الجودة المطلوبة غير متاحة. الجودات المتوفرة: ${available.joinToString().ifBlank { "لا توجد" }}"
                    return@launch
                } else {
                    if (isAudio) {
                        audioFormats.firstOrNull() ?: meta.formats.first()
                    } else {
                        videoFormats.firstOrNull() ?: meta.formats.first()
                    }
                }

                val resolvedStreamUrl = if (!chosenFormat.audioStreamUrl.isNullOrBlank() && !isAudio) {
                    "${chosenFormat.streamUrl}${MediaMuxerHelper.MUX_SEPARATOR}${chosenFormat.audioStreamUrl}"
                } else {
                    chosenFormat.streamUrl
                }

                val downloadItem = MediaDownload(
                    title = meta.title.ifBlank { fallbackTitle.ifBlank { "Media Download" } },
                    sourceUrl = pageUrl,
                    downloadUrl = resolvedStreamUrl,
                    mediaType = if (isAudio) MediaType.AUDIO else chosenFormat.mediaType,
                    quality = chosenFormat.resolutionOrQuality,
                    containerFormat = if (isAudio && chosenFormat.containerFormat == "mp4") "mp3" else chosenFormat.containerFormat,
                    thumbnailUrl = meta.thumbnailUrl,
                    totalBytes = chosenFormat.estimatedSizeBytes,
                    downloadedBytes = 0L,
                    progressPercent = 0,
                    status = DownloadStatus.QUEUED,
                    requestHeadersJson = MediaSessionManager.encodeDownloadHeaders(chosenFormat.requestHeaders),
                    selectedFormatId = chosenFormat.formatId,
                    extractionEngine = chosenFormat.extractorName.ifBlank { meta.extractorName },
                    selectedProtocol = chosenFormat.protocol
                )

                val newId = repository.insert(downloadItem)
                downloadEngine.startDownload(newId)
            } else {
                // Check sniffed streams detected by BrowserScreen before failing (never use dead loader.to)
                val sniffedMatch = _detectedMediaList.value.firstOrNull {
                    it.pageUrl == pageUrl && it.streamUrl.startsWith("http", true)
                } ?: _detectedMediaList.value.firstOrNull {
                    it.streamUrl.startsWith("http", true)
                }
                val isYtPage = pageUrl.contains("youtube.com", ignoreCase = true) ||
                        pageUrl.contains("youtu.be", ignoreCase = true)
                if (sniffedMatch != null) {
                    val downloadItem = MediaDownload(
                        title = fallbackTitle.ifBlank { sniffedMatch.title.ifBlank { "Media Download" } },
                        sourceUrl = pageUrl,
                        downloadUrl = sniffedMatch.streamUrl,
                        mediaType = if (isAudio) MediaType.AUDIO else MediaType.VIDEO,
                        quality = if (isAudio) "Audio MP3 ($preferredQuality)" else preferredQuality,
                        containerFormat = if (isAudio) "mp3" else "mp4",
                        thumbnailUrl = null,
                        totalBytes = sniffedMatch.estimatedSize,
                        downloadedBytes = 0L,
                        progressPercent = 0,
                        status = DownloadStatus.QUEUED,
                        requestHeadersJson = MediaSessionManager.encodeDownloadHeaders(sniffedMatch.requestHeaders)
                    )
                    val newId = repository.insert(downloadItem)
                    downloadEngine.startDownload(newId)
                } else if (isYtPage) {
                    _analysisError.value = result.exceptionOrNull()?.localizedMessage
                        ?: "تعذر تحليل YouTube باستخدام yt-dlp. لم يتم استخدام خدمة تحويل خارجية."
                    return@launch
                } else {
                    _analysisError.value = result.exceptionOrNull()?.localizedMessage
                        ?: "تعذر استخراج رابط التحميل المباشر من هذه الصفحة."
                    return@launch
                }
            }

            _currentScreen.value = AppNavScreen.DOWNLOADS
            _downloadsTab.value = 1 // Active tab
        }
    }

    fun pauseDownload(id: Long) {
        downloadEngine.pauseDownload(id)
    }

    fun resumeDownload(id: Long) {
        downloadEngine.resumeDownload(id)
    }

    fun cancelDownload(id: Long) {
        downloadEngine.cancelDownload(id)
    }

    fun retryDownload(id: Long) {
        downloadEngine.retryDownload(id)
    }

    fun deleteDownload(item: MediaDownload, deleteFile: Boolean = true) {
        downloadEngine.deleteDownload(item, deleteFile)
        refreshStorageInfo()
    }

    fun clearCompleted() {
        viewModelScope.launch {
            repository.clearCompleted()
            refreshStorageInfo()
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            repository.clearAll()
            refreshStorageInfo()
        }
    }
}
