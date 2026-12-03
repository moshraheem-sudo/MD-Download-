package com.irq.torrent.core.engine

import com.irq.torrent.core.model.AddTorrentRequest
import com.irq.torrent.core.model.EngineBackendId
import com.irq.torrent.core.model.EngineBackendPreference
import com.irq.torrent.core.model.EngineEvent
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.MagnetMetadataPreview
import com.irq.torrent.core.model.PeerInfoModel
import com.irq.torrent.core.model.SessionHealthSnapshot
import com.irq.torrent.core.model.TorrentFileItem
import com.irq.torrent.core.model.TorrentFlagsSnapshot
import com.irq.torrent.core.model.TorrentSessionConfig
import com.irq.torrent.core.model.TorrentSpecVersion
import com.irq.torrent.core.model.TorrentStatsSnapshot
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.model.VerificationResult
import com.irq.torrent.core.rust.RustJniBridge
import com.irq.torrent.core.util.TorrentVersionDetector
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge

/**
 * Dual-engine coordinator routing torrents exclusively to EITHER [rustEngine] OR [legacyEngine].
 * Guarantees per-infoHash single ownership so both engines NEVER write to the same output files
 * simultaneously, and handles automatic fallback when `libirq_engine.so` is absent or for v2/hybrid torrents.
 */
