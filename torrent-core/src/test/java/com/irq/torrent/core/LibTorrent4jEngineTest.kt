package com.irq.torrent.core

import com.irq.torrent.core.engine.LibTorrent4jEngine
import com.irq.torrent.core.model.AddTorrentRequest
import com.irq.torrent.core.model.EngineEvent
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.TorrentFileItem
import com.irq.torrent.core.model.TorrentSessionConfig
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.util.BencodeTorrentBuilder
import com.irq.torrent.core.util.MagnetUriParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TcpEndpoint
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.settings_pack

class LibTorrent4jEngineTest {

  companion object {
    @JvmStatic
    @BeforeClass
    fun loadNativeLibrary() {
      if (System.getProperty("libtorrent4j.jni.path").isNullOrBlank()) {
        val arch = System.getProperty("os.arch")?.lowercase() ?: "x86_64"
        val resourcePath =
            if (arch.contains("aarch64") || arch.contains("arm")) "lib/arm/libtorrent4j.so"
            else "lib/x86_64/libtorrent4j.so"
        val stream = LibTorrent4jEngineTest::class.java.classLoader?.getResourceAsStream(resourcePath)
        if (stream != null) {
          val tempSo = Files.createTempFile("libtorrent4j_", ".so").toFile().apply { deleteOnExit() }
          stream.use { input -> tempSo.outputStream().use { output -> input.copyTo(output) } }
          System.setProperty("libtorrent4j.jni.path", tempSo.absolutePath)
        }
      }
    }
  }

  @Test
  fun `magnet parser supports hex and base32 infohashes, whitespace sanitization, multi-tracker and single-pass decoding`() {
    val hexMagnet =
        "  magnet:?xt=urn:btih:924CCD90360D43BE172A85F48B508E5DE9CFB4C1\n" +
            "  &dn=Ubuntu+24.04%20ISO\r\n" +
            "  &tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce\n" +
            "  &tr=https%3A%2F%2Ftracker.example.org%2Fannounce%3Fpass%3Da%2Bb%26k%3D%2525" +
            "  &tr=ftp%3A%2F%2Finvalid.example.org%2Fannounce"

    val parsedHex = MagnetUriParser.parse(hexMagnet).getOrThrow()
    assertEquals("924ccd90360d43be172a85f48b508e5de9cfb4c1", parsedHex.infoHash)
    assertEquals("Ubuntu 24.04 ISO", parsedHex.displayName)
    assertEquals(2, parsedHex.trackers.size)
    assertEquals("udp://tracker.opentrackr.org:1337/announce", parsedHex.trackers[0])
    // Single-pass decoding: '+' stays '+' inside tracker URL and %2525 decodes once to %25
    assertEquals("https://tracker.example.org/announce?pass=a+b&k=%25", parsedHex.trackers[1])
    assertTrue(parsedHex.invalidTrackers.contains("ftp://invalid.example.org/announce"))

    // 32-char Base32 hash ("BCVKJ6NGDA5K4HQJ3AZ56Z2I2VTAJWRQ")
    val base32Magnet = "magnet:?xt=urn:btih:BCVKJ6NGDA5K4HQJ3AZ56Z2I2VTAJWRQ&dn=TestBase32"
    val parsedB32 = MagnetUriParser.parse(base32Magnet).getOrThrow()
    assertEquals(40, parsedB32.infoHash.length)
    assertEquals("TestBase32", parsedB32.displayName)
  }

