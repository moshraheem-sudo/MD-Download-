package com.irq.torrent.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.irq.torrent.core.model.EngineBackendPreference
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.MagnetMetadataPreview
import com.irq.torrent.core.model.PeerInfoModel
import com.irq.torrent.core.model.SessionHealthSnapshot
import com.irq.torrent.core.model.TorrentFlagsSnapshot
import com.irq.torrent.core.model.TorrentSessionConfig
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TorrentTask
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.util.MagnetUriParser
import com.irq.torrent.diagnostics.TorrentDiagnosticsState
import com.irq.torrent.service.TorrentModuleContainer
import com.irq.torrent.storage.settings.AppLanguageMode
import com.irq.torrent.storage.settings.AppThemeMode
import com.irq.torrent.storage.settings.TorrentAppSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TorrentFilter {
  ALL,
  ACTIVE,
  PAUSED,
  ERROR,
}

data class AddTorrentUiState(
    val inputText: String = "",
    val isLoadingMetadata: Boolean = false,
    val isStartingDownload: Boolean = false,
    val previewTimedOut: Boolean = false,
    val previewNoticeMessage: String? = null,
    val previewInfoHash: String? = null,
    val preview: MagnetMetadataPreview? = null,
    val filePriorities: List<FilePriority> = emptyList(),
    val sequentialDownload: Boolean = false,
    val sourceUri: String? = null,
    val errorMessage: String? = null,
    val addedSuccessHash: String? = null,
)