class EngineRouterTorrentEngine(
    private val rustEngine: TorrentEngine,
    private val legacyEngine: TorrentEngine,
    private val isRustNativeAvailable: () -> Boolean = { RustJniBridge.isAvailable() },
) : TorrentEngine {

  private val ownerByHash = ConcurrentHashMap<String, TorrentEngine>()
  @Volatile private var currentConfig = TorrentSessionConfig()

  override val backendId: EngineBackendId
    get() = selectPreferredSessionBackend()

  override val events: Flow<EngineEvent> = merge(rustEngine.events, legacyEngine.events)

  private val _sessionHealth =
      MutableStateFlow(
          SessionHealthSnapshot(
              isRunning = false,
              activeBackend = EngineBackendId.LEGACY_LIBTORRENT4J,
              rustNativeLoaded = isRustNativeAvailable(),
          )
      )
  override val sessionHealth: StateFlow<SessionHealthSnapshot> = _sessionHealth.asStateFlow()

  override val isRunning: Boolean
    get() = legacyEngine.isRunning || rustEngine.isRunning

  fun selectPreferredSessionBackend(): EngineBackendId {
    val rustReady = isRustNativeAvailable()
    return when (currentConfig.engineBackendPreference) {
      EngineBackendPreference.LEGACY_LIBTORRENT4J -> EngineBackendId.LEGACY_LIBTORRENT4J
      EngineBackendPreference.RUST_LIBRQBIT ->
          if (rustReady) EngineBackendId.RUST_LIBRQBIT else EngineBackendId.LEGACY_LIBTORRENT4J
      EngineBackendPreference.AUTO_PREFER_RUST ->
          if (rustReady) EngineBackendId.RUST_LIBRQBIT else EngineBackendId.LEGACY_LIBTORRENT4J
    }
  }

  fun selectEngineForFormat(specVersion: TorrentSpecVersion): TorrentEngine {
    val rustReady = isRustNativeAvailable()
    val wantRust =
        when (currentConfig.engineBackendPreference) {
          EngineBackendPreference.LEGACY_LIBTORRENT4J -> false
          EngineBackendPreference.RUST_LIBRQBIT,
          EngineBackendPreference.AUTO_PREFER_RUST -> rustReady
        }
    // Pure BitTorrent v2 requires libtorrent4j fallback when Rust engine supports v1 primarily.
    return if (wantRust && specVersion != TorrentSpecVersion.V2) {
      rustEngine
    } else {
      legacyEngine
    }
  }

  fun getAssignedBackend(infoHash: String): EngineBackendId? =
      ownerByHash[infoHash.lowercase(Locale.ROOT)]?.backendId

  override suspend fun start(config: TorrentSessionConfig) {
    currentConfig = config
    legacyEngine.start(config)
    if (isRustNativeAvailable() &&
        config.engineBackendPreference != EngineBackendPreference.LEGACY_LIBTORRENT4J) {
      rustEngine.start(config)
    }
    refreshCombinedHealth()
  }

  override suspend fun stop() {
    if (rustEngine.isRunning) rustEngine.stop()
    if (legacyEngine.isRunning) legacyEngine.stop()
    ownerByHash.clear()
    refreshCombinedHealth()
  }

  override suspend fun updateConfig(config: TorrentSessionConfig) {
    currentConfig = config
    if (legacyEngine.isRunning) legacyEngine.updateConfig(config)
    if (isRustNativeAvailable() &&
        config.engineBackendPreference != EngineBackendPreference.LEGACY_LIBTORRENT4J) {
      if (!rustEngine.isRunning) rustEngine.start(config) else rustEngine.updateConfig(config)
    }
    refreshCombinedHealth()
  }

  override suspend fun parseTorrentFile(torrentBytes: ByteArray): Result<MagnetMetadataPreview> {
    val version = TorrentVersionDetector.detectFromTorrentBytes(torrentBytes)
    val chosen = selectEngineForFormat(version)
    val result = chosen.parseTorrentFile(torrentBytes)
    return if (result.isFailure && chosen !== legacyEngine) {
      legacyEngine.parseTorrentFile(torrentBytes).map { it.copy(specVersion = version) }
    } else {
      result.map { it.copy(specVersion = if (it.specVersion == TorrentSpecVersion.UNKNOWN) version else it.specVersion) }
    }
  }

  override suspend fun fetchMetadata(
      magnetUri: String,
      tempDir: File,
      timeoutSec: Int,
  ): Result<MagnetMetadataPreview> {
    val version = TorrentVersionDetector.detectFromMagnet(magnetUri)
    val chosen = selectEngineForFormat(version)
    val result = chosen.fetchMetadata(magnetUri, tempDir, timeoutSec)
    return if (result.isFailure && chosen !== legacyEngine) {
      legacyEngine.fetchMetadata(magnetUri, tempDir, timeoutSec).map { it.copy(specVersion = version) }
    } else {
      result.map { it.copy(specVersion = if (it.specVersion == TorrentSpecVersion.UNKNOWN) version else it.specVersion) }
    }
  }

  override suspend fun addTorrent(request: AddTorrentRequest): Result<String> {
    val key = request.infoHash.lowercase(Locale.ROOT)
    val existingOwner = ownerByHash[key]
    if (existingOwner != null) {
      return existingOwner.addTorrent(request)
    }

    val detectedVersion =
        when {
          request.specVersion != TorrentSpecVersion.UNKNOWN -> request.specVersion
          request.torrentBytes != null -> TorrentVersionDetector.detectFromTorrentBytes(request.torrentBytes)
          !request.magnetUri.isNullOrBlank() -> TorrentVersionDetector.detectFromMagnet(request.magnetUri)
          else -> TorrentSpecVersion.V1
        }
    val chosen = selectEngineForFormat(detectedVersion)
    ownerByHash[key] = chosen
    val res = chosen.addTorrent(request.copy(specVersion = detectedVersion))
    if (res.isFailure && chosen !== legacyEngine) {
      // Exclusive fallback: detach from rustEngine before assigning legacyEngine
      runCatching { rustEngine.removeTorrent(key, deleteFiles = false) }
      ownerByHash[key] = legacyEngine
      return legacyEngine.addTorrent(request.copy(specVersion = detectedVersion))
    }
    return res
  }

  override suspend fun restartTorrent(request: AddTorrentRequest, reason: String): Result<String> {
    val key = request.infoHash.lowercase(Locale.ROOT)
    val owner = ownerByHash[key] ?: legacyEngine
    return owner.restartTorrent(request, reason)
  }

  override suspend fun softRecoverTorrent(infoHash: String, forceTracker: Boolean): Boolean =
      resolveOwner(infoHash).softRecoverTorrent(infoHash, forceTracker)

  override fun isHandleHealthy(infoHash: String): Boolean =
      resolveOwner(infoHash).isHandleHealthy(infoHash)

  override suspend fun pauseTorrent(infoHash: String) {
    resolveOwner(infoHash).pauseTorrent(infoHash)
  }

  override suspend fun resumeTorrent(infoHash: String) {
    resolveOwner(infoHash).resumeTorrent(infoHash)
  }

  override suspend fun removeTorrent(infoHash: String, deleteFiles: Boolean) {
    val key = infoHash.lowercase(Locale.ROOT)
    val owner = ownerByHash.remove(key) ?: legacyEngine
    owner.removeTorrent(key, deleteFiles)
  }

  override suspend fun forceRecheck(infoHash: String) {
    resolveOwner(infoHash).forceRecheck(infoHash)
  }

  override suspend fun forceReannounce(infoHash: String) {
    resolveOwner(infoHash).forceReannounce(infoHash)
  }

  override suspend fun addTracker(infoHash: String, trackerUrl: String) {
    resolveOwner(infoHash).addTracker(infoHash, trackerUrl)
  }

  override suspend fun connectPeer(infoHash: String, host: String, port: Int) {
    resolveOwner(infoHash).connectPeer(infoHash, host, port)
  }

  override suspend fun onNetworkAvailabilityChanged(isAvailable: Boolean, interfaceChanged: Boolean) {
    if (legacyEngine.isRunning) {
      legacyEngine.onNetworkAvailabilityChanged(isAvailable, interfaceChanged)
    }
    if (rustEngine.isRunning) {
      rustEngine.onNetworkAvailabilityChanged(isAvailable, interfaceChanged)
    }
  }

  override suspend fun setFilePriorities(infoHash: String, priorities: List<FilePriority>) {
    resolveOwner(infoHash).setFilePriorities(infoHash, priorities)
  }

  override suspend fun setTorrentSpeedLimits(
      infoHash: String,
      downloadLimitKb: Int,
      uploadLimitKb: Int,
  ) {
    resolveOwner(infoHash).setTorrentSpeedLimits(infoHash, downloadLimitKb, uploadLimitKb)
  }

  override suspend fun setSequentialDownload(infoHash: String, enabled: Boolean) {
    resolveOwner(infoHash).setSequentialDownload(infoHash, enabled)
  }

  override suspend fun requestSaveResumeData(infoHash: String) {
    resolveOwner(infoHash).requestSaveResumeData(infoHash)
  }

  override fun getTorrentSnapshot(infoHash: String): TorrentStatsSnapshot? {
    val owner = ownerByHash[infoHash.lowercase(Locale.ROOT)]
    return owner?.getTorrentSnapshot(infoHash)
        ?: rustEngine.getTorrentSnapshot(infoHash)
        ?: legacyEngine.getTorrentSnapshot(infoHash)
  }

  override fun getAllTorrentSnapshots(): List<TorrentStatsSnapshot> {
    refreshCombinedHealth()
    val rustList = if (rustEngine.isRunning) rustEngine.getAllTorrentSnapshots() else emptyList()
    val legacyList = if (legacyEngine.isRunning) legacyEngine.getAllTorrentSnapshots() else emptyList()
    val combined = LinkedHashMap<String, TorrentStatsSnapshot>()
    rustList.forEach { combined[it.infoHash.lowercase(Locale.ROOT)] = it }
    legacyList.forEach { combined.putIfAbsent(it.infoHash.lowercase(Locale.ROOT), it) }
    return combined.values.toList()
  }

  override fun getTrackers(infoHash: String): List<TrackerInfo> =
      resolveOwner(infoHash).getTrackers(infoHash)

  override fun getPeers(infoHash: String): List<PeerInfoModel> =
      resolveOwner(infoHash).getPeers(infoHash)

  override fun getFlags(infoHash: String): TorrentFlagsSnapshot =
      resolveOwner(infoHash).getFlags(infoHash)

  override fun getListenPort(): Int {
    val p =
        if (selectPreferredSessionBackend() == EngineBackendId.RUST_LIBRQBIT && rustEngine.isRunning) {
          rustEngine.getListenPort()
        } else 0
    return if (p > 0) p else legacyEngine.getListenPort()
  }

  override fun getEngineVersion(): String {
    return if (selectPreferredSessionBackend() == EngineBackendId.RUST_LIBRQBIT && rustEngine.isRunning) {
      rustEngine.getEngineVersion()
    } else {
      legacyEngine.getEngineVersion()
    }
  }

  override suspend fun verifyCompletedFilesOnDisk(
      infoHash: String,
      saveDir: File,
      files: List<TorrentFileItem>,
  ): VerificationResult = resolveOwner(infoHash).verifyCompletedFilesOnDisk(infoHash, saveDir, files)

  private fun resolveOwner(infoHash: String): TorrentEngine =
      ownerByHash[infoHash.lowercase(Locale.ROOT)] ?: legacyEngine

  private fun refreshCombinedHealth() {
    val activeBackend = selectPreferredSessionBackend()
    val primary =
        if (activeBackend == EngineBackendId.RUST_LIBRQBIT && rustEngine.isRunning) {
          rustEngine.sessionHealth.value
        } else {
          legacyEngine.sessionHealth.value
        }
    val rustHealth = rustEngine.sessionHealth.value
    val legacyHealth = legacyEngine.sessionHealth.value
    _sessionHealth.value =
        primary.copy(
            isRunning = legacyEngine.isRunning || rustEngine.isRunning,
            totalDownloadRateBytesPerSec =
                rustHealth.totalDownloadRateBytesPerSec + legacyHealth.totalDownloadRateBytesPerSec,
            totalUploadRateBytesPerSec =
                rustHealth.totalUploadRateBytesPerSec + legacyHealth.totalUploadRateBytesPerSec,
            activeBackend = activeBackend,
            engineVersion = primary.engineVersion.ifBlank { getEngineVersion() },
            rustNativeLoaded = isRustNativeAvailable(),
        )
  }
}