  @Test
  fun `verifyCompletedFilesOnDisk rejects missing or truncated files`() = runBlocking {
    val tempDir = Files.createTempDirectory("irq_verify_test").toFile()
    try {
      val engine = LibTorrent4jEngine()
      val testFile = File(tempDir, "sample.bin")
      testFile.writeBytes(ByteArray(1024) { 0x42 })

      val items = listOf(TorrentFileItem(index = 0, path = "sample.bin", name = "sample.bin", size = 1024L))
      val ok = engine.verifyCompletedFilesOnDisk("0123456789abcdef0123456789abcdef01234567", tempDir, items)
      assertTrue(ok.isValid)

      // Truncate file -> verification must fail
      testFile.writeBytes(ByteArray(512) { 0x42 })
      val badSize = engine.verifyCompletedFilesOnDisk("0123456789abcdef0123456789abcdef01234567", tempDir, items)
      assertFalse(badSize.isValid)
      assertTrue(badSize.sizeMismatches.isNotEmpty())

      // Delete file -> verification must fail
      testFile.delete()
      val missing = engine.verifyCompletedFilesOnDisk("0123456789abcdef0123456789abcdef01234567", tempDir, items)
      assertFalse(missing.isValid)
      assertTrue(missing.missingFiles.contains("sample.bin"))
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun `real libtorrent4j local seeder transfers verified file to leecher engine via torrent file`() =
      runBlocking {
        val root = Files.createTempDirectory("irq_p2p_test").toFile()
        val seederDir = File(root, "seeder").apply { mkdirs() }
        val leecherDir = File(root, "leecher").apply { mkdirs() }

        val seederSession = SessionManager()
        val leecherEngine = LibTorrent4jEngine()

        try {
          val payload = ByteArray(64 * 1024) { idx -> (idx % 251).toByte() }
          val seedFile = File(seederDir, "arch_legal_test.bin").apply { writeBytes(payload) }
          val torrentBytes = BencodeTorrentBuilder.createSingleFileTorrent(seedFile, pieceLength = 16 * 1024)
          val torrentInfo = TorrentInfo.bdecode(torrentBytes)
          val infoHash = torrentInfo.infoHash().toHex().lowercase()

          val seederSettings = SettingsPack().apply {
            setBoolean(settings_pack.bool_types.enable_dht.swigValue(), false)
            setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), false)
            setBoolean(settings_pack.bool_types.enable_ip_notifier.swigValue(), false)
            setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), true)
            listenInterfaces("127.0.0.1:41901")
          }
          seederSession.start(SessionParams(seederSettings))
          seederSession.resume()
          val seederHandle = addSeederTorrent(seederSession, torrentInfo, seederDir)
          for (i in 0 until 40) {
            if (seederHandle.isValid && seederHandle.status().isSeeding) break
            delay(100L)
          }

          leecherEngine.start(
              TorrentSessionConfig(
                  dhtEnabled = false,
                  lsdEnabled = false,
                  ipv6Enabled = false,
                  listenPortStart = 41902,
                  stopSeedingOnComplete = true, // Even with stopSeedingOnComplete=true, STOP_WHEN_READY must NOT stall download!
              )
          )
          val preview = leecherEngine.parseTorrentFile(torrentBytes).getOrThrow()
          assertEquals(infoHash, preview.infoHash)
          assertEquals(1, preview.files.size)

          val addedHash =
              leecherEngine
                  .addTorrent(
                      AddTorrentRequest(
                          infoHash = preview.infoHash,
                          name = preview.name,
                          torrentBytes = torrentBytes,
                          saveDirectoryPath = leecherDir.absolutePath,
                          filePriorities = listOf(FilePriority.NORMAL),
                          stopSeedingOnComplete = true,
                      )
                  )
                  .getOrThrow()
          assertEquals(infoHash, addedHash)

          val flags = leecherEngine.getFlags(infoHash)
          assertFalse("STOP_WHEN_READY must not be active during download", flags.stopWhenReady)
          assertFalse("UPLOAD_MODE must not be active during download", flags.uploadMode)

          val seederPort = seederSession.swig().listen_port()
          var verified = false
          for (attempt in 0 until 40) {
            val leecherPort = leecherEngine.getListenPort()
            if (seederPort > 0) leecherEngine.connectPeer(infoHash, "127.0.0.1", seederPort)
            if (leecherPort > 0) seederHandle.swig().connect_peer(TcpEndpoint("127.0.0.1", leecherPort).swig())
            val snap = leecherEngine.getTorrentSnapshot(infoHash)
            if (snap != null && snap.progress >= 1.0f) {
              val check = leecherEngine.verifyCompletedFilesOnDisk(infoHash, leecherDir, preview.files)
              if (check.isValid) {
                verified = true
                break
              }
            }
            delay(250L)
          }

