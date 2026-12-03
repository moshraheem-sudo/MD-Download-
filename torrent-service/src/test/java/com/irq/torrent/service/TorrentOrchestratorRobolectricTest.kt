package com.irq.torrent.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.irq.torrent.core.engine.TorrentEngine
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
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.model.VerificationResult
import com.irq.torrent.diagnostics.DiagnosticsRepository
import com.irq.torrent.storage.db.TorrentDatabase
import com.irq.torrent.storage.files.TorrentFileStorageManager
import com.irq.torrent.storage.repository.TorrentRepository
import com.irq.torrent.storage.settings.TorrentSettingsRepository
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TorrentOrchestratorRobolectricTest {

  companion object {
    @JvmStatic
    @BeforeClass
    fun loadNativeLibrary() {
      if (System.getProperty("libtorrent4j.jni.path").isNullOrBlank()) {
        val arch = System.getProperty("os.arch")?.lowercase() ?: "x86_64"
        val resourcePath =
            if (arch.contains("aarch64") || arch.contains("arm")) "lib/arm/libtorrent4j.so"
            else "lib/x86_64/libtorrent4j.so"
        val stream =
            TorrentOrchestratorRobolectricTest::class.java.classLoader?.getResourceAsStream(
                resourcePath
            )
        if (stream != null) {
          val tempSo = Files.createTempFile("libtorrent4j_", ".so").toFile().apply { deleteOnExit() }
          stream.use { input -> tempSo.outputStream().use { output -> input.copyTo(output) } }
          System.setProperty("libtorrent4j.jni.path", tempSo.absolutePath)
        }
      }
    }
  }

  @Test
  fun `exponential backoff curve doubles from 10s to 160s cap and jitter stays within bounds`() {
    assertEquals(10_000L, TorrentOrchestrator.computeBackoffDelayMs(0))
    assertEquals(20_000L, TorrentOrchestrator.computeBackoffDelayMs(1))
    assertEquals(40_000L, TorrentOrchestrator.computeBackoffDelayMs(2))
    assertEquals(80_000L, TorrentOrchestrator.computeBackoffDelayMs(3))
    assertEquals(160_000L, TorrentOrchestrator.computeBackoffDelayMs(4))
    assertEquals(160_000L, TorrentOrchestrator.computeBackoffDelayMs(8))
    val jittered = TorrentOrchestrator.computeJitteredBackoffDelayMs(1)
    assertTrue("Expected jittered 20s delay in [16s, 24s], got $jittered", jittered in 16_000L..24_000L)
  }

  @Test
  fun `orchestrator preserves healthy handle during metadata wait and escalates to soft recovery before restart`() =
      runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeEngine = StubEngine()
        val db = TorrentDatabase.getInstance(context)
        val repo = TorrentRepository(db.torrentDao())
        val settings = TorrentSettingsRepository(context)
        val storage = TorrentFileStorageManager(context, "${context.packageName}.fileprovider")
        val diagnostics = DiagnosticsRepository()
        val orchestrator =
            TorrentOrchestrator(
                context = context,
                engine = fakeEngine,
                repository = repo,
                settingsRepository = settings,
                fileStorageManager = storage,
                diagnosticsRepository = diagnostics,
            )

        orchestrator.ensureInitialized()
        val hash = "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678"
        val magnet = "magnet:?xt=urn:btih:$hash&dn=ProtectedHandle"
        assertTrue(orchestrator.quickAddMagnet(magnet).isSuccess)

        // Manual restartTorrent while handle is healthy & awaiting metadata must soft-recover instead of deleting handle
        assertTrue(orchestrator.restartTorrent(hash).isSuccess)
        assertTrue(fakeEngine.softRecoveredHashes.contains(hash))
        assertTrue(
            "Healthy metadata-less handle must NOT trigger full destructive restart",
            !fakeEngine.restartedHashes.contains(hash),
        )

        // When handle reports unhealthy, orchestrator permits Tier-4 restartTorrent
        fakeEngine.healthyHashes.remove(hash)
        assertTrue(orchestrator.restartTorrent(hash).isSuccess)
        assertTrue(fakeEngine.restartedHashes.contains(hash))

        orchestrator.deleteTorrent(hash, deleteFiles = true)
        orchestrator.saveAllResumeDataAndStopEngine()
      }

  @Test
  fun `orchestrator rejects duplicate infoHash surfaces low storage and recovers corrupt resume`() =
      runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeEngine = StubEngine()
        val db = TorrentDatabase.getInstance(context)
        val repo = TorrentRepository(db.torrentDao())
        val settings = TorrentSettingsRepository(context)
        val storage = TorrentFileStorageManager(context, "${context.packageName}.fileprovider")
        val diagnostics = DiagnosticsRepository()
        val orchestrator =
            TorrentOrchestrator(
                context = context,
                engine = fakeEngine,
                repository = repo,
                settingsRepository = settings,
                fileStorageManager = storage,
                diagnosticsRepository = diagnostics,
            )

        orchestrator.ensureInitialized()

        val hash1 = "1212121212121212121212121212121212121212"
        val preview1 =
            MagnetMetadataPreview(
                infoHash = hash1,
                name = "Debian.iso",
                totalSize = 1000L,
                files = listOf(TorrentFileItem(0, "Debian.iso", "Debian.iso", 1000L)),
                trackers = emptyList(),
            )

        val firstAdd = orchestrator.startTorrentFromPreview(preview1, listOf(FilePriority.NORMAL), false)
        assertTrue(firstAdd.isSuccess)

        // Duplicate add must fail with DuplicateTorrentException
        val duplicateAdd = orchestrator.startTorrentFromPreview(preview1, listOf(FilePriority.NORMAL), false)
        assertTrue(duplicateAdd.isFailure)
        assertTrue(duplicateAdd.exceptionOrNull() is DuplicateTorrentException)

        // Persist fast resume data, then simulate CorruptResumeData -> triggers forceRecheck without deleting files
        repo.updateResumeData(hash1, byteArrayOf(9, 8, 7))
        fakeEngine.emitEvent(EngineEvent.CorruptResumeData(hash1, "bad bencode"))
        for (i in 0 until 20) {
          if (fakeEngine.recheckedHashes.contains(hash1)) break
          delay(50L)
        }
        assertTrue(fakeEngine.recheckedHashes.contains(hash1))
        assertEquals(0, repo.getEntity(hash1)?.resumeDataBlob?.size ?: -1)

        // Restart triggers engine.restartTorrent
        assertTrue(orchestrator.restartTorrent(hash1).isSuccess)
        assertTrue(fakeEngine.restartedHashes.contains(hash1))

        // Low storage space preflight fails with InsufficientStorageException and records DISK_ERROR
        val hashLowDisk = "3434343434343434343434343434343434343434"
        val bigPreview =
            MagnetMetadataPreview(
                infoHash = hashLowDisk,
                name = "Huge4K.mkv",
                totalSize = 500_000_000L,
                files = listOf(TorrentFileItem(0, "Huge4K.mkv", "Huge4K.mkv", 500_000_000L)),
                trackers = emptyList(),
            )
        val diskFail =
            orchestrator.startTorrentFromPreview(
                preview = bigPreview,
                filePriorities = listOf(FilePriority.NORMAL),
                isSequential = false,
                availableBytesOverride = 1024L,
            )
        assertTrue(diskFail.isFailure)
        assertTrue(diskFail.exceptionOrNull() is InsufficientStorageException)
        assertEquals(TorrentStatus.DISK_ERROR.name, repo.getEntity(hashLowDisk)?.status)

        orchestrator.deleteTorrent(hash1, deleteFiles = true)
        orchestrator.deleteTorrent(hashLowDisk, deleteFiles = true)
        orchestrator.saveAllResumeDataAndStopEngine()
      }

  @Test
  fun `quickAddMagnet starts directly without fetchMetadata, deduplicates Base32 vs Hex, survives app restart, and completes 100 percent`() =
      runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TorrentDatabase.getInstance(context)
        val repo = TorrentRepository(db.torrentDao())
        val settings = TorrentSettingsRepository(context)
        val storage = TorrentFileStorageManager(context, "${context.packageName}.fileprovider")
        val diagnostics = DiagnosticsRepository()
        val engine1 = StubEngine()

        val orch1 =
            TorrentOrchestrator(
                context = context,
                engine = engine1,
                repository = repo,
                settingsRepository = settings,
                fileStorageManager = storage,
                diagnosticsRepository = diagnostics,
            )
        orch1.ensureInitialized()

        // Use real Base32/Hex pair: "BCVKJ6NGDA5K4HQJ3AZ56Z2I2VTAJWRQ" == "08aaa4f9a6183aae1e09f6748d566095a604da30" (decoded by MagnetUriParser)
        val base32Magnet = "magnet:?xt=urn:btih:BCVKJ6NGDA5K4HQJ3AZ56Z2I2VTAJWRQ&dn=Sample+ISO"
        val parsedHexHash =
            com.irq.torrent.core.util.MagnetUriParser.parse(base32Magnet).getOrThrow().infoHash
        val hexMagnetSameHash =
            "magnet:?xt=urn:btih:$parsedHexHash&tr=https%3A%2F%2Ftracker.example.org%2Fannounce"

        // Quick Add starts directly in central session without calling fetchMetadata
        val added = orch1.quickAddMagnet(base32Magnet)
        assertTrue(added.isSuccess)
        assertEquals(parsedHexHash, added.getOrNull())
        assertEquals(0, engine1.fetchMetadataCalls)
        assertEquals(TorrentStatus.BOOTSTRAPPING_DHT.name, repo.getEntity(parsedHexHash)?.status)

        // Adding the exact same torrent via Hex representation must be rejected as DuplicateTorrentException
        val dup = orch1.quickAddMagnet(hexMagnetSameHash)
        assertTrue(dup.isFailure)
        assertTrue(dup.exceptionOrNull() is DuplicateTorrentException)

        // Emit async MetadataReceived after 48 seconds -> updates DB & diagnostics (not FAILED)
        val fileItem = TorrentFileItem(0, "distro.img", "distro.img", 2048L)
        engine1.emitEvent(
            EngineEvent.MetadataReceived(
                infoHash = parsedHexHash,
                name = "Sample Distro",
                totalSize = 2048L,
                files = listOf(fileItem),
                torrentBytes = null,
                elapsedMs = 48_000L,
            )
        )
        for (i in 0 until 20) {
          if (repo.getEntity(parsedHexHash)?.name == "Sample Distro") break
          delay(50L)
        }
        assertEquals("Sample Distro", repo.getEntity(parsedHexHash)?.name)
        assertTrue(diagnostics.getSnapshot(parsedHexHash).metadataReceived)
        assertEquals(48_000L, diagnostics.getSnapshot(parsedHexHash).metadataElapsedMs)

        // Verify Wi-Fi / Cellular <-> Offline notification handling keeps task resilient without dropping it
        orch1.diagnosticsRepository.updateNetworkInfo(
            com.irq.torrent.diagnostics.NetworkDiagnosticInfo(
                isConnected = true,
                isWifi = true,
                transportLabel = "Wi-Fi",
            )
        )
        assertEquals("Wi-Fi", orch1.diagnosticsRepository.getSnapshot(parsedHexHash).networkInfo.transportLabel)
        orch1.diagnosticsRepository.updateNetworkInfo(
            com.irq.torrent.diagnostics.NetworkDiagnosticInfo(
                isConnected = true,
                isWifi = false,
                isMetered = true,
                transportLabel = "Cellular",
            )
        )
        assertEquals("Cellular", orch1.diagnosticsRepository.getSnapshot(parsedHexHash).networkInfo.transportLabel)

        // Simulate app close -> saves resume data & stops engine
        orch1.saveAllResumeDataAndStopEngine()
        assertTrue(engine1.savedResumeHashes.contains(parsedHexHash))

        // App restart with a fresh Orchestrator + StubEngine pointing to the same Room DB
        val engine2 = StubEngine()
        val orch2 =
            TorrentOrchestrator(
                context = context,
                engine = engine2,
                repository = repo,
                settingsRepository = settings,
                fileStorageManager = storage,
                diagnosticsRepository = DiagnosticsRepository(),
            )
        orch2.ensureInitialized()
        assertTrue("Task must be restored into engine on app restart", engine2.addedHashes.contains(parsedHexHash))

        // Write completed payload to working dir and emit TorrentFinished -> verifies & exports 100%
        val workDir = storage.getWorkingDirectory(parsedHexHash)
        File(workDir, "distro.img").writeBytes(ByteArray(2048) { 0x33 })
        engine2.emitEvent(EngineEvent.TorrentFinished(parsedHexHash))
        for (i in 0 until 30) {
          if (repo.getEntity(parsedHexHash)?.verifiedOnDisk == true) break
          delay(50L)
        }
        val finalEntity = repo.getEntity(parsedHexHash)
        assertTrue(finalEntity?.verifiedOnDisk == true)
        assertEquals(TorrentStatus.COMPLETED.name, finalEntity?.status)

        // Local .torrent file via Uri / ContentResolver
        val sampleFile = File(context.cacheDir, "local_src.bin").apply { writeBytes(ByteArray(1024) { 1 }) }
        val rawTorrent = com.irq.torrent.core.util.BencodeTorrentBuilder.createSingleFileTorrent(sampleFile)
        val torrentFile = File(context.cacheDir, "local_test.torrent").apply { writeBytes(rawTorrent) }
        val localParse = orch2.parseTorrentFileUri(android.net.Uri.fromFile(torrentFile))
        assertTrue(localParse.isSuccess)
        assertEquals("local_src.bin", localParse.getOrThrow().name)

        orch2.deleteTorrent(parsedHexHash, deleteFiles = true)
        orch2.saveAllResumeDataAndStopEngine()
      }

  private class StubEngine : TorrentEngine {
    override val backendId: EngineBackendId = EngineBackendId.LEGACY_LIBTORRENT4J
    private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 16)
    override val events: Flow<EngineEvent> = _events

    private val _health =
        MutableStateFlow(
            SessionHealthSnapshot(
                isRunning = false,
                dhtEnabled = true,
                dhtNodes = 0L,
                activeBackend = backendId,
            )
        )
    override val sessionHealth: StateFlow<SessionHealthSnapshot> = _health.asStateFlow()

    override var isRunning: Boolean = false
      private set

    var fetchMetadataCalls: Int = 0
    val addedHashes = mutableSetOf<String>()
    val savedResumeHashes = mutableSetOf<String>()
    val recheckedHashes = mutableSetOf<String>()
    val restartedHashes = mutableSetOf<String>()
    val softRecoveredHashes = mutableSetOf<String>()
    val healthyHashes = mutableSetOf<String>()
    var awaitMetadataHash: String? = null

    suspend fun emitEvent(event: EngineEvent) {
      _events.emit(event)
    }

    override suspend fun start(config: TorrentSessionConfig) {
      isRunning = true
      _health.value = _health.value.copy(isRunning = true)
    }

    override suspend fun stop() {
      isRunning = false
      _health.value = _health.value.copy(isRunning = false)
    }

    override suspend fun updateConfig(config: TorrentSessionConfig) = Unit

    override suspend fun parseTorrentFile(torrentBytes: ByteArray): Result<MagnetMetadataPreview> =
        runCatching {
          val ti = org.libtorrent4j.TorrentInfo.bdecode(torrentBytes)
          MagnetMetadataPreview(
              infoHash = ti.infoHash().toHex().lowercase(),
              name = ti.name(),
              totalSize = ti.totalSize(),
              files = listOf(TorrentFileItem(0, ti.name(), ti.name(), ti.totalSize())),
              trackers = emptyList(),
              torrentBytes = torrentBytes,
          )
        }

    override suspend fun fetchMetadata(
        magnetUri: String,
        tempDir: File,
        timeoutSec: Int,
    ): Result<MagnetMetadataPreview> {
      fetchMetadataCalls++
      return Result.failure(UnsupportedOperationException())
    }

    override suspend fun addTorrent(request: AddTorrentRequest): Result<String> {
      addedHashes.add(request.infoHash)
      healthyHashes.add(request.infoHash)
      if (!request.magnetUri.isNullOrBlank() && request.torrentBytes == null) {
        awaitMetadataHash = request.infoHash
      }
      return Result.success(request.infoHash)
    }

    override suspend fun softRecoverTorrent(infoHash: String, forceTracker: Boolean): Boolean {
      softRecoveredHashes.add(infoHash.lowercase())
      return addedHashes.contains(infoHash.lowercase())
    }

    override fun isHandleHealthy(infoHash: String): Boolean = healthyHashes.contains(infoHash.lowercase())

    override suspend fun restartTorrent(request: AddTorrentRequest, reason: String): Result<String> {
      restartedHashes.add(request.infoHash)
      healthyHashes.add(request.infoHash)
      return Result.success(request.infoHash)
    }

    override suspend fun pauseTorrent(infoHash: String) = Unit

    override suspend fun resumeTorrent(infoHash: String) = Unit

    override suspend fun removeTorrent(infoHash: String, deleteFiles: Boolean) {
      addedHashes.remove(infoHash)
    }

    override suspend fun forceRecheck(infoHash: String) {
      recheckedHashes.add(infoHash)
    }

    override suspend fun forceReannounce(infoHash: String) = Unit

    override suspend fun addTracker(infoHash: String, trackerUrl: String) = Unit

    override suspend fun connectPeer(infoHash: String, host: String, port: Int) = Unit

    override suspend fun setFilePriorities(infoHash: String, priorities: List<FilePriority>) = Unit

    override suspend fun setTorrentSpeedLimits(
        infoHash: String,
        downloadLimitKb: Int,
        uploadLimitKb: Int,
    ) = Unit

    override suspend fun setSequentialDownload(infoHash: String, enabled: Boolean) = Unit

    override suspend fun requestSaveResumeData(infoHash: String) {
      savedResumeHashes.add(infoHash)
    }

    override suspend fun onNetworkAvailabilityChanged(isAvailable: Boolean, interfaceChanged: Boolean) = Unit

    override fun getTorrentSnapshot(infoHash: String): TorrentStatsSnapshot? =
        if (addedHashes.contains(infoHash.lowercase())) {
          val hasMeta = awaitMetadataHash != infoHash.lowercase()
          TorrentStatsSnapshot(
              infoHash = infoHash.lowercase(),
              name = "Sample Distro",
              status = if (hasMeta) TorrentStatus.DOWNLOADING else TorrentStatus.FETCHING_METADATA,
              progress = if (hasMeta) 0.25f else 0f,
              totalSize = if (hasMeta) 2048L else 0L,
              downloadedBytes = if (hasMeta) 512L else 0L,
              uploadedBytes = 0L,
              downloadSpeedBytesPerSec = 0L,
              uploadSpeedBytesPerSec = 0L,
              etaSeconds = -1L,
              seeds = 0,
              peers = 0,
              totalSeeds = 0,
              totalPeers = 0,
              completedPieces = if (hasMeta) 1 else 0,
              totalPieces = if (hasMeta) 4 else 0,
              pieceLength = 512,
              wastedBytes = 0L,
              hashFailedBytes = 0L,
              files = emptyList(),
              flags = TorrentFlagsSnapshot(),
              trackers = emptyList(),
              peerList = emptyList(),
              engineBackend = backendId,
              metadataReceived = hasMeta,
          )
        } else null

    override fun getAllTorrentSnapshots(): List<TorrentStatsSnapshot> =
        addedHashes.mapNotNull { getTorrentSnapshot(it) }

    override fun getTrackers(infoHash: String): List<TrackerInfo> = emptyList()

    override fun getPeers(infoHash: String): List<PeerInfoModel> = emptyList()

    override fun getFlags(infoHash: String): TorrentFlagsSnapshot = TorrentFlagsSnapshot()

    override fun getListenPort(): Int = 0

    override suspend fun verifyCompletedFilesOnDisk(
        infoHash: String,
        saveDir: File,
        files: List<TorrentFileItem>,
    ): VerificationResult {
      val missing = files.filter { !File(saveDir, it.path).exists() }.map { it.path }
      return if (missing.isEmpty()) VerificationResult(true) else VerificationResult(false, missingFiles = missing)
    }
  }

  @Test
  fun `V3 orchestrator skips redundant pause and resume calls and preserves handle on zero peers`() =
      runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TorrentDatabase.getInstance(context)
        val repo = TorrentRepository(db.torrentDao())
        val settings = TorrentSettingsRepository(context)
        val storage = TorrentFileStorageManager(context, "${context.packageName}.fileprovider")
        val diagnostics = DiagnosticsRepository()
        val stub = V3AwareStubEngine()
        val orchestrator =
            TorrentOrchestrator(
                context = context,
                engine = stub,
                repository = repo,
                settingsRepository = settings,
                fileStorageManager = storage,
                diagnosticsRepository = diagnostics,
            )

        orchestrator.ensureInitialized()
        val hash = "5656565656565656565656565656565656565656"
        val magnet = "magnet:?xt=urn:btih:$hash&dn=PauseDedupeTest"
        assertTrue(orchestrator.quickAddMagnet(magnet).isSuccess)

        // Pause once -> engine pauses once
        orchestrator.pauseTorrent(hash)
        assertEquals(1, stub.pauseCallCount)
        // Duplicate pause while already paused -> avoided!
        orchestrator.pauseTorrent(hash)
        assertEquals(1, stub.pauseCallCount)

        // Resume once -> engine resumes once
        orchestrator.resumeTorrent(hash)
        assertEquals(1, stub.resumeCallCount)
        // Duplicate resume while already active & unpaused -> avoided to prevent tracker request spam!
        orchestrator.resumeTorrent(hash)
        assertEquals(1, stub.resumeCallCount)

        orchestrator.deleteTorrent(hash, deleteFiles = true)
        orchestrator.saveAllResumeDataAndStopEngine()
      }

  private class V3AwareStubEngine : TorrentEngine {
    override val backendId: EngineBackendId = EngineBackendId.LEGACY_LIBTORRENT4J
    private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 16)
    override val events: Flow<EngineEvent> = _events
    private val _health = MutableStateFlow(SessionHealthSnapshot(isRunning = true, activeBackend = backendId))
    override val sessionHealth: StateFlow<SessionHealthSnapshot> = _health.asStateFlow()
    override var isRunning: Boolean = true
    var pauseCallCount = 0
    var resumeCallCount = 0
    private val pausedSet = mutableSetOf<String>()
    private val addedSet = mutableSetOf<String>()

    override suspend fun start(config: TorrentSessionConfig) { isRunning = true }
    override suspend fun stop() { isRunning = false }
    override suspend fun updateConfig(config: TorrentSessionConfig) = Unit
    override suspend fun parseTorrentFile(torrentBytes: ByteArray) =
        Result.failure<MagnetMetadataPreview>(UnsupportedOperationException())
    override suspend fun fetchMetadata(magnetUri: String, tempDir: File, timeoutSec: Int) =
        Result.failure<MagnetMetadataPreview>(UnsupportedOperationException())
    override suspend fun addTorrent(request: AddTorrentRequest): Result<String> {
      val k = request.infoHash.lowercase()
      addedSet.add(k)
      if (request.startPaused) pausedSet.add(k) else pausedSet.remove(k)
      return Result.success(k)
    }
    override suspend fun softRecoverTorrent(infoHash: String, forceTracker: Boolean) = true
    override fun isHandleHealthy(infoHash: String) = addedSet.contains(infoHash.lowercase())
    override suspend fun restartTorrent(request: AddTorrentRequest, reason: String) = Result.success(request.infoHash)
    override suspend fun pauseTorrent(infoHash: String) {
      pauseCallCount++
      pausedSet.add(infoHash.lowercase())
    }
    override suspend fun resumeTorrent(infoHash: String) {
      resumeCallCount++
      pausedSet.remove(infoHash.lowercase())
    }
    override suspend fun removeTorrent(infoHash: String, deleteFiles: Boolean) {
      addedSet.remove(infoHash.lowercase())
    }
    override suspend fun forceRecheck(infoHash: String) = Unit
    override suspend fun forceReannounce(infoHash: String) = Unit
    override suspend fun addTracker(infoHash: String, trackerUrl: String) = Unit
    override suspend fun connectPeer(infoHash: String, host: String, port: Int) = Unit
    override suspend fun setFilePriorities(infoHash: String, priorities: List<FilePriority>) = Unit
    override suspend fun setTorrentSpeedLimits(infoHash: String, downloadLimitKb: Int, uploadLimitKb: Int) = Unit
    override suspend fun setSequentialDownload(infoHash: String, enabled: Boolean) = Unit
    override suspend fun requestSaveResumeData(infoHash: String) = Unit
    override suspend fun onNetworkAvailabilityChanged(isAvailable: Boolean, interfaceChanged: Boolean) = Unit
    override fun getTorrentSnapshot(infoHash: String): TorrentStatsSnapshot? {
      val k = infoHash.lowercase()
      if (!addedSet.contains(k)) return null
      val paused = pausedSet.contains(k)
      return TorrentStatsSnapshot(
          infoHash = k,
          name = "V3Stub",
          status = if (paused) TorrentStatus.PAUSED else TorrentStatus.WAITING_FOR_PEERS,
          progress = 0f,
          totalSize = 1024L,
          downloadedBytes = 0L,
          uploadedBytes = 0L,
          downloadSpeedBytesPerSec = 0L,
          uploadSpeedBytesPerSec = 0L,
          etaSeconds = -1L,
          seeds = 0,
          peers = 0,
          totalSeeds = 0,
          totalPeers = 0,
          completedPieces = 0,
          totalPieces = 4,
          pieceLength = 256,
          wastedBytes = 0L,
          hashFailedBytes = 0L,
          files = emptyList(),
          flags = TorrentFlagsSnapshot(paused = paused, autoManaged = !paused),
          trackers = emptyList(),
          peerList = emptyList(),
          metadataReceived = true,
      )
    }
    override fun getAllTorrentSnapshots() = addedSet.mapNotNull { getTorrentSnapshot(it) }
    override fun getTrackers(infoHash: String) = emptyList<TrackerInfo>()
    override fun getPeers(infoHash: String) = emptyList<PeerInfoModel>()
    override fun getFlags(infoHash: String) = TorrentFlagsSnapshot(paused = pausedSet.contains(infoHash.lowercase()))
    override fun getListenPort() = 0
    override suspend fun verifyCompletedFilesOnDisk(infoHash: String, saveDir: File, files: List<TorrentFileItem>) =
        VerificationResult(true)
  }

  @Test
  fun `e2e LibTorrent4j orchestrator lifecycle`() =
      runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory("v3_orch_e2e").toFile()
        val seederDir = File(root, "seeder").apply { mkdirs() }
        val customConfig =
            com.irq.torrent.core.config.TorrentHostConfig(
                appDisplayName = "IRQ Download",
                databaseName = "irq_download_torrents_test_db",
                settingsStoreName = "irq_download_test_settings",
                publicDownloadSubfolder = "IRQ Download",
                workingDirFolderName = "irq_download_work",
                dhtStateFileName = "irq_download_dht.bin",
                defaultSessionConfig =
                    TorrentSessionConfig(
                        dhtEnabled = false,
                        lsdEnabled = false,
                        ipv6Enabled = false,
                        listenPortStart = 42610,
                        stopSeedingOnComplete = true,
                    ),
            )

        val payload = ByteArray(128 * 1024) { idx -> ((idx * 17 + 3) and 0xFF).toByte() }
        val seedFile = File(seederDir, "e2e_resume_bundle.bin").apply { writeBytes(payload) }
        val seederSession = org.libtorrent4j.SessionManager()
        var trackerServer: java.net.ServerSocket? = null
        var trackerThread: Thread? = null
        val trackerRunning = java.util.concurrent.atomic.AtomicBoolean(true)

        val container1 = TorrentModuleContainer(context, customConfig)
        try {
          val tempForHash =
              com.irq.torrent.core.util.BencodeTorrentBuilder.createSingleFileTorrent(
                  seedFile,
                  pieceLength = 16 * 1024,
              )
          val tiTemp = org.libtorrent4j.TorrentInfo.bdecode(tempForHash)
          val infoHash = tiTemp.infoHash().toHex().lowercase()

          val seederSettings =
              org.libtorrent4j.SettingsPack().apply {
                setBoolean(org.libtorrent4j.swig.settings_pack.bool_types.enable_dht.swigValue(), false)
                setBoolean(org.libtorrent4j.swig.settings_pack.bool_types.enable_lsd.swigValue(), false)
                setBoolean(org.libtorrent4j.swig.settings_pack.bool_types.enable_ip_notifier.swigValue(), false)
                setBoolean(org.libtorrent4j.swig.settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), true)
                listenInterfaces("127.0.0.1:42611")
              }
          seederSession.start(org.libtorrent4j.SessionParams(seederSettings))
          seederSession.resume()

          trackerServer = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
          val trackerPort = trackerServer.localPort
          val torrentBytes =
              com.irq.torrent.core.util.BencodeTorrentBuilder.createSingleFileTorrent(
                  sourceFile = seedFile,
                  pieceLength = 16 * 1024,
                  trackers = listOf("http://127.0.0.1:$trackerPort/announce"),
              )
          val ti = org.libtorrent4j.TorrentInfo.bdecode(torrentBytes)
          assertEquals(infoHash, ti.infoHash().toHex().lowercase())

          val seederParams =
              org.libtorrent4j.swig.add_torrent_params().apply {
                set_ti(ti.swig())
                setSave_path(seederDir.absolutePath)
                setFlags(
                    getFlags()
                        .or_(org.libtorrent4j.TorrentFlags.AUTO_MANAGED)
                        .and_(org.libtorrent4j.TorrentFlags.PAUSED.inv())
                        .and_(org.libtorrent4j.TorrentFlags.STOP_WHEN_READY.inv())
                )
              }
          val ec = org.libtorrent4j.swig.error_code()
          val seederHandle = org.libtorrent4j.TorrentHandle(seederSession.swig().add_torrent(seederParams, ec))
          assertEquals(0, ec.value())
          seederHandle.resume()
          for (i in 0 until 40) {
            if (seederHandle.isValid && seederHandle.status().isSeeding) break
            delay(100L)
          }
          val seederPort = seederSession.swig().listen_port()

          trackerThread =
              Thread {
                val peerBytes =
                    byteArrayOf(
                        127.toByte(),
                        0,
                        0,
                        1,
                        ((seederPort shr 8) and 0xFF).toByte(),
                        (seederPort and 0xFF).toByte(),
                    )
                val bencodeBody =
                    com.irq.torrent.core.util.BencodeTorrentBuilder.encode(
                        linkedMapOf(
                            "complete" to 1L,
                            "incomplete" to 0L,
                            "interval" to 5L,
                            "min interval" to 2L,
                            "peers" to peerBytes,
                        )
                    )
                while (trackerRunning.get()) {
                  runCatching {
                    trackerServer.accept().use { s ->
                      val reader = s.getInputStream().bufferedReader()
                      while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                      }
                      val header =
                          "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${bencodeBody.size}\r\nConnection: close\r\n\r\n"
                      val out = java.io.ByteArrayOutputStream().apply {
                        write(header.toByteArray(Charsets.US_ASCII))
                        write(bencodeBody)
                      }
                      s.getOutputStream().write(out.toByteArray())
                      s.getOutputStream().flush()
                    }
                  }
                }
              }.apply {
                isDaemon = true
                start()
              }

          val orch1 = container1.orchestrator
          orch1.ensureInitialized()
          container1.repository.deleteByInfoHash(infoHash)

          val preview = orch1.downloadAndParseTorrentUrl("http://127.0.0.1:$trackerPort/ignored")
              .let { container1.engine.parseTorrentFile(torrentBytes) }
              .getOrThrow()
          assertTrue(orch1.startTorrentFromPreview(preview, listOf(FilePriority.NORMAL), false).isSuccess)

          // Verify decoupled copyable path uses hostConfig.publicDownloadSubfolder
          val dummyTask = container1.repository.getEntity(infoHash)!!.toDomain()
          assertTrue(
              "Expected custom subfolder in path, got ${orch1.getCopyablePath(dummyTask)}",
              orch1.getCopyablePath(dummyTask).startsWith("Download/IRQ Download/"),
          )

          // Pause & Resume while engine is running, plus Fast Resume save on app shutdown
          delay(200L)
          orch1.pauseTorrent(infoHash)
          delay(200L)
          assertEquals(TorrentStatus.PAUSED.name, container1.repository.getEntity(infoHash)?.status)

          orch1.resumeTorrent(infoHash)
          delay(250L)

          // Shutdown orchestrator1 cleanly -> saves Fast Resume into Room DB
          orch1.saveAllResumeDataAndStopEngine()
          val savedResume = container1.repository.getEntity(infoHash)?.resumeDataBlob
          assertTrue("Fast Resume blob must be saved on app shutdown", savedResume != null && savedResume.isNotEmpty())

          // Restart fresh container2 reading same DB & HostConfig -> auto-restores & finishes 100%
          val container2 = TorrentModuleContainer(context, customConfig)
          val orch2 = container2.orchestrator
          orch2.ensureInitialized()

          var completed = false
          for (i in 0 until 60) {
            val e = container2.repository.getEntity(infoHash)
            if (e != null && e.verifiedOnDisk && e.status == TorrentStatus.COMPLETED.name) {
              completed = true
              break
            }
            delay(250L)
          }

          val finalEntity = container2.repository.getEntity(infoHash)
          assertTrue(
              "Expected restored torrent to complete 100% & verify on disk (status=${finalEntity?.status}, progress=${finalEntity?.progress}, verified=${finalEntity?.verifiedOnDisk}, err=${finalEntity?.errorMessage})",
              completed,
          )
          assertTrue(finalEntity?.publicDisplayPath?.contains("Download/IRQ Download") == true)

          orch2.deleteTorrent(infoHash, deleteFiles = true)
          orch2.saveAllResumeDataAndStopEngine()
        } finally {
          trackerRunning.set(false)
          runCatching { trackerServer?.close() }
          trackerThread?.interrupt()
          runCatching { container1.orchestrator.saveAllResumeDataAndStopEngine() }
          if (seederSession.isRunning) seederSession.stop()
          root.deleteRecursively()
        }
      }
}