class TorrentViewModel(
    private val container: TorrentModuleContainer,
) : ViewModel() {

  private val orchestrator = container.orchestrator
  private val settingsRepository = container.settingsRepository
  private val diagnosticsRepository = container.diagnosticsRepository

  private val _filter = MutableStateFlow(TorrentFilter.ALL)
  val filter: StateFlow<TorrentFilter> = _filter.asStateFlow()

  private val _addState = MutableStateFlow(AddTorrentUiState())
  val addState: StateFlow<AddTorrentUiState> = _addState.asStateFlow()

  private var previewJob: kotlinx.coroutines.Job? = null

  val allTasks: StateFlow<List<TorrentTask>> = orchestrator.tasks
  val sessionHealth: StateFlow<SessionHealthSnapshot> = orchestrator.sessionHealth
  val settings: StateFlow<TorrentAppSettings> = orchestrator.settings

  val filteredDownloadTasks: StateFlow<List<TorrentTask>> =
      combine(allTasks, _filter) { tasks, currentFilter ->
            val nonCompleted =
                tasks.filter { !(it.status == TorrentStatus.COMPLETED && it.verifiedOnDisk) }
            when (currentFilter) {
              TorrentFilter.ALL -> nonCompleted
              TorrentFilter.ACTIVE ->
                  nonCompleted.filter {
                    it.status.isActiveTransfer ||
                        it.status == TorrentStatus.QUEUED ||
                        it.status == TorrentStatus.WAITING_FOR_NETWORK
                  }
              TorrentFilter.PAUSED -> nonCompleted.filter { it.status == TorrentStatus.PAUSED }
              TorrentFilter.ERROR -> nonCompleted.filter { it.status.isErrorState }
            }
          }
          .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val completedTasks: StateFlow<List<TorrentTask>> =
      allTasks
          .map { list ->
            list.filter {
              it.verifiedOnDisk &&
                  (it.status == TorrentStatus.COMPLETED || it.status == TorrentStatus.SEEDING)
            }
          }
          .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  init {
    viewModelScope.launch { orchestrator.ensureInitialized() }
  }

  fun setFilter(filter: TorrentFilter) {
    _filter.value = filter
  }

  fun updateAddInput(text: String) {
    val sanitized = MagnetUriParser.sanitizeInput(text)
    val parsedHash =
        if (MagnetUriParser.isMagnetUri(sanitized)) {
          MagnetUriParser.parse(sanitized).getOrNull()?.infoHash
        } else {
          null
        }
    _addState.update {
      it.copy(
          inputText = sanitized,
          previewInfoHash = parsedHash,
          previewTimedOut = false,
          previewNoticeMessage = null,
          errorMessage = null,
      )
    }
  }

  fun clearAddState() {
    previewJob?.cancel()
    previewJob = null
    _addState.value = AddTorrentUiState()
  }

  fun cancelMetadataPreview() {
    previewJob?.cancel()
    previewJob = null
    _addState.update {
      it.copy(
          isLoadingMetadata = false,
          previewTimedOut = false,
          previewNoticeMessage = null,
      )
    }
  }

  fun retryMetadataPreview() {
    fetchMetadataFromInput()
  }

  fun exportPreviewDiagnostics(): String {
    val state = _addState.value
    val hash =
        state.previewInfoHash
            ?: MagnetUriParser.parse(state.inputText).getOrNull()?.infoHash
            ?: ""
    return diagnosticsRepository.exportPreviewReport(
        infoHash = hash,
        magnetUri = state.inputText.takeIf { it.isNotBlank() },
        previewTimedOut = state.previewTimedOut,
        noticeDetail = state.previewNoticeMessage ?: state.errorMessage,
        globalHealth = sessionHealth.value,
    )
  }

  fun importTorrentFile(uri: Uri) {
    previewJob?.cancel()
    previewJob =
        viewModelScope.launch {
          _addState.update {
            it.copy(
                isLoadingMetadata = true,
                previewTimedOut = false,
                previewNoticeMessage = null,
                errorMessage = null,
                preview = null,
                sourceUri = uri.toString(),
            )
          }
          val result = orchestrator.parseTorrentFileUri(uri)
          handlePreviewResult(result, sourceUri = uri.toString())
        }
  }

  fun fetchMetadataFromInput() {
    val input = MagnetUriParser.sanitizeInput(_addState.value.inputText)
    if (input.isBlank()) {
      _addState.update { it.copy(errorMessage = "Please enter a Magnet link or .torrent URL") }
      return
    }
    val parsedHash =
        if (MagnetUriParser.isMagnetUri(input)) {
          MagnetUriParser.parse(input).getOrNull()?.infoHash
        } else {
          null
        }
    previewJob?.cancel()
    previewJob =
        viewModelScope.launch {
          _addState.update {
            it.copy(
                isLoadingMetadata = true,
                previewTimedOut = false,
                previewNoticeMessage = null,
                previewInfoHash = parsedHash ?: it.previewInfoHash,
                errorMessage = null,
                preview = null,
            )
          }
          val result =
              when {
                MagnetUriParser.isMagnetUri(input) -> orchestrator.fetchMagnetMetadata(input)
                MagnetUriParser.isDirectTorrentUrl(input) -> orchestrator.downloadAndParseTorrentUrl(input)
                else ->
                    Result.failure(
                        IllegalArgumentException("Enter a valid magnet:? link or http(s) .torrent URL")
                    )
              }
          handlePreviewResult(
              result,
              sourceUri = if (MagnetUriParser.isDirectTorrentUrl(input)) input else null,
          )
        }
  }

  fun quickStartMagnet() {
    val input = MagnetUriParser.sanitizeInput(_addState.value.inputText)
    if (!MagnetUriParser.isMagnetUri(input)) {
      _addState.update { it.copy(errorMessage = "Quick start requires a valid magnet:? URI") }
      return
    }
    // Cancel any in-flight synchronous/async preview fetch so permanent download starts immediately.
    previewJob?.cancel()
    previewJob = null
    viewModelScope.launch {
      _addState.update { it.copy(isLoadingMetadata = false, isStartingDownload = true, errorMessage = null) }
      val result = orchestrator.quickAddMagnet(input)
      if (result.isSuccess) {
        _addState.update {
          it.copy(isStartingDownload = false, addedSuccessHash = result.getOrNull())
        }
      } else {
        _addState.update {
          it.copy(
              isStartingDownload = false,
              errorMessage = result.exceptionOrNull()?.message ?: "Failed to add magnet",
          )
        }
      }
    }
  }

  private fun handlePreviewResult(
      result: Result<MagnetMetadataPreview>,
      sourceUri: String?,
  ) {
    if (result.isSuccess) {
      val preview = result.getOrThrow()
      _addState.update {
        it.copy(
            isLoadingMetadata = false,
            previewTimedOut = false,
            previewNoticeMessage = null,
            previewInfoHash = preview.infoHash,
            preview = preview,
            filePriorities = List(preview.files.size) { FilePriority.NORMAL },
            sourceUri = sourceUri,
            errorMessage = null,
        )
      }
    } else {
      val err = result.exceptionOrNull()
      if (err is kotlinx.coroutines.CancellationException) return
      val msg = err?.message.orEmpty()
      val isTimeout =
          err is java.util.concurrent.TimeoutException ||
              msg.contains("timed out", ignoreCase = true) ||
              msg.contains("Metadata not received", ignoreCase = true)
      if (isTimeout) {
        _addState.update {
          it.copy(
              isLoadingMetadata = false,
              previewTimedOut = true,
              previewNoticeMessage = msg.ifBlank { "Metadata lookup timed out" },
              errorMessage = null,
          )
        }
      } else {
        _addState.update {
          it.copy(
              isLoadingMetadata = false,
              previewTimedOut = false,
              previewNoticeMessage = null,
              errorMessage = msg.ifBlank { "Unable to parse torrent metadata" },
          )
        }
      }
    }
  }

  fun setPreviewFilePriority(index: Int, priority: FilePriority) {
    _addState.update { current ->
      val updated = current.filePriorities.toMutableList()
      if (index in updated.indices) {
        updated[index] = priority
      }
      current.copy(filePriorities = updated)
    }
  }

  fun selectAllPreviewFiles(select: Boolean) {
    _addState.update { current ->
      val prio = if (select) FilePriority.NORMAL else FilePriority.IGNORE
      current.copy(filePriorities = List(current.filePriorities.size) { prio })
    }
  }

  fun setPreviewSequential(enabled: Boolean) {
    _addState.update { it.copy(sequentialDownload = enabled) }
  }

  fun startPreviewDownload() {
    val state = _addState.value
    val preview = state.preview ?: return
    if (state.filePriorities.isNotEmpty() && state.filePriorities.all { it == FilePriority.IGNORE }) {
      _addState.update { it.copy(errorMessage = "Select at least one file to download") }
      return
    }
    previewJob?.cancel()
    previewJob = null
    viewModelScope.launch {
      _addState.update { it.copy(isStartingDownload = true, errorMessage = null) }
      val result =
          orchestrator.startTorrentFromPreview(
              preview = preview,
              filePriorities = state.filePriorities,
              isSequential = state.sequentialDownload,
              sourceUri = state.sourceUri,
          )
      if (result.isSuccess) {
        _addState.update { it.copy(isStartingDownload = false, addedSuccessHash = result.getOrNull()) }
      } else {
        _addState.update {
          it.copy(
              isStartingDownload = false,
              errorMessage = result.exceptionOrNull()?.message ?: "Failed to start download",
          )
        }
      }
    }
  }

  fun pauseTorrent(infoHash: String) {
    viewModelScope.launch { orchestrator.pauseTorrent(infoHash) }
  }

  fun resumeTorrent(infoHash: String) {
    viewModelScope.launch { orchestrator.resumeTorrent(infoHash) }
  }

  fun restartTorrent(infoHash: String) {
    viewModelScope.launch { orchestrator.restartTorrent(infoHash) }
  }

  fun pauseAll() {
    viewModelScope.launch { orchestrator.pauseAll() }
  }

  fun resumeAll() {
    viewModelScope.launch { orchestrator.resumeAll() }
  }

  fun deleteTorrent(infoHash: String, deleteFiles: Boolean) {
    viewModelScope.launch { orchestrator.deleteTorrent(infoHash, deleteFiles) }
  }

  fun forceRecheck(infoHash: String) {
    viewModelScope.launch { orchestrator.forceRecheck(infoHash) }
  }

  fun forceReannounce(infoHash: String) {
    viewModelScope.launch { orchestrator.forceReannounce(infoHash) }
  }

  fun addTracker(infoHash: String, trackerUrl: String) {
    viewModelScope.launch { orchestrator.addTracker(infoHash, trackerUrl) }
  }

  fun setFilePriorities(infoHash: String, priorities: List<FilePriority>) {
    viewModelScope.launch { orchestrator.setFilePriorities(infoHash, priorities) }
  }

  fun setSequentialDownload(infoHash: String, enabled: Boolean) {
    viewModelScope.launch { orchestrator.setSequentialDownload(infoHash, enabled) }
  }

  fun setTorrentSpeedLimits(infoHash: String, dlKb: Int, ulKb: Int) {
    viewModelScope.launch { orchestrator.setTorrentSpeedLimits(infoHash, dlKb, ulKb) }
  }

  fun toggleSeeding(infoHash: String, enableSeeding: Boolean) {
    viewModelScope.launch { orchestrator.toggleSeeding(infoHash, enableSeeding) }
  }

  fun setEngineBackendPreference(pref: EngineBackendPreference) {
    updateSessionConfig { it.copy(engineBackendPreference = pref) }
  }

  fun openTaskFile(task: TorrentTask) = orchestrator.openTaskFile(task)

  fun openTaskLocation(task: TorrentTask) = orchestrator.openTaskLocation(task)

  fun shareTaskFile(task: TorrentTask) = orchestrator.shareTaskFile(task)

  fun getCopyablePath(task: TorrentTask): String = orchestrator.getCopyablePath(task)

  fun observeTask(infoHash: String): StateFlow<TorrentTask?> =
      allTasks
          .map { list -> list.firstOrNull { it.infoHash == infoHash } }
          .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

  fun observeDiagnostics(infoHash: String): StateFlow<TorrentDiagnosticsState> =
      diagnosticsRepository.observeDiagnostics(infoHash)

  fun observeLiveTrackers(infoHash: String) =
      flow {
            while (true) {
              emit(orchestrator.getTrackers(infoHash))
              delay(1500L)
            }
          }
          .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList<TrackerInfo>())

  fun observeLivePeers(infoHash: String) =
      flow {
            while (true) {
              emit(orchestrator.getPeers(infoHash))
              delay(1500L)
            }
          }
          .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList<PeerInfoModel>())

  fun observeLiveFlags(infoHash: String) =
      flow {
            while (true) {
              emit(orchestrator.getFlags(infoHash))
              delay(1500L)
            }
          }
          .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TorrentFlagsSnapshot())

  fun exportDiagnosticReport(infoHash: String): String =
      diagnosticsRepository.exportDiagnosticReport(infoHash)

  fun updateSessionConfig(transform: (TorrentSessionConfig) -> TorrentSessionConfig) {
    viewModelScope.launch { settingsRepository.updateSessionConfig(transform) }
  }

  fun setCustomSaveFolder(treeUri: String?, displayName: String?) {
    viewModelScope.launch { settingsRepository.setCustomSaveFolder(treeUri, displayName) }
  }

  fun setThemeMode(mode: AppThemeMode) {
    viewModelScope.launch { settingsRepository.setThemeMode(mode) }
  }

  fun setLanguageMode(mode: AppLanguageMode) {
    viewModelScope.launch { settingsRepository.setLanguageMode(mode) }
  }

  class Factory(private val container: TorrentModuleContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return TorrentViewModel(container) as T
    }
  }
}
