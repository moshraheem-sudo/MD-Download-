package com.irq.torrent.core

import com.irq.torrent.core.engine.EngineRouterTorrentEngine
import com.irq.torrent.core.engine.TorrentEngine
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
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.model.VerificationResult
import com.irq.torrent.core.util.PathSanitizer
import com.irq.torrent.core.util.TorrentVersionDetector
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineRouterAndSecurityTest {

  @Test
  fun `path sanitizer blocks traversal absolute drive and null byte attacks`() {
    assertTrue(PathSanitizer.sanitizeRelativePath("../etc/passwd").isFailure)
    assertTrue(PathSanitizer.sanitizeRelativePath("sub/../../secret.bin").isFailure)
    assertTrue(PathSanitizer.sanitizeRelativePath("/data/local/tmp/file").isFailure)
    assertTrue(PathSanitizer.sanitizeRelativePath("C:\\Windows\\system32\\cmd.exe").isFailure)
    assertTrue(PathSanitizer.sanitizeRelativePath("folder\u0000/bad.txt").isFailure)
    assertTrue(PathSanitizer.sanitizeRelativePath("   ").isFailure)

    val valid = PathSanitizer.sanitizeRelativePath("Show\\Season 1/episode01.mkv").getOrThrow()
    assertEquals("Show/Season 1/episode01.mkv", valid)

    val tempBase = Files.createTempDirectory("irq_path_test").toFile()
    try {
      val resolved = PathSanitizer.resolveSafely(tempBase, "Show/episode01.mkv").getOrThrow()
      assertTrue(resolved.canonicalPath.startsWith(tempBase.canonicalPath))
      assertTrue(PathSanitizer.resolveSafely(tempBase, "../outside.mkv").isFailure)
    } finally {
      tempBase.deleteRecursively()
    }
  }

  @Test
  fun `torrent version detector classifies v1 v2 and hybrid magnets and bencode`() {
    val v1Magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=V1"
    val v2Magnet = "magnet:?xt=urn:btmh:12200123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef&dn=V2"
    val hybridMagnet =
        "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&xt=urn:btmh:12200123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    assertEquals(TorrentSpecVersion.V1, TorrentVersionDetector.detectFromMagnet(v1Magnet))
    assertEquals(TorrentSpecVersion.V2, TorrentVersionDetector.detectFromMagnet(v2Magnet))
    assertEquals(TorrentSpecVersion.HYBRID, TorrentVersionDetector.detectFromMagnet(hybridMagnet))

    val bencodeV1 = "d4:infod4:name4:test6:pieces20:12345678901234567890ee".toByteArray(Charsets.ISO_8859_1)
    val bencodeV2 = "d4:infod12:meta versioni2e9:file treedeee".toByteArray(Charsets.ISO_8859_1)
    val bencodeHybrid =
        "d4:infod12:meta versioni2e9:file treede6:pieces20:12345678901234567890ee"
            .toByteArray(Charsets.ISO_8859_1)

    assertEquals(TorrentSpecVersion.V1, TorrentVersionDetector.detectFromTorrentBytes(bencodeV1))
    assertEquals(TorrentSpecVersion.V2, TorrentVersionDetector.detectFromTorrentBytes(bencodeV2))
    assertEquals(TorrentSpecVersion.HYBRID, TorrentVersionDetector.detectFromTorrentBytes(bencodeHybrid))
  }

  @Test
  fun `router assigns single exclusive engine owner per infoHash and falls back cleanly`() =
      runBlocking {
        val rustFake = FakeEngine(EngineBackendId.RUST_LIBRQBIT)
        val legacyFake = FakeEngine(EngineBackendId.LEGACY_LIBTORRENT4J)
        var rustAvailable = true

        val router =
            EngineRouterTorrentEngine(
                rustEngine = rustFake,
                legacyEngine = legacyFake,
                isRustNativeAvailable = { rustAvailable },
            )
        router.start(TorrentSessionConfig(engineBackendPreference = EngineBackendPreference.AUTO_PREFER_RUST))

        val hashV1 = "1111111111111111111111111111111111111111"
        val hashV2 = "2222222222222222222222222222222222222222"

        router.addTorrent(
            AddTorrentRequest(
                infoHash = hashV1,
                name = "v1.iso",
                saveDirectoryPath = "/tmp/v1",
                specVersion = TorrentSpecVersion.V1,
            )
        )
        router.addTorrent(
            AddTorrentRequest(
                infoHash = hashV2,
                name = "v2.iso",
                saveDirectoryPath = "/tmp/v2",
                specVersion = TorrentSpecVersion.V2,
            )
        )

        // V1 goes exclusively to Rust, pure V2 falls back exclusively to Legacy
        assertEquals(EngineBackendId.RUST_LIBRQBIT, router.getAssignedBackend(hashV1))
        assertEquals(EngineBackendId.LEGACY_LIBTORRENT4J, router.getAssignedBackend(hashV2))
        assertTrue(rustFake.addedHashes.contains(hashV1))
        assertTrue(!legacyFake.addedHashes.contains(hashV1))
        assertTrue(legacyFake.addedHashes.contains(hashV2))
        assertTrue(!rustFake.addedHashes.contains(hashV2))

        // Toggling preference to LEGACY still routes existing hashV1 controls to its owner,
        // while new v1 tasks route to Legacy
        router.updateConfig(
            TorrentSessionConfig(engineBackendPreference = EngineBackendPreference.LEGACY_LIBTORRENT4J)
        )
        router.pauseTorrent(hashV1)
        assertTrue(rustFake.pausedHashes.contains(hashV1))
        assertTrue(!legacyFake.pausedHashes.contains(hashV1))

        val hashNew = "3333333333333333333333333333333333333333"
        router.addTorrent(
            AddTorrentRequest(
                infoHash = hashNew,
                name = "legacy.iso",
                saveDirectoryPath = "/tmp/new",
                specVersion = TorrentSpecVersion.V1,
            )
        )
        assertEquals(EngineBackendId.LEGACY_LIBTORRENT4J, router.getAssignedBackend(hashNew))

        // When native .so is absent, AUTO_PREFER_RUST reports Legacy as active backend
        rustAvailable = false
        assertEquals(EngineBackendId.LEGACY_LIBTORRENT4J, router.selectPreferredSessionBackend())
      }

  private class FakeEngine(override val backendId: EngineBackendId) : TorrentEngine {
    private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 8)
    override val events: Flow<EngineEvent> = _events

    private val _health =
        MutableStateFlow(SessionHealthSnapshot(isRunning = false, activeBackend = backendId))
    override val sessionHealth: StateFlow<SessionHealthSnapshot> = _health.asStateFlow()

    override var isRunning: Boolean = false
      private set

    val addedHashes = mutableSetOf<String>()
    val pausedHashes = mutableSetOf<String>()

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
        Result.failure(UnsupportedOperationException())

    override suspend fun fetchMetadata(
        magnetUri: String,
        tempDir: File,
        timeoutSec: Int,
    ): Result<MagnetMetadataPreview> = Result.failure(UnsupportedOperationException())

    override suspend fun addTorrent(request: AddTorrentRequest): Result<String> {
      addedHashes.add(request.infoHash)
      return Result.success(request.infoHash)
    }

    override suspend fun restartTorrent(request: AddTorrentRequest, reason: String): Result<String> {
      addedHashes.add(request.infoHash)
      return Result.success(request.infoHash)
    }

    override suspend fun pauseTorrent(infoHash: String) {
      pausedHashes.add(infoHash)
    }

    override suspend fun resumeTorrent(infoHash: String) = Unit

    override suspend fun removeTorrent(infoHash: String, deleteFiles: Boolean) {
      addedHashes.remove(infoHash)
    }

    override suspend fun forceRecheck(infoHash: String) = Unit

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

    override suspend fun requestSaveResumeData(infoHash: String) = Unit

    override suspend fun onNetworkAvailabilityChanged(isAvailable: Boolean, interfaceChanged: Boolean) = Unit

    override fun getTorrentSnapshot(infoHash: String): TorrentStatsSnapshot? =
        if (addedHashes.contains(infoHash)) {
          TorrentStatsSnapshot(
              infoHash = infoHash,
              name = "fake",
              status = TorrentStatus.DOWNLOADING,
              progress = 0.1f,
              totalSize = 100L,
              downloadedBytes = 10L,
              uploadedBytes = 0L,
              downloadSpeedBytesPerSec = 0L,
              uploadSpeedBytesPerSec = 0L,
              etaSeconds = -1L,
              seeds = 0,
              peers = 0,
              totalSeeds = 0,
              totalPeers = 0,
              completedPieces = 1,
              totalPieces = 10,
              pieceLength = 10,
              wastedBytes = 0L,
              hashFailedBytes = 0L,
              files = emptyList(),
              flags = TorrentFlagsSnapshot(),
              trackers = emptyList(),
              peerList = emptyList(),
              engineBackend = backendId,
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
    ): VerificationResult = VerificationResult(true)
  }
}
