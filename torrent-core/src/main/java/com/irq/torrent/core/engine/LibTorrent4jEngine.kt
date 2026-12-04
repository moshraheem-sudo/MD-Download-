package com.irq.torrent.core.engine

import com.irq.torrent.core.model.AddTorrentRequest
import com.irq.torrent.core.model.EngineBackendId
import com.irq.torrent.core.model.EngineEvent
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.MagnetMetadataPreview
import com.irq.torrent.core.model.PeerInfoModel
import com.irq.torrent.core.model.SessionHealthSnapshot
import com.irq.torrent.core.model.SourceAvailabilityStatus
import com.irq.torrent.core.model.StallReason
import com.irq.torrent.core.model.TorrentFileItem
import com.irq.torrent.core.model.TorrentFlagsSnapshot
import com.irq.torrent.core.model.TorrentSessionConfig
import com.irq.torrent.core.model.TorrentStatsSnapshot
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TrackerErrorClassification
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.model.TrackerStatus
import com.irq.torrent.core.model.VerificationResult
import com.irq.torrent.core.rust.RustJniBridge
import com.irq.torrent.core.tracker.SourceAvailabilityEngine
import com.irq.torrent.core.tracker.SourceAvailabilityInput
import com.irq.torrent.core.tracker.TrackerIntelligenceEngine
import com.irq.torrent.core.tracker.TrackerPrivacySanitizer
import com.irq.torrent.core.util.MagnetUriParser
import com.irq.torrent.core.util.PathSanitizer
import com.irq.torrent.core.util.TorrentVersionDetector
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.LibTorrent
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus as LibTorrentStatus
import org.libtorrent4j.Vectors
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.DhtBootstrapAlert
import org.libtorrent4j.alerts.DhtErrorAlert
import org.libtorrent4j.alerts.DhtStatsAlert
import org.libtorrent4j.alerts.FileErrorAlert
import org.libtorrent4j.alerts.HashFailedAlert
import org.libtorrent4j.alerts.ListenFailedAlert
import org.libtorrent4j.alerts.ListenSucceededAlert
import org.libtorrent4j.alerts.MetadataFailedAlert
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.PeerConnectAlert
import org.libtorrent4j.alerts.PeerDisconnectedAlert
import org.libtorrent4j.alerts.PeerErrorAlert
import org.libtorrent4j.alerts.PieceFinishedAlert
import org.libtorrent4j.alerts.SaveResumeDataAlert
import org.libtorrent4j.alerts.SessionErrorAlert
import org.libtorrent4j.alerts.SessionStatsAlert
import org.libtorrent4j.alerts.StateChangedAlert
import org.libtorrent4j.alerts.TorrentAlert
import org.libtorrent4j.alerts.TorrentCheckedAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.alerts.TrackerAnnounceAlert
import org.libtorrent4j.alerts.TrackerErrorAlert
import org.libtorrent4j.alerts.TrackerReplyAlert
import org.libtorrent4j.alerts.TrackerWarningAlert
import org.libtorrent4j.swig.add_torrent_params
import org.libtorrent4j.swig.alert
import org.libtorrent4j.swig.byte_vector
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.peer_info
import org.libtorrent4j.swig.session_handle
import org.libtorrent4j.swig.settings_pack

