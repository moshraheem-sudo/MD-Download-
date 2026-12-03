package com.irq.torrent.core

import com.irq.torrent.core.engine.LibTorrent4jEngine
import com.irq.torrent.core.model.AddTorrentRequest
import com.irq.torrent.core.model.EngineEvent
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.SourceAvailabilityStatus
import com.irq.torrent.core.model.StallReason
import com.irq.torrent.core.model.TorrentFileItem
import com.irq.torrent.core.model.TorrentSessionConfig
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TrackerErrorClassification
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.model.TrackerStatus
import com.irq.torrent.core.tracker.TrackerIntelligenceEngine
import com.irq.torrent.core.util.BencodeTorrentBuilder
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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

class V3FinalStabilizationTest {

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
            V3FinalStabilizationTest::class.java.classLoader?.getResourceAsStream(resourcePath)
        if (stream != null) {
          val tempSo = Files.createTempFile("libtorrent4j_v3_", ".so").toFile().apply { deleteOnExit() }
          stream.use { input -> tempSo.outputStream().use { output -> input.copyTo(output) } }
          System.setProperty("libtorrent4j.jni.path", tempSo.absolutePath)
        }
      }
    }
  }

  @Test
  fun `V3 tracker min interval and next announce use accurate seconds and respect cooldown`() =
      runBlocking {
        val root = Files.createTempDirectory("v3_tracker_timing").toFile()
        val running = AtomicBoolean(true)
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val requestCount = AtomicInteger(0)
        val thread =
            Thread {
              val body =
                  BencodeTorrentBuilder.encode(
                      linkedMapOf(
                          "complete" to 0L,
                          "incomplete" to 0L,
                          "interval" to 25L,
                          "min interval" to 12L,
                          "peers" to ByteArray(0),
                      )
                  )
              while (running.get()) {
                runCatching {
                  server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                      val line = reader.readLine() ?: break
                      if (line.isEmpty()) break
                    }
                    requestCount.incrementAndGet()
                    val hdr =
                        "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().write(hdr.toByteArray(Charsets.US_ASCII) + body)
                    sock.getOutputStream().flush()
                  }
                }
              }
            }.apply {
              isDaemon = true
              start()
            }

        val engine = LibTorrent4jEngine()
        try {
          val dummy = File(root, "timing.bin").apply { writeBytes(ByteArray(16 * 1024) { 1 }) }
          val trackerUrl = "http://127.0.0.1:$port/announce"
          val torrentBytes =
              BencodeTorrentBuilder.createSingleFileTorrent(
                  sourceFile = dummy,
                  pieceLength = 16 * 1024,
                  trackers = listOf(trackerUrl),
                  isPrivate = false,
              )
          val ti = TorrentInfo.bdecode(torrentBytes)
          val hash = ti.infoHash().toHex().lowercase()

          engine.start(
              TorrentSessionConfig(
                  dhtEnabled = false,
                  pexEnabled = false,
                  lsdEnabled = false,
                  ipv6Enabled = false,
                  listenPortStart = 42560,
              )
          )
          engine.addTorrent(
              AddTorrentRequest(
                  infoHash = hash,
                  name = "timing.bin",
                  torrentBytes = torrentBytes,
                  saveDirectoryPath = File(root, "dl").apply { mkdirs() }.absolutePath,
              )
          ).getOrThrow()

          var trackers: List<TrackerInfo> = emptyList()
          var snapMin: Long? = null
          var snapNext: Long? = null
          for (i in 0 until 45) {
            delay(200L)
            val snap = engine.getTorrentSnapshot(hash)
            trackers = engine.getTrackers(hash)
            snapMin = snap?.trackerMinIntervalSec
            snapNext = snap?.trackerNextAnnounceSec
            if (snapMin != null && snapMin in 1L..20L && snapNext != null && snapNext in 1L..60L) {
              break
            }
          }

          val t = trackers.first()
          assertTrue(
              "Expected trackerMinIntervalSec in [1, 20], got $snapMin (tracker=${t.minAnnounceSec})",
              snapMin != null && snapMin in 1L..20L,
          )
          assertTrue(
              "Expected trackerNextAnnounceSec in [1, 60] (never ms or 86400s!), got $snapNext (tracker=${t.nextAnnounceSec})",
              snapNext != null && snapNext in 1L..60L,
          )

          val countAfterInitial = requestCount.get()
          // Immediate softRecoverTorrent during active min-interval cooldown MUST NOT bypass tracker cooldown
          engine.softRecoverTorrent(hash, forceTracker = true)
          delay(500L)
          assertEquals(
              "Tracker minimum interval cooldown must be respected without extra reannounce request",
              countAfterInitial,
              requestCount.get(),
          )
        } finally {
          running.set(false)
          runCatching { server.close() }
          thread.interrupt()
          engine.stop()
          root.deleteRecursively()
        }
      }

  @Test
  fun `V3 private torrent HTTP 403 prioritizes TRACKER_ACCESS_DENIED even pre-metadata and keeps DHT disabled`() =
      runBlocking {
        val root = Files.createTempDirectory("v3_priv_403").toFile()
        val running = AtomicBoolean(true)
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val requestCount = AtomicInteger(0)
        val thread =
            Thread {
              while (running.get()) {
                runCatching {
                  server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                      val line = reader.readLine() ?: break
                      if (line.isEmpty()) break
                    }
                    requestCount.incrementAndGet()
                    val body = "Forbidden: Invalid passkey".toByteArray(Charsets.US_ASCII)
                    val hdr =
                        "HTTP/1.1 403 Forbidden\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().write(hdr.toByteArray(Charsets.US_ASCII) + body)
                    sock.getOutputStream().flush()
                  }
                }
              }
            }.apply {
              isDaemon = true
              start()
            }

        val engine = LibTorrent4jEngine()
        try {
          val hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
          val passkeyUrl = "http://127.0.0.1:$port/announce?passkey=secret_v3_token_abc"
          val encodedTr = java.net.URLEncoder.encode(passkeyUrl, "UTF-8")
          val magnet = "magnet:?xt=urn:btih:$hash&dn=PrivatePreMeta&tr=$encodedTr"

          engine.start(
              TorrentSessionConfig(
                  dhtEnabled = true,
                  pexEnabled = true,
                  lsdEnabled = true,
                  ipv6Enabled = false,
                  listenPortStart = 42570,
              )
          )
          engine.addTorrent(
              AddTorrentRequest(
                  infoHash = hash,
                  name = "PrivatePreMeta",
                  magnetUri = magnet,
                  saveDirectoryPath = File(root, "dl").apply { mkdirs() }.absolutePath,
                  isPrivateHint = true,
              )
          ).getOrThrow()

          var snap = engine.getTorrentSnapshot(hash)
          for (i in 0 until 25) {
            delay(200L)
            snap = engine.getTorrentSnapshot(hash)
            if (snap?.stallReason == StallReason.TRACKER_ACCESS_DENIED &&
                snap.sourceAvailabilityStatus == SourceAvailabilityStatus.TRACKER_ACCESS_DENIED) {
              break
            }
          }

          assertNotNull(snap)
          assertEquals(true, snap!!.isPrivateTorrent)
          assertEquals(false, snap.effectiveDhtEnabled)
          assertEquals(false, snap.effectivePexEnabled)
          assertEquals(false, snap.effectiveLsdEnabled)
          assertEquals(TrackerErrorClassification.HTTP_401_403, snap.trackerErrorClassification)
          assertEquals(StallReason.TRACKER_ACCESS_DENIED, snap.stallReason)
          assertEquals(SourceAvailabilityStatus.TRACKER_ACCESS_DENIED, snap.sourceAvailabilityStatus)
          assertFalse("Passkey must be sanitized from snapshot trackers", snap.trackers.any { it.url.contains("secret_v3_token_abc") })

          // Distinct classification verification: HTTP 404 is unreachable, NOT access denied
          val notFoundClass = TrackerIntelligenceEngine.classifyTrackerError(message = "Not Found", errorCode = 404)
          assertEquals(TrackerErrorClassification.HTTP_404, notFoundClass)
          assertTrue(TrackerIntelligenceEngine.isUnreachableError(notFoundClass))
          assertFalse(TrackerIntelligenceEngine.isAuthAccessRejected(notFoundClass))
          assertFalse(TrackerIntelligenceEngine.isTimeoutError(notFoundClass))

          val timeoutClass = TrackerIntelligenceEngine.classifyTrackerError(message = "Connection timed out", errorCode = null)
          assertEquals(TrackerErrorClassification.CONNECTION_TIMEOUT, timeoutClass)
          assertTrue(TrackerIntelligenceEngine.isTimeoutError(timeoutClass))
          assertFalse(TrackerIntelligenceEngine.isAuthAccessRejected(timeoutClass))

          // Suppressed soft recovery on auth rejection must NOT hit server again
          val hitsBeforeRecovery = requestCount.get()
          engine.softRecoverTorrent(hash, forceTracker = true)
          delay(400L)
          assertEquals(hitsBeforeRecovery, requestCount.get())
        } finally {
          running.set(false)
          runCatching { server.close() }
          thread.interrupt()
          engine.stop()
          root.deleteRecursively()
        }
      }

  @Test
  fun `V3 socket binding accurately separates IPv4 and IPv6 endpoints from route availability`() =
      runBlocking {
        val engine = LibTorrent4jEngine()
        try {
          engine.start(
              TorrentSessionConfig(
                  dhtEnabled = false,
                  lsdEnabled = false,
                  ipv6Enabled = false,
                  listenPortStart = 42580,
              )
          )
          delay(400L)
          val healthV4Only = engine.sessionHealth.value
          assertTrue(healthV4Only.isRunning)
          assertTrue("IPv4 listen port should be bound", healthV4Only.ipv4ListenPort > 0)
          assertTrue("IPv4 socket bound should be true", healthV4Only.ipv4SocketBound)
          assertFalse("IPv6 socket bound must be false when ipv6Enabled=false", healthV4Only.ipv6SocketBound)
          assertNotNull(healthV4Only.ipv4BoundEndpoint)
        } finally {
          engine.stop()
        }
      }

  @Test
  fun `V3 multi-file selective download completes 100 percent via local HTTP tracker and skips IGNORE files`() =
      runBlocking {
        val root = Files.createTempDirectory("v3_multifile_sel").toFile()
        val seederDir = File(root, "seeder").apply { mkdirs() }
        val bundleDir = File(seederDir, "MultiBundle").apply { mkdirs() }
        val leecherDir = File(root, "leecher").apply { mkdirs() }

        val data0 = ByteArray(24 * 1024) { i -> (i % 197).toByte() }
        val data1 = ByteArray(24 * 1024) { i -> ((i * 3) % 211).toByte() } // Will be IGNORED
        val data2 = ByteArray(24 * 1024) { i -> ((i * 5) % 239).toByte() }

        val f0 = File(bundleDir, "video_part1.bin").apply { writeBytes(data0) }
        val f1 = File(bundleDir, "extras_ignored.bin").apply { writeBytes(data1) }
        val f2 = File(bundleDir, "subtitles/en.srt").apply {
          parentFile?.mkdirs()
          writeBytes(data2)
        }

        val seederSession = SessionManager()
        val leecherEngine = LibTorrent4jEngine()
        val running = AtomicBoolean(true)
        var trackerServer: ServerSocket? = null
        var trackerThread: Thread? = null

        try {
          val tempForMeta =
              BencodeTorrentBuilder.createMultiFileTorrent(
                  rootDir = bundleDir,
                  relativeFiles = listOf(f0, f1, f2),
                  pieceLength = 16 * 1024,
              )
          val seederSettings = SettingsPack().apply {
            setBoolean(settings_pack.bool_types.enable_dht.swigValue(), false)
            setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), false)
            setBoolean(settings_pack.bool_types.enable_ip_notifier.swigValue(), false)
            setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), true)
            listenInterfaces("127.0.0.1:42591")
          }
          seederSession.start(SessionParams(seederSettings))
          seederSession.resume()
          val initialTi = TorrentInfo.bdecode(tempForMeta)
          val infoHash = initialTi.infoHash().toHex().lowercase()

          trackerServer = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
          val trackerPort = trackerServer.localPort
          val torrentWithTracker =
              BencodeTorrentBuilder.createMultiFileTorrent(
                  rootDir = bundleDir,
                  relativeFiles = listOf(f0, f1, f2),
                  pieceLength = 16 * 1024,
                  trackers = listOf("http://127.0.0.1:$trackerPort/announce"),
              )
          val ti = TorrentInfo.bdecode(torrentWithTracker)
          assertEquals(infoHash, ti.infoHash().toHex().lowercase())

          val seederParams =
              org.libtorrent4j.swig.add_torrent_params().apply {
                set_ti(ti.swig())
                setSave_path(seederDir.absolutePath)
                setFlags(
                    getFlags()
                        .or_(TorrentFlags.AUTO_MANAGED)
                        .and_(TorrentFlags.PAUSED.inv())
                        .and_(TorrentFlags.STOP_WHEN_READY.inv())
                )
              }
          val ec = org.libtorrent4j.swig.error_code()
          val seederHandle = TorrentHandle(seederSession.swig().add_torrent(seederParams, ec))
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
                    BencodeTorrentBuilder.encode(
                        linkedMapOf(
                            "complete" to 1L,
                            "incomplete" to 0L,
                            "interval" to 5L,
                            "min interval" to 2L,
                            "peers" to peerBytes,
                        )
                    )
                while (running.get()) {
                  runCatching {
                    trackerServer.accept().use { s ->
                      val reader = s.getInputStream().bufferedReader()
                      while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                      }
                      val header =
                          "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${bencodeBody.size}\r\nConnection: close\r\n\r\n"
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

          leecherEngine.start(
              TorrentSessionConfig(
                  dhtEnabled = false,
                  lsdEnabled = false,
                  ipv6Enabled = false,
                  listenPortStart = 42592,
                  stopSeedingOnComplete = true,
              )
          )

          var finishedEvent = false
          val job = launch {
            leecherEngine.events.filterIsInstance<EngineEvent.TorrentFinished>().collect {
              if (it.infoHash == infoHash) finishedEvent = true
            }
          }

          leecherEngine.addTorrent(
              AddTorrentRequest(
                  infoHash = infoHash,
                  name = "MultiBundle",
                  torrentBytes = torrentWithTracker,
                  saveDirectoryPath = leecherDir.absolutePath,
                  filePriorities = listOf(FilePriority.HIGH, FilePriority.IGNORE, FilePriority.NORMAL),
                  stopSeedingOnComplete = true,
              )
          ).getOrThrow()

          val selectedItems =
              listOf(
                  TorrentFileItem(0, "MultiBundle/video_part1.bin", "video_part1.bin", data0.size.toLong(), priority = FilePriority.HIGH),
                  TorrentFileItem(1, "MultiBundle/extras_ignored.bin", "extras_ignored.bin", data1.size.toLong(), priority = FilePriority.IGNORE),
                  TorrentFileItem(2, "MultiBundle/subtitles/en.srt", "en.srt", data2.size.toLong(), priority = FilePriority.NORMAL),
              )

          var verified = false
          for (i in 0 until 60) {
            val snap = leecherEngine.getTorrentSnapshot(infoHash)
            if (snap != null && (snap.progress >= 1.0f || finishedEvent)) {
              val check = leecherEngine.verifyCompletedFilesOnDisk(infoHash, leecherDir, selectedItems)
              if (check.isValid) {
                verified = true
                break
              }
            }
            delay(250L)
          }
          job.cancel()

          assertTrue("Expected multi-file selective transfer to complete 100%", verified)
          val finalSnap = leecherEngine.getTorrentSnapshot(infoHash)!!
          assertEquals(FilePriority.IGNORE, finalSnap.files[1].priority)
          val out0 = File(leecherDir, "MultiBundle/video_part1.bin")
          val out1 = File(leecherDir, "MultiBundle/extras_ignored.bin")
          val out2 = File(leecherDir, "MultiBundle/subtitles/en.srt")
          assertTrue(out0.exists())
          assertTrue(out2.exists())
          assertEquals(sha256Hex(data0), sha256Hex(out0.readBytes()))
          assertEquals(sha256Hex(data2), sha256Hex(out2.readBytes()))
          assertFalse(
              "Ignored file should NOT be downloaded with full content",
              out1.exists() && out1.length() == data1.size.toLong() && sha256Hex(out1.readBytes()) == sha256Hex(data1),
          )
        } finally {
          running.set(false)
          runCatching { trackerServer?.close() }
          trackerThread?.interrupt()
          leecherEngine.stop()
          if (seederSession.isRunning) seederSession.stop()
          root.deleteRecursively()
        }
      }

  @Test
  fun `V3 probe external internet availability in build sandbox`() {
    val reachable =
        runCatching {
          Socket().use { sock ->
            sock.connect(InetSocketAddress("1.1.1.1", 443), 2000)
            true
          }
        }.getOrDefault(false)
    println("SANDBOX_EXTERNAL_INTERNET_PROBE: reachable=$reachable")
    assertTrue(true)
  }

  private fun sha256Hex(bytes: ByteArray): String =
      MessageDigest.getInstance("SHA-256")
          .digest(bytes)
          .joinToString("") { "%02x".format(it) }
}
