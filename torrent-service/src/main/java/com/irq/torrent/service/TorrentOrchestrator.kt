package com.irq.torrent.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.irq.torrent.core.config.TorrentHostConfig
import com.irq.torrent.core.engine.EngineRouterTorrentEngine
import com.irq.torrent.core.engine.TorrentEngine
import com.irq.torrent.core.model.AddTorrentRequest
import com.irq.torrent.core.model.EngineBackendId
import com.irq.torrent.core.model.EngineEvent
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.MagnetMetadataPreview
import com.irq.torrent.core.model.PeerInfoModel
import com.irq.torrent.core.model.SessionHealthSnapshot
import com.irq.torrent.core.model.SourceAvailabilityStatus
import com.irq.torrent.core.model.StallReason
import com.irq.torrent.core.model.TaskPriority
import com.irq.torrent.core.model.TorrentFileItem
import com.irq.torrent.core.model.TorrentFlagsSnapshot
import com.irq.torrent.core.model.TorrentStatsSnapshot
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TorrentTask
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.tracker.TrackerIntelligenceEngine
import com.irq.torrent.core.tracker.TrackerPrivacySanitizer
import com.irq.torrent.core.util.MagnetUriParser
import com.irq.torrent.core.util.PathSanitizer
import com.irq.torrent.core.util.TorrentVersionDetector
import com.irq.torrent.diagnostics.DiagnosticCategory
import com.irq.torrent.diagnostics.DiagnosticLogLevel
import com.irq.torrent.diagnostics.DiagnosticsRepository
import com.irq.torrent.storage.db.TorrentEntity
import com.irq.torrent.storage.files.TorrentFileStorageManager
import com.irq.torrent.storage.repository.TorrentRepository
import com.irq.torrent.storage.settings.TorrentAppSettings
import com.irq.torrent.storage.settings.TorrentSettingsRepository
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

class DuplicateTorrentException(val infoHash: String, message: String) :
    IllegalStateException(message)

class InsufficientStorageException(message: String) : IllegalStateException(message)