class LibTorrent4jEngine(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val dhtStateFile: File? = null,
) : TorrentEngine {

  override val backendId: EngineBackendId = EngineBackendId.LEGACY_LIBTORRENT4J

  private val sessionManager = SessionManager()
  private val sessionMutex = Mutex()
  private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 512)
  override val events: Flow<EngineEvent> = _events.asSharedFlow()

  private val _sessionHealth =
      MutableStateFlow(
          SessionHealthSnapshot(
              activeBackend = EngineBackendId.LEGACY_LIBTORRENT4J,
              engineVersion = resolveVersionString(),
              rustNativeLoaded = RustJniBridge.isAvailable(),
          )
      )
  override val sessionHealth: StateFlow<SessionHealthSnapshot> = _sessionHealth.asStateFlow()

  override val isRunning: Boolean
    get() = sessionManager.isRunning

  private val taskMutexes = ConcurrentHashMap<String, Mutex>()
  private val trackerFailureCounts = ConcurrentHashMap<String, MutableMap<String, Int>>()
  private val trackerMessages =
      ConcurrentHashMap<String, MutableMap<String, Pair<TrackerStatus, String>>>()
  private val trackerLastSuccessMs = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()
  private val trackerLastFailureMs = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()
  private val trackerErrorClassifications =
      ConcurrentHashMap<String, ConcurrentHashMap<String, TrackerErrorClassification>>()
  private val trackerErrorCodes = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()
  private val trackerMinIntervalSecCache = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()
  private val totalTrackerFailuresByHash = ConcurrentHashMap<String, Int>()
  private val privateHintByHash = ConcurrentHashMap<String, Boolean>()
  private val lastDhtAnnounceAtMsByHash = ConcurrentHashMap<String, Long>()
  private val lastTrackerReannounceAtMsByHash = ConcurrentHashMap<String, Long>()
  private val stallSinceMs = ConcurrentHashMap<String, Long>()
  private val metadataStartMs = ConcurrentHashMap<String, Long>()
  private val metadataReceivedAtMs = ConcurrentHashMap<String, Long>()
  private val cachedMetadataBytesByHash = ConcurrentHashMap<String, ByteArray>()
  private val handleIdByHash = ConcurrentHashMap<String, Long>()
  private val handleGenerationByHash = ConcurrentHashMap<String, Int>()
  private val handleCreateCountByHash = ConcurrentHashMap<String, Int>()
  private val handleRemoveCountByHash = ConcurrentHashMap<String, Int>()
  private val lastNativeErrorByHash = ConcurrentHashMap<String, String>()
  private val lastNativeErrorCodeByHash = ConcurrentHashMap<String, Int>()
  private val lastNativeErrorCategoryByHash = ConcurrentHashMap<String, String>()
  private val userPausedHashes = ConcurrentHashMap.newKeySet<String>()
  private val previewOnlyHashes = ConcurrentHashMap.newKeySet<String>()
  private val pendingMetadataPreviews =
      ConcurrentHashMap<String, CompletableDeferred<MagnetMetadataPreview>>()
  private val pendingFilePriorities = ConcurrentHashMap<String, List<FilePriority>>()
  private val magnetSourceTrackers = ConcurrentHashMap<String, List<String>>()

  @Volatile private var networkAvailable = true
  @Volatile private var currentConfig = TorrentSessionConfig()
  @Volatile private var lastSessionError: String? = null
  @Volatile private var lastSessionErrorCode: Int? = null
  @Volatile private var lastSessionErrorCategory: String? = null
  @Volatile private var dhtBootstrapAnnounced = false
  @Volatile private var listenBindOkIpv4 = false
  @Volatile private var dhtLookupCount = 0
  @Volatile private var dhtRoutingBucketsCount = 0
  @Volatile private var dhtStatsSummary = "Unavailable"
  @Volatile private var lastDhtStatsPollMs = 0L
  private var listenerRegistered = false

  private suspend fun <T> withTaskLock(infoHash: String, block: suspend () -> T): T {
    val key = infoHash.lowercase(Locale.ROOT).ifBlank { "__global__" }
    val mutex = taskMutexes.getOrPut(key) { Mutex() }
    return mutex.withLock { block() }
  }

  private val alertListener =
      object : AlertListener {
        override fun types(): IntArray? = null

        override fun alert(alert: Alert<*>) {
          handleAlert(alert)
        }
      }

  override fun getEngineVersion(): String = resolveVersionString()

  private fun resolveVersionString(): String =
      runCatching { "libtorrent4j 2.1.0-39 (libtorrent ${LibTorrent.version()})" }
          .getOrDefault("libtorrent4j 2.1.0-39")

  override suspend fun start(config: TorrentSessionConfig): Unit =
      withContext(ioDispatcher) {
        sessionMutex.withLock {
          currentConfig = config
          if (!sessionManager.isRunning) {
            if (!listenerRegistered) {
              sessionManager.addListener(alertListener)
              listenerRegistered = true
            }
            dhtBootstrapAnnounced = false
            listenBindOkIpv4 = false
            lastSessionError = null
            lastSessionErrorCode = null
            lastSessionErrorCategory = null
            val settings = buildSettingsPack(config)
            val params = loadSavedSessionParams(settings)
            sessionManager.start(params)
            // SessionManager.start(SessionParams) resets alert_mask internally; re-apply full SettingsPack.
            sessionManager.applySettings(settings)
            sessionManager.resume()
            if (config.dhtEnabled) {
              runCatching { sessionManager.swig().post_dht_stats() }
            }
            refreshSessionHealth()
            _events.tryEmit(EngineEvent.SessionStarted(settings.listenInterfaces()))
            _events.tryEmit(
                EngineEvent.EngineLog(
                    infoHash = null,
                    level = "INFO",
                    category = "SESSION",
                    message =
                        "${getEngineVersion()} started on port ${getListenPort()} (DHT=${config.dhtEnabled}, PEX=${config.pexEnabled}, LSD=${config.lsdEnabled}, uTP=${config.utpEnabled}, TCP=${config.tcpEnabled}, IPv6=${config.ipv6Enabled})",
                )
            )
          } else {
            updateConfigLocked(config)
          }
        }
        Unit
      }

  private fun loadSavedSessionParams(settings: SettingsPack): SessionParams {
    val file = dhtStateFile
    if (file != null && file.exists() && file.isFile && file.length() > 0L) {
      val restored =
          runCatching {
            val bytes = file.readBytes()
            SessionParams(bytes).apply { setSettings(settings) }
          }.getOrNull()
      if (restored != null) {
        _events.tryEmit(
            EngineEvent.EngineLog(
                infoHash = null,
                level = "INFO",
                category = "DHT",
                message = "Restored persisted DHT state (${file.length()} bytes)",
            )
        )
        return restored
      }
    }
    return SessionParams(settings)
  }

  private fun saveDhtStateLocked() {
    val file = dhtStateFile ?: return
    if (!sessionManager.isRunning) return
    runCatching {
      file.parentFile?.mkdirs()
      val sp = sessionManager.swig().session_state(session_handle.save_dht_state)
      val bv = org.libtorrent4j.swig.session_params.write_session_params_buf(sp)
      val bytes = Vectors.byte_vector2bytes(bv)
      if (bytes.isNotEmpty()) {
        file.writeBytes(bytes)
      }
    }
  }

  override suspend fun stop(): Unit =
      withContext(ioDispatcher) {
        sessionMutex.withLock {
          pendingMetadataPreviews.values.forEach {
            it.cancel(CancellationException("Session stopped"))
          }
          pendingMetadataPreviews.clear()
          previewOnlyHashes.clear()
          if (sessionManager.isRunning) {
            saveDhtStateLocked()
            sessionManager.stop()
            dhtBootstrapAnnounced = false
            listenBindOkIpv4 = false
            dhtLookupCount = 0
            dhtRoutingBucketsCount = 0
            dhtStatsSummary = "Session stopped"
            _sessionHealth.value =
                SessionHealthSnapshot(
                    isRunning = false,
                    activeBackend = EngineBackendId.LEGACY_LIBTORRENT4J,
                    engineVersion = getEngineVersion(),
                    rustNativeLoaded = RustJniBridge.isAvailable(),
                    lastSessionError = lastSessionError,
                    lastNativeErrorCode = lastSessionErrorCode,
                    lastNativeErrorCategory = lastSessionErrorCategory,
                    alertListenerActive = listenerRegistered,
                )
            _events.tryEmit(EngineEvent.SessionStopped())
          }
        }
        Unit
      }

  override suspend fun updateConfig(config: TorrentSessionConfig): Unit =
      withContext(ioDispatcher) {
        sessionMutex.withLock { updateConfigLocked(config) }
        Unit
      }

  private fun updateConfigLocked(config: TorrentSessionConfig) {
    currentConfig = config
    if (sessionManager.isRunning) {
      val settings = buildSettingsPack(config)
      sessionManager.applySettings(settings)
      refreshSessionHealth()
      _events.tryEmit(
          EngineEvent.EngineLog(
              infoHash = null,
              level = "INFO",
              category = "SESSION",
              message =
                  "Updated session settings: DL=${config.downloadLimitKb}KB/s UL=${config.uploadLimitKb}KB/s DHT=${config.dhtEnabled} PEX=${config.pexEnabled} LSD=${config.lsdEnabled} uTP=${config.utpEnabled} TCP=${config.tcpEnabled} IPv6=${config.ipv6Enabled}",
          )
      )
    }
  }

  override suspend fun parseTorrentFile(torrentBytes: ByteArray): Result<MagnetMetadataPreview> =
      withContext(ioDispatcher) {
        runCatching {
          require(torrentBytes.isNotEmpty()) { "Empty .torrent file" }
          val ti = TorrentInfo.bdecode(torrentBytes)
          require(ti.isValid) { "Invalid torrent metadata" }
          val infoHash = ti.infoHash().toHex().lowercase(Locale.ROOT)
          val files = extractFiles(ti)
          val trackers = extractTrackersFromInfo(torrentBytes)
          val specVersion = TorrentVersionDetector.detectFromTorrentBytes(torrentBytes)
          val isPrivate = runCatching { ti.swig().priv() }.getOrDefault(false)
          MagnetMetadataPreview(
              infoHash = infoHash,
              name = ti.name().ifBlank { infoHash },
              totalSize = ti.totalSize(),
              files = files,
              trackers = trackers,
              torrentBytes = torrentBytes,
              magnetUri = makeMagnetUri(ti, trackers),
              specVersion = specVersion,
              isPrivate = isPrivate,
          )
        }
      }

  /**
   * Non-blocking, event-driven metadata preview using the central long-lived session.
   * Never uses blocking `SessionManager.fetchMagnet` and never removes permanent download tasks.
   */
  override suspend fun fetchMetadata(
      magnetUri: String,
      tempDir: File,
      timeoutSec: Int,
  ): Result<MagnetMetadataPreview> =
      withContext(ioDispatcher) {
        var addedPreviewHandle = false
        var previewDir: File? = null
        var resolvedHash = ""
        val deferred = CompletableDeferred<MagnetMetadataPreview>()

        try {
          if (!sessionManager.isRunning) {
            start(currentConfig)
          }
          val parsed = MagnetUriParser.parse(magnetUri).getOrThrow()
          resolvedHash = parsed.infoHash.lowercase(Locale.ROOT)
          magnetSourceTrackers[resolvedHash] = parsed.trackers

          val immediateResult =
              withTaskLock(resolvedHash) {
                val cachedBytes = cachedMetadataBytesByHash[resolvedHash]
                if (cachedBytes != null && cachedBytes.isNotEmpty()) {
                  val parsedCached = parseTorrentFile(cachedBytes).getOrNull()
                  if (parsedCached != null) {
                    return@withTaskLock parsedCached
                  }
                }
                // If a permanent task already exists in the central session, reuse it without removing it.
                val existing = findHandle(resolvedHash)
                if (existing != null && existing.isValid) {
                  val existingTi = existing.torrentFile()
                  if (existingTi != null && existingTi.isValid) {
                    return@withTaskLock buildMetadataPreview(existing, existingTi, parsed.rawUri, parsed.trackers)
                  }
                  // Permanent handle exists and is currently fetching metadata in background: await its alert.
                  pendingMetadataPreviews[resolvedHash] = deferred
                  return@withTaskLock null
                }

                previewDir = File(tempDir, "preview_$resolvedHash").apply { if (!exists()) mkdirs() }
                val magnetParams =
                    parseMagnetParamsSafely(
                        parsed.rawUri,
                        parsed.displayName ?: "Magnet ${resolvedHash.take(8)}",
                        resolvedHash,
                    )
                magnetParams.setSave_path(previewDir!!.absolutePath)

                // Preview mode only: UPLOAD_MODE prevents writing payload files while metadata resolves;
                // PAUSED and STOP_WHEN_READY must remain cleared so peers connect and exchange ut_metadata.
                var flags = magnetParams.getFlags().or_(TorrentFlags.AUTO_MANAGED).or_(TorrentFlags.UPLOAD_MODE)
                flags = flags.and_(TorrentFlags.PAUSED.inv()).and_(TorrentFlags.STOP_WHEN_READY.inv())
                magnetParams.setFlags(flags)

                pendingMetadataPreviews[resolvedHash] = deferred
                previewOnlyHashes.add(resolvedHash)
                metadataStartMs.putIfAbsent(resolvedHash, System.currentTimeMillis())

                val addEc = error_code()
                val swigHandle = sessionManager.swig().add_torrent(magnetParams, addEc)
                if (addEc.value() != 0) {
                  throw IllegalStateException("Failed to start metadata preview: ${addEc.message()}")
                }
                addedPreviewHandle = true
                val th = TorrentHandle(swigHandle)
                if (th.isValid) {
                  applyDiscoveryFlags(th, isPrivateTorrent(th))
                  ensureMagnetTrackers(th, parsed.trackers)
                  th.unsetFlags(TorrentFlags.PAUSED)
                  th.unsetFlags(TorrentFlags.STOP_WHEN_READY)
                  th.setFlags(TorrentFlags.AUTO_MANAGED)
                  th.resume()
                  runCatching {
                    th.forceReannounce()
                    if (currentConfig.dhtEnabled && !isPrivateTorrent(th)) {
                      th.forceDHTAnnounce()
                    }
                  }
                  val alreadyTi = th.torrentFile()
                  if (alreadyTi != null && alreadyTi.isValid) {
                    deferred.complete(buildMetadataPreview(th, alreadyTi, parsed.rawUri, parsed.trackers))
                  }
                }
                null
              }

          if (immediateResult != null) {
            return@withContext Result.success(immediateResult)
          }

          val timeoutMs = timeoutSec.coerceAtLeast(5) * 1000L
          val resolved =
              withTimeoutOrNull(timeoutMs) { deferred.await() }
                  ?: throw IllegalStateException(
                      "Metadata preview timed out after ${timeoutSec}s for $resolvedHash (you can start direct download to keep resolving in background)"
                  )
          Result.success(resolved)
        } catch (ce: CancellationException) {
          throw ce
        } catch (t: Throwable) {
          Result.failure(t)
        } finally {
          if (resolvedHash.isNotEmpty()) {
            withTaskLock(resolvedHash) {
              pendingMetadataPreviews.remove(resolvedHash, deferred)
              if (addedPreviewHandle && previewOnlyHashes.remove(resolvedHash)) {
                val previewHandle = findHandle(resolvedHash)
                if (previewHandle != null && previewHandle.isValid) {
                  runCatching { sessionManager.remove(previewHandle, session_handle.delete_files) }
                }
                previewDir?.let { runCatching { it.deleteRecursively() } }
              }
            }
          }
        }
      }

  override suspend fun addTorrent(request: AddTorrentRequest): Result<String> =
      withContext(ioDispatcher) {
        val preKey =
            request.infoHash.trim().lowercase(Locale.ROOT).ifBlank {
              request.magnetUri
                  ?.let { MagnetUriParser.parse(it).getOrNull()?.infoHash?.lowercase(Locale.ROOT) }
                  ?: "__add__"
            }
        withTaskLock(preKey) {
          runCatching {
            if (!sessionManager.isRunning) {
              start(currentConfig)
            }
            val saveDir = File(request.saveDirectoryPath).apply { if (!exists()) mkdirs() }
            val normalizedReqHash = preKey

            // If a preview-only handle is active for this hash, harvest any resolved TorrentInfo
            // and remove the preview handle cleanly (never a permanent handle).
            var promotedTorrentBytes: ByteArray? = null
            if (previewOnlyHashes.remove(normalizedReqHash)) {
              val previewHandle = findHandle(normalizedReqHash)
              if (previewHandle != null && previewHandle.isValid) {
                val previewTi = previewHandle.torrentFile()
                if (previewTi != null && previewTi.isValid) {
                  promotedTorrentBytes = extractTorrentBytes(previewTi)
                }
                runCatching { sessionManager.remove(previewHandle, session_handle.delete_files) }
              }
              pendingMetadataPreviews.remove(normalizedReqHash)?.cancel(
                  CancellationException("Promoted to permanent download")
              )
            }

            val cachedBytes = cachedMetadataBytesByHash[normalizedReqHash]
            val effectiveTorrentBytes =
                request.torrentBytes?.takeIf { it.isNotEmpty() }
                    ?: promotedTorrentBytes
                    ?: cachedBytes?.takeIf { it.isNotEmpty() }

            val resolvedHash: String
            var atp: add_torrent_params? = null
            var needsRecoveryRecheck = false
            var magnetTrackers: List<String> = emptyList()

            if (request.resumeDataBytes != null && request.resumeDataBytes.isNotEmpty()) {
              val resumeEc = error_code()
              val parsedResume =
                  libtorrent.read_resume_data_ex(
                      Vectors.bytes2byte_vector(request.resumeDataBytes),
                      resumeEc,
                  )
              if (resumeEc.value() == 0) {
                atp = parsedResume
              } else {
                needsRecoveryRecheck = true
                _events.tryEmit(
                    EngineEvent.CorruptResumeData(
                        infoHash = normalizedReqHash,
                        reason = resumeEc.message().ifBlank { "Corrupt fast resume data" },
                    )
                )
              }
            }

            if (effectiveTorrentBytes != null && effectiveTorrentBytes.isNotEmpty()) {
              val ti = TorrentInfo.bdecode(effectiveTorrentBytes)
              require(ti.isValid) { "Decoded TorrentInfo is invalid" }
              extractFiles(ti)
              resolvedHash = ti.infoHash().toHex().lowercase(Locale.ROOT)
              cachedMetadataBytesByHash.putIfAbsent(resolvedHash, effectiveTorrentBytes)
              metadataReceivedAtMs.putIfAbsent(resolvedHash, System.currentTimeMillis())
              metadataStartMs.putIfAbsent(resolvedHash, System.currentTimeMillis())
              val params = atp ?: add_torrent_params()
              params.set_ti(ti.swig())
              params.setSave_path(saveDir.absolutePath)
              val torrentTrackers = extractTrackersFromInfo(effectiveTorrentBytes)
              if (torrentTrackers.isNotEmpty()) {
                params.setTrackers(org.libtorrent4j.swig.string_vector().apply {
                  torrentTrackers.forEach { add(it) }
                })
              }
              val priorities =
                  if (request.filePriorities.isNotEmpty()) {
                    mapPriorities(request.filePriorities, ti.numFiles())
                  } else {
                    Priority.array(Priority.DEFAULT, ti.numFiles())
                  }
              val bv = byte_vector()
              priorities.forEach { bv.add(it.swig()) }
              params.set_file_priorities(bv)
              atp = params
              // Preserve any magnet trackers supplied alongside bytes
              request.magnetUri?.let { mUri ->
                magnetTrackers = MagnetUriParser.parse(mUri).getOrNull()?.trackers.orEmpty()
              }
            } else {
              val magnet =
                  requireNotNull(request.magnetUri) {
                    "Either torrentBytes or magnetUri must be provided"
                  }
              val parsed = MagnetUriParser.parse(magnet).getOrThrow()
              resolvedHash = parsed.infoHash.lowercase(Locale.ROOT)
              magnetTrackers = parsed.trackers
              magnetSourceTrackers[resolvedHash] = magnetTrackers
              metadataStartMs.putIfAbsent(resolvedHash, System.currentTimeMillis())

              val magnetParams =
                  atp?.also { it.setSave_path(saveDir.absolutePath) }
                      ?: parseMagnetParamsSafely(
                          parsed.rawUri,
                          request.name.ifBlank { parsed.displayName ?: resolvedHash },
                          resolvedHash,
                      ).also { it.setSave_path(saveDir.absolutePath) }

              if (request.filePriorities.isNotEmpty()) {
                pendingFilePriorities[resolvedHash] = request.filePriorities
              }
              atp = magnetParams
            }

            val finalParams = requireNotNull(atp)
            // CRITICAL: Never set STOP_WHEN_READY or UPLOAD_MODE on a permanent download task!
            var flags =
                finalParams
                    .getFlags()
                    .or_(TorrentFlags.AUTO_MANAGED)
                    .and_(TorrentFlags.STOP_WHEN_READY.inv())
                    .and_(TorrentFlags.UPLOAD_MODE.inv())
            flags =
                if (request.startPaused) {
                  userPausedHashes.add(resolvedHash)
                  flags.or_(TorrentFlags.PAUSED).and_(TorrentFlags.AUTO_MANAGED.inv())
                } else {
                  userPausedHashes.remove(resolvedHash)
                  flags.and_(TorrentFlags.PAUSED.inv())
                }
            flags =
                if (request.isSequential) {
                  flags.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                } else {
                  flags.and_(TorrentFlags.SEQUENTIAL_DOWNLOAD.inv())
                }
            finalParams.setFlags(flags)

            val existing = findHandle(resolvedHash)
            val createdNewHandle: Boolean
            val handle =
                if (existing != null && existing.isValid) {
                  createdNewHandle = false
                  existing
                } else {
                  createdNewHandle = true
                  val addEc = error_code()
                  val swigHandle = sessionManager.swig().add_torrent(finalParams, addEc)
                  if (addEc.value() != 0) {
                    throw IllegalStateException("Failed to add torrent: ${addEc.message()}")
                  }
                  TorrentHandle(swigHandle)
                }

            val handleId = if (handle.isValid) runCatching { handle.swig().id() }.getOrDefault(0L) else 0L
            val gen =
                if (createdNewHandle) {
                  val nextGen = (handleGenerationByHash[resolvedHash] ?: 0) + 1
                  handleGenerationByHash[resolvedHash] = nextGen
                  val createCount = (handleCreateCountByHash[resolvedHash] ?: 0) + 1
                  handleCreateCountByHash[resolvedHash] = createCount
                  handleIdByHash[resolvedHash] = handleId
                  _events.tryEmit(
                      EngineEvent.HandleLifecycleEvent(
                          infoHash = resolvedHash,
                          action = "CREATED",
                          reason = "Permanent handle added",
                          handleId = handleId,
                          generation = nextGen,
                          createCount = createCount,
                          removeCount = handleRemoveCountByHash[resolvedHash] ?: 0,
                      )
                  )
                  nextGen
                } else {
                  val existingGen = handleGenerationByHash.getOrPut(resolvedHash) { 1 }
                  if (handleId != 0L) handleIdByHash[resolvedHash] = handleId
                  _events.tryEmit(
                      EngineEvent.HandleLifecycleEvent(
                          infoHash = resolvedHash,
                          action = "REUSED",
                          reason = "Duplicate addTorrent reused active handle",
                          handleId = handleId,
                          generation = existingGen,
                          createCount = handleCreateCountByHash[resolvedHash] ?: 1,
                          removeCount = handleRemoveCountByHash[resolvedHash] ?: 0,
                      )
                  )
                  existingGen
                }

            if (handle.isValid) {
              request.isPrivateHint?.let { privateHintByHash[resolvedHash] = it }
              val isPrivateNullable = isPrivateTorrentNullable(handle) ?: request.isPrivateHint
              val isPrivate = isPrivateNullable == true
              ensureActiveDownloadFlags(handle, request.startPaused, request.isSequential)
              applyDiscoveryFlags(handle, isPrivate)
              if (magnetTrackers.isNotEmpty() && !isPrivate) {
                ensureMagnetTrackers(handle, magnetTrackers)
              }
              if (!request.startPaused) {
                val now = System.currentTimeMillis()
                runCatching {
                  handle.forceReannounce()
                  lastTrackerReannounceAtMsByHash[resolvedHash] = now
                  if (currentConfig.dhtEnabled && !isPrivate) {
                    handle.forceDHTAnnounce()
                    lastDhtAnnounceAtMsByHash[resolvedHash] = now
                  }
                  if (currentConfig.lsdEnabled && !isPrivate) {
                    handle.forceLSDAnnounce()
                  }
                }
              }
              if (needsRecoveryRecheck) {
                handle.forceRecheck()
              }
            }

            stallSinceMs.remove(resolvedHash)
            lastNativeErrorByHash.remove(resolvedHash)
            lastNativeErrorCodeByHash.remove(resolvedHash)
            lastNativeErrorCategoryByHash.remove(resolvedHash)
            _events.tryEmit(EngineEvent.TorrentAdded(resolvedHash, request.name, handleId, gen))
            _events.tryEmit(
                EngineEvent.EngineLog(
                    infoHash = resolvedHash,
                    level = "INFO",
                    category = "ENGINE",
                    message =
                        "Torrent '${request.name}' active (handleId=$handleId, gen=$gen, created=$createdNewHandle, trackers=${magnetTrackers.size})",
                )
            )
            resolvedHash
          }
        }
      }

  private fun parseMagnetParamsSafely(
      sanitizedMagnet: String,
      fallbackName: String,
      resolvedHash: String,
  ): add_torrent_params {
    val parseEc = error_code()
    val magnetParams = libtorrent.parse_magnet_uri(sanitizedMagnet, parseEc)
    if (parseEc.value() != 0) {
      throw IllegalArgumentException("Invalid magnet URI: ${parseEc.message()}")
    }
    if (magnetParams.getName().isNullOrBlank()) {
      magnetParams.setName(fallbackName.ifBlank { resolvedHash })
    }
    return magnetParams
  }

  private fun ensureActiveDownloadFlags(
      handle: TorrentHandle,
      startPaused: Boolean,
      isSequential: Boolean,
  ) {
    handle.unsetFlags(TorrentFlags.STOP_WHEN_READY)
    handle.unsetFlags(TorrentFlags.UPLOAD_MODE)
    if (isSequential) {
      handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
    } else {
      handle.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
    }
    if (startPaused) {
      handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
      handle.pause()
    } else {
      handle.unsetFlags(TorrentFlags.PAUSED)
      handle.setFlags(TorrentFlags.AUTO_MANAGED)
      handle.resume()
    }
  }

  private fun applyDiscoveryFlags(handle: TorrentHandle, isPrivate: Boolean) {
    if (!handle.isValid) return
    if (isPrivate) {
      handle.setFlags(TorrentFlags.DISABLE_PEX)
      handle.setFlags(TorrentFlags.DISABLE_DHT)
      handle.setFlags(TorrentFlags.DISABLE_LSD)
    } else {
      if (currentConfig.pexEnabled) {
        handle.unsetFlags(TorrentFlags.DISABLE_PEX)
      } else {
        handle.setFlags(TorrentFlags.DISABLE_PEX)
      }
      if (currentConfig.dhtEnabled) {
        handle.unsetFlags(TorrentFlags.DISABLE_DHT)
      } else {
        handle.setFlags(TorrentFlags.DISABLE_DHT)
      }
      if (currentConfig.lsdEnabled) {
        handle.unsetFlags(TorrentFlags.DISABLE_LSD)
      } else {
        handle.setFlags(TorrentFlags.DISABLE_LSD)
      }
    }
    handle.setFlags(TorrentFlags.APPLY_IP_FILTER)
  }

  private fun ensureMagnetTrackers(handle: TorrentHandle, trackers: List<String>) {
    if (trackers.isEmpty() || !handle.isValid) return
    val existingUrls =
        runCatching { handle.trackers().map { it.url().trim() }.toSet() }.getOrDefault(emptySet())
    trackers.forEachIndexed { idx, url ->
      val trimmed = url.trim()
      if (MagnetUriParser.isValidTrackerUrl(trimmed) && trimmed !in existingUrls) {
        val tierShort = idx.coerceIn(0, Short.MAX_VALUE.toInt()).toShort()
        runCatching { handle.addTracker(AnnounceEntry(trimmed).apply { tier(tierShort) }) }
      }
    }
  }

  private fun isPrivateTorrentNullable(handle: TorrentHandle): Boolean? {
    val ti = runCatching { handle.torrentFile() }.getOrNull()
    if (ti != null && ti.isValid) {
      return runCatching { ti.swig().priv() }.getOrNull()
    }
    val hash = runCatching { handle.infoHash().toHex().lowercase(Locale.ROOT) }.getOrNull()
    return hash?.let { privateHintByHash[it] }
  }

  private fun isPrivateTorrent(handle: TorrentHandle): Boolean =
      isPrivateTorrentNullable(handle) == true

  override fun isHandleHealthy(infoHash: String): Boolean {
    if (!sessionManager.isRunning) return false
    val key = infoHash.lowercase(Locale.ROOT)
    val th = findHandle(key) ?: return false
    if (!th.isValid || !th.inSession()) return false
    return !th.status().errorCode().isError
  }

  override suspend fun softRecoverTorrent(infoHash: String, forceTracker: Boolean): Boolean =
      withContext(ioDispatcher) {
        val key = infoHash.lowercase(Locale.ROOT)
        withTaskLock(key) {
          val th = findHandle(key) ?: return@withTaskLock false
          softRecoverLocked(th, key, forceTracker, "Tier-2 source rediscovery")
          true
        }
      }

  private fun softRecoverLocked(
      th: TorrentHandle,
      key: String,
      forceTracker: Boolean,
      reason: String,
  ) {
    if (!th.isValid) return
    val isPrivate = isPrivateTorrent(th)
    val pausedByUser = userPausedHashes.contains(key)
    if (pausedByUser) {
      // Never trigger retries or tracker announces while manually paused by user
      return
    }
    ensureActiveDownloadFlags(th, false, th.getFlags().and_(TorrentFlags.SEQUENTIAL_DOWNLOAD).non_zero())
    applyDiscoveryFlags(th, isPrivate)
    if (!isPrivate) {
      ensureMagnetTrackers(th, magnetSourceTrackers[key].orEmpty())
    }
    val now = System.currentTimeMillis()
    val st = th.status()
    val secToNext = (st.nextAnnounce() / 1000L).coerceAtLeast(0L)
    val epMinRemainingSec = computeMaxRemainingMinAnnounceSec(th, now)
    val trackers = getTrackers(key)
    val suppressTracker = TrackerIntelligenceEngine.shouldSuppressTrackerReannounce(trackers)
    val minAnnounce = trackers.map { it.minAnnounceSec }.filter { it > 0L }.maxOrNull() ?: 0L
    val sinceLastAnnounceSec = (now - (lastTrackerReannounceAtMsByHash[key] ?: 0L)) / 1000L

    // Respect tracker min_interval & nextAnnounce, and suppress futile retries when access is rejected
    if (forceTracker &&
        !suppressTracker &&
        secToNext <= 5L &&
        epMinRemainingSec == 0L &&
        sinceLastAnnounceSec >= minAnnounce) {
      runCatching {
        th.forceReannounce()
        lastTrackerReannounceAtMsByHash[key] = now
      }
    } else if (forceTracker && suppressTracker) {
      _events.tryEmit(
          EngineEvent.EngineLog(
              key,
              "INFO",
              "TRACKER",
              "Suppressed tracker reannounce: access rejected by tracker(s)",
          )
      )
    }

    val sinceLastDhtMs = now - (lastDhtAnnounceAtMsByHash[key] ?: 0L)
    if (currentConfig.dhtEnabled && !isPrivate && sinceLastDhtMs >= 10_000L) {
      runCatching {
        th.forceDHTAnnounce()
        lastDhtAnnounceAtMsByHash[key] = now
      }
    }
    if (currentConfig.lsdEnabled && !isPrivate) {
      runCatching { th.forceLSDAnnounce() }
    }
    val handleId = runCatching { th.swig().id() }.getOrDefault(handleIdByHash[key] ?: 0L)
    val gen = handleGenerationByHash[key] ?: 1
    _events.tryEmit(
        EngineEvent.HandleLifecycleEvent(
            infoHash = key,
            action = "SOFT_RECOVERED",
            reason = reason,
            handleId = handleId,
            generation = gen,
            createCount = handleCreateCountByHash[key] ?: 1,
            removeCount = handleRemoveCountByHash[key] ?: 0,
        )
    )
    _events.tryEmit(
        EngineEvent.EngineLog(
            key,
            "INFO",
            "RECOVERY",
            "Soft recovery executed without removing handle (handleId=$handleId, reason=$reason)",
        )
    )
  }

  override suspend fun restartTorrent(request: AddTorrentRequest, reason: String): Result<String> =
      withContext(ioDispatcher) {
        val cleanHash = request.infoHash.lowercase(Locale.ROOT)
        withTaskLock(cleanHash) {
          val existing = findHandle(cleanHash)
          val hasMeta = existing?.takeIf { it.isValid }?.torrentFile()?.isValid == true
          val healthy = isHandleHealthy(cleanHash)
          // V2 Root-Cause Guard: Never destroy and recreate a healthy handle while fetching metadata!
          if (existing != null && existing.isValid && !hasMeta && healthy) {
            softRecoverLocked(
                existing,
                cleanHash,
                forceTracker = true,
                reason = "Prevented handle recreation during FETCHING_METADATA ($reason)",
            )
            return@withTaskLock Result.success(cleanHash)
          }

          if (existing != null && existing.isValid) {
            val prevId = runCatching { existing.swig().id() }.getOrDefault(0L)
            val prevGen = handleGenerationByHash[cleanHash] ?: 1
            sessionManager.remove(existing)
            val remCount = (handleRemoveCountByHash[cleanHash] ?: 0) + 1
            handleRemoveCountByHash[cleanHash] = remCount
            _events.tryEmit(
                EngineEvent.HandleLifecycleEvent(
                    infoHash = cleanHash,
                    action = "REMOVED_FOR_RESTART",
                    reason = reason,
                    handleId = prevId,
                    generation = prevGen,
                    createCount = handleCreateCountByHash[cleanHash] ?: 1,
                    removeCount = remCount,
                )
            )
          }
          Unit
        }
        // NOTE: metadataStartMs is intentionally preserved across genuine restarts so elapsed wait time is cumulative!
        val result =
            addTorrent(
                request.copy(
                    torrentBytes = request.torrentBytes ?: cachedMetadataBytesByHash[cleanHash],
                    resumeDataBytes = null,
                    startPaused = false,
                )
            )
        if (result.isSuccess) {
          findHandle(cleanHash)?.takeIf { it.isValid }?.let { th ->
            if (th.torrentFile()?.isValid == true) {
              th.forceRecheck()
            }
          }
          _events.tryEmit(
              EngineEvent.EngineLog(
                  cleanHash,
                  "INFO",
                  "ENGINE",
                  "Task restarted preserving existing pieces on disk (reason=$reason)",
              )
          )
        }
        result
      }

  override suspend fun pauseTorrent(infoHash: String): Unit =
      withContext(ioDispatcher) {
        val key = infoHash.lowercase(Locale.ROOT)
        withTaskLock(key) {
          val th = findHandle(key)
          val alreadyPaused =
              userPausedHashes.contains(key) &&
                  (th == null || !th.isValid || th.status().flags().and_(TorrentFlags.PAUSED).non_zero())
          userPausedHashes.add(key)
          if (alreadyPaused || th == null || !th.isValid) {
            return@withTaskLock
          }
          th.unsetFlags(TorrentFlags.AUTO_MANAGED)
          th.pause()
          if (th.needSaveResumeData()) {
            th.saveResumeData()
          }
          stallSinceMs.remove(key)
          _events.tryEmit(
              EngineEvent.EngineLog(key, "INFO", "ENGINE", "Torrent paused by user")
          )
        }
        Unit
      }

  override suspend fun resumeTorrent(infoHash: String): Unit =
      withContext(ioDispatcher) {
        val key = infoHash.lowercase(Locale.ROOT)
        withTaskLock(key) {
          val th = findHandle(key)
          val wasUserPaused = userPausedHashes.remove(key)
          if (th == null || !th.isValid) return@withTaskLock
          val st = th.status()
          val currentlyPaused = st.flags().and_(TorrentFlags.PAUSED).non_zero()
          val currentlyAutoManaged = st.flags().and_(TorrentFlags.AUTO_MANAGED).non_zero()
          if (!wasUserPaused && !currentlyPaused && currentlyAutoManaged) {
            // Already active; avoid redundant resume/reannounce bursts
            return@withTaskLock
          }
          val isPrivate = isPrivateTorrent(th)
          th.unsetFlags(TorrentFlags.PAUSED)
          th.unsetFlags(TorrentFlags.STOP_WHEN_READY)
          th.unsetFlags(TorrentFlags.UPLOAD_MODE)
          th.setFlags(TorrentFlags.AUTO_MANAGED)
          applyDiscoveryFlags(th, isPrivate)
          th.resume()

          val now = System.currentTimeMillis()
          val trackers = getTrackers(key)
          val suppress = TrackerIntelligenceEngine.shouldSuppressTrackerReannounce(trackers)
          val secToNext = (st.nextAnnounce() / 1000L).coerceAtLeast(0L)
          val epMinRemainingSec = computeMaxRemainingMinAnnounceSec(th, now)
          val minAnnounce = trackers.map { it.minAnnounceSec }.filter { it > 0L }.maxOrNull() ?: 0L
          val sinceLastAnnounceSec = (now - (lastTrackerReannounceAtMsByHash[key] ?: 0L)) / 1000L
          if (!suppress &&
              secToNext <= 5L &&
              epMinRemainingSec == 0L &&
              sinceLastAnnounceSec >= maxOf(5L, minAnnounce)) {
            runCatching {
              th.forceReannounce()
              lastTrackerReannounceAtMsByHash[key] = now
            }
          }
          val sinceLastDhtMs = now - (lastDhtAnnounceAtMsByHash[key] ?: 0L)
          if (currentConfig.dhtEnabled && !isPrivate && st.numPeers() == 0 && sinceLastDhtMs >= 10_000L) {
            runCatching {
              th.forceDHTAnnounce()
              lastDhtAnnounceAtMsByHash[key] = now
            }
          }
          stallSinceMs.remove(key)
          _events.tryEmit(
              EngineEvent.EngineLog(key, "INFO", "ENGINE", "Torrent resumed")
          )
        }
        Unit
      }

  override suspend fun removeTorrent(infoHash: String, deleteFiles: Boolean): Unit =
      withContext(ioDispatcher) {
        val key = infoHash.lowercase(Locale.ROOT)
        withTaskLock(key) {
          pendingMetadataPreviews.remove(key)?.cancel(CancellationException("Torrent removed"))
          previewOnlyHashes.remove(key)
          userPausedHashes.remove(key)
          pendingFilePriorities.remove(key)
          magnetSourceTrackers.remove(key)
          val th = findHandle(key)
          if (th != null && th.isValid) {
            val oldId = runCatching { th.swig().id() }.getOrDefault(0L)
            val oldGen = handleGenerationByHash[key] ?: 1
            if (deleteFiles) {
              sessionManager.remove(th, session_handle.delete_files)
            } else {
              sessionManager.remove(th)
            }
            val remCount = (handleRemoveCountByHash[key] ?: 0) + 1
            handleRemoveCountByHash[key] = remCount
            _events.tryEmit(
                EngineEvent.HandleLifecycleEvent(
                    infoHash = key,
                    action = "REMOVED",
                    reason = if (deleteFiles) "Deleted by user with files" else "Removed by user",
                    handleId = oldId,
                    generation = oldGen,
                    createCount = handleCreateCountByHash[key] ?: 0,
                    removeCount = remCount,
                )
            )
          }
          trackerFailureCounts.remove(key)
          trackerMessages.remove(key)
          trackerLastSuccessMs.remove(key)
          trackerLastFailureMs.remove(key)
          trackerErrorClassifications.remove(key)
          trackerErrorCodes.remove(key)
          trackerMinIntervalSecCache.remove(key)
          totalTrackerFailuresByHash.remove(key)
          privateHintByHash.remove(key)
          lastDhtAnnounceAtMsByHash.remove(key)
          lastTrackerReannounceAtMsByHash.remove(key)
          stallSinceMs.remove(key)
          metadataStartMs.remove(key)
          metadataReceivedAtMs.remove(key)
          cachedMetadataBytesByHash.remove(key)
          handleIdByHash.remove(key)
          lastNativeErrorByHash.remove(key)
          lastNativeErrorCodeByHash.remove(key)
          lastNativeErrorCategoryByHash.remove(key)
          _events.tryEmit(EngineEvent.TorrentRemoved(key))
        }
        Unit
      }

  override suspend fun forceRecheck(infoHash: String): Unit =
      withContext(ioDispatcher) {
        val key = infoHash.lowercase(Locale.ROOT)
        withTaskLock(key) {
          val th = findHandle(key) ?: return@withTaskLock
          if (th.isValid) {
            th.forceRecheck()
            _events.tryEmit(
                EngineEvent.EngineLog(key, "INFO", "ENGINE", "Force piece hash recheck triggered")
            )
          }
        }
        Unit
      }

  override suspend fun forceReannounce(infoHash: String): Unit =
      withContext(ioDispatcher) {
        val key = infoHash.lowercase(Locale.ROOT)
        withTaskLock(key) {
          if (userPausedHashes.contains(key)) return@withTaskLock
          val th = findHandle(key) ?: return@withTaskLock
          if (th.isValid) {
            val now = System.currentTimeMillis()
            val trackers = getTrackers(key)
            val suppress = TrackerIntelligenceEngine.shouldSuppressTrackerReannounce(trackers)
            val nextSec = (th.status().nextAnnounce() / 1000L).coerceAtLeast(0L)
            val epMinRemainingSec = computeMaxRemainingMinAnnounceSec(th, now)
            val minAnnounce = trackers.map { it.minAnnounceSec }.filter { it > 0L }.maxOrNull() ?: 0L
            val sinceLastAnnounceSec = (now - (lastTrackerReannounceAtMsByHash[key] ?: 0L)) / 1000L
            if (!suppress &&
                nextSec <= 5L &&
                epMinRemainingSec == 0L &&
                sinceLastAnnounceSec >= minAnnounce) {
              runCatching {
                th.forceReannounce()
                lastTrackerReannounceAtMsByHash[key] = now
              }
            }
            val isPrivate = isPrivateTorrent(th)
            if (currentConfig.dhtEnabled && !isPrivate) {
              runCatching {
                th.forceDHTAnnounce()
                lastDhtAnnounceAtMsByHash[key] = now
              }
            }
            if (currentConfig.lsdEnabled && !isPrivate) {
              runCatching { th.forceLSDAnnounce() }
            }
            _events.tryEmit(
                EngineEvent.EngineLog(
                    key,
                    "INFO",
                    "TRACKER",
                    if (suppress) "Skipped tracker reannounce (access rejected); checked discovery"
                    else "Source reannounce checked (nextTrackerAnnounce=${nextSec}s, minInterval=${minAnnounce}s)",
                )
            )
          }
        }
        Unit
      }

  override suspend fun addTracker(infoHash: String, trackerUrl: String): Unit =
      withContext(ioDispatcher) {
        val key = infoHash.lowercase(Locale.ROOT)
        withTaskLock(key) {
          val th = findHandle(key) ?: return@withTaskLock
          val cleanUrl = trackerUrl.trim()
          if (th.isValid && !isPrivateTorrent(th) && MagnetUriParser.isValidTrackerUrl(cleanUrl)) {
            th.addTracker(AnnounceEntry(cleanUrl))
            if (!userPausedHashes.contains(key)) {
              th.forceReannounce()
            }
            _events.tryEmit(
                EngineEvent.EngineLog(
                    key,
                    "INFO",
                    "TRACKER",
                    "Added tracker: ${TrackerPrivacySanitizer.sanitizeUrl(cleanUrl)}",
                )
            )
          }
        }
        Unit
      }

  override suspend fun connectPeer(infoHash: String, host: String, port: Int): Unit =
      withContext(ioDispatcher) {
        val th = findHandle(infoHash) ?: return@withContext
        if (th.isValid && host.isNotBlank() && port in 1..65535) {
          th.swig().connect_peer(org.libtorrent4j.TcpEndpoint(host.trim(), port).swig())
        }
        Unit
      }

  override suspend fun onNetworkAvailabilityChanged(isAvailable: Boolean, interfaceChanged: Boolean): Unit =
      withContext(ioDispatcher) {
        networkAvailable = isAvailable
        if (!sessionManager.isRunning) return@withContext
        if (isAvailable && interfaceChanged) {
          runCatching { sessionManager.swig().reopen_network_sockets() }
          getAllTorrentSnapshots().forEach { snap ->
            val paused = snap.status == TorrentStatus.PAUSED || snap.flags.paused
            val suppress = TrackerIntelligenceEngine.shouldSuppressTrackerReannounce(snap.trackers)
            if (!paused &&
                (snap.status.isActiveTransfer || snap.status == TorrentStatus.WAITING_FOR_NETWORK)) {
              softRecoverTorrent(snap.infoHash, forceTracker = !suppress)
            }
          }
          _events.tryEmit(
              EngineEvent.EngineLog(null, "INFO", "NETWORK", "Reopened network sockets & soft-recovered active torrents")
          )
        }
      }

  override suspend fun setFilePriorities(infoHash: String, priorities: List<FilePriority>): Unit =
      withContext(ioDispatcher) {
        val key = infoHash.lowercase(Locale.ROOT)
        pendingFilePriorities[key] = priorities
        val th = findHandle(key) ?: return@withContext
        if (!th.isValid) return@withContext
        val ti = th.torrentFile() ?: return@withContext
        val mapped = mapPriorities(priorities, ti.numFiles())
        th.prioritizeFiles(mapped)
        th.saveResumeData()
        _events.tryEmit(
            EngineEvent.EngineLog(
                key,
                "INFO",
                "STORAGE",
                "Updated file priorities (${priorities.count { it != FilePriority.IGNORE }}/${mapped.size} selected)",
            )
        )
        Unit
      }

  override suspend fun setTorrentSpeedLimits(
      infoHash: String,
      downloadLimitKb: Int,
      uploadLimitKb: Int,
  ): Unit =
      withContext(ioDispatcher) {
        val th = findHandle(infoHash) ?: return@withContext
        if (th.isValid) {
          th.setDownloadLimit(if (downloadLimitKb <= 0) 0 else downloadLimitKb * 1024)
          th.setUploadLimit(if (uploadLimitKb <= 0) 0 else uploadLimitKb * 1024)
        }
        Unit
      }

  override suspend fun setSequentialDownload(infoHash: String, enabled: Boolean): Unit =
      withContext(ioDispatcher) {
        val th = findHandle(infoHash) ?: return@withContext
        if (th.isValid) {
          if (enabled) {
            th.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
          } else {
            th.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
          }
          _events.tryEmit(
              EngineEvent.EngineLog(infoHash, "INFO", "FLAGS", "Sequential download set to $enabled")
          )
        }
        Unit
      }

  override suspend fun requestSaveResumeData(infoHash: String): Unit =
      withContext(ioDispatcher) {
        val th = findHandle(infoHash) ?: return@withContext
        if (th.isValid && th.needSaveResumeData()) {
          th.saveResumeData()
        }
        Unit
      }

  override fun getTorrentSnapshot(infoHash: String): TorrentStatsSnapshot? {
    val key = infoHash.lowercase(Locale.ROOT)
    if (previewOnlyHashes.contains(key)) return null
    val th = findHandle(key) ?: return null
    if (!th.isValid) return null
    return buildSnapshot(th)
  }

  override fun getAllTorrentSnapshots(): List<TorrentStatsSnapshot> {
    if (!sessionManager.isRunning) return emptyList()
    val handles = sessionManager.swig().get_torrents()
    val result = mutableListOf<TorrentStatsSnapshot>()
    for (i in 0 until handles.size.toInt()) {
      val th = TorrentHandle(handles.get(i))
      if (th.isValid) {
        val hash = th.infoHash().toHex().lowercase(Locale.ROOT)
        if (!previewOnlyHashes.contains(hash)) {
          result.add(buildSnapshot(th))
        }
      }
    }
    return result
  }

  override fun getTrackers(infoHash: String): List<TrackerInfo> {
    val th = findHandle(infoHash) ?: return emptyList()
    if (!th.isValid) return emptyList()
    val key = infoHash.lowercase(Locale.ROOT)
    val isPriv = isPrivateTorrentNullable(th)
    val msgMap = trackerMessages[key].orEmpty()
    val failMap = trackerFailureCounts[key].orEmpty()
    val okMap = trackerLastSuccessMs[key].orEmpty()
    val errTsMap = trackerLastFailureMs[key].orEmpty()
    val nowMs = System.currentTimeMillis()
    val classMap = trackerErrorClassifications[key].orEmpty()
    val codeMap = trackerErrorCodes[key].orEmpty()
    val minCache = trackerMinIntervalSecCache.getOrPut(key) { ConcurrentHashMap() }
    val statusNextAnnounceSec =
        runCatching { (th.status().nextAnnounce() / 1000L).coerceAtLeast(0L) }.getOrDefault(0L)

    return th.trackers().map { entry ->
      val url = entry.url()
      val cached = msgMap[url]
      val endpointInfo = runCatching { entry.endpoints().firstOrNull()?.swig()?.get_infohash_v1() }.getOrNull()
      val fails = failMap[url] ?: endpointInfo?.fails?.toInt() ?: 0
      val epMsg = endpointInfo?.message?.takeIf { it.isNotBlank() }
      val epNextRaw = endpointInfo?.let { runCatching { it.get_next_announce() }.getOrNull() }
      val nextAnnounce =
          when {
            epNextRaw != null && remainingAnnounceSeconds(epNextRaw) > 0L ->
                remainingAnnounceSeconds(epNextRaw).coerceAtMost(7L * 86_400L)
            statusNextAnnounceSec > 0L -> statusNextAnnounceSec
            else -> 0L
          }
      val epMinRaw = endpointInfo?.let { runCatching { it.get_min_announce() }.getOrNull() }
      val epMinRemainingSec = epMinRaw?.let(::remainingAnnounceSeconds)?.coerceAtMost(86_400L) ?: 0L
      if (epMinRemainingSec > 0L && !minCache.containsKey(url)) {
        minCache[url] = epMinRemainingSec
      }
      // A successful reply may leave libtorrent's minimum deadline at its previous value.
      // The scheduled next announce is a safe cooldown bound in that case.
      val minAnnounce = minCache[url] ?: epMinRemainingSec.takeIf { it > 0L }
          ?: nextAnnounce.takeIf { okMap[url] != null }?.coerceAtMost(20L) ?: 0L
      val status =
          cached?.first
              ?: when {
                fails > 0 -> TrackerStatus.FAILED
                endpointInfo?.updating == true -> TrackerStatus.UPDATING
                okMap[url] != null -> TrackerStatus.WORKING
                else -> TrackerStatus.UPDATING
              }
      val resolvedMsg = cached?.second ?: epMsg.orEmpty()
      val errCode = codeMap[url] ?: runCatching { endpointInfo?.last_error?.value() }.getOrNull()?.takeIf { it != 0 }
      val classification =
          if (status == TrackerStatus.FAILED) {
            classMap[url]
                ?: TrackerIntelligenceEngine.classifyTrackerError(resolvedMsg, errCode, isPriv)
          } else {
            TrackerErrorClassification.NONE
          }
      val isAuthRej = TrackerIntelligenceEngine.isAuthAccessRejected(classification)
      TrackerInfo(
          url = TrackerPrivacySanitizer.sanitizeUrl(url),
          tier = entry.tier(),
          status = status,
          message = TrackerPrivacySanitizer.sanitizeText(resolvedMsg),
          peersCount = 0,
          failsCount = fails,
          nextAnnounceSec = nextAnnounce,
          minAnnounceSec = minAnnounce,
          lastSuccessMs = okMap[url],
          lastFailureMs = errTsMap[url],
          errorClassification = classification,
          errorCode = errCode,
          isAuthRejected = isAuthRej,
      )
    }
  }

  override fun getPeers(infoHash: String): List<PeerInfoModel> {
    val th = findHandle(infoHash) ?: return emptyList()
    if (!th.isValid) return emptyList()
    return runCatching {
      th.peerInfo().map { p ->
        val ip = p.ip()
        val flags = p.flags()
        val supportsExt = (flags and peer_info.supports_extensions.to_int()) != 0
        val handshakeIncomplete =
            (flags and (peer_info.handshake.to_int() or peer_info.connecting.to_int())) != 0
        PeerInfoModel(
            ip = ip,
            port = 0,
            client = p.client(),
            flags = flags.toString(),
            downloadSpeedBytesPerSec = p.downSpeed().toLong(),
            uploadSpeedBytesPerSec = p.upSpeed().toLong(),
            progress = p.progress(),
            isSeed = p.progress() >= 1f,
            isUtp = (flags and peer_info.utp_socket.to_int()) != 0,
            isIpV6 = ip.contains(':'),
            supportsExtensions = supportsExt,
            isHandshakeComplete = !handshakeIncomplete,
            totalDownloadBytes = p.totalDownload(),
            totalUploadBytes = p.totalUpload(),
        )
      }
    }.getOrDefault(emptyList())
  }

  override fun getFlags(infoHash: String): TorrentFlagsSnapshot {
    val th = findHandle(infoHash) ?: return TorrentFlagsSnapshot()
    if (!th.isValid) return TorrentFlagsSnapshot()
    val flags = th.getFlags()
    val status = th.status()
    return TorrentFlagsSnapshot(
        paused = status.flags().and_(TorrentFlags.PAUSED).non_zero(),
        autoManaged = flags.and_(TorrentFlags.AUTO_MANAGED).non_zero(),
        sequentialDownload = flags.and_(TorrentFlags.SEQUENTIAL_DOWNLOAD).non_zero(),
        seedMode = flags.and_(TorrentFlags.SEED_MODE).non_zero(),
        uploadMode = flags.and_(TorrentFlags.UPLOAD_MODE).non_zero(),
        superSeeding = flags.and_(TorrentFlags.SUPER_SEEDING).non_zero(),
        stopWhenReady = flags.and_(TorrentFlags.STOP_WHEN_READY).non_zero(),
        shareMode = flags.and_(TorrentFlags.SHARE_MODE).non_zero(),
        needSaveResume = th.needSaveResumeData(),
    )
  }

  override fun getListenPort(): Int {
    if (!sessionManager.isRunning) return 0
    val swigPort = runCatching { sessionManager.swig().listen_port() }.getOrDefault(0)
    if (swigPort > 0) return swigPort
    val endpoint = sessionManager.listenEndpoints().firstOrNull() ?: return 0
    return endpoint.substringAfterLast(':').toIntOrNull() ?: 0
  }

  override suspend fun verifyCompletedFilesOnDisk(
      infoHash: String,
      saveDir: File,
      files: List<TorrentFileItem>,
  ): VerificationResult =
      withContext(ioDispatcher) {
        val th = findHandle(infoHash)
        if (th != null && th.isValid) {
          val st = th.status()
          if (st.errorCode().isError) {
            return@withContext VerificationResult(
                isValid = false,
                reason = "Engine error: ${st.errorCode().message}",
            )
          }
          val ti = th.torrentFile()
          if (ti != null && st.numPieces() < ti.numPieces() && files.none { it.priority == FilePriority.IGNORE }) {
            return@withContext VerificationResult(
                isValid = false,
                reason = "Incomplete pieces: ${st.numPieces()}/${ti.numPieces()}",
            )
          }
        }

        val selectedFiles = files.filter { it.priority != FilePriority.IGNORE }
        if (selectedFiles.isEmpty()) {
          return@withContext VerificationResult(isValid = false, reason = "No selected files to verify")
        }

        val missing = mutableListOf<String>()
        val mismatches = mutableListOf<String>()
        for (item in selectedFiles) {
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

  private fun buildSnapshot(th: TorrentHandle): TorrentStatsSnapshot {
    val st = th.status()
    val infoHash = th.infoHash().toHex().lowercase(Locale.ROOT)
    val ti = th.torrentFile()
    val hasMetadata = ti != null && ti.isValid
    if (hasMetadata) {
      metadataReceivedAtMs.putIfAbsent(infoHash, System.currentTimeMillis())
    }
    val startMs = metadataStartMs[infoHash]
    val receivedAt = metadataReceivedAtMs[infoHash]
    val elapsedMetaMs =
        when {
          startMs != null && receivedAt != null -> (receivedAt - startMs).coerceAtLeast(0L)
          startMs != null -> (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
          else -> null
        }

    val files = extractFilesWithProgress(th, ti)
    val totalWanted =
        if (st.totalWanted() > 0L) st.totalWanted()
        else ti?.totalSize() ?: files.sumOf { it.size }
    val done = st.totalWantedDone().coerceAtLeast(0L)
    val dlRate = st.downloadPayloadRate().toLong().coerceAtLeast(0L)
    val ulRate = st.uploadPayloadRate().toLong().coerceAtLeast(0L)
    val remaining = (totalWanted - done).coerceAtLeast(0L)
    val eta = if (dlRate > 0L && remaining > 0L) remaining / dlRate else if (remaining == 0L) 0L else -1L

    val peerList = getPeers(infoHash)
    val utpPeers = peerList.count { it.isUtp }
    val tcpPeers = peerList.count { !it.isUtp }
    val handshakePeers = peerList.count { it.isHandshakeComplete }
    val extensionPeers = peerList.count { it.supportsExtensions }
    val trackers = getTrackers(infoHash)

    val isPrivNullable = isPrivateTorrentNullable(th)
    val flags = getFlags(infoHash)
    val rawFlags = th.getFlags()
    val effDht =
        if (isPrivNullable == true) false
        else currentConfig.dhtEnabled && !rawFlags.and_(TorrentFlags.DISABLE_DHT).non_zero()
    val effPex =
        if (isPrivNullable == true) false
        else currentConfig.pexEnabled && !rawFlags.and_(TorrentFlags.DISABLE_PEX).non_zero()
    val effLsd =
        if (isPrivNullable == true) false
        else currentConfig.lsdEnabled && !rawFlags.and_(TorrentFlags.DISABLE_LSD).non_zero()

    val (mappedStatus, stallReason) = mapStatusAndStall(infoHash, st, dlRate, trackers, isPrivNullable)
    val assessment =
        SourceAvailabilityEngine.assess(
            SourceAvailabilityInput(
                torrentStatus = mappedStatus,
                metadataReceived = hasMetadata,
                isPrivateTorrent = isPrivNullable,
                downloadedBytes = done,
                downloadSpeedBytesPerSec = dlRate,
                connectedPeers = st.numPeers(),
                connectedSeeds = st.numSeeds(),
                knownPeers = maxOf(st.listPeers(), st.numPeers()),
                trackers = trackers,
                sessionDhtEnabled = currentConfig.dhtEnabled,
                sessionDhtRunning = sessionManager.isRunning && sessionManager.isDhtRunning,
                sessionDhtNodes = if (sessionManager.isRunning) sessionManager.dhtNodes() else 0L,
                effectiveDhtEnabled = effDht,
                effectivePexEnabled = effPex,
                effectiveLsdEnabled = effLsd,
                networkConnected = networkAvailable,
            )
        )
    val nativeErr =
        if (st.errorCode().isError) st.errorCode().message
        else lastNativeErrorByHash[infoHash]
    val nativeErrCode =
        if (st.errorCode().isError) st.errorCode().value
        else lastNativeErrorCodeByHash[infoHash]
    val handleId = runCatching { th.swig().id() }.getOrElse { handleIdByHash[infoHash] ?: 0L }
    if (handleId != 0L) handleIdByHash[infoHash] = handleId

    return TorrentStatsSnapshot(
        infoHash = infoHash,
        name = st.name().ifBlank { ti?.name() ?: infoHash },
        status = mappedStatus,
        progress = st.progress().coerceIn(0f, 1f),
        totalSize = totalWanted,
        downloadedBytes = done,
        uploadedBytes = st.allTimeUpload(),
        downloadSpeedBytesPerSec = dlRate,
        uploadSpeedBytesPerSec = ulRate,
        etaSeconds = eta,
        seeds = st.numSeeds(),
        peers = st.numPeers(),
        totalSeeds = st.listSeeds(),
        totalPeers = st.listPeers(),
        completedPieces = st.numPieces(),
        totalPieces = ti?.numPieces() ?: 0,
        pieceLength = ti?.pieceLength() ?: 0,
        wastedBytes = st.totalRedundantBytes(),
        hashFailedBytes = st.totalFailedBytes(),
        files = files,
        flags = flags,
        trackers = trackers,
        peerList = peerList,
        errorMessage = if (st.errorCode().isError) st.errorCode().message else null,
        stallReason = stallReason,
        engineBackend = EngineBackendId.LEGACY_LIBTORRENT4J,
        engineVersion = getEngineVersion(),
        metadataReceived = hasMetadata,
        metadataElapsedMs = elapsedMetaMs,
        tcpPeersCount = tcpPeers,
        utpPeersCount = utpPeers,
        lastNativeError = nativeErr,
        handleId = handleId,
        handleGeneration = handleGenerationByHash[infoHash] ?: 1,
        handleCreateCount = handleCreateCountByHash[infoHash] ?: 1,
        handleRemoveCount = handleRemoveCountByHash[infoHash] ?: 0,
        handshakeCompletePeersCount = handshakePeers,
        extensionCapablePeersCount = extensionPeers,
        metadataRequestsCount = null,
        metadataResponsesCount = null,
        lastNativeErrorCode = nativeErrCode,
        lastNativeErrorCategory = lastNativeErrorCategoryByHash[infoHash],
        recoveryLevel = 0,
        isPrivateTorrent = isPrivNullable,
        authorizedTrackerRequired = assessment.authorizedTrackerRequired,
        effectiveDhtEnabled = assessment.effectiveDhtEnabled,
        effectivePexEnabled = assessment.effectivePexEnabled,
        effectiveLsdEnabled = assessment.effectiveLsdEnabled,
        trackerErrorClassification = assessment.trackerErrorClassification,
        sourceAvailabilityStatus = assessment.status,
        trackerMinIntervalSec = assessment.minIntervalSec,
        trackerNextAnnounceSec = assessment.nextAnnounceSec,
        totalTrackerFailuresCount = totalTrackerFailuresByHash[infoHash] ?: 0,
    )
  }

  private fun mapStatusAndStall(
      infoHash: String,
      st: LibTorrentStatus,
      dlRateBytesPerSec: Long,
      trackers: List<TrackerInfo> = emptyList(),
      isPrivate: Boolean? = null,
  ): Pair<TorrentStatus, StallReason> {
    if (st.errorCode().isError) {
      val msg = st.errorCode().message.lowercase(Locale.ROOT)
      return if (msg.contains("space") || msg.contains("disk") || msg.contains("read-only") || msg.contains("permission") || msg.contains("i/o")) {
        TorrentStatus.DISK_ERROR to StallReason.DISK_IO_SLOW
      } else {
        TorrentStatus.FAILED to StallReason.TRACKERS_UNREACHABLE
      }
    }

    val isPaused = st.flags().and_(TorrentFlags.PAUSED).non_zero()
    if (isPaused) {
      stallSinceMs.remove(infoHash)
      return TorrentStatus.PAUSED to StallReason.NONE
    }

    if (!networkAvailable && !st.isFinished) {
      return TorrentStatus.WAITING_FOR_NETWORK to StallReason.NO_NETWORK
    }

    val hasWorkingTracker = trackers.any { it.status == TrackerStatus.WORKING }
    val allAuthRejected = TrackerIntelligenceEngine.areAllTrackersAuthRejected(trackers)
    val anyAuthRejected =
        trackers.any {
          it.status == TrackerStatus.FAILED &&
              (it.isAuthRejected ||
                  TrackerIntelligenceEngine.isAuthAccessRejected(it.errorClassification))
        }
    val accessDeniedPriority =
        (allAuthRejected || (isPrivate == true && anyAuthRejected)) &&
            st.numPeers() == 0 &&
            st.numSeeds() == 0
    val dhtAllowedForTask = currentConfig.dhtEnabled && isPrivate != true
    val dhtNodes = if (sessionManager.isRunning) sessionManager.dhtNodes() else 0L

    return when (st.state()) {
      LibTorrentStatus.State.CHECKING_FILES,
      LibTorrentStatus.State.CHECKING_RESUME_DATA -> TorrentStatus.CHECKING_FILES to StallReason.NONE
      LibTorrentStatus.State.DOWNLOADING_METADATA -> {
        val startedAt = metadataStartMs.getOrPut(infoHash) { System.currentTimeMillis() }
        val metaElapsed = System.currentTimeMillis() - startedAt
        when {
          accessDeniedPriority ->
              TorrentStatus.WAITING_FOR_PEERS to StallReason.TRACKER_ACCESS_DENIED
          dhtAllowedForTask && dhtNodes == 0L && st.numPeers() == 0 && !hasWorkingTracker ->
              TorrentStatus.BOOTSTRAPPING_DHT to StallReason.WAITING_DHT_BOOTSTRAP
          metaElapsed >= 45_000L && st.numPeers() == 0 ->
              TorrentStatus.FETCHING_METADATA to StallReason.METADATA_TIMEOUT
          else -> TorrentStatus.FETCHING_METADATA to StallReason.NONE
        }
      }
      LibTorrentStatus.State.FINISHED -> TorrentStatus.COMPLETED to StallReason.NONE
      LibTorrentStatus.State.SEEDING ->
          if (st.isFinished) TorrentStatus.SEEDING to StallReason.NONE
          else TorrentStatus.DOWNLOADING to StallReason.NONE
      LibTorrentStatus.State.DOWNLOADING -> {
        if (dlRateBytesPerSec > 0L) {
          stallSinceMs.remove(infoHash)
          TorrentStatus.DOWNLOADING to StallReason.NONE
        } else {
          val startedStall = stallSinceMs.getOrPut(infoHash) { System.currentTimeMillis() }
          val elapsed = System.currentTimeMillis() - startedStall
          when {
            accessDeniedPriority ->
                TorrentStatus.WAITING_FOR_PEERS to StallReason.TRACKER_ACCESS_DENIED
            st.numPeers() == 0 && st.numSeeds() == 0 && dhtAllowedForTask && dhtNodes == 0L && !hasWorkingTracker ->
                TorrentStatus.BOOTSTRAPPING_DHT to StallReason.WAITING_DHT_BOOTSTRAP
            st.numPeers() == 0 && st.numSeeds() == 0 && elapsed >= 6_000L ->
                TorrentStatus.WAITING_FOR_PEERS to
                    if (trackers.isNotEmpty() && trackers.all { it.status == TrackerStatus.FAILED }) {
                      StallReason.TRACKERS_UNREACHABLE
                    } else {
                      StallReason.ZERO_SEEDS_AVAILABLE
                    }
            st.numPeers() == 0 && st.numSeeds() == 0 ->
                TorrentStatus.FINDING_PEERS to StallReason.NONE
            elapsed >= 15_000L ->
                TorrentStatus.STALLED to
                    if (st.numPeers() > 0 && st.numSeeds() == 0) StallReason.ZERO_SEEDS_AVAILABLE
                    else StallReason.PEERS_CHOKED
            else -> TorrentStatus.DOWNLOADING to StallReason.NONE
          }
        }
      }
      else -> if (st.isFinished) TorrentStatus.COMPLETED to StallReason.NONE else TorrentStatus.QUEUED to StallReason.NONE
    }
  }

  private fun buildMetadataPreview(
      th: TorrentHandle,
      ti: TorrentInfo,
      magnetUri: String?,
      fallbackTrackers: List<String>,
  ): MagnetMetadataPreview {
    val infoHash = ti.infoHash().toHex().lowercase(Locale.ROOT)
    val files = extractFiles(ti)
    val torrentBytes = extractTorrentBytes(ti)
    val infoTrackers = torrentBytes?.let(::extractTrackersFromInfo).orEmpty()
    val handleTrackers = runCatching { th.trackers().map { it.url() } }.getOrDefault(emptyList())
    val mergedTrackers = (infoTrackers + handleTrackers + fallbackTrackers).distinct()
    val specVersion =
        if (torrentBytes != null) TorrentVersionDetector.detectFromTorrentBytes(torrentBytes)
        else if (!magnetUri.isNullOrBlank()) TorrentVersionDetector.detectFromMagnet(magnetUri)
        else com.irq.torrent.core.model.TorrentSpecVersion.V1
    val isPrivate = runCatching { ti.swig().priv() }.getOrDefault(false)
    return MagnetMetadataPreview(
        infoHash = infoHash,
        name = ti.name().ifBlank { th.getName().ifBlank { infoHash } },
        totalSize = ti.totalSize(),
        files = files,
        trackers = mergedTrackers,
        torrentBytes = torrentBytes,
        magnetUri = magnetUri ?: makeMagnetUri(ti, mergedTrackers),
        specVersion = specVersion,
        isPrivate = isPrivate,
    )
  }

  private fun extractTorrentBytes(ti: TorrentInfo): ByteArray? =
      runCatching {
        val span = ti.swig().get_info_section()
        val size = span.size().toInt()
        if (size <= 0) return@runCatching null
        val infoBytes = ByteArray(size) { i -> span.at(i.toLong()) }
        val root = org.libtorrent4j.swig.entry()
        root.set(
            "info",
            org.libtorrent4j.swig.entry.from_preformatted_bytes(Vectors.bytes2byte_vector(infoBytes)),
        )
        Vectors.byte_vector2bytes(root.bencode())
      }.getOrNull()

  private fun extractTrackersFromInfo(torrentBytes: ByteArray): List<String> =
      runCatching {
        val root = org.libtorrent4j.swig.bdecode_node()
        val error = error_code()
        if (org.libtorrent4j.swig.bdecode_node.bdecode(Vectors.bytes2byte_vector(torrentBytes), root, error) != 0) {
          return@runCatching emptyList<String>()
        }
        val announce = root.dict_find_string_value_ex("announce").takeIf { it.isNotBlank() }
        val tiers = root.dict_find_list_ex("announce-list")
        val tierUrls = if (tiers.type() == org.libtorrent4j.swig.bdecode_node.type_t.list_t) {
          (0 until tiers.list_size()).flatMap { tierIndex ->
            val tier = tiers.list_at(tierIndex)
            if (tier.type() != org.libtorrent4j.swig.bdecode_node.type_t.list_t) emptyList()
            else (0 until tier.list_size()).mapNotNull { index ->
              tier.list_string_value_at_ex(index).takeIf { it.isNotBlank() }
            }
          }
        } else emptyList()
        (listOfNotNull(announce) + tierUrls).distinct()
      }.getOrDefault(emptyList())

  private fun makeMagnetUri(ti: TorrentInfo, trackers: List<String>): String {
    val hash = ti.infoHash().toHex().lowercase(Locale.ROOT)
    val name = java.net.URLEncoder.encode(ti.name(), "UTF-8")
    val trackerArgs = trackers.joinToString("") { "&tr=${java.net.URLEncoder.encode(it, "UTF-8")}" }
    return "magnet:?xt=urn:btih:$hash&dn=$name$trackerArgs"
  }

  private fun extractFiles(ti: TorrentInfo): List<TorrentFileItem> {
    val storage = ti.files()
    val count = ti.numFiles()
    return (0 until count).map { idx ->
      val rawPath = storage.filePath(idx)
      val safePath = PathSanitizer.sanitizeRelativePath(rawPath).getOrThrow()
      val name = safePath.substringAfterLast('/')
      val size = storage.fileSize(idx)
      TorrentFileItem(
          index = idx,
          path = safePath,
          name = name,
          size = size,
          downloadedBytes = 0L,
          priority = FilePriority.NORMAL,
      )
    }
  }

  private fun extractFilesWithProgress(th: TorrentHandle, ti: TorrentInfo?): List<TorrentFileItem> {
    if (ti == null || !ti.isValid) return emptyList()
    val storage = ti.files()
    val count = ti.numFiles()
    val fileProgress = runCatching { th.fileProgress(TorrentHandle.PIECE_GRANULARITY) }.getOrNull()
    val priorities = runCatching { th.filePriorities() }.getOrNull()

    return (0 until count).map { idx ->
      val rawPath = storage.filePath(idx)
      val safePath = PathSanitizer.sanitizeRelativePath(rawPath).getOrElse { "invalid_$idx" }
      val size = storage.fileSize(idx)
      val done = fileProgress?.getOrNull(idx)?.coerceIn(0L, size) ?: 0L
      val prio =
          when (priorities?.getOrNull(idx)) {
            Priority.IGNORE -> FilePriority.IGNORE
            Priority.LOW -> FilePriority.LOW
            Priority.SIX, Priority.TOP_PRIORITY -> FilePriority.HIGH
            else -> FilePriority.NORMAL
          }
      TorrentFileItem(
          index = idx,
          path = safePath,
          name = safePath.substringAfterLast('/'),
          size = size,
          downloadedBytes = done,
          priority = prio,
      )
    }
  }

  private fun mapPriorities(priorities: List<FilePriority>, count: Int): Array<Priority> {
    val result = Priority.array(Priority.DEFAULT, count)
    for (i in 0 until minOf(priorities.size, count)) {
      result[i] =
          when (priorities[i]) {
            FilePriority.IGNORE -> Priority.IGNORE
            FilePriority.LOW -> Priority.LOW
            FilePriority.NORMAL -> Priority.DEFAULT
            FilePriority.HIGH -> Priority.TOP_PRIORITY
          }
    }
    return result
  }

  private fun buildSettingsPack(config: TorrentSessionConfig): SettingsPack {
    val sp = SettingsPack()
    sp.setBoolean(settings_pack.bool_types.enable_dht.swigValue(), config.dhtEnabled)
    sp.setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), config.lsdEnabled)
    sp.setBoolean(settings_pack.bool_types.enable_incoming_utp.swigValue(), config.utpEnabled)
    sp.setBoolean(settings_pack.bool_types.enable_outgoing_utp.swigValue(), config.utpEnabled)
    sp.setBoolean(settings_pack.bool_types.enable_incoming_tcp.swigValue(), config.tcpEnabled)
    sp.setBoolean(settings_pack.bool_types.enable_outgoing_tcp.swigValue(), config.tcpEnabled)
    sp.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
    sp.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
    sp.setBoolean(settings_pack.bool_types.enable_ip_notifier.swigValue(), false)
    sp.setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
    sp.setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true)
    sp.setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), true)
    sp.setBoolean(settings_pack.bool_types.validate_https_trackers.swigValue(), true)
    sp.setBoolean(settings_pack.bool_types.dont_count_slow_torrents.swigValue(), true)
    // Explicitly preserve BitTorrent extensions / ut_metadata and peer discovery behavior
    sp.setBoolean(settings_pack.bool_types.anonymous_mode.swigValue(), false)
    sp.setBoolean(settings_pack.bool_types.prefer_udp_trackers.swigValue(), true)
    sp.setBoolean(settings_pack.bool_types.seeding_outgoing_connections.swigValue(), true)
    sp.setBoolean(settings_pack.bool_types.listen_system_port_fallback.swigValue(), true)
    sp.setBoolean(settings_pack.bool_types.apply_ip_filter_to_trackers.swigValue(), false)
    sp.setBoolean(settings_pack.bool_types.dht_aggressive_lookups.swigValue(), true)
    sp.setBoolean(settings_pack.bool_types.dht_extended_routing_table.swigValue(), true)

    val maxActive = config.maxActiveDownloads.coerceIn(1, 20)
    sp.setInteger(settings_pack.int_types.connections_limit.swigValue(), config.maxConnections.coerceIn(20, 2000))
    sp.setInteger(settings_pack.int_types.active_downloads.swigValue(), maxActive)
    sp.setInteger(settings_pack.int_types.active_seeds.swigValue(), maxActive.coerceAtLeast(3))
    sp.setInteger(settings_pack.int_types.active_limit.swigValue(), (maxActive * 4).coerceAtLeast(24))
    sp.setInteger(settings_pack.int_types.active_dht_limit.swigValue(), 88)
    sp.setInteger(settings_pack.int_types.active_tracker_limit.swigValue(), 1600)
    sp.setInteger(settings_pack.int_types.active_lsd_limit.swigValue(), 60)
    // Allow up to 10 MiB metadata blobs (multi-file torrents easily exceed 2 MiB default)
    sp.setInteger(settings_pack.int_types.max_metadata_size.swigValue(), 10 * 1024 * 1024)
    sp.setInteger(settings_pack.int_types.min_announce_interval.swigValue(), 30)
    sp.setInteger(
        settings_pack.int_types.max_retry_port_bind.swigValue(),
        (config.listenPortEnd - config.listenPortStart).coerceIn(10, 50),
    )
    sp.setInteger(settings_pack.int_types.connection_speed.swigValue(), 30)
    sp.setInteger(settings_pack.int_types.peer_connect_timeout.swigValue(), 10)
    sp.setInteger(settings_pack.int_types.tracker_completion_timeout.swigValue(), 30)
    sp.setInteger(settings_pack.int_types.tracker_receive_timeout.swigValue(), 15)
    sp.setInteger(settings_pack.int_types.stop_tracker_timeout.swigValue(), 2)
    sp.setInteger(settings_pack.int_types.max_concurrent_http_announces.swigValue(), 24)
    sp.setInteger(settings_pack.int_types.aio_threads.swigValue(), 4)
    sp.setInteger(settings_pack.int_types.checking_mem_usage.swigValue(), 256)
    val alertMask =
        Alert.ERROR_NOTIFICATION
            .or_(Alert.PEER_NOTIFICATION)
            .or_(Alert.PORT_MAPPING_NOTIFICATION)
            .or_(Alert.STORAGE_NOTIFICATION)
            .or_(Alert.TRACKER_NOTIFICATION)
            .or_(Alert.STATUS_NOTIFICATION)
            .or_(Alert.DHT_NOTIFICATION)
            .or_(Alert.CONNECT_NOTIFICATION)
            .to_int()
    sp.setInteger(settings_pack.int_types.alert_mask.swigValue(), alertMask)
    sp.setInteger(
        settings_pack.int_types.download_rate_limit.swigValue(),
        if (config.downloadLimitKb <= 0) 0 else config.downloadLimitKb * 1024,
    )
    sp.setInteger(
        settings_pack.int_types.upload_rate_limit.swigValue(),
        if (config.uploadLimitKb <= 0) 0 else config.uploadLimitKb * 1024,
    )

    val port = if (config.listenPortStart <= 0) 0 else config.listenPortStart
    val interfaces =
        if (config.ipv6Enabled) {
          "0.0.0.0:$port,[::]:$port"
        } else {
          "0.0.0.0:$port"
        }
    sp.listenInterfaces(interfaces)
    sp.setString(
        settings_pack.string_types.dht_bootstrap_nodes.swigValue(),
        "dht.libtorrent.org:25401,router.bittorrent.com:6881,router.utorrent.com:6881,dht.transmissionbt.com:6881,dht.aelitis.com:6881",
    )
    return sp
  }

  private fun forceDhtAnnounceAllWaiting() {
    if (!sessionManager.isRunning || !currentConfig.dhtEnabled) return
    val handles = sessionManager.swig().get_torrents()
    for (i in 0 until handles.size.toInt()) {
      val th = TorrentHandle(handles.get(i))
      if (!th.isValid || isPrivateTorrent(th)) continue
      val hash = th.infoHash().toHex().lowercase(Locale.ROOT)
      if (userPausedHashes.contains(hash)) continue
      val st = th.status()
      val state = st.state()
      if (state == LibTorrentStatus.State.DOWNLOADING_METADATA ||
          (state == LibTorrentStatus.State.DOWNLOADING && st.numPeers() == 0)
      ) {
        runCatching { th.forceDHTAnnounce() }
      }
    }
  }

  private fun findHandle(infoHash: String): TorrentHandle? {
    if (!sessionManager.isRunning) return null
    val sha = runCatching { Sha1Hash.parseHex(infoHash) }.getOrNull() ?: return null
    val th = sessionManager.find(sha)
    return if (th != null && th.isValid) th else null
  }

  private fun refreshSessionHealth() {
    if (!sessionManager.isRunning) {
      _sessionHealth.value =
          SessionHealthSnapshot(
              isRunning = false,
              activeBackend = EngineBackendId.LEGACY_LIBTORRENT4J,
              engineVersion = getEngineVersion(),
              rustNativeLoaded = RustJniBridge.isAvailable(),
              lastSessionError = lastSessionError,
              lastNativeErrorCode = lastSessionErrorCode,
              lastNativeErrorCategory = lastSessionErrorCategory,
              alertListenerActive = listenerRegistered,
          )
      return
    }
    val now = System.currentTimeMillis()
    if (currentConfig.dhtEnabled && now - lastDhtStatsPollMs >= 2500L) {
      lastDhtStatsPollMs = now
      runCatching { sessionManager.swig().post_dht_stats() }
    }
    val stats = sessionManager.stats()
    val dhtNodes = sessionManager.dhtNodes()
    val endpoints = sessionManager.listenEndpoints()
    val ipv4Ep = endpoints.firstOrNull { !it.startsWith("[") && !it.contains("::") }
    val ipv6Ep = endpoints.firstOrNull { it.startsWith("[") || it.contains("::") }
    if (ipv4Ep != null) {
      listenBindOkIpv4 = true
    }
    val ipv4Bound = ipv4Ep != null || listenBindOkIpv4
    val ipv6Bound = ipv6Ep != null
    _sessionHealth.value =
        SessionHealthSnapshot(
            isRunning = true,
            isDhtRunning = sessionManager.isDhtRunning,
            dhtNodes = dhtNodes,
            totalDownloadRateBytesPerSec = stats.downloadRate(),
            totalUploadRateBytesPerSec = stats.uploadRate(),
            hasIncomingConnections = endpoints.isNotEmpty(),
            listenInterfaces =
                endpoints.joinToString(", ").ifBlank {
                  if (currentConfig.ipv6Enabled) "IPv4 + IPv6" else "IPv4 Only"
                },
            ipv4ListenPort = getListenPort(),
            ipv4SocketBound = ipv4Bound,
            ipv6SocketBound = ipv6Bound,
            ipv4BoundEndpoint = ipv4Ep,
            ipv6BoundEndpoint = ipv6Ep,
            ipv6Enabled = currentConfig.ipv6Enabled,
            dhtEnabled = currentConfig.dhtEnabled,
            pexEnabled = currentConfig.pexEnabled,
            tcpEnabled = currentConfig.tcpEnabled,
            utpEnabled = currentConfig.utpEnabled,
            activeBackend = EngineBackendId.LEGACY_LIBTORRENT4J,
            engineVersion = getEngineVersion(),
            rustNativeLoaded = RustJniBridge.isAvailable(),
            lastSessionError = lastSessionError,
            lsdEnabled = currentConfig.lsdEnabled,
            outgoingConnectionsEnabled = currentConfig.tcpEnabled || currentConfig.utpEnabled,
            maxConnections = currentConfig.maxConnections,
            ipFilterRuleCount = 0,
            networkBindingSummary =
                buildString {
                  append(if (ipv4Bound) "IPv4 bound" else "IPv4 unbound")
                  append(" | IPv6 ")
                  append(if (ipv6Bound) "bound" else if (currentConfig.ipv6Enabled) "unbound" else "disabled")
                },
            alertListenerActive = listenerRegistered,
            dhtLookupCount = dhtLookupCount,
            dhtRoutingBucketsCount = dhtRoutingBucketsCount,
            dhtStatsSummary =
                if (dhtStatsSummary == "Unavailable" && sessionManager.isDhtRunning) {
                  "activeLookups=$dhtLookupCount, routingBuckets=$dhtRoutingBucketsCount, nodes=$dhtNodes"
                } else {
                  dhtStatsSummary
                },
            lastNativeErrorCode = lastSessionErrorCode,
            lastNativeErrorCategory = lastSessionErrorCategory,
        )
  }

  private fun handleAlert(alert: Alert<*>) {
    when (alert.type()) {
      AlertType.SESSION_STATS -> {
        alert as SessionStatsAlert
        refreshSessionHealth()
        val nodes = _sessionHealth.value.dhtNodes
        if (nodes > 0L && !dhtBootstrapAnnounced) {
          dhtBootstrapAnnounced = true
          forceDhtAnnounceAllWaiting()
          _events.tryEmit(EngineEvent.DhtBootstrapped(nodes))
        }
        _events.tryEmit(EngineEvent.SessionStatsUpdated(_sessionHealth.value))
      }
      AlertType.DHT_BOOTSTRAP -> {
        alert as DhtBootstrapAlert
        dhtBootstrapAnnounced = true
        saveDhtStateLocked()
        runCatching { sessionManager.swig().post_dht_stats() }
        refreshSessionHealth()
        val nodes = sessionManager.dhtNodes()
        forceDhtAnnounceAllWaiting()
        _events.tryEmit(EngineEvent.DhtBootstrapped(nodes))
        _events.tryEmit(
            EngineEvent.EngineLog(
                infoHash = null,
                level = "INFO",
                category = "DHT",
                message = "DHT bootstrapped (nodes=$nodes)",
            )
        )
      }
      AlertType.DHT_STATS -> {
        val dAlert = alert as DhtStatsAlert
        dhtLookupCount = dAlert.activeRequests().size
        dhtRoutingBucketsCount = dAlert.routingTable().size
        val nodes = sessionManager.dhtNodes()
        dhtStatsSummary = "activeLookups=$dhtLookupCount, routingBuckets=$dhtRoutingBucketsCount, nodes=$nodes"
        refreshSessionHealth()
      }
      AlertType.DHT_ERROR -> {
        val dAlert = alert as DhtErrorAlert
        val msg = dAlert.error().message.ifBlank { "DHT error" }
        val ecVal = dAlert.error().value
        lastSessionError = "DHT: $msg"
        lastSessionErrorCode = ecVal
        lastSessionErrorCategory = "DHT"
        _events.tryEmit(EngineEvent.NativeError(null, "DHT", msg, ecVal))
      }
      AlertType.LISTEN_SUCCEEDED -> {
        val lAlert = alert as ListenSucceededAlert
        val port = lAlert.port()
        val iface = lAlert.address()?.toString() ?: "0.0.0.0"
        if (!iface.contains(':')) {
          listenBindOkIpv4 = true
        }
        refreshSessionHealth()
        _events.tryEmit(EngineEvent.ListenPortChanged(iface, port))
        _events.tryEmit(
            EngineEvent.EngineLog(
                infoHash = null,
                level = "INFO",
                category = "NETWORK",
                message = "Listening on $iface:$port (${lAlert.socketType()})",
            )
        )
      }
      AlertType.LISTEN_FAILED -> {
        val lAlert = alert as ListenFailedAlert
        val iface = lAlert.listenInterface() ?: ""
        val isIpv6Bind = iface.contains("::") || iface.contains(':')
        val msg = "$iface:${lAlert.port()} - ${lAlert.error().message}"
        val ecVal = lAlert.error().value
        if (isIpv6Bind && listenBindOkIpv4) {
          // Graceful IPv4-only fallback: do not mark session failed when IPv6 bind fails on IPv4-only networks
          _events.tryEmit(
              EngineEvent.EngineLog(
                  infoHash = null,
                  level = "INFO",
                  category = "NETWORK",
                  message = "IPv6 bind unavailable ($msg); continuing normally on IPv4",
              )
          )
        } else {
          lastSessionError = "Listen failed: $msg"
          lastSessionErrorCode = ecVal
          lastSessionErrorCategory = "NETWORK"
          _events.tryEmit(EngineEvent.NativeError(null, "NETWORK", lastSessionError!!, ecVal))
        }
      }
      AlertType.SESSION_ERROR -> {
        val sAlert = alert as SessionErrorAlert
        val msg = sAlert.error().message.ifBlank { "Session error" }
        val ecVal = sAlert.error().value
        lastSessionError = msg
        lastSessionErrorCode = ecVal
        lastSessionErrorCategory = "SESSION"
        _events.tryEmit(EngineEvent.NativeError(null, "SESSION", msg, ecVal))
      }
      AlertType.ADD_TORRENT -> {
        val aAlert = alert as AddTorrentAlert
        val th = aAlert.handle()
        if (aAlert.error().isError) {
          val msg = aAlert.error().message
          val ecVal = aAlert.error().value
          lastSessionError = msg
          lastSessionErrorCode = ecVal
          lastSessionErrorCategory = "ENGINE"
          _events.tryEmit(EngineEvent.NativeError(null, "ENGINE", "ADD_TORRENT error: $msg", ecVal))
          return
        }
        if (th.isValid) {
          val infoHash = th.infoHash().toHex().lowercase(Locale.ROOT)
          metadataStartMs.putIfAbsent(infoHash, System.currentTimeMillis())
          if (!previewOnlyHashes.contains(infoHash) && !userPausedHashes.contains(infoHash)) {
            th.unsetFlags(TorrentFlags.STOP_WHEN_READY)
            th.unsetFlags(TorrentFlags.UPLOAD_MODE)
            th.unsetFlags(TorrentFlags.PAUSED)
            th.setFlags(TorrentFlags.AUTO_MANAGED)
            applyDiscoveryFlags(th, isPrivateTorrent(th))
            th.resume()
          }
          _events.tryEmit(
              EngineEvent.EngineLog(
                  infoHash = infoHash,
                  level = "INFO",
                  category = "ENGINE",
                  message = "ADD_TORRENT confirmed (previewOnly=${previewOnlyHashes.contains(infoHash)}, handleId=${runCatching { th.swig().id() }.getOrDefault(0L)})",
              )
          )
        }
      }
      AlertType.METADATA_RECEIVED -> {
        val mAlert = alert as MetadataReceivedAlert
        val th = mAlert.handle()
        if (th.isValid) {
          val handleHash = th.infoHash().toHex().lowercase(Locale.ROOT)
          val ti = th.torrentFile()
          val tiHash = ti?.takeIf { it.isValid }?.infoHash()?.toHex()?.lowercase(Locale.ROOT)
          if (tiHash != null && tiHash != handleHash) {
            lastNativeErrorByHash[handleHash] = "Metadata InfoHash mismatch ($tiHash != $handleHash)"
            _events.tryEmit(
                EngineEvent.MetadataFailed(handleHash, "Metadata InfoHash mismatch: $tiHash")
            )
            return
          }
          val infoHash = handleHash
          val now = System.currentTimeMillis()
          metadataReceivedAtMs[infoHash] = now
          val startMs = metadataStartMs.getOrPut(infoHash) { now }
          val elapsedMs = (now - startMs).coerceAtLeast(0L)

          val torrentBytes = if (ti != null) extractTorrentBytes(ti) else null
          if (torrentBytes != null && torrentBytes.isNotEmpty()) {
            cachedMetadataBytesByHash[infoHash] = torrentBytes
          }

          val isPreview = previewOnlyHashes.contains(infoHash)
          if (!isPreview) {
            val isPrivate = isPrivateTorrent(th)
            applyDiscoveryFlags(th, isPrivate)
            val pendingPrios = pendingFilePriorities.remove(infoHash)
            if (ti != null && pendingPrios != null && pendingPrios.isNotEmpty()) {
              runCatching { th.prioritizeFiles(mapPriorities(pendingPrios, ti.numFiles())) }
            }
            if (!userPausedHashes.contains(infoHash)) {
              th.unsetFlags(TorrentFlags.STOP_WHEN_READY)
              th.unsetFlags(TorrentFlags.UPLOAD_MODE)
              th.unsetFlags(TorrentFlags.PAUSED)
              th.setFlags(TorrentFlags.AUTO_MANAGED)
              th.resume()
            }
            th.saveResumeData(TorrentHandle.SAVE_INFO_DICT)
          }

          val files =
              runCatching { if (ti != null) extractFiles(ti) else emptyList() }
                  .getOrElse { err ->
                    _events.tryEmit(EngineEvent.StorageError(infoHash, "METADATA", err.message ?: "Unsafe path"))
                    emptyList()
                  }
          val name = ti?.name()?.ifBlank { th.getName() } ?: th.getName()
          val totalSize = ti?.totalSize() ?: 0L

          pendingMetadataPreviews[infoHash]?.let { deferred ->
            if (ti != null && ti.isValid) {
              val preview =
                  buildMetadataPreview(
                      th = th,
                      ti = ti,
                      magnetUri = null,
                      fallbackTrackers = magnetSourceTrackers[infoHash].orEmpty(),
                  )
              deferred.complete(preview)
            }
          }

          if (!isPreview) {
            _events.tryEmit(
                EngineEvent.MetadataReceived(
                    infoHash = infoHash,
                    name = name,
                    totalSize = totalSize,
                    files = files,
                    torrentBytes = torrentBytes,
                    elapsedMs = elapsedMs,
                )
            )
          }
        }
      }
      AlertType.METADATA_FAILED -> {
        val mAlert = alert as MetadataFailedAlert
        val infoHash = extractInfoHash(mAlert)
        if (infoHash != null) {
          val ec = mAlert.getError()
          val reason = ec.message.ifBlank { "Metadata exchange failed from peer" }
          lastNativeErrorByHash[infoHash] = reason
          lastNativeErrorCodeByHash[infoHash] = ec.value
          lastNativeErrorCategoryByHash[infoHash] = "METADATA"
          _events.tryEmit(EngineEvent.MetadataFailed(infoHash, reason))
        }
      }
      AlertType.PEER_CONNECT -> {
        val pAlert = alert as PeerConnectAlert
        val infoHash = extractInfoHash(pAlert) ?: return
        val ep = runCatching { pAlert.endpoint().toString() }.getOrDefault("peer")
        _events.tryEmit(
            EngineEvent.EngineLog(
                infoHash = infoHash,
                level = "DEBUG",
                category = "PEER",
                message = "Peer connected: $ep",
            )
        )
      }
      AlertType.PEER_ERROR -> {
        val pAlert = alert as PeerErrorAlert
        val infoHash = extractInfoHash(pAlert) ?: return
        val ec = pAlert.error()
        val msg = ec.message.ifBlank { "Peer socket error" }
        val op = pAlert.operation().nativeName()
        val ep = runCatching { pAlert.endpoint().toString() }.getOrDefault("peer")
        lastNativeErrorCodeByHash[infoHash] = ec.value
        lastNativeErrorCategoryByHash[infoHash] = "PEER:$op"
        _events.tryEmit(
            EngineEvent.PeerConnectionError(
                infoHash = infoHash,
                endpoint = ep,
                operation = op,
                errorCode = ec.value,
                message = msg,
            )
        )
      }
      AlertType.PEER_DISCONNECTED -> {
        val pAlert = alert as PeerDisconnectedAlert
        val infoHash = extractInfoHash(pAlert) ?: return
        val ec = pAlert.error()
        if (ec.isError) {
          val ep = runCatching { pAlert.endpoint().toString() }.getOrDefault("peer")
          _events.tryEmit(
              EngineEvent.PeerConnectionError(
                  infoHash = infoHash,
                  endpoint = ep,
                  operation = pAlert.operation().nativeName(),
                  errorCode = ec.value,
                  message = "${ec.message} (reason=${pAlert.reason()})",
              )
          )
        }
      }
      AlertType.TORRENT_ERROR -> {
        val tAlert = alert as TorrentErrorAlert
        val infoHash = extractInfoHash(tAlert) ?: return
        val ec = tAlert.error()
        val msg = ec.message.ifBlank { "Torrent native error" }
        lastNativeErrorByHash[infoHash] = msg
        lastNativeErrorCodeByHash[infoHash] = ec.value
        lastNativeErrorCategoryByHash[infoHash] = "ENGINE"
        _events.tryEmit(EngineEvent.NativeError(infoHash, "ENGINE", msg, ec.value))
      }
      AlertType.STATE_CHANGED -> {
        val sAlert = alert as StateChangedAlert
        val infoHash = extractInfoHash(sAlert) ?: return
        if (previewOnlyHashes.contains(infoHash)) return
        val th = sAlert.handle()
        val status = if (th.isValid) mapStatusAndStall(infoHash, th.status(), 0L).first else TorrentStatus.QUEUED
        _events.tryEmit(EngineEvent.StateChanged(infoHash, status, sAlert.getState().name))
      }
      AlertType.PIECE_FINISHED -> {
        val pAlert = alert as PieceFinishedAlert
        val th = pAlert.handle()
        if (th.isValid) {
          val infoHash = th.infoHash().toHex().lowercase(Locale.ROOT)
          val st = th.status()
          val totalPieces = th.torrentFile()?.numPieces() ?: 0
          stallSinceMs.remove(infoHash)
          lastNativeErrorByHash.remove(infoHash)
          lastNativeErrorCodeByHash.remove(infoHash)
          lastNativeErrorCategoryByHash.remove(infoHash)
          if (!previewOnlyHashes.contains(infoHash) &&
              pAlert.pieceIndex() % 10 == 0 &&
              th.needSaveResumeData()) {
            runCatching { th.saveResumeData(TorrentHandle.SAVE_INFO_DICT) }
          }
          _events.tryEmit(
              EngineEvent.PieceFinished(infoHash, pAlert.pieceIndex(), st.numPieces(), totalPieces)
          )
        }
      }
      AlertType.TORRENT_FINISHED -> {
        val fAlert = alert as TorrentFinishedAlert
        val th = fAlert.handle()
        if (th.isValid) {
          val infoHash = th.infoHash().toHex().lowercase(Locale.ROOT)
          if (!previewOnlyHashes.contains(infoHash)) {
            th.saveResumeData(TorrentHandle.SAVE_INFO_DICT)
            _events.tryEmit(EngineEvent.TorrentFinished(infoHash))
          }
        }
      }
      AlertType.TORRENT_CHECKED -> {
        val cAlert = alert as TorrentCheckedAlert
        val th = cAlert.handle()
        if (th.isValid) {
          val infoHash = th.infoHash().toHex().lowercase(Locale.ROOT)
          if (!previewOnlyHashes.contains(infoHash)) {
            _events.tryEmit(EngineEvent.TorrentChecked(infoHash, th.status().progress()))
          }
        }
      }
      AlertType.SAVE_RESUME_DATA -> {
        val rAlert = alert as SaveResumeDataAlert
        val th = rAlert.handle()
        if (th.isValid) {
          val infoHash = th.infoHash().toHex().lowercase(Locale.ROOT)
          if (!previewOnlyHashes.contains(infoHash)) {
            val bytes =
                runCatching { AddTorrentParams.writeResumeDataBuf(rAlert.params()) }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
              _events.tryEmit(EngineEvent.SaveResumeData(infoHash, bytes))
            }
          }
        }
      }
      AlertType.TRACKER_ANNOUNCE -> {
        val tAlert = alert as TrackerAnnounceAlert
        val infoHash = extractInfoHash(tAlert) ?: return
        val url = tAlert.trackerUrl() ?: "unknown"
        val map = trackerMessages.getOrPut(infoHash) { ConcurrentHashMap() }
        map.putIfAbsent(url, TrackerStatus.UPDATING to "Announcing...")
      }
      AlertType.TRACKER_ERROR -> {
        val tAlert = alert as TrackerErrorAlert
        val infoHash = extractInfoHash(tAlert) ?: return
        val url = tAlert.trackerUrl() ?: "unknown"
        val safeUrl = TrackerPrivacySanitizer.sanitizeUrl(url)
        val now = System.currentTimeMillis()
        val map = trackerMessages.getOrPut(infoHash) { ConcurrentHashMap() }
        val ec = tAlert.error()
        val rawErrMsg = tAlert.errorMessage().orEmpty()
        val msg =
            when {
              rawErrMsg.isNotBlank() && ec.message.isNotBlank() && !rawErrMsg.contains(ec.message, ignoreCase = true) ->
                  "$rawErrMsg (${ec.message})"
              rawErrMsg.isNotBlank() -> rawErrMsg
              ec.message.isNotBlank() -> ec.message
              else -> "Tracker error (${ec.value})"
            }
        val isPriv = runCatching { isPrivateTorrentNullable(tAlert.handle()) }.getOrNull()
        val classification =
            TrackerIntelligenceEngine.classifyTrackerError(msg, ec.value, isPriv)
        map[url] = TrackerStatus.FAILED to msg
        val failMap = trackerFailureCounts.getOrPut(infoHash) { ConcurrentHashMap() }
        failMap[url] = tAlert.timesInRow()
        trackerLastFailureMs.getOrPut(infoHash) { ConcurrentHashMap() }[url] = now
        trackerErrorClassifications.getOrPut(infoHash) { ConcurrentHashMap() }[url] = classification
        trackerErrorCodes.getOrPut(infoHash) { ConcurrentHashMap() }[url] = ec.value
        captureTrackerMinInterval(infoHash, tAlert.handle(), url, now)
        totalTrackerFailuresByHash[infoHash] = (totalTrackerFailuresByHash[infoHash] ?: 0) + 1
        lastNativeErrorByHash[infoHash] = "Tracker $safeUrl: ${TrackerPrivacySanitizer.sanitizeText(msg)}"
        lastNativeErrorCodeByHash[infoHash] = ec.value
        lastNativeErrorCategoryByHash[infoHash] = "TRACKER:${classification.name}"
        _events.tryEmit(
            EngineEvent.TrackerError(
                infoHash = infoHash,
                trackerUrl = url,
                message = msg,
                fails = tAlert.timesInRow(),
                errorCode = ec.value,
                classification = classification,
            )
        )
      }
      AlertType.TRACKER_WARNING -> {
        val tAlert = alert as TrackerWarningAlert
        val infoHash = extractInfoHash(tAlert) ?: return
        val url = tAlert.trackerUrl() ?: "unknown"
        val map = trackerMessages.getOrPut(infoHash) { ConcurrentHashMap() }
        val msg = tAlert.warningMessage()
        map[url] = TrackerStatus.WORKING to msg
        _events.tryEmit(EngineEvent.TrackerWarning(infoHash, url, msg))
      }
      AlertType.TRACKER_REPLY -> {
        val tAlert = alert as TrackerReplyAlert
        val infoHash = extractInfoHash(tAlert) ?: return
        val url = tAlert.trackerUrl() ?: "unknown"
        val now = System.currentTimeMillis()
        val map = trackerMessages.getOrPut(infoHash) { ConcurrentHashMap() }
        map[url] = TrackerStatus.WORKING to "OK (${tAlert.numPeers()} peers)"
        trackerFailureCounts[infoHash]?.remove(url)
        trackerErrorClassifications[infoHash]?.remove(url)
        trackerErrorCodes[infoHash]?.remove(url)
        trackerLastSuccessMs.getOrPut(infoHash) { ConcurrentHashMap() }[url] = now
        captureTrackerMinInterval(infoHash, tAlert.handle(), url, now)
        _events.tryEmit(EngineEvent.TrackerReply(infoHash, url, tAlert.numPeers()))
      }
      AlertType.FILE_ERROR -> {
        val fAlert = alert as FileErrorAlert
        val infoHash = extractInfoHash(fAlert) ?: return
        val ec = fAlert.error()
        val msg = ec.message
        lastNativeErrorByHash[infoHash] = msg
        lastNativeErrorCodeByHash[infoHash] = ec.value
        lastNativeErrorCategoryByHash[infoHash] = "STORAGE"
        _events.tryEmit(
            EngineEvent.StorageError(
                infoHash = infoHash,
                operation = fAlert.operation().name,
                message = msg,
            )
        )
      }
      AlertType.HASH_FAILED -> {
        val hAlert = alert as HashFailedAlert
        val infoHash = extractInfoHash(hAlert) ?: return
        _events.tryEmit(EngineEvent.HashFailed(infoHash, hAlert.pieceIndex()))
      }
      else -> Unit
    }
  }

  private fun extractInfoHash(alert: TorrentAlert<*>): String? =
      runCatching {
        val th = alert.handle()
        if (th.isValid) th.infoHash().toHex().lowercase(Locale.ROOT) else null
      }.getOrNull()

  private fun captureTrackerMinInterval(
      infoHash: String,
      th: TorrentHandle,
      url: String,
      nowMs: Long,
  ) {
    if (!th.isValid) return
    runCatching {
      val entry = th.trackers().firstOrNull { it.url() == url } ?: return
      val epMinRaw =
          entry.endpoints().firstOrNull()?.swig()?.get_infohash_v1()?.get_min_announce() ?: return
      if (remainingAnnounceSeconds(epMinRaw) > 0L) {
        val sec = remainingAnnounceSeconds(epMinRaw).coerceAtMost(86_400L)
        trackerMinIntervalSecCache.getOrPut(infoHash) { ConcurrentHashMap() }[url] = sec
      }
    }
  }

  private fun computeMaxRemainingMinAnnounceSec(th: TorrentHandle, nowMs: Long): Long {
    if (!th.isValid) return 0L
    return runCatching {
      th.trackers()
          .mapNotNull { entry ->
            val epMin = entry.endpoints().firstOrNull()?.swig()?.get_infohash_v1()?.get_min_announce()
            if (epMin != null && remainingAnnounceSeconds(epMin) > 0L) {
              remainingAnnounceSeconds(epMin).coerceAtMost(86_400L)
            } else {
              null
            }
          }
          .maxOrNull() ?: 0L
    }.getOrDefault(0L)
  }

  private fun remainingAnnounceSeconds(nativeDeadlineMs: Long): Long {
    val remainingMs = nativeDeadlineMs - System.nanoTime() / 1_000_000L
    return if (remainingMs > 0L) (remainingMs + 999L) / 1_000L else 0L
  }
}