          assertTrue("Expected full verified download via .torrent file", verified)
          val downloadedFile = File(leecherDir, "arch_legal_test.bin")
          assertTrue(downloadedFile.exists())
          assertTrue(downloadedFile.readBytes().contentEquals(payload))
        } finally {
          leecherEngine.stop()
          if (seederSession.isRunning) seederSession.stop()
          root.deleteRecursively()
        }
      }

  @Test
  fun `direct magnet link resolves metadata asynchronously via multi-tracker local HTTP tracker and completes 100 percent`() =
      runBlocking {
        val root = Files.createTempDirectory("irq_magnet_http_test").toFile()
        val seederDir = File(root, "seeder").apply { mkdirs() }
        val leecherDir = File(root, "leecher").apply { mkdirs() }

        val seederSession = SessionManager()
        val leecherEngine = LibTorrent4jEngine()
        val trackerRunning = AtomicBoolean(true)
        var trackerServer: ServerSocket? = null
        var trackerThread: Thread? = null

        try {
          val payload = ByteArray(48 * 1024) { idx -> ((idx * 7) % 253).toByte() }
          val seedFile = File(seederDir, "magnet_payload.bin").apply { writeBytes(payload) }
          val torrentBytes = BencodeTorrentBuilder.createSingleFileTorrent(seedFile, pieceLength = 16 * 1024)
          val torrentInfo = TorrentInfo.bdecode(torrentBytes)
          val infoHash = torrentInfo.infoHash().toHex().lowercase()

          val seederSettings = SettingsPack().apply {
            setBoolean(settings_pack.bool_types.enable_dht.swigValue(), false)
            setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), false)
            setBoolean(settings_pack.bool_types.enable_ip_notifier.swigValue(), false)
            setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), true)
            listenInterfaces("127.0.0.1:41911")
          }
          seederSession.start(SessionParams(seederSettings))
          seederSession.resume()
          val seederHandle = addSeederTorrent(seederSession, torrentInfo, seederDir)
          for (i in 0 until 40) {
            if (seederHandle.isValid && seederHandle.status().isSeeding) break
            delay(100L)
          }
          val seederPort = seederSession.swig().listen_port()

          // Start an embedded local HTTP BitTorrent tracker returning compact 127.0.0.1:seederPort peer
          trackerServer = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
          val trackerPort = trackerServer.localPort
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
                    BencodeTorrentBuilder.encode(
                        linkedMapOf(
                            "complete" to 1L,
                            "incomplete" to 0L,
                            "interval" to 5L,
                            "peers" to peerBytes,
                        )
                    )
                while (trackerRunning.get()) {
                  runCatching {
                    val socket = trackerServer.accept()
                    socket.use { s ->
                      val reader = s.getInputStream().bufferedReader()
                      while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                      }
                      val header =
                          "HTTP/1.1 200 OK\r\n" +
                              "Content-Type: text/plain\r\n" +
                              "Content-Length: ${bencodeBody.size}\r\n" +
                              "Connection: close\r\n\r\n"
                      val out = ByteArrayOutputStream().apply {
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

          // Build multi-tracker magnet URI with an unreachable tracker + working local HTTP tracker
          val magnetUri =
              "magnet:?xt=urn:btih:$infoHash&dn=MagnetPayload" +
                  "&tr=http%3A%2F%2F127.0.0.1%3A9%2Funreachable" +
                  "&tr=http%3A%2F%2F127.0.0.1%3A$trackerPort%2Fannounce"

          val metadataEvents = mutableListOf<EngineEvent.MetadataReceived>()
          leecherEngine.start(
              TorrentSessionConfig(
                  dhtEnabled = false,
                  lsdEnabled = false,
                  ipv6Enabled = false,
                  listenPortStart = 41912,
                  stopSeedingOnComplete = true,
              )
          )
          val eventCollector = launch {
            leecherEngine.events.filterIsInstance<EngineEvent.MetadataReceived>().collect {
              metadataEvents.add(it)
            }
          }

          // Direct Magnet add: MUST NOT block on fetchMetadata and MUST preserve both trackers
          val addedHash =
              leecherEngine
                  .addTorrent(
                      AddTorrentRequest(
                          infoHash = infoHash,
                          name = "MagnetPayload",
                          magnetUri = magnetUri,
                          saveDirectoryPath = leecherDir.absolutePath,
                          stopSeedingOnComplete = true,
                      )
                  )
                  .getOrThrow()
          assertEquals(infoHash, addedHash)

          val initialTrackers = leecherEngine.getTrackers(infoHash)
          assertEquals(2, initialTrackers.size)

          var completed = false
          var lastInfo = ""
          for (i in 0 until 60) {
            val snap = leecherEngine.getTorrentSnapshot(infoHash)
            if (snap != null) {
              lastInfo =
                  "status=${snap.status} meta=${snap.metadataReceived} prog=${snap.progress} peers=${snap.peers} flags=${snap.flags}"
              if (snap.metadataReceived) {
                assertFalse("After MetadataReceived, STOP_WHEN_READY must remain false", snap.flags.stopWhenReady)
                assertFalse("After MetadataReceived, UPLOAD_MODE must remain false", snap.flags.uploadMode)
                assertFalse("After MetadataReceived, PAUSED must remain false", snap.flags.paused)
              }
              if (snap.progress >= 1.0f) {
                val check = leecherEngine.verifyCompletedFilesOnDisk(infoHash, leecherDir, snap.files)
                if (check.isValid) {
                  completed = true
                  break
                }
              }
            }
            delay(250L)
          }

          eventCollector.cancel()
          assertTrue("Expected MetadataReceived event & 100% download via local HTTP tracker. Last: $lastInfo", completed)
          assertTrue("Expected async MetadataReceived event", metadataEvents.any { it.infoHash == infoHash })
          val downloadedFile = File(leecherDir, "magnet_payload.bin")
          assertTrue(downloadedFile.exists())
          assertTrue(downloadedFile.readBytes().contentEquals(payload))
        } finally {
          trackerRunning.set(false)
          runCatching { trackerServer?.close() }
          trackerThread?.interrupt()
          leecherEngine.stop()
          if (seederSession.isRunning) seederSession.stop()
          root.deleteRecursively()
        }
      }

  @Test
  fun `magnet without sources stays active across preview timeout, supports manual pause resume, and downloads when peer arrives late`() =
      runBlocking {
        val root = Files.createTempDirectory("irq_late_magnet_test").toFile()
        val seederDir = File(root, "seeder").apply { mkdirs() }
        val leecherDir = File(root, "leecher").apply { mkdirs() }
        val tempMetaDir = File(root, "meta").apply { mkdirs() }

        val seederSession = SessionManager()
        val leecherEngine = LibTorrent4jEngine()

        try {
          val payload = ByteArray(32 * 1024) { idx -> (idx and 0x7F).toByte() }
          val seedFile = File(seederDir, "delayed_source.bin").apply { writeBytes(payload) }
          val torrentBytes = BencodeTorrentBuilder.createSingleFileTorrent(seedFile, pieceLength = 16 * 1024)
          val torrentInfo = TorrentInfo.bdecode(torrentBytes)
          val infoHash = torrentInfo.infoHash().toHex().lowercase()
          val trackerlessMagnet = "magnet:?xt=urn:btih:$infoHash&dn=DelayedSource"

          leecherEngine.start(
              TorrentSessionConfig(
                  dhtEnabled = true,
                  lsdEnabled = false,
                  ipv6Enabled = false,
                  listenPortStart = 41922,
                  stopSeedingOnComplete = true,
              )
          )

          // Add permanent direct download with zero trackers / zero peers initially
          val addedHash =
              leecherEngine
                  .addTorrent(
                      AddTorrentRequest(
                          infoHash = infoHash,
                          name = "DelayedSource",
                          magnetUri = trackerlessMagnet,
                          saveDirectoryPath = leecherDir.absolutePath,
                          stopSeedingOnComplete = true,
                      )
                  )
                  .getOrThrow()
          assertEquals(infoHash, addedHash)

          // Initial status should reflect DHT bootstrapping or metadata search (NOT FAILED)
          val snap0 = leecherEngine.getTorrentSnapshot(infoHash)
          assertNotNull(snap0)
          assertTrue(
              "Expected active search state, got ${snap0?.status}",
              snap0?.status == TorrentStatus.BOOTSTRAPPING_DHT ||
                  snap0?.status == TorrentStatus.FETCHING_METADATA ||
                  snap0?.status == TorrentStatus.FINDING_PEERS,
          )

          // Run async preview with 1s timeout while permanent task is active -> preview timeout must NEVER remove or fail permanent task!
          val previewRes = leecherEngine.fetchMetadata(trackerlessMagnet, tempMetaDir, timeoutSec = 1)
          assertTrue(previewRes.isFailure)
          val snapAfterPreviewTimeout = leecherEngine.getTorrentSnapshot(infoHash)
          assertNotNull("Permanent handle must remain in central session after preview timeout", snapAfterPreviewTimeout)
          assertFalse("Permanent task must NOT become FAILED after preview timeout", snapAfterPreviewTimeout?.status == TorrentStatus.FAILED)

          // Manual Pause & Resume while waiting for metadata/sources
          leecherEngine.pauseTorrent(infoHash)
          delay(200L)
          assertEquals(TorrentStatus.PAUSED, leecherEngine.getTorrentSnapshot(infoHash)?.status)
          leecherEngine.resumeTorrent(infoHash)
          delay(200L)
          assertFalse(leecherEngine.getTorrentSnapshot(infoHash)?.flags?.paused == true)

          // Late seeder arrives after waiting period -> metadata resolves and download finishes 100%
          val seederSettings = SettingsPack().apply {
            setBoolean(settings_pack.bool_types.enable_dht.swigValue(), false)
            setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), false)
            setBoolean(settings_pack.bool_types.enable_ip_notifier.swigValue(), false)
            setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), true)
            listenInterfaces("127.0.0.1:41921")
          }
          seederSession.start(SessionParams(seederSettings))
          seederSession.resume()
          val seederHandle = addSeederTorrent(seederSession, torrentInfo, seederDir)
          for (i in 0 until 30) {
            if (seederHandle.isValid && seederHandle.status().isSeeding) break
            delay(100L)
          }

          val seederPort = seederSession.swig().listen_port()
          var verified = false
          for (i in 0 until 50) {
            val leecherPort = leecherEngine.getListenPort()
            if (seederPort > 0) leecherEngine.connectPeer(infoHash, "127.0.0.1", seederPort)
            if (leecherPort > 0) seederHandle.swig().connect_peer(TcpEndpoint("127.0.0.1", leecherPort).swig())
            val snap = leecherEngine.getTorrentSnapshot(infoHash)
            if (snap != null && snap.progress >= 1.0f) {
              val check = leecherEngine.verifyCompletedFilesOnDisk(infoHash, leecherDir, snap.files)
              if (check.isValid) {
                verified = true
                break
              }
            }
            delay(250L)
          }

          assertTrue("Expected late peer to deliver metadata and finish download", verified)
          assertTrue(File(leecherDir, "delayed_source.bin").readBytes().contentEquals(payload))
        } finally {
          leecherEngine.stop()
          if (seederSession.isRunning) seederSession.stop()
          root.deleteRecursively()
        }
      }

  @Test
  fun `V2 handleId and counts stay immutable across soft recovery, restartTorrent guard, and network change during FETCHING_METADATA`() =
      runBlocking {
        val root = Files.createTempDirectory("irq_v2_handle_guard").toFile()
        val leecherDir = File(root, "leecher").apply { mkdirs() }
        val dhtStateFile = File(root, "dht_session_state.bin")
        val engine = LibTorrent4jEngine(dhtStateFile = dhtStateFile)
        val infoHash = "924ccd90360d43be172a85f48b508e5de9cfb4c1"
        val magnet = "magnet:?xt=urn:btih:$infoHash&dn=GuardTestTorrent"

        try {
          engine.start(
              TorrentSessionConfig(
                  dhtEnabled = true,
                  pexEnabled = true,
                  lsdEnabled = true,
                  ipv6Enabled = false,
                  listenPortStart = 41932,
              )
          )
          val request =
              AddTorrentRequest(
                  infoHash = infoHash,
                  name = "GuardTestTorrent",
                  magnetUri = magnet,
                  saveDirectoryPath = leecherDir.absolutePath,
                  stopSeedingOnComplete = true,
              )
          assertEquals(infoHash, engine.addTorrent(request).getOrThrow())

          val snap0 = engine.getTorrentSnapshot(infoHash)
          assertNotNull(snap0)
          val initialHandleId = snap0!!.handleId
          assertTrue("Expected non-zero native handleId", initialHandleId != 0L)
          assertEquals(1, snap0.handleCreateCount)
          assertEquals(0, snap0.handleRemoveCount)
          assertEquals(1, snap0.handleGeneration)
          assertTrue(engine.isHandleHealthy(infoHash))

          // Duplicate add, soft recovery, network interface change, and guarded restartTorrent must preserve same handleId!
          assertEquals(infoHash, engine.addTorrent(request).getOrThrow())
          assertTrue(engine.softRecoverTorrent(infoHash, forceTracker = true))
          engine.onNetworkAvailabilityChanged(isAvailable = true, interfaceChanged = true)
          assertEquals(infoHash, engine.restartTorrent(request, "Simulated 13s premature watchdog").getOrThrow())

          val snapAfter = engine.getTorrentSnapshot(infoHash)
          assertNotNull(snapAfter)
          assertEquals(initialHandleId, snapAfter!!.handleId)
          assertEquals(1, snapAfter.handleCreateCount)
          assertEquals(0, snapAfter.handleRemoveCount)
          assertEquals(1, snapAfter.handleGeneration)
          assertFalse(snapAfter.status == TorrentStatus.FAILED)

          val health = engine.sessionHealth.value
          assertTrue(health.isRunning)
          assertTrue(health.alertListenerActive)
          assertTrue(health.pexEnabled)
          assertTrue(health.lsdEnabled)
          assertTrue(health.outgoingConnectionsEnabled)

          engine.stop()
          assertTrue("DHT state persistence file should be saved on stop", dhtStateFile.exists() && dhtStateFile.length() > 0L)
        } finally {
          engine.stop()
          root.deleteRecursively()
        }
      }

  @Test
  fun `V2 tracker initially failing recovers cleanly via softRecoverTorrent without handle recreation and matches SHA-256`() =
      runBlocking {
        val root = Files.createTempDirectory("irq_v2_tracker_recover").toFile()
        val seederDir = File(root, "seeder").apply { mkdirs() }
        val leecherDir = File(root, "leecher").apply { mkdirs() }
        val seederSession = SessionManager()
        val leecherEngine = LibTorrent4jEngine()
        val trackerRunning = AtomicBoolean(true)
        var trackerServer: ServerSocket? = null
        var trackerThread: Thread? = null

        try {
          val payload = ByteArray(64 * 1024) { idx -> ((idx * 13 + 5) and 0xFF).toByte() }
          val expectedSha256 = sha256Hex(payload)
          val seedFile = File(seederDir, "verified_v2.bin").apply { writeBytes(payload) }
          val torrentBytes = BencodeTorrentBuilder.createSingleFileTorrent(seedFile, pieceLength = 16 * 1024)
          val torrentInfo = TorrentInfo.bdecode(torrentBytes)
          val infoHash = torrentInfo.infoHash().toHex().lowercase()

          val seederSettings = SettingsPack().apply {
            setBoolean(settings_pack.bool_types.enable_dht.swigValue(), false)
            setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), false)
            setBoolean(settings_pack.bool_types.enable_ip_notifier.swigValue(), false)
            setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), true)
            listenInterfaces("127.0.0.1:41941")
          }
          seederSession.start(SessionParams(seederSettings))
          seederSession.resume()
          val seederHandle = addSeederTorrent(seederSession, torrentInfo, seederDir)
          for (i in 0 until 40) {
            if (seederHandle.isValid && seederHandle.status().isSeeding) break
            delay(100L)
          }
          val seederPort = seederSession.swig().listen_port()

          // Reserve an unused port so the initial tracker announce fails before we bind the HTTP tracker
          val trackerPort = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { it.localPort }
          val magnetUri =
              "magnet:?xt=urn:btih:$infoHash&dn=TrackerRecoverV2" +
                  "&tr=http%3A%2F%2F127.0.0.1%3A$trackerPort%2Fannounce"

          leecherEngine.start(
              TorrentSessionConfig(
                  dhtEnabled = false,
                  lsdEnabled = false,
                  ipv6Enabled = false,
                  listenPortStart = 41942,
                  stopSeedingOnComplete = true,
              )
          )
          leecherEngine.addTorrent(
              AddTorrentRequest(
                  infoHash = infoHash,
                  name = "TrackerRecoverV2",
                  magnetUri = magnetUri,
                  saveDirectoryPath = leecherDir.absolutePath,
                  stopSeedingOnComplete = true,
              )
          ).getOrThrow()

          val initialHandleId = leecherEngine.getTorrentSnapshot(infoHash)!!.handleId
          // Let initial announce attempt fail
          delay(700L)

          // Now bring local HTTP tracker online and soft-recover without touching the handle
          trackerServer = ServerSocket(trackerPort, 50, InetAddress.getByName("127.0.0.1"))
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
                    BencodeTorrentBuilder.encode(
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
                    val socket = trackerServer.accept()
                    socket.use { s ->
                      val reader = s.getInputStream().bufferedReader()
                      while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                      }
                      val header =
                          "HTTP/1.1 200 OK\r\n" +
                              "Content-Type: text/plain\r\n" +
                              "Content-Length: ${bencodeBody.size}\r\n" +
                              "Connection: close\r\n\r\n"
                      val out = ByteArrayOutputStream().apply {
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

          delay(150L)
          leecherEngine.forceReannounce(infoHash)

          var completed = false
          var sawExtensionPeer = false
          for (i in 0 until 80) {
            val snap = leecherEngine.getTorrentSnapshot(infoHash)
            if (snap != null) {
              if (snap.extensionCapablePeersCount > 0 || snap.metadataReceived) {
                sawExtensionPeer = true
              }
              if (snap.progress >= 1.0f && snap.metadataReceived) {
                val check = leecherEngine.verifyCompletedFilesOnDisk(infoHash, leecherDir, snap.files)
                if (check.isValid) {
                  completed = true
                  break
                }
              }
            }
            if (i % 10 == 5) {
              leecherEngine.softRecoverTorrent(infoHash, forceTracker = true)
            }
            delay(250L)
          }

          val finalSnap = leecherEngine.getTorrentSnapshot(infoHash)!!
          assertTrue("Expected tracker recovery & 100% completion", completed)
          assertTrue("Expected metadata via BEP-10 extension peer", sawExtensionPeer)
          assertEquals(initialHandleId, finalSnap.handleId)
          assertEquals(1, finalSnap.handleCreateCount)
          assertEquals(0, finalSnap.handleRemoveCount)
          assertEquals(expectedSha256, sha256Hex(File(leecherDir, "verified_v2.bin").readBytes()))
        } finally {
          trackerRunning.set(false)
          runCatching { trackerServer?.close() }
          trackerThread?.interrupt()
          leecherEngine.stop()
          if (seederSession.isRunning) seederSession.stop()
          root.deleteRecursively()
        }
      }

  @Test
  fun `V2 non-extension peer handshake does not crash or prevent subsequent BEP-10 peer from delivering metadata`() =
      runBlocking {
        val root = Files.createTempDirectory("irq_v2_no_ext_peer").toFile()
        val seederDir = File(root, "seeder").apply { mkdirs() }
        val leecherDir = File(root, "leecher").apply { mkdirs() }
        val seederSession = SessionManager()
        val leecherEngine = LibTorrent4jEngine()
        var dummyServer: ServerSocket? = null
        var dummyThread: Thread? = null

        try {
          val payload = ByteArray(32 * 1024) { idx -> (idx % 199).toByte() }
          val seedFile = File(seederDir, "bep10_fallback.bin").apply { writeBytes(payload) }
          val torrentBytes = BencodeTorrentBuilder.createSingleFileTorrent(seedFile, pieceLength = 16 * 1024)
          val torrentInfo = TorrentInfo.bdecode(torrentBytes)
          val infoHash = torrentInfo.infoHash().toHex().lowercase()
          val rawHashBytes = infoHash.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

          // Dummy peer that replies with zeroed reserved bytes (no BEP-10 support)
          dummyServer = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
          val dummyPort = dummyServer.localPort
          dummyThread =
              Thread {
                runCatching {
                  val sock = dummyServer.accept()
                  sock.use { s ->
                    val hs = ByteArray(68)
                    s.getInputStream().read(hs)
                    val reply = ByteArray(68)
                    reply[0] = 19
                    "BitTorrent protocol".toByteArray(Charsets.US_ASCII).copyInto(reply, 1)
                    // Reserved bytes [20..27] intentionally all 0x00 (no extensions)
                    rawHashBytes.copyInto(reply, 28)
                    "-DUMMY01-12345678901".toByteArray(Charsets.US_ASCII).copyInto(reply, 48)
                    s.getOutputStream().write(reply)
                    s.getOutputStream().flush()
                    Thread.sleep(600L)
                  }
                }
              }.apply {
                isDaemon = true
                start()
              }

          leecherEngine.start(
              TorrentSessionConfig(
                  dhtEnabled = false,
                  lsdEnabled = false,
                  ipv6Enabled = false,
                  listenPortStart = 41952,
                  stopSeedingOnComplete = true,
              )
          )
          leecherEngine.addTorrent(
              AddTorrentRequest(
                  infoHash = infoHash,
                  name = "Bep10Fallback",
                  magnetUri = "magnet:?xt=urn:btih:$infoHash&dn=Bep10Fallback",
                  saveDirectoryPath = leecherDir.absolutePath,
                  stopSeedingOnComplete = true,
              )
          ).getOrThrow()

          // Connect non-extension peer first
          leecherEngine.connectPeer(infoHash, "127.0.0.1", dummyPort)
          delay(700L)
          assertTrue(leecherEngine.isHandleHealthy(infoHash))
          assertFalse(leecherEngine.getTorrentSnapshot(infoHash)!!.metadataReceived)

          // Now start real BEP-10 capable seeder and connect
          val seederSettings = SettingsPack().apply {
            setBoolean(settings_pack.bool_types.enable_dht.swigValue(), false)
            setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), false)
            setBoolean(settings_pack.bool_types.enable_ip_notifier.swigValue(), false)
            setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), true)
            listenInterfaces("127.0.0.1:41951")
          }
          seederSession.start(SessionParams(seederSettings))
          seederSession.resume()
          val seederHandle = addSeederTorrent(seederSession, torrentInfo, seederDir)
          for (i in 0 until 30) {
            if (seederHandle.isValid && seederHandle.status().isSeeding) break
            delay(100L)
          }
          val seederPort = seederSession.swig().listen_port()

          var completed = false
          for (i in 0 until 50) {
            val leecherPort = leecherEngine.getListenPort()
            if (seederPort > 0) leecherEngine.connectPeer(infoHash, "127.0.0.1", seederPort)
            if (leecherPort > 0) seederHandle.swig().connect_peer(TcpEndpoint("127.0.0.1", leecherPort).swig())
            val snap = leecherEngine.getTorrentSnapshot(infoHash)
            if (snap != null && snap.metadataReceived && snap.progress >= 1.0f) {
              completed = true
              break
            }
            delay(250L)
          }
          assertTrue("Expected BEP-10 peer to deliver metadata and download after non-extension peer", completed)
        } finally {
          runCatching { dummyServer?.close() }
          dummyThread?.interrupt()
          leecherEngine.stop()
          if (seederSession.isRunning) seederSession.stop()
          root.deleteRecursively()
        }
      }

  private fun sha256Hex(bytes: ByteArray): String =
      java.security.MessageDigest.getInstance("SHA-256")
          .digest(bytes)
          .joinToString("") { "%02x".format(it) }

  private fun addSeederTorrent(
      session: SessionManager,
      torrentInfo: TorrentInfo,
      dir: File,
  ): TorrentHandle {
    val seederParams =
        org.libtorrent4j.swig.add_torrent_params().apply {
          set_ti(torrentInfo.swig())
          setSave_path(dir.absolutePath)
          setFlags(
              getFlags()
                  .or_(TorrentFlags.AUTO_MANAGED)
                  .and_(TorrentFlags.PAUSED.inv())
                  .and_(TorrentFlags.STOP_WHEN_READY.inv())
          )
        }
    val seederEc = org.libtorrent4j.swig.error_code()
    val handle = TorrentHandle(session.swig().add_torrent(seederParams, seederEc))
    assertEquals(0, seederEc.value())
    handle.unsetFlags(TorrentFlags.PAUSED)
    handle.unsetFlags(TorrentFlags.STOP_WHEN_READY)
    handle.resume()
    return handle
  }
}
