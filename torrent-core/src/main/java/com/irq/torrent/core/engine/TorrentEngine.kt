package com.irq.torrent.core.engine

import com.irq.torrent.core.model.AddTorrentRequest
import com.irq.torrent.core.model.EngineBackendId
import com.irq.torrent.core.model.EngineEvent
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.MagnetMetadataPreview
import com.irq.torrent.core.model.PeerInfoModel
import com.irq.torrent.core.model.SessionHealthSnapshot
import com.irq.torrent.core.model.TorrentFileItem
import com.irq.torrent.core.model.TorrentFlagsSnapshot
import com.irq.torrent.core.model.TorrentSessionConfig
import com.irq.torrent.core.model.TorrentStatsSnapshot
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.model.VerificationResult
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Decoupled BitTorrent engine contract.
 * UI, storage, and service layers interact exclusively with this abstraction,
 * allowing seamless routing between Rust librqbit native engine and legacy libtorrent4j.
 */
interface TorrentEngine {
  val backendId: EngineBackendId
  val events: Flow<EngineEvent>
  val sessionHealth: StateFlow<SessionHealthSnapshot>
  val isRunning: Boolean

  suspend fun start(config: TorrentSessionConfig)
  suspend fun stop()
  suspend fun updateConfig(config: TorrentSessionConfig)

  suspend fun parseTorrentFile(torrentBytes: ByteArray): Result<MagnetMetadataPreview>
  suspend fun fetchMetadata(magnetUri: String, tempDir: File, timeoutSec: Int = 45): Result<MagnetMetadataPreview>

  suspend fun addTorrent(request: AddTorrentRequest): Result<String>
  suspend fun restartTorrent(
      request: AddTorrentRequest,
      reason: String = "Manual or handle-defect restart",
  ): Result<String>
  suspend fun softRecoverTorrent(infoHash: String, forceTracker: Boolean = false): Boolean = false
  fun isHandleHealthy(infoHash: String): Boolean = true
  suspend fun pauseTorrent(infoHash: String)
  suspend fun resumeTorrent(infoHash: String)
  suspend fun removeTorrent(infoHash: String, deleteFiles: Boolean)
  suspend fun forceRecheck(infoHash: String)
  suspend fun forceReannounce(infoHash: String)
  suspend fun addTracker(infoHash: String, trackerUrl: String)
  suspend fun connectPeer(infoHash: String, host: String, port: Int)
  suspend fun onNetworkAvailabilityChanged(isAvailable: Boolean, interfaceChanged: Boolean)

  suspend fun setFilePriorities(infoHash: String, priorities: List<FilePriority>)
  suspend fun setTorrentSpeedLimits(infoHash: String, downloadLimitKb: Int, uploadLimitKb: Int)
  suspend fun setSequentialDownload(infoHash: String, enabled: Boolean)
  suspend fun requestSaveResumeData(infoHash: String)

  fun getTorrentSnapshot(infoHash: String): TorrentStatsSnapshot?
  fun getAllTorrentSnapshots(): List<TorrentStatsSnapshot>
  fun getTrackers(infoHash: String): List<TrackerInfo>
  fun getPeers(infoHash: String): List<PeerInfoModel>
  fun getFlags(infoHash: String): TorrentFlagsSnapshot
  fun getListenPort(): Int
  fun getEngineVersion(): String = backendId.name

  suspend fun verifyCompletedFilesOnDisk(
      infoHash: String,
      saveDir: File,
      files: List<TorrentFileItem>,
  ): VerificationResult
}