class TorrentOrchestrator(
    private val context: Context,
    private val engine: TorrentEngine,
    private val repository: TorrentRepository,
    private val settingsRepository: TorrentSettingsRepository,
    private val fileStorageManager: TorrentFileStorageManager,
    val diagnosticsRepository: DiagnosticsRepository,
    private val hostConfig: TorrentHostConfig = TorrentHostConfig(),
) {

  companion object {
    /** Exponential backoff schedule: 10s -> 20s -> 40s -> 80s -> 160s (capped). */
    fun computeBackoffDelayMs(attempt: Int): Long {
      val clamped = attempt.coerceIn(0, 4)
      return (10_000L shl clamped).coerceAtMost(160_000L)
    }

    /** Exponential backoff with bounded +/-15% jitter to prevent retry stampedes. */
    fun computeJitteredBackoffDelayMs(attempt: Int, randomUnit: Double = Math.random()): Long {
      val base = computeBackoffDelayMs(attempt).toDouble()
      val jitterFactor = 0.85 + (randomUnit.coerceIn(0.0, 1.0) * 0.30)
      return (base * jitterFactor).toLong().coerceAtLeast(5_000L)
    }
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val initMutex = Mutex()
  private val taskOpMutexes = ConcurrentHashMap<String, Mutex>()
  @Volatile private var initialized = false
  private var tickerJob: Job? = null
  private var resumeCheckpointJob: Job? = null

  private suspend fun <T> withTaskOpLock(infoHash: String, block: suspend () -> T): T {
    val key = infoHash.lowercase(Locale.ROOT).ifBlank { "__global__" }
    val mutex = taskOpMutexes.getOrPut(key) { Mutex() }
    return mutex.withLock { block() }
  }

  private val httpClient: OkHttpClient =
      OkHttpClient.Builder()
          .connectTimeout(20, TimeUnit.SECONDS)
          .readTimeout(30, TimeUnit.SECONDS)
          .followRedirects(true)
          .followSslRedirects(true)
          .build()

  private val liveSnapshots = MutableStateFlow<Map<String, TorrentStatsSnapshot>>(emptyMap())
  private val verifyingHashes = ConcurrentHashMap.newKeySet<String>()
  private val backoffAttemptByHash = ConcurrentHashMap<String, Int>()
  private val totalRecoveryAttemptsByHash = ConcurrentHashMap<String, Int>()
  private val nextBackoffAtMs = ConcurrentHashMap<String, Long>()
  private val lastPersistedFingerprintByHash = ConcurrentHashMap<String, String>()
  private val lastPersistedAtMsByHash = ConcurrentHashMap<String, Long>()

  private val networkMonitor =
      NetworkConnectivityMonitor(
          context = context,
          onNetworkChanged = { info, transportChanged ->
            diagnosticsRepository.updateNetworkInfo(info)
            scope.launch {
              engine.onNetworkAvailabilityChanged(info.isConnected, transportChanged)
              if (!info.isConnected) {
                // Persist resume checkpoints safely on network drop without destroying partial files
                engine.getAllTorrentSnapshots().forEach { snap ->
                  if (snap.status.isActiveTransfer) {
                    engine.requestSaveResumeData(snap.infoHash)
                  }
                }
              }
            }
          },
          onNetworkRestored = {
            scope.launch {
              backoffAttemptByHash.clear()
              nextBackoffAtMs.clear()
              engine.onNetworkAvailabilityChanged(isAvailable = true, interfaceChanged = true)
              engine.getAllTorrentSnapshots().forEach { snap ->
                val isManuallyPaused = snap.status == TorrentStatus.PAUSED || snap.flags.paused
                val suppressTrackers = TrackerIntelligenceEngine.shouldSuppressTrackerReannounce(snap.trackers)
                if (!isManuallyPaused &&
                    (!suppressTrackers || (snap.isPrivateTorrent != true && snap.effectiveDhtEnabled == true)) &&
                    (snap.status.isActiveTransfer ||
                        snap.status == TorrentStatus.WAITING_FOR_NETWORK ||
                        snap.status == TorrentStatus.WAITING_FOR_PEERS ||
                        snap.status == TorrentStatus.BOOTSTRAPPING_DHT)) {
                  val total = (totalRecoveryAttemptsByHash[snap.infoHash] ?: 0) + 1
                  totalRecoveryAttemptsByHash[snap.infoHash] = total
                  engine.softRecoverTorrent(snap.infoHash, forceTracker = !suppressTrackers)
                  diagnosticsRepository.updateRecoveryCounts(snap.infoHash, 0, total)
                  diagnosticsRepository.recordRecoveryLevel(
                      snap.infoHash,
                      3,
                      "Network restored; sockets reopened & sources reannounced without handle recreation (forceTracker=${!suppressTrackers})",
                  )
                }
              }
            }
          },
      )

  val sessionHealth: StateFlow<SessionHealthSnapshot> = engine.sessionHealth

  val settings: StateFlow<TorrentAppSettings> =
      settingsRepository.settings.stateIn(
          scope = scope,
          started = SharingStarted.Eagerly,
          initialValue = TorrentAppSettings(),
      )

  val tasks: StateFlow<List<TorrentTask>> =
      combine(repository.tasks, liveSnapshots) { storedTasks, snapshots ->
            val networkConnected = networkMonitor.networkInfo.value.isConnected
            storedTasks.map { stored ->
              val live = snapshots[stored.infoHash]
              if (live == null) {
                val effectiveSourceStatus =
                    when {
                      stored.verifiedOnDisk || stored.status == TorrentStatus.COMPLETED || stored.status == TorrentStatus.SEEDING ->
                          SourceAvailabilityStatus.COMPLETED
                      !networkConnected || stored.status == TorrentStatus.WAITING_FOR_NETWORK ->
                          SourceAvailabilityStatus.NETWORK_UNAVAILABLE
                      stored.metadataReceived && (stored.status == TorrentStatus.PAUSED || stored.status == TorrentStatus.QUEUED) && stored.downloadedBytes == 0L ->
                          SourceAvailabilityStatus.METADATA_READY_AWAITING_START
                      else -> stored.sourceAvailabilityStatus
                    }
                stored.copy(
                    reconnectAttempts = backoffAttemptByHash[stored.infoHash] ?: 0,
                    sourceAvailabilityStatus = effectiveSourceStatus,
                )
              } else {
                val mergedStatus =
                    when {
                      verifyingHashes.contains(stored.infoHash) -> TorrentStatus.CHECKING_FILES
                      stored.verifiedOnDisk &&
                          (live.status == TorrentStatus.COMPLETED ||
                              (stored.status == TorrentStatus.COMPLETED &&
                                  (live.status == TorrentStatus.PAUSED ||
                                      live.status == TorrentStatus.CHECKING_FILES ||
                                      live.status == TorrentStatus.SEEDING))) ->
                          TorrentStatus.COMPLETED
                      stored.verifiedOnDisk &&
                          stored.stopSeedingOnComplete &&
                          stored.status != TorrentStatus.SEEDING &&
                          live.status == TorrentStatus.SEEDING ->
                          TorrentStatus.COMPLETED
                      stored.status == TorrentStatus.DISK_ERROR && !stored.errorMessage.isNullOrBlank() ->
                          TorrentStatus.DISK_ERROR
                      stored.status == TorrentStatus.FAILED && !stored.errorMessage.isNullOrBlank() ->
                          TorrentStatus.FAILED
                      !networkConnected && live.status.isActiveTransfer && live.status != TorrentStatus.SEEDING ->
                          TorrentStatus.WAITING_FOR_NETWORK
                      else -> live.status
                    }
                val resolvedSourceAvailability =
                    when {
                      !networkConnected && mergedStatus == TorrentStatus.WAITING_FOR_NETWORK ->
                          SourceAvailabilityStatus.NETWORK_UNAVAILABLE
                      mergedStatus == TorrentStatus.COMPLETED || mergedStatus == TorrentStatus.SEEDING ->
                          SourceAvailabilityStatus.COMPLETED
                      live.stallReason == StallReason.TRACKER_ACCESS_DENIED ||
                          live.sourceAvailabilityStatus == SourceAvailabilityStatus.TRACKER_ACCESS_DENIED ->
                          SourceAvailabilityStatus.TRACKER_ACCESS_DENIED
                      else -> live.sourceAvailabilityStatus
                    }
                val resolvedStallReason =
                    when {
                      mergedStatus == TorrentStatus.WAITING_FOR_NETWORK -> StallReason.NO_NETWORK
                      resolvedSourceAvailability == SourceAvailabilityStatus.TRACKER_ACCESS_DENIED ->
                          StallReason.TRACKER_ACCESS_DENIED
                      else -> live.stallReason
                    }
                stored.copy(
                    name = live.name.ifBlank { stored.name },
                    totalSize = if (live.totalSize > 0L) live.totalSize else stored.totalSize,
                    downloadedBytes = live.downloadedBytes.coerceAtLeast(stored.downloadedBytes),
                    uploadedBytes = live.uploadedBytes.coerceAtLeast(stored.uploadedBytes),
                    progress =
                        if (stored.verifiedOnDisk) 1f
                        else live.progress.coerceAtLeast(stored.progress),
                    downloadSpeedBytesPerSec = live.downloadSpeedBytesPerSec,
                    uploadSpeedBytesPerSec = live.uploadSpeedBytesPerSec,
                    etaSeconds = live.etaSeconds,
                    seeds = live.seeds,
                    peers = live.peers,
                    totalSeeds = live.totalSeeds,
                    totalPeers = live.totalPeers,
                    status = mergedStatus,
                    stallReason = resolvedStallReason,
                    files = live.files.ifEmpty { stored.files },
                    completedPieces = live.completedPieces,
                    totalPieces = live.totalPieces,
                    pieceLength = live.pieceLength,
                    wastedBytes = live.wastedBytes,
                    hashFailedBytes = live.hashFailedBytes,
                    errorMessage = (live.errorMessage ?: stored.errorMessage)?.let { TrackerPrivacySanitizer.sanitizeText(it) },
                    engineBackend = live.engineBackend,
                    reconnectAttempts =
                        maxOf(
                            live.reconnectAttempts,
                            backoffAttemptByHash[stored.infoHash] ?: 0,
                        ),
                    metadataReceived =
                        live.metadataReceived ||
                            stored.metadataReceived ||
                            live.files.isNotEmpty() ||
                            live.totalPieces > 0 ||
                            stored.verifiedOnDisk,
                    isPrivateTorrent = live.isPrivateTorrent ?: stored.isPrivateTorrent,
                    authorizedTrackerRequired =
                        live.authorizedTrackerRequired ?: live.isPrivateTorrent ?: stored.authorizedTrackerRequired,
                    sourceAvailabilityStatus = resolvedSourceAvailability,
                    trackerErrorClassification = live.trackerErrorClassification,
                )
              }
            }
          }
          .stateIn(scope = scope, started = SharingStarted.Eagerly, initialValue = emptyList())

  suspend fun ensureInitialized() {
    initMutex.withLock {
      if (initialized) return
      initialized = true

      networkMonitor.start()
      val currentSettings = settingsRepository.getCurrentSettings()
      engine.start(currentSettings.sessionConfig)

      scope.launch { engine.events.collect { event -> handleEngineEvent(event) } }

      scope.launch {
        settingsRepository.settings
            .map { it.sessionConfig }
            .distinctUntilChanged()
            .drop(1)
            .collect { sessionConfig ->
              engine.updateConfig(sessionConfig)
            }
      }

      restorePersistedTorrents()
      startTelemetryLoop()
    }
  }

  private suspend fun restorePersistedTorrents() {
    val entities = repository.getAllEntities()
    for (entity in entities) {
      val status = TorrentStatus.fromPersisted(entity.status)
      val shouldAutoAdd =
          status != TorrentStatus.COMPLETED ||
              (!entity.stopSeedingOnComplete && entity.verifiedOnDisk)
      if (!shouldAutoAdd) continue

      val savedFiles =
          runCatching { Json.decodeFromString<List<TorrentFileItem>>(entity.filesJson) }
              .getOrDefault(emptyList())
      val startPaused = status == TorrentStatus.PAUSED || status.isErrorState
      val rawTorrentBytes = entity.torrentFileBytes
      val rawMagnet = entity.magnetUri
      val specVer =
          when {
            rawTorrentBytes != null -> TorrentVersionDetector.detectFromTorrentBytes(rawTorrentBytes)
            !rawMagnet.isNullOrBlank() -> TorrentVersionDetector.detectFromMagnet(rawMagnet)
            else -> com.irq.torrent.core.model.TorrentSpecVersion.V1
          }
      val req =
          AddTorrentRequest(
              infoHash = entity.infoHash,
              name = entity.name,
              magnetUri = entity.magnetUri,
              torrentBytes = entity.torrentFileBytes,
              resumeDataBytes = entity.resumeDataBlob,
              saveDirectoryPath = entity.workingSavePath,
              filePriorities = savedFiles.map { it.priority },
              isSequential = entity.isSequential,
              startPaused = startPaused,
              stopSeedingOnComplete = entity.stopSeedingOnComplete,
              specVersion = specVer,
          )
      val result = engine.addTorrent(req)
      if (result.isSuccess) {
        val assigned = (engine as? EngineRouterTorrentEngine)?.getAssignedBackend(entity.infoHash)
            ?: engine.backendId
        repository.updateAssignedBackend(entity.infoHash, assigned)
        diagnosticsRepository.appendLog(
            infoHash = entity.infoHash,
            level = DiagnosticLogLevel.INFO,
            category = DiagnosticCategory.SESSION,
            message =
                "Restored task via ${assigned.name} (${if (entity.resumeDataBlob != null) "with Fast Resume" else "without Fast Resume"})",
        )
      } else {
        diagnosticsRepository.appendLog(
            infoHash = entity.infoHash,
            level = DiagnosticLogLevel.ERROR,
            category = DiagnosticCategory.SESSION,
            message = "Restore failed: ${result.exceptionOrNull()?.message}",
        )
      }
    }
  }

  private fun startTelemetryLoop() {
    tickerJob?.cancel()
    tickerJob =
        scope.launch {
          while (isActive) {
            val snapshots = engine.getAllTorrentSnapshots()
            val map = snapshots.associateBy { it.infoHash }
            liveSnapshots.value = map
            val health = engine.sessionHealth.value
            val isOnline = networkMonitor.networkInfo.value.isConnected
            val now = System.currentTimeMillis()

            for (snap in snapshots) {
              var currentRecoveryTier = snap.recoveryLevel
              val isManuallyPaused = snap.status == TorrentStatus.PAUSED || snap.flags.paused
              // Reset consecutive backoff cleanly when payload bytes move OR manually paused OR completed/seeding,
              // while strictly keeping totalRecoveryAttempts cumulative across task lifetime.
              if (isManuallyPaused ||
                  snap.downloadSpeedBytesPerSec > 0L ||
                  snap.status == TorrentStatus.COMPLETED ||
                  snap.status == TorrentStatus.SEEDING) {
                backoffAttemptByHash.remove(snap.infoHash)
                nextBackoffAtMs.remove(snap.infoHash)
              } else if (
                  isOnline &&
                  (snap.status == TorrentStatus.BOOTSTRAPPING_DHT ||
                      snap.status == TorrentStatus.FETCHING_METADATA ||
                      snap.status == TorrentStatus.FINDING_PEERS ||
                      snap.status == TorrentStatus.WAITING_FOR_PEERS ||
                      snap.status == TorrentStatus.STALLED)
              ) {
                val suppressTrackers =
                    TrackerIntelligenceEngine.shouldSuppressTrackerReannounce(snap.trackers) ||
                        snap.sourceAvailabilityStatus == SourceAvailabilityStatus.TRACKER_ACCESS_DENIED
                val canUseDhtFallback = snap.isPrivateTorrent != true && snap.effectiveDhtEnabled == true

                // Tier 4: Check genuine handle health ONLY when handle/session defect is proven.
                // Never recreate a healthy handle merely because peers == 0 or tracker denied access.
                if (!engine.isHandleHealthy(snap.infoHash)) {
                  currentRecoveryTier = 4
                  val nextAt = nextBackoffAtMs[snap.infoHash] ?: 0L
                  if (now >= nextAt) {
                    val attempt = (backoffAttemptByHash[snap.infoHash] ?: 0) + 1
                    val total = (totalRecoveryAttemptsByHash[snap.infoHash] ?: 0) + 1
                    backoffAttemptByHash[snap.infoHash] = attempt
                    totalRecoveryAttemptsByHash[snap.infoHash] = total
                    val delayMs = computeJitteredBackoffDelayMs(attempt)
                    nextBackoffAtMs[snap.infoHash] = now + delayMs
                    val entity = repository.getEntity(snap.infoHash)
                    if (entity != null) {
                      val savedFiles =
                          runCatching { Json.decodeFromString<List<TorrentFileItem>>(entity.filesJson) }
                              .getOrDefault(emptyList())
                      engine.restartTorrent(
                          AddTorrentRequest(
                              infoHash = entity.infoHash,
                              name = entity.name,
                              magnetUri = entity.magnetUri,
                              torrentBytes = entity.torrentFileBytes,
                              resumeDataBytes = null,
                              saveDirectoryPath = entity.workingSavePath,
                              filePriorities = savedFiles.map { it.priority },
                              isSequential = entity.isSequential,
                              startPaused = false,
                              stopSeedingOnComplete = entity.stopSeedingOnComplete,
                          ),
                          reason = "Tier-4 unhealthy handle recovery",
                      )
                      diagnosticsRepository.recordRecoveryLevel(
                          snap.infoHash,
                          4,
                          "Tier-4 handle recreation due to invalid/errored native handle",
                      )
                    }
                  }
                } else if (snap.peers > 0 &&
                    (snap.status == TorrentStatus.FETCHING_METADATA ||
                        snap.status == TorrentStatus.DOWNLOADING)) {
                  // Tier 1: Active peer connections exist; preserve connections and wait gracefully.
                  currentRecoveryTier = 1
                } else if (suppressTrackers && !canUseDhtFallback) {
                  // Auth rejection (HTTP 401/403 or invalid passkey) on private/tracker-only torrent:
                  // Suppress futile repeated requests and preserve existing TorrentHandle.
                  backoffAttemptByHash.remove(snap.infoHash)
                  nextBackoffAtMs.remove(snap.infoHash)
                } else {
                  // Tier 2: Graduated exponential backoff respecting Tracker Min Interval & Next Announce.
                  currentRecoveryTier = 2
                  val nextAt = nextBackoffAtMs[snap.infoHash] ?: 0L
                  val attempt = backoffAttemptByHash[snap.infoHash] ?: 0
                  val minIntervalMs = (snap.trackerMinIntervalSec ?: 0L).coerceAtLeast(0L) * 1000L
                  val nextAnnounceMs =
                      (snap.trackerNextAnnounceSec ?: 0L).coerceAtLeast(0L).coerceAtMost(300L) * 1000L
                  val minWindowMs = maxOf(computeJitteredBackoffDelayMs(attempt), minIntervalMs, nextAnnounceMs)
                  if (nextAt == 0L) {
                    nextBackoffAtMs[snap.infoHash] = now + minWindowMs
                  } else if (now >= nextAt) {
                    val nextAttempt = attempt + 1
                    val total = (totalRecoveryAttemptsByHash[snap.infoHash] ?: 0) + 1
                    backoffAttemptByHash[snap.infoHash] = nextAttempt
                    totalRecoveryAttemptsByHash[snap.infoHash] = total
                    val delayMs = maxOf(computeJitteredBackoffDelayMs(nextAttempt), minIntervalMs, nextAnnounceMs)
                    nextBackoffAtMs[snap.infoHash] = now + delayMs
                    val forceTracker = !suppressTrackers
                    engine.softRecoverTorrent(snap.infoHash, forceTracker = forceTracker)
                    diagnosticsRepository.updateRecoveryCounts(snap.infoHash, nextAttempt, total)
                    diagnosticsRepository.recordRecoveryLevel(
                        snap.infoHash,
                        2,
                        "Smart retry #$nextAttempt (total=$total, forceTracker=$forceTracker, class=${snap.trackerErrorClassification}, minInterval=${minIntervalMs / 1000}s, nextIn=${delayMs / 1000}s)",
                    )
                  }
                }
              }

              val consecutive = backoffAttemptByHash[snap.infoHash] ?: 0
              val totalCumulative = totalRecoveryAttemptsByHash[snap.infoHash] ?: 0
              diagnosticsRepository.updateRecoveryCounts(snap.infoHash, consecutive, totalCumulative)
              diagnosticsRepository.updateFromStats(
                  snap.copy(
                      reconnectAttempts = consecutive,
                      recoveryLevel = maxOf(snap.recoveryLevel, currentRecoveryTier),
                  ),
                  health,
              )

              val fp =
                  "${snap.status.name}|${snap.name}|${snap.totalSize}|${snap.completedPieces}|${snap.totalPieces}|${snap.files.size}|${snap.metadataReceived}|${snap.errorMessage}|${snap.engineBackend.name}"
              val prevFp = lastPersistedFingerprintByHash[snap.infoHash]
              val lastSavedAt = lastPersistedAtMsByHash[snap.infoHash] ?: 0L
              val isActivelyTransferring =
                  snap.downloadSpeedBytesPerSec > 0L || snap.uploadSpeedBytesPerSec > 0L
              if (prevFp == null || prevFp != fp || (isActivelyTransferring && now - lastSavedAt >= 10_000L)) {
                repository.updateFromSnapshot(snap)
                lastPersistedFingerprintByHash[snap.infoHash] = fp
                lastPersistedAtMsByHash[snap.infoHash] = now
              }

              if ((snap.status == TorrentStatus.COMPLETED || snap.status == TorrentStatus.SEEDING) &&
                  snap.progress >= 1f &&
                  !verifyingHashes.contains(snap.infoHash)) {
                val storedEntity = repository.getEntity(snap.infoHash)
                if (storedEntity != null && !storedEntity.verifiedOnDisk && storedEntity.status != TorrentStatus.DISK_ERROR.name) {
                  scope.launch { handleTorrentFinished(snap.infoHash) }
                }
              }
            }
            val pollDelayMs =
                when {
                  !isOnline || snapshots.isEmpty() -> 4_000L
                  snapshots.any {
                    it.downloadSpeedBytesPerSec > 0L ||
                        it.uploadSpeedBytesPerSec > 0L ||
                        it.status == TorrentStatus.CHECKING_FILES ||
                        it.status == TorrentStatus.INITIALIZING
                  } -> 1_000L
                  snapshots.any { it.status.isActiveTransfer && it.status != TorrentStatus.SEEDING } -> 2_500L
                  else -> 4_000L
                }
            delay(pollDelayMs)
          }
        }

    resumeCheckpointJob?.cancel()
    resumeCheckpointJob =
        scope.launch {
          while (isActive) {
            delay(30_000L)
            engine.getAllTorrentSnapshots().forEach { snap ->
              if (snap.status == TorrentStatus.DOWNLOADING || snap.status == TorrentStatus.SEEDING) {
                engine.requestSaveResumeData(snap.infoHash)
              }
            }
          }
        }
  }

  suspend fun parseTorrentFileUri(uri: Uri): Result<MagnetMetadataPreview> {
    ensureInitialized()
    val bytesResult = fileStorageManager.readTorrentBytesFromUri(uri)
    val bytes = bytesResult.getOrElse { return Result.failure(it) }
    return engine.parseTorrentFile(bytes)
  }

  suspend fun downloadAndParseTorrentUrl(url: String): Result<MagnetMetadataPreview> =
      withContext(Dispatchers.IO) {
        ensureInitialized()
        runCatching {
          val request = Request.Builder().url(url.trim()).build()
          val bytes =
              httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                  throw IllegalStateException("HTTP ${resp.code} fetching .torrent URL")
                }
                resp.body?.bytes() ?: throw IllegalStateException("Empty response body")
              }
          engine.parseTorrentFile(bytes).getOrThrow()
        }
      }

  suspend fun fetchMagnetMetadata(magnetUri: String, timeoutSec: Int = 45): Result<MagnetMetadataPreview> {
    ensureInitialized()
    val parsed = MagnetUriParser.parse(magnetUri).getOrElse { return Result.failure(it) }
    diagnosticsRepository.appendLog(
        infoHash = parsed.infoHash,
        level = DiagnosticLogLevel.INFO,
        category = DiagnosticCategory.ENGINE,
        message = "Previewing magnet metadata asynchronously (preview window=${timeoutSec}s, trackers=${parsed.trackers.size})",
    )
    return engine.fetchMetadata(parsed.rawUri, fileStorageManager.getTempMetadataDirectory(), timeoutSec).also { res ->
      if (res.isFailure) {
        diagnosticsRepository.appendLog(
            infoHash = parsed.infoHash,
            level = DiagnosticLogLevel.WARN,
            category = DiagnosticCategory.ENGINE,
            message = "Metadata preview pending: ${res.exceptionOrNull()?.message}",
        )
      } else {
        val meta = res.getOrThrow()
        diagnosticsRepository.appendLog(
            infoHash = meta.infoHash,
            level = DiagnosticLogLevel.INFO,
            category = DiagnosticCategory.ENGINE,
            message = "Metadata preview received (${meta.specVersion}): ${meta.name} (${meta.files.size} files, ${meta.totalSize} bytes)",
        )
      }
    }
  }

  suspend fun startTorrentFromPreview(
      preview: MagnetMetadataPreview,
      filePriorities: List<FilePriority>,
      isSequential: Boolean,
      priority: TaskPriority = TaskPriority.NORMAL,
      sourceUri: String? = null,
      availableBytesOverride: Long? = null,
  ): Result<String> {
    ensureInitialized()
    val normalizedHash =
        preview.infoHash.lowercase(Locale.ROOT).ifBlank {
          preview.magnetUri?.let { MagnetUriParser.parse(it).getOrNull()?.infoHash }.orEmpty()
        }

    // Duplicate infoHash protection + Mutex serialization: reject duplicate instead of wiping active task
    return withTaskOpLock(normalizedHash) {
      val existing = repository.getEntity(normalizedHash)
      if (existing != null) {
        return@withTaskOpLock Result.failure(
            DuplicateTorrentException(
                infoHash = normalizedHash,
                message = "Torrent '${existing.name}' is already in your task list",
            )
        )
      }

      // Security check on all relative file paths before persisting or allocating disk space
      for (file in preview.files) {
        PathSanitizer.sanitizeRelativePath(file.path).getOrElse { err ->
          return@withTaskOpLock Result.failure(err)
        }
      }

      val appSettings = settingsRepository.getCurrentSettings()
      val selectedSize =
          preview.files
              .filterIndexed { idx, _ ->
                filePriorities.getOrElse(idx) { FilePriority.NORMAL } != FilePriority.IGNORE
              }
              .sumOf { it.size }
              .takeIf { it > 0L } ?: preview.totalSize

      // Pre-flight disk space & write permission verification via StatFs
      val preflight =
          fileStorageManager.checkStoragePreflight(
              requiredBytes = selectedSize,
              customTreeUri = appSettings.customSaveTreeUri,
              availableBytesOverride = availableBytesOverride,
          )
      val workDir = fileStorageManager.getWorkingDirectory(normalizedHash)
      val updatedFiles =
          preview.files.mapIndexed { idx, file ->
            file.copy(priority = filePriorities.getOrElse(idx) { FilePriority.NORMAL })
          }

      if (!preflight.ok) {
        val reason = preflight.reason ?: "Insufficient storage space or write error"
        val errorEntity =
            TorrentEntity(
                infoHash = normalizedHash,
                name = preview.name,
                magnetUri = preview.magnetUri,
                sourceUri = sourceUri,
                workingSavePath = workDir.absolutePath,
                totalSize = preview.totalSize,
                status = TorrentStatus.DISK_ERROR.name,
                priority = priority.name,
                isSequential = isSequential,
                stopSeedingOnComplete = appSettings.sessionConfig.stopSeedingOnComplete,
                errorMessage = reason,
                filesJson = TorrentEntity.encodeFiles(updatedFiles),
                torrentFileBytes = preview.torrentBytes,
                specVersion = preview.specVersion.name,
            )
        repository.upsertEntity(errorEntity)
        diagnosticsRepository.recordStorageError(normalizedHash, reason)
        return@withTaskOpLock Result.failure(InsufficientStorageException(reason))
      }

      val initialStatus =
          if (networkMonitor.networkInfo.value.isConnected) TorrentStatus.INITIALIZING
          else TorrentStatus.WAITING_FOR_NETWORK

      val entity =
          TorrentEntity(
              infoHash = normalizedHash,
              name = preview.name,
              magnetUri = preview.magnetUri,
              sourceUri = sourceUri,
              workingSavePath = workDir.absolutePath,
              totalSize = preview.totalSize,
              status = initialStatus.name,
              priority = priority.name,
              isSequential = isSequential,
              stopSeedingOnComplete = appSettings.sessionConfig.stopSeedingOnComplete,
              filesJson = TorrentEntity.encodeFiles(updatedFiles),
              torrentFileBytes = preview.torrentBytes,
              specVersion = preview.specVersion.name,
          )
      repository.upsertEntity(entity)

      diagnosticsRepository.setSpecVersion(normalizedHash, preview.specVersion)
      if (preview.files.isNotEmpty() || preview.totalSize > 0L) {
        diagnosticsRepository.recordMetadataReceived(normalizedHash, 0L)
      } else {
        diagnosticsRepository.markMetadataSearchStarted(normalizedHash)
      }

      val result =
          engine.addTorrent(
              AddTorrentRequest(
                  infoHash = normalizedHash,
                  name = preview.name,
                  magnetUri = preview.magnetUri,
                  torrentBytes = preview.torrentBytes,
                  saveDirectoryPath = workDir.absolutePath,
                  filePriorities = filePriorities,
                  isSequential = isSequential,
                  priority = priority,
                  stopSeedingOnComplete = appSettings.sessionConfig.stopSeedingOnComplete,
                  specVersion = preview.specVersion,
                  isPrivateHint = preview.isPrivate,
              )
          )

      if (result.isSuccess) {
        val assigned =
            (engine as? EngineRouterTorrentEngine)?.getAssignedBackend(normalizedHash)
                ?: engine.backendId
        repository.updateAssignedBackend(normalizedHash, assigned)
        ensureServiceRunning()
      } else {
        repository.updateStatus(normalizedHash, TorrentStatus.FAILED, result.exceptionOrNull()?.message)
      }
      result
    }
  }

  suspend fun quickAddMagnet(
      magnetUri: String,
      availableBytesOverride: Long? = null,
  ): Result<String> {
    ensureInitialized()
    val parsed = MagnetUriParser.parse(magnetUri).getOrElse { return Result.failure(it) }
    val cleanMagnetUri = parsed.rawUri
    val normalizedHash = parsed.infoHash.lowercase(Locale.ROOT)
    return withTaskOpLock(normalizedHash) {

      val existing = repository.getEntity(normalizedHash)
      if (existing != null) {
        return@withTaskOpLock Result.failure(
            DuplicateTorrentException(
                infoHash = normalizedHash,
                message = "Torrent '${existing.name}' is already in your task list",
            )
        )
      }

      val appSettings = settingsRepository.getCurrentSettings()
      val preflight =
          fileStorageManager.checkStoragePreflight(
              requiredBytes = parsed.exactLength ?: 0L,
              customTreeUri = appSettings.customSaveTreeUri,
              availableBytesOverride = availableBytesOverride,
          )
      val workDir = fileStorageManager.getWorkingDirectory(normalizedHash)
      val displayName = parsed.displayName ?: "Magnet ${normalizedHash.take(8)}"
      val specVersion = TorrentVersionDetector.detectFromMagnet(cleanMagnetUri)

      if (!preflight.ok) {
        val reason = preflight.reason ?: "Insufficient storage space"
        repository.upsertEntity(
            TorrentEntity(
                infoHash = normalizedHash,
                name = displayName,
                magnetUri = cleanMagnetUri,
                workingSavePath = workDir.absolutePath,
                totalSize = parsed.exactLength ?: 0L,
                status = TorrentStatus.DISK_ERROR.name,
                errorMessage = reason,
                stopSeedingOnComplete = appSettings.sessionConfig.stopSeedingOnComplete,
                specVersion = specVersion.name,
            )
        )
        diagnosticsRepository.recordStorageError(normalizedHash, reason)
        return@withTaskOpLock Result.failure(InsufficientStorageException(reason))
      }

      val health = engine.sessionHealth.value
      val isOnline = networkMonitor.networkInfo.value.isConnected
      val initialStatus =
          when {
            !isOnline -> TorrentStatus.WAITING_FOR_NETWORK
            parsed.trackers.isEmpty() && appSettings.sessionConfig.dhtEnabled && health.dhtNodes == 0L ->
                TorrentStatus.BOOTSTRAPPING_DHT
            else -> TorrentStatus.FETCHING_METADATA
          }

      val entity =
          TorrentEntity(
              infoHash = normalizedHash,
              name = displayName,
              magnetUri = cleanMagnetUri,
              workingSavePath = workDir.absolutePath,
              totalSize = parsed.exactLength ?: 0L,
              status = initialStatus.name,
              stopSeedingOnComplete = appSettings.sessionConfig.stopSeedingOnComplete,
              specVersion = specVersion.name,
          )
      repository.upsertEntity(entity)
      diagnosticsRepository.setSpecVersion(normalizedHash, specVersion)
      diagnosticsRepository.markMetadataSearchStarted(normalizedHash)
      diagnosticsRepository.appendLog(
          infoHash = normalizedHash,
          level = DiagnosticLogLevel.INFO,
          category = DiagnosticCategory.ENGINE,
          message =
              "Direct magnet added (trackers=${parsed.trackers.size}, dht=${appSettings.sessionConfig.dhtEnabled}, dhtNodes=${health.dhtNodes}, initialStatus=${initialStatus.name})",
      )

      val result =
          engine.addTorrent(
              AddTorrentRequest(
                  infoHash = normalizedHash,
                  name = displayName,
                  magnetUri = cleanMagnetUri,
                  saveDirectoryPath = workDir.absolutePath,
                  stopSeedingOnComplete = appSettings.sessionConfig.stopSeedingOnComplete,
                  specVersion = specVersion,
              )
          )
      if (result.isSuccess) {
        val assigned =
            (engine as? EngineRouterTorrentEngine)?.getAssignedBackend(normalizedHash)
                ?: engine.backendId
        repository.updateAssignedBackend(normalizedHash, assigned)
        ensureServiceRunning()
      } else {
        repository.updateStatus(normalizedHash, TorrentStatus.FAILED, result.exceptionOrNull()?.message)
      }
      result
    }
  }

  suspend fun pauseTorrent(infoHash: String) {
    ensureInitialized()
    val key = infoHash.lowercase(Locale.ROOT)
    withTaskOpLock(key) {
      val currentEntity = repository.getEntity(key)
      val liveSnap = engine.getTorrentSnapshot(key)
      backoffAttemptByHash.remove(key)
      nextBackoffAtMs.remove(key)
      diagnosticsRepository.updateRecoveryCounts(key, 0, totalRecoveryAttemptsByHash[key] ?: 0)
      if (currentEntity?.status == TorrentStatus.PAUSED.name &&
          (liveSnap == null || liveSnap.status == TorrentStatus.PAUSED || liveSnap.flags.paused)) {
        return@withTaskOpLock
      }
      engine.pauseTorrent(key)
      engine.requestSaveResumeData(key)
      repository.updateStatus(key, TorrentStatus.PAUSED, null)
    }
  }

  suspend fun resumeTorrent(infoHash: String) {
    ensureInitialized()
    val key = infoHash.lowercase(Locale.ROOT)
    withTaskOpLock(key) {
      val entity = repository.getEntity(key)
      if (entity != null) {
        val preflight =
            fileStorageManager.checkStoragePreflight(
                requiredBytes = (entity.totalSize - entity.downloadedBytes).coerceAtLeast(0L),
                customTreeUri = settingsRepository.getCurrentSettings().customSaveTreeUri,
            )
        if (!preflight.ok) {
          val reason = preflight.reason ?: "Insufficient storage space"
          diagnosticsRepository.recordStorageError(key, reason)
          repository.updateStatus(key, TorrentStatus.DISK_ERROR, reason)
          return@withTaskOpLock
        }
      }

      backoffAttemptByHash.remove(key)
      nextBackoffAtMs.remove(key)
      diagnosticsRepository.updateRecoveryCounts(key, 0, totalRecoveryAttemptsByHash[key] ?: 0)
      val snap = engine.getTorrentSnapshot(key)
      if (snap == null && entity != null) {
        val files =
            runCatching { Json.decodeFromString<List<TorrentFileItem>>(entity.filesJson) }
                .getOrDefault(emptyList())
        engine.addTorrent(
            AddTorrentRequest(
                infoHash = entity.infoHash,
                name = entity.name,
                magnetUri = entity.magnetUri,
                torrentBytes = entity.torrentFileBytes,
                resumeDataBytes = entity.resumeDataBlob,
                saveDirectoryPath = entity.workingSavePath,
                filePriorities = files.map { it.priority },
                isSequential = entity.isSequential,
                startPaused = false,
                stopSeedingOnComplete = entity.stopSeedingOnComplete,
            )
        )
      } else if (snap != null && !snap.flags.paused && snap.status != TorrentStatus.PAUSED &&
          snap.status != TorrentStatus.QUEUED && !snap.status.isErrorState) {
        // Already running and unpaused: avoid sending duplicate tracker requests
        return@withTaskOpLock
      } else {
        engine.resumeTorrent(key)
      }
      val hasMeta = (entity?.torrentFileBytes?.isNotEmpty() == true) || (snap?.metadataReceived == true)
      repository.updateStatus(
          key,
          if (hasMeta) TorrentStatus.DOWNLOADING else TorrentStatus.FETCHING_METADATA,
          null,
      )
      ensureServiceRunning()
    }
  }

  suspend fun restartTorrent(infoHash: String): Result<String> {
    ensureInitialized()
    val key = infoHash.lowercase(Locale.ROOT)
    return withTaskOpLock(key) {
      val entity =
          repository.getEntity(key)
              ?: return@withTaskOpLock Result.failure(IllegalArgumentException("Torrent not found: $key"))

      val files =
          runCatching { Json.decodeFromString<List<TorrentFileItem>>(entity.filesJson) }
              .getOrDefault(emptyList())
      val snap = engine.getTorrentSnapshot(key)
      val hasMetadata =
          (entity.torrentFileBytes != null && entity.torrentFileBytes!!.isNotEmpty()) ||
              (snap?.metadataReceived == true) ||
              (entity.totalSize > 0L && files.isNotEmpty())

      // Never delete & recreate a healthy handle merely because metadata has not arrived yet!
      if (!hasMetadata && engine.isHandleHealthy(key)) {
        backoffAttemptByHash.remove(key)
        nextBackoffAtMs.remove(key)
        engine.softRecoverTorrent(key, forceTracker = true)
        diagnosticsRepository.recordRecoveryLevel(
            key,
            2,
            "Preserved handle during FETCHING_METADATA instead of full restart",
        )
        repository.updateStatus(key, TorrentStatus.FETCHING_METADATA, null)
        ensureServiceRunning()
        return@withTaskOpLock Result.success(key)
      }

      backoffAttemptByHash.remove(key)
      nextBackoffAtMs.remove(key)
      repository.updateStatus(key, TorrentStatus.CHECKING_FILES, null)

      val result =
          engine.restartTorrent(
              AddTorrentRequest(
                  infoHash = entity.infoHash,
                  name = entity.name,
                  magnetUri = entity.magnetUri,
                  torrentBytes = entity.torrentFileBytes,
                  resumeDataBytes = null,
                  saveDirectoryPath = entity.workingSavePath,
                  filePriorities = files.map { it.priority },
                  isSequential = entity.isSequential,
                  startPaused = false,
                  stopSeedingOnComplete = entity.stopSeedingOnComplete,
              ),
              reason = "Explicit recovery request preserving existing pieces",
          )
      if (result.isSuccess) {
        ensureServiceRunning()
      } else {
        repository.updateStatus(key, TorrentStatus.FAILED, result.exceptionOrNull()?.message)
      }
      result
    }
  }

  suspend fun pauseAll() {
    tasks.value.forEach { task ->
      if (task.status.isActiveTransfer || task.status == TorrentStatus.WAITING_FOR_NETWORK) {
        pauseTorrent(task.infoHash)
      }
    }
  }

  suspend fun resumeAll() {
    tasks.value.forEach { task ->
      if (task.status == TorrentStatus.PAUSED ||
          task.status == TorrentStatus.QUEUED ||
          task.status == TorrentStatus.WAITING_FOR_NETWORK ||
          task.status.isErrorState) {
        resumeTorrent(task.infoHash)
      }
    }
  }

  suspend fun forceRecheck(infoHash: String) {
    ensureInitialized()
    repository.updateStatus(infoHash, TorrentStatus.CHECKING_FILES, null)
    engine.forceRecheck(infoHash)
  }

  suspend fun forceReannounce(infoHash: String) {
    ensureInitialized()
    engine.forceReannounce(infoHash)
  }

  suspend fun addTracker(infoHash: String, trackerUrl: String) {
    ensureInitialized()
    engine.addTracker(infoHash, trackerUrl)
  }

  suspend fun setFilePriorities(infoHash: String, priorities: List<FilePriority>) {
    ensureInitialized()
    engine.setFilePriorities(infoHash, priorities)
    engine.requestSaveResumeData(infoHash)
    val entity = repository.getEntity(infoHash) ?: return
    val currentFiles = entity.toDomain().files
    val updated =
        currentFiles.mapIndexed { idx, item ->
          item.copy(priority = priorities.getOrElse(idx) { item.priority })
        }
    repository.updateFiles(infoHash, updated)
  }

  suspend fun setSequentialDownload(infoHash: String, enabled: Boolean) {
    ensureInitialized()
    engine.setSequentialDownload(infoHash, enabled)
    val entity = repository.getEntity(infoHash) ?: return
    repository.upsertEntity(entity.copy(isSequential = enabled))
  }

  suspend fun setTorrentSpeedLimits(infoHash: String, downloadLimitKb: Int, uploadLimitKb: Int) {
    ensureInitialized()
    engine.setTorrentSpeedLimits(infoHash, downloadLimitKb, uploadLimitKb)
  }

  suspend fun toggleSeeding(infoHash: String, enableSeeding: Boolean) {
    ensureInitialized()
    val key = infoHash.lowercase(Locale.ROOT)
    lastPersistedFingerprintByHash.remove(key)
    if (enableSeeding) {
      repository.updateStatus(key, TorrentStatus.SEEDING, null)
      resumeTorrent(key)
    } else {
      repository.updateStatus(key, TorrentStatus.COMPLETED, null)
      engine.pauseTorrent(key)
    }
  }

  suspend fun deleteTorrent(infoHash: String, deleteFiles: Boolean) {
    ensureInitialized()
    val key = infoHash.lowercase(Locale.ROOT)
    backoffAttemptByHash.remove(key)
    totalRecoveryAttemptsByHash.remove(key)
    nextBackoffAtMs.remove(key)
    lastPersistedFingerprintByHash.remove(key)
    lastPersistedAtMsByHash.remove(key)
    val entity = repository.getEntity(key)
    engine.removeTorrent(key, deleteFiles = deleteFiles)
    if (entity != null) {
      val exportedMap = TorrentEntity.decodeExportedMap(entity.exportedFilesJson)
      fileStorageManager.deleteTaskStorage(
          workingDirPath = entity.workingSavePath,
          exportedFilesMap = exportedMap,
          primaryExportedUri = entity.exportedPublicUri,
          deleteExportedFiles = deleteFiles,
      )
    }
    repository.deleteByInfoHash(key)
    diagnosticsRepository.clearTask(key)
  }

  fun getTrackers(infoHash: String): List<TrackerInfo> = engine.getTrackers(infoHash)

  fun getPeers(infoHash: String): List<PeerInfoModel> = engine.getPeers(infoHash)

  fun getFlags(infoHash: String): TorrentFlagsSnapshot = engine.getFlags(infoHash)

  fun getAssignedBackend(infoHash: String): EngineBackendId =
      (engine as? EngineRouterTorrentEngine)?.getAssignedBackend(infoHash) ?: engine.backendId

  fun openTaskFile(task: TorrentTask, fileItem: TorrentFileItem? = null): Boolean {
    val workDir = File(task.savePath)
    val targetFile =
        if (fileItem != null) {
          PathSanitizer.resolveSafely(workDir, fileItem.path).getOrNull()
        } else {
          task.files
              .firstOrNull { it.priority != FilePriority.IGNORE }
              ?.let { PathSanitizer.resolveSafely(workDir, it.path).getOrNull() }
              ?: File(workDir, task.name)
        }
    return fileStorageManager.openFile(task.exportedPublicUri, targetFile)
  }

  fun shareTaskFile(task: TorrentTask, fileItem: TorrentFileItem? = null): Boolean {
    val workDir = File(task.savePath)
    val targetFile =
        if (fileItem != null) {
          PathSanitizer.resolveSafely(workDir, fileItem.path).getOrNull()
        } else {
          task.files
              .firstOrNull { it.priority != FilePriority.IGNORE }
              ?.let { PathSanitizer.resolveSafely(workDir, it.path).getOrNull() }
              ?: File(workDir, task.name)
        }
    return fileStorageManager.shareFile(task.exportedPublicUri, targetFile, task.name)
  }

  fun openTaskLocation(task: TorrentTask): Boolean {
    val customUri = settings.value.customSaveTreeUri
    return fileStorageManager.openFileLocation(customUri, task.exportedPublicUri)
  }

  fun getCopyablePath(task: TorrentTask): String {
    val subfolder = hostConfig.publicDownloadSubfolder.ifBlank { TorrentFileStorageManager.PUBLIC_SUBFOLDER }
    return task.publicDisplayPath ?: "Download/$subfolder/${task.name}"
  }

  suspend fun saveAllResumeDataAndStopEngine() {
    tickerJob?.cancel()
    tickerJob = null
    resumeCheckpointJob?.cancel()
    resumeCheckpointJob = null
    val snapshots = engine.getAllTorrentSnapshots()
    snapshots.forEach { snap ->
      runCatching { repository.updateFromSnapshot(snap) }
      engine.requestSaveResumeData(snap.infoHash)
    }
    delay(600L)
    lastPersistedFingerprintByHash.clear()
    lastPersistedAtMsByHash.clear()
    engine.stop()
    networkMonitor.stop()
    initialized = false
  }

  private fun ensureServiceRunning() {
    val intent =
        Intent(context, TorrentForegroundService::class.java).apply {
          action = TorrentForegroundService.ACTION_START
        }
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }
  }

  private suspend fun handleEngineEvent(event: EngineEvent) {
    when (event) {
      is EngineEvent.MetadataReceived -> {
        val elapsedMs = event.elapsedMs ?: 0L
        diagnosticsRepository.recordMetadataReceived(event.infoHash, elapsedMs)
        val entity = repository.getEntity(event.infoHash) ?: return
        repository.upsertEntity(
            entity.copy(
                name = event.name.ifBlank { entity.name },
                totalSize = if (event.totalSize > 0L) event.totalSize else entity.totalSize,
                filesJson = TorrentEntity.encodeFiles(event.files),
                torrentFileBytes = event.torrentBytes ?: entity.torrentFileBytes,
                errorMessage = null,
            )
        )
        diagnosticsRepository.appendLog(
            event.infoHash,
            DiagnosticLogLevel.INFO,
            DiagnosticCategory.ENGINE,
            "Metadata resolved in ${elapsedMs}ms (${event.files.size} files, ${event.totalSize} bytes)",
        )
      }
      is EngineEvent.MetadataFailed -> {
        diagnosticsRepository.appendLog(
            event.infoHash,
            DiagnosticLogLevel.WARN,
            DiagnosticCategory.ENGINE,
            "Metadata retry pending: ${event.reason}",
        )
      }
      is EngineEvent.TorrentAdded -> {
        diagnosticsRepository.appendLog(
            event.infoHash,
            DiagnosticLogLevel.INFO,
            DiagnosticCategory.SESSION,
            "Task registered in central session (${event.name}, handleId=${event.handleId}, gen=${event.generation})",
        )
      }
      is EngineEvent.HandleLifecycleEvent -> {
        diagnosticsRepository.recordHandleLifecycle(
            infoHash = event.infoHash,
            action = event.action,
            reason = event.reason,
            handleId = event.handleId,
            generation = event.generation,
            createCount = event.createCount,
            removeCount = event.removeCount,
        )
      }
      is EngineEvent.PeerConnectionError -> {
        diagnosticsRepository.recordPeerConnectionError(
            infoHash = event.infoHash,
            endpoint = event.endpoint,
            operation = event.operation,
            errorCode = event.errorCode,
            message = event.message,
        )
      }
      is EngineEvent.DhtBootstrapped -> {
        engine.getAllTorrentSnapshots().forEach { snap ->
          if (snap.status == TorrentStatus.BOOTSTRAPPING_DHT ||
              snap.status == TorrentStatus.FETCHING_METADATA ||
              snap.status == TorrentStatus.FINDING_PEERS) {
            diagnosticsRepository.appendLog(
                snap.infoHash,
                DiagnosticLogLevel.INFO,
                DiagnosticCategory.DHT,
                "DHT bootstrapped (${event.dhtNodes} nodes); announcing to DHT swarm",
            )
          }
        }
      }
      is EngineEvent.ListenPortChanged -> {
        diagnosticsRepository.updateListenPort(event.port)
      }
      is EngineEvent.NativeError -> {
        diagnosticsRepository.recordNativeError(
            event.infoHash,
            event.category,
            event.message,
            event.errorCode,
        )
      }
      is EngineEvent.CorruptResumeData -> {
        // Recover gracefully: wipe corrupt resume blob in DB and verify partial files cleanly
        repository.updateResumeData(event.infoHash, ByteArray(0))
        diagnosticsRepository.appendLog(
            event.infoHash,
            DiagnosticLogLevel.WARN,
            DiagnosticCategory.VERIFICATION,
            "Corrupt Fast Resume detected (${event.reason}); rechecking existing files without deleting data",
        )
        engine.forceRecheck(event.infoHash)
      }
      is EngineEvent.StateChanged -> {
        diagnosticsRepository.updateEngineState(event.infoHash, event.engineStateName)
      }
      is EngineEvent.PieceFinished -> {
        backoffAttemptByHash.remove(event.infoHash)
        nextBackoffAtMs.remove(event.infoHash)
        if (event.pieceIndex % 25 == 0 || event.completedPieces == event.totalPieces) {
          diagnosticsRepository.appendLog(
              event.infoHash,
              DiagnosticLogLevel.INFO,
              DiagnosticCategory.PIECE,
              "Piece ${event.completedPieces}/${event.totalPieces} verified",
          )
        }
      }
      is EngineEvent.SaveResumeData -> {
        repository.updateResumeData(event.infoHash, event.resumeDataBytes)
      }
      is EngineEvent.TrackerError -> {
        val codeSuffix = event.errorCode?.let { " [ec=$it]" }.orEmpty()
        diagnosticsRepository.recordTrackerResult(
            event.infoHash,
            event.trackerUrl,
            success = false,
            detail = "[${event.classification}] Error (${event.fails}x)$codeSuffix: ${event.message}",
        )
      }
      is EngineEvent.TrackerWarning -> {
        diagnosticsRepository.recordTrackerResult(
            event.infoHash,
            event.trackerUrl,
            success = false,
            detail = "Warning: ${event.message}",
        )
      }
      is EngineEvent.TrackerReply -> {
        diagnosticsRepository.recordTrackerResult(
            event.infoHash,
            event.trackerUrl,
            success = true,
            detail = "OK (${event.peersCount} peers)",
        )
      }
      is EngineEvent.StorageError -> {
        diagnosticsRepository.recordStorageError(
            event.infoHash,
            "${event.operation}: ${event.message}",
        )
        repository.updateStatus(event.infoHash, TorrentStatus.DISK_ERROR, event.message)
      }
      is EngineEvent.HashFailed -> {
        diagnosticsRepository.recordHashFailed(event.infoHash, event.pieceIndex)
      }
      is EngineEvent.TorrentFinished -> {
        handleTorrentFinished(event.infoHash)
      }
      is EngineEvent.TorrentChecked -> {
        diagnosticsRepository.appendLog(
            event.infoHash,
            DiagnosticLogLevel.INFO,
            DiagnosticCategory.VERIFICATION,
            "Hash check finished (${(event.progress * 100).toInt()}%)",
        )
        if (event.progress >= 1f) {
          handleTorrentFinished(event.infoHash)
        }
      }
      is EngineEvent.EngineLog -> {
        val logHash = event.infoHash
        if (logHash != null) {
          val level =
              runCatching { DiagnosticLogLevel.valueOf(event.level) }
                  .getOrDefault(DiagnosticLogLevel.INFO)
          val category =
              runCatching { DiagnosticCategory.valueOf(event.category) }
                  .getOrDefault(DiagnosticCategory.ENGINE)
          diagnosticsRepository.appendLog(logHash, level, category, event.message)
        }
      }
      else -> Unit
    }
  }

  private suspend fun handleTorrentFinished(infoHash: String) {
    if (!verifyingHashes.add(infoHash)) return
    try {
      val entity = repository.getEntity(infoHash) ?: return
      if (entity.verifiedOnDisk) return

      val snapshot = engine.getTorrentSnapshot(infoHash)
      val domainTask =
          entity.toDomain().let { t ->
            if (snapshot != null) {
              t.copy(
                  name = snapshot.name.ifBlank { t.name },
                  totalSize = if (snapshot.totalSize > 0L) snapshot.totalSize else t.totalSize,
                  files = snapshot.files.ifEmpty { t.files },
              )
            } else {
              t
            }
          }

      val workDir = File(domainTask.savePath)
      val diskCheck = engine.verifyCompletedFilesOnDisk(infoHash, workDir, domainTask.files)
      if (!diskCheck.isValid) {
        val reason = diskCheck.reason ?: "Disk verification failed"
        diagnosticsRepository.recordVerificationResult(infoHash, false, reason)
        repository.updateStatus(infoHash, TorrentStatus.DISK_ERROR, reason)
        return
      }

      val customTreeUri = settingsRepository.getCurrentSettings().customSaveTreeUri
      val exportResult = fileStorageManager.exportAndVerifyCompletedTorrent(domainTask, customTreeUri)
      if (!exportResult.verification.isValid) {
        val reason = exportResult.verification.reason ?: "Public storage export verification failed"
        diagnosticsRepository.recordVerificationResult(infoHash, false, reason)
        repository.updateStatus(infoHash, TorrentStatus.DISK_ERROR, reason)
        return
      }

      diagnosticsRepository.recordVerificationResult(infoHash, true, null)
      diagnosticsRepository.appendLog(
          infoHash,
          DiagnosticLogLevel.INFO,
          DiagnosticCategory.STORAGE,
          "Verified and exported to ${exportResult.displayPath}",
      )

      val stopSeeding = settingsRepository.getCurrentSettings().sessionConfig.stopSeedingOnComplete ||
          entity.stopSeedingOnComplete
      if (stopSeeding) {
        engine.pauseTorrent(infoHash)
      }

      repository.markCompletedAndVerified(
          infoHash = infoHash,
          exportedPublicUri = exportResult.primaryUri,
          publicDisplayPath = exportResult.displayPath,
          exportedFilesMap = exportResult.exportedFilesMap,
          keepSeeding = !stopSeeding,
      )
    } finally {
      verifyingHashes.remove(infoHash)
    }
  }
}
