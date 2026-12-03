package com.example.engine.torrent

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.database.AppDatabase
import com.example.data.model.TorrentDiagnosticsSnapshot
import com.example.data.model.TorrentEntity
import com.example.data.model.TorrentFileEntity
import com.example.data.model.TorrentPeerInfo
import com.example.data.model.TorrentPreviewInfo
import com.example.data.repository.TorrentRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Modular TorrentViewModel & Manager bridging TorrentRepository + TorrentSessionEngine to Compose UI.
 */
class TorrentViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getInstance(application)
    private val repository = TorrentRepository(database.torrentDao())

    val allTorrents: StateFlow<List<TorrentEntity>> = repository.allTorrents
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<TorrentSettings> = TorrentSettingsManager.settings

    private val _isFetchingPreview = MutableStateFlow(false)
    val isFetchingPreview: StateFlow<Boolean> = _isFetchingPreview.asStateFlow()

    private val _previewInfo = MutableStateFlow<TorrentPreviewInfo?>(null)
    val previewInfo: StateFlow<TorrentPreviewInfo?> = _previewInfo.asStateFlow()

    private val _previewError = MutableStateFlow<String?>(null)
    val previewError: StateFlow<String?> = _previewError.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _diagnostics = MutableStateFlow<TorrentDiagnosticsSnapshot?>(null)
    val diagnostics: StateFlow<TorrentDiagnosticsSnapshot?> = _diagnostics.asStateFlow()
    private var diagnosticsJob: Job? = null

    private val _isStartingTorrent = MutableStateFlow(false)
    val isStartingTorrent: StateFlow<Boolean> = _isStartingTorrent.asStateFlow()

    private val _pendingInputUri = MutableStateFlow<String?>(null)
    val pendingInputUri: StateFlow<String?> = _pendingInputUri.asStateFlow()

    private val _pendingTorrentBytes = MutableStateFlow<ByteArray?>(null)
    val pendingTorrentBytes: StateFlow<ByteArray?> = _pendingTorrentBytes.asStateFlow()

    fun setPendingTorrent(uri: String?, bytes: ByteArray?) {
        _pendingInputUri.value = uri
        _pendingTorrentBytes.value = bytes
    }

    fun clearPendingTorrent() {
        _pendingInputUri.value = null
        _pendingTorrentBytes.value = null
    }

    init {
        TorrentSettingsManager.init(application)
    }

    fun observeFiles(infoHash: String): Flow<List<TorrentFileEntity>> =
        repository.observeFiles(infoHash)

    fun clearPreview() {
        _previewInfo.value = null
        _previewError.value = null
        _isFetchingPreview.value = false
    }

    @androidx.annotation.VisibleForTesting
    internal fun setPreviewForTest(info: TorrentPreviewInfo?) {
        _previewInfo.value = info
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    fun fetchPreview(rawInput: String?, torrentBytes: ByteArray? = null) {
        viewModelScope.launch {
            _isFetchingPreview.value = true
            _previewError.value = null
            _previewInfo.value = null

            val res = TorrentSessionEngine.fetchMetadataPreview(
                context = getApplication(),
                rawInput = rawInput,
                torrentFileBytes = torrentBytes
            )
            res.onSuccess { info ->
                _previewInfo.value = info
            }.onFailure { err ->
                _previewError.value = err.localizedMessage ?: "تعذر قراءة بيانات التورنت"
            }
            _isFetchingPreview.value = false
        }
    }

    fun startTorrent(
        preview: TorrentPreviewInfo,
        saveDirPath: String,
        selectedFileIndices: Set<Int>?,
        sequential: Boolean,
        onStarted: () -> Unit = {}
    ) {
        if (_isStartingTorrent.value) return
        viewModelScope.launch {
            _isStartingTorrent.value = true
            try {
                val res = TorrentSessionEngine.startTorrent(
                    context = getApplication(),
                    preview = preview,
                    saveDirPath = saveDirPath,
                    selectedFileIndices = selectedFileIndices,
                    sequential = sequential
                )
                res.onSuccess {
                    _actionMessage.value = "تمت إضافة التورنت: ${it.name}"
                    clearPreview()
                    onStarted()
                }.onFailure { err ->
                    _previewError.value = err.localizedMessage ?: "تعذر بدء التورنت"
                }
            } finally {
                _isStartingTorrent.value = false
            }
        }
    }

    fun pauseAll() {
        TorrentSessionEngine.pauseAll(getApplication())
    }

    fun resumeAll() {
        TorrentSessionEngine.resumeAll(getApplication())
    }

    fun pause(infoHash: String) {
        TorrentSessionEngine.pause(getApplication(), infoHash)
    }

    fun resume(infoHash: String) {
        TorrentSessionEngine.resume(getApplication(), infoHash)
    }

    fun cancel(infoHash: String, deleteFiles: Boolean = false) {
        TorrentSessionEngine.cancel(getApplication(), infoHash, deleteFiles)
    }

    fun recheckHash(infoHash: String) {
        TorrentSessionEngine.recheckHash(getApplication(), infoHash)
    }

    fun stopSeeding(infoHash: String) {
        TorrentSessionEngine.stopSeeding(getApplication(), infoHash)
    }

    fun setSequential(infoHash: String, enabled: Boolean) {
        TorrentSessionEngine.setSequential(getApplication(), infoHash, enabled)
    }

    fun setFilePriority(infoHash: String, fileIndex: Int, priority: Int) {
        TorrentSessionEngine.setFilePriority(getApplication(), infoHash, fileIndex, priority)
    }

    fun getLivePeers(infoHash: String): List<TorrentPeerInfo> =
        TorrentSessionEngine.getLivePeers(infoHash)

    fun getDiagnostics(infoHash: String? = null) =
        TorrentSessionEngine.getDiagnostics(getApplication(), infoHash)

    fun watchDiagnostics(infoHash: String?) {
        diagnosticsJob?.cancel()
        diagnosticsJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                _diagnostics.value = TorrentSessionEngine.getDiagnostics(getApplication(), infoHash)
                delay(1_000L)
            }
        }
    }

    fun stopWatchingDiagnostics() {
        diagnosticsJob?.cancel()
        diagnosticsJob = null
    }

    fun reannounce(infoHash: String) {
        _actionMessage.value = TorrentSessionEngine.reannounce(getApplication(), infoHash)
    }

    fun updateSettings(transform: (TorrentSettings) -> TorrentSettings) {
        viewModelScope.launch(Dispatchers.IO) {
            TorrentSettingsManager.update(getApplication(), transform)
            TorrentSessionEngine.applySettings(TorrentSettingsManager.settings.value)
        }
    }
}
