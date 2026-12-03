package com.irq.torrent.core.rust

import com.irq.torrent.core.engine.TorrentEngine
import com.irq.torrent.core.model.AddTorrentRequest
import com.irq.torrent.core.model.EngineBackendId
import com.irq.torrent.core.model.EngineEvent
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.MagnetMetadataPreview
import com.irq.torrent.core.model.PeerInfoModel
import com.irq.torrent.core.model.SessionHealthSnapshot
import com.irq.torrent.core.model.StallReason
import com.irq.torrent.core.model.TorrentFileItem
import com.irq.torrent.core.model.TorrentFlagsSnapshot
import com.irq.torrent.core.model.TorrentSessionConfig
import com.irq.torrent.core.model.TorrentSpecVersion
import com.irq.torrent.core.model.TorrentStatsSnapshot
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.model.VerificationResult
import com.irq.torrent.core.util.PathSanitizer
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Rust librqbit 9.1.0 native backend implementing [TorrentEngine] via non-blocking [ioDispatcher] calls
 * into [RustJniBridge].
 */
class RustTorrentEngine(
    private val persistenceDirectory: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nativeAvailableProvider: () -> Boolean = { RustJniBridge.isAvailable() },
) : TorrentEngine {

  override val backendId: EngineBackendId = EngineBackendId.RUST_LIBRQBIT

  override fun getEngineVersion(): String = "librqbit 9.1.0"

  private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 256)
  override val events: Flow<EngineEvent> = _events.asSharedFlow()

  private val _sessionHealth =
      MutableStateFlow(
          SessionHealthSnapshot(
              isRunning = false,
              dhtEnabled = true,
              pexEnabled = true,
              tcpEnabled = true,
              utpEnabled = true,
              engineVersion = "librqbit 9.1.0",
              activeBackend = EngineBackendId.RUST_LIBRQBIT,
              rustNativeLoaded = nativeAvailableProvider(),
          )
      )
  override val sessionHealth: StateFlow<SessionHealthSnapshot> = _sessionHealth.asStateFlow()

  @Volatile private var running = false
  override val isRunning: Boolean
    get() = running && nativeAvailableProvider()

  private var currentConfig = TorrentSessionConfig()

  override suspend fun start(config: TorrentSessionConfig): Unit =
      withContext(ioDispatcher) {
        currentConfig = config
        if (!nativeAvailableProvider()) {
          running = false
          _sessionHealth.value =
              SessionHealthSnapshot(
                  isRunning = false,
                  dhtEnabled = config.dhtEnabled,
                  pexEnabled = config.pexEnabled,
                  tcpEnabled = config.tcpEnabled,
                  utpEnabled = config.utpEnabled,
                  engineVersion = "librqbit 9.1.0",
                  activeBackend = EngineBackendId.RUST_LIBRQBIT,
                  rustNativeLoaded = false,
              )
          return@withContext
        }
        if (!persistenceDirectory.exists()) persistenceDirectory.mkdirs()

        val dto =
            RustSessionConfigDto(
                persistenceDir = persistenceDirectory.absolutePath,
                downloadLimitKb = config.downloadLimitKb,
                uploadLimitKb = config.uploadLimitKb,
                maxConnections = config.maxConnections,
                maxActiveDownloads = config.maxActiveDownloads,
                dhtEnabled = config.dhtEnabled,
                pexEnabled = config.pexEnabled,
                lsdEnabled = config.lsdEnabled,
                utpEnabled = config.utpEnabled,
                tcpEnabled = config.tcpEnabled,
                ipv6Enabled = config.ipv6Enabled,
                stopSeedingOnComplete = config.stopSeedingOnComplete,
                listenPortStart = config.listenPortStart,
                listenPortEnd = config.listenPortEnd,
            )
        RustJniBridge.initSession(dto)
            .onSuccess { h ->
              running = h.isRunning
              _sessionHealth.value =
                  SessionHealthSnapshot(
                      isRunning = h.isRunning,
                      isDhtRunning = h.isDhtRunning,
                      dhtEnabled = config.dhtEnabled,
                      dhtNodes = h.dhtNodes,
                      pexEnabled = config.pexEnabled,
                      tcpEnabled = config.tcpEnabled,
                      utpEnabled = config.utpEnabled,
                      totalDownloadRateBytesPerSec = h.totalDownloadRateBps,
                      totalUploadRateBytesPerSec = h.totalUploadRateBps,
                      listenInterfaces = h.listenInterfaces,
                      ipv4ListenPort = h.listenPort,
                      ipv6Enabled = h.ipv6Enabled,
                      engineVersion = "librqbit 9.1.0",
                      activeBackend = EngineBackendId.RUST_LIBRQBIT,
                      rustNativeLoaded = true,
                  )
              _events.tryEmit(EngineEvent.SessionStarted(h.listenInterfaces))
            }
        Unit
      }

  override suspend fun stop(): Unit =
      withContext(ioDispatcher) {
        if (nativeAvailableProvider() && running) {
          RustJniBridge.stopSession()
        }
        running = false
        _sessionHealth.value =
            SessionHealthSnapshot(
                isRunning = false,
                activeBackend = EngineBackendId.RUST_LIBRQBIT,
                rustNativeLoaded = nativeAvailableProvider(),
            )
        _events.tryEmit(EngineEvent.SessionStopped())
        Unit
      }

  override suspend fun updateConfig(config: TorrentSessionConfig) {
    currentConfig = config
    if (isRunning) {
      start(config)
    }
  }

  override suspend fun parseTorrentFile(torrentBytes: ByteArray): Result<MagnetMetadataPreview> =
      withContext(ioDispatcher) {
        runCatching {
          val dto = RustJniBridge.parseMetadata("", torrentBytes).getOrThrow()
          val files =
              dto.files.map { f ->
                val safeRel = PathSanitizer.sanitizeRelativePath(f.path).getOrThrow()
                TorrentFileItem(
                    index = f.index,
                    path = safeRel,
                    name = f.name,
                    size = f.size,
                    downloadedBytes = f.downloadedBytes,
                    priority = if (f.included) FilePriority.NORMAL else FilePriority.IGNORE,
                )
              }
          MagnetMetadataPreview(
              infoHash = dto.infoHash.lowercase(Locale.ROOT),
              name = dto.name,
              totalSize = dto.totalSize,
              files = files,
              trackers = dto.trackers,
              torrentBytes = torrentBytes,
              magnetUri = dto.magnetUri,
              specVersion = TorrentSpecVersion.V1,
          )
        }
      }

  override suspend fun fetchMetadata(
      magnetUri: String,
      tempDir: File,
      timeoutSec: Int,
  ): Result<MagnetMetadataPreview> =
      withContext(ioDispatcher) {
        runCatching {
          if (!isRunning) start(currentConfig)
          val dto = RustJniBridge.parseMetadata(magnetUri, null).getOrThrow()
          val files =
              dto.files.map { f ->
                val safeRel = PathSanitizer.sanitizeRelativePath(f.path).getOrThrow()
                TorrentFileItem(
                    index = f.index,
                    path = safeRel,
                    name = f.name,
                    size = f.size,
                    downloadedBytes = f.downloadedBytes,
                    priority = if (f.included) FilePriority.NORMAL else FilePriority.IGNORE,
                )
              }
          MagnetMetadataPreview(
              infoHash = dto.infoHash.lowercase(Locale.ROOT),
              name = dto.name,
              totalSize = dto.totalSize,
              files = files,
              trackers = dto.trackers,
              torrentBytes = null,
              magnetUri = magnetUri,
              specVersion = TorrentSpecVersion.V1,
          )
        }
      }

  override suspend fun addTorrent(request: AddTorrentRequest): Result<String> =
      withContext(ioDispatcher) {
        runCatching {
          if (!isRunning) start(currentConfig)
          val selectedIndices =
              if (request.filePriorities.isEmpty()) {
                emptyList()
              } else {
                request.filePriorities.mapIndexedNotNull { index, priority ->
                  if (priority != FilePriority.IGNORE) index else null
                }
              }
          val dto =
              RustAddTorrentRequestDto(
                  infoHash = request.infoHash.lowercase(Locale.ROOT),
                  name = request.name,
                  magnetUri = request.magnetUri,
                  torrentBytesHex =
                      request.torrentBytes?.joinToString("") { "%02x".format(it) },
                  saveDirectoryPath = request.saveDirectoryPath,
                  selectedFileIndices = selectedIndices,
                  startPaused = request.startPaused,
                  stopSeedingOnComplete = request.stopSeedingOnComplete,
              )
          val hash = RustJniBridge.addTorrent(dto).getOrThrow().lowercase(Locale.ROOT)
          _events.tryEmit(EngineEvent.TorrentAdded(hash, request.name))
          hash
        }
      }

  override suspend fun restartTorrent(request: AddTorrentRequest, reason: String): Result<String> {
    removeTorrent(request.infoHash, deleteFiles = false)
    return addTorrent(request.copy(resumeDataBytes = null, startPaused = false))
  }

  override suspend fun softRecoverTorrent(infoHash: String, forceTracker: Boolean): Boolean {
    if (isRunning) {
      RustJniBridge.resumeTorrent(infoHash)
      return true
    }
    return false
  }

  override fun isHandleHealthy(infoHash: String): Boolean = isRunning

  override suspend fun pauseTorrent(infoHash: String): Unit =
      withContext(ioDispatcher) {
        RustJniBridge.pauseTorrent(infoHash)
        Unit
      }

  override suspend fun resumeTorrent(infoHash: String): Unit =
      withContext(ioDispatcher) {
        RustJniBridge.resumeTorrent(infoHash)
        Unit
      }

  override suspend fun removeTorrent(infoHash: String, deleteFiles: Boolean): Unit =
      withContext(ioDispatcher) {
        RustJniBridge.removeTorrent(infoHash, deleteFiles)
        _events.tryEmit(EngineEvent.TorrentRemoved(infoHash))
        Unit
      }

  override suspend fun forceRecheck(infoHash: String) {
    resumeTorrent(infoHash)
  }

  override suspend fun forceReannounce(infoHash: String) {
    // librqbit reannounces automatically while Live; pausing/unpausing nudges tracker retry if stalled.
    if (isRunning) {
      RustJniBridge.resumeTorrent(infoHash)
    }
  }

  override suspend fun addTracker(infoHash: String, trackerUrl: String) = Unit

  override suspend fun connectPeer(infoHash: String, host: String, port: Int) = Unit

  override suspend fun onNetworkAvailabilityChanged(isAvailable: Boolean, interfaceChanged: Boolean) {
    if (nativeAvailableProvider() && running) {
      withContext(ioDispatcher) { RustJniBridge.setNetworkAvailable(isAvailable) }
    }
  }

  override suspend fun setFilePriorities(infoHash: String, priorities: List<FilePriority>) = Unit

  override suspend fun setTorrentSpeedLimits(
      infoHash: String,
      downloadLimitKb: Int,
      uploadLimitKb: Int,
  ) = Unit

  override suspend fun setSequentialDownload(infoHash: String, enabled: Boolean) = Unit

  override suspend fun requestSaveResumeData(infoHash: String) = Unit

  override fun getTorrentSnapshot(infoHash: String): TorrentStatsSnapshot? =
      getAllTorrentSnapshots().firstOrNull {
        it.infoHash.equals(infoHash, ignoreCase = true)
      }

  override fun getAllTorrentSnapshots(): List<TorrentStatsSnapshot> {
    if (!isRunning) return emptyList()
    val list = RustJniBridge.getAllSnapshots().getOrDefault(emptyList())
    return list.map { dto ->
      val status =
          runCatching { TorrentStatus.valueOf(dto.status) }.getOrDefault(TorrentStatus.DOWNLOADING)
      val stallReason =
          runCatching { StallReason.valueOf(dto.stallReason) }.getOrDefault(StallReason.NONE)
      TorrentStatsSnapshot(
          infoHash = dto.infoHash.lowercase(Locale.ROOT),
          name = dto.name,
          status = status,
          progress = dto.progress.coerceIn(0f, 1f),
          totalSize = dto.totalSize,
          downloadedBytes = dto.downloadedBytes,
          uploadedBytes = dto.uploadedBytes,
          downloadSpeedBytesPerSec = dto.downloadSpeedBps,
          uploadSpeedBytesPerSec = dto.uploadSpeedBps,
          etaSeconds = dto.etaSeconds,
          seeds = dto.seeds,
          peers = dto.peers,
          totalSeeds = dto.totalSeeds,
          totalPeers = dto.totalPeers,
          completedPieces = dto.completedPieces,
          totalPieces = dto.totalPieces,
          pieceLength = 0,
          wastedBytes = 0L,
          hashFailedBytes = 0L,
          files =
              dto.files.map { f ->
                TorrentFileItem(
                    index = f.index,
                    path = f.path,
                    name = f.name,
                    size = f.size,
                    downloadedBytes = f.downloadedBytes,
                    priority = if (f.included) FilePriority.NORMAL else FilePriority.IGNORE,
                )
              },
          flags = TorrentFlagsSnapshot(paused = status == TorrentStatus.PAUSED),
          trackers = emptyList(),
          peerList = emptyList(),
          errorMessage = dto.errorMessage,
          stallReason = stallReason,
          engineBackend = EngineBackendId.RUST_LIBRQBIT,
          reconnectAttempts = dto.reconnectAttempts,
      )
    }
  }

  /**
   * EXPERIMENTAL STUB (Phase 02): librqbit JNI bridge does not yet expose per-tracker status lists.
   * Remains disabled while [EngineBackendPreference.LEGACY_LIBTORRENT4J] is the active default.
   */
  override fun getTrackers(infoHash: String): List<TrackerInfo> = emptyList()

  /**
   * EXPERIMENTAL STUB (Phase 02): librqbit JNI bridge does not yet expose live peer lists.
   * Remains disabled while [EngineBackendPreference.LEGACY_LIBTORRENT4J] is the active default.
   */
  override fun getPeers(infoHash: String): List<PeerInfoModel> = emptyList()

  override fun getFlags(infoHash: String): TorrentFlagsSnapshot {
    val snap = getTorrentSnapshot(infoHash)
    return snap?.flags ?: TorrentFlagsSnapshot()
  }

  override fun getListenPort(): Int = _sessionHealth.value.ipv4ListenPort

  override suspend fun verifyCompletedFilesOnDisk(
      infoHash: String,
      saveDir: File,
      files: List<TorrentFileItem>,
  ): VerificationResult =
      withContext(ioDispatcher) {
        val selected = files.filter { it.priority != FilePriority.IGNORE }
        if (selected.isEmpty()) {
          return@withContext VerificationResult(false, reason = "No selected files to verify")
        }
        val missing = mutableListOf<String>()
        val mismatches = mutableListOf<String>()
        for (item in selected) {
          val target =
              PathSanitizer.resolveSafely(saveDir, item.path).getOrElse {
                missing.add(item.path)
                continue
              }
          if (!target.exists() || !target.isFile || !target.canRead()) {
            missing.add(item.path)
          } else if (item.size > 0L && target.length() != item.size) {
            mismatches.add("${item.path} (${target.length()} != ${item.size})")
          }
        }
        if (missing.isEmpty() && mismatches.isEmpty()) {
          VerificationResult(isValid = true)
        } else {
          VerificationResult(
              isValid = false,
              missingFiles = missing,
              sizeMismatches = mismatches,
              reason =
                  buildString {
                    if (missing.isNotEmpty()) append("Missing: ${missing.joinToString()}")
                    if (mismatches.isNotEmpty()) {
                      if (isNotEmpty()) append("; ")
                      append("Size mismatch: ${mismatches.joinToString()}")
                    }
                  },
          )
        }
      }
}
