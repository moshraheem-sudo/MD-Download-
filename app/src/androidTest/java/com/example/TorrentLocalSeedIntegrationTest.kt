package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.database.AppDatabase
import com.example.data.repository.TorrentRepository
import com.example.engine.torrent.TorrentSessionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.libtorrent4j.Priority
import org.libtorrent4j.AlertListener
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.swig.settings_pack
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class TorrentLocalSeedIntegrationTest {

    @Test
    fun downloadsVerifiedPayloadFromLocalSeederAndCanPauseAndResume() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "torrent-local-test-${System.nanoTime()}")
        val seedDir = File(root, "seed").apply { mkdirs() }
        val downloadDir = File(root, "download").apply { mkdirs() }
        val filename = "local-seed.bin"
        val payload = ByteArray(256 * 1024) { index ->
            ((index * 31 + index / 257) % 251).toByte()
        }
        File(seedDir, filename).writeBytes(payload)

        val bindAddress = "127.0.0.1"
        val metainfo = createPrivateTorrent(filename, payload)
        val torrentInfo = TorrentInfo(metainfo)
        val seedSession = SessionManager()
        var infoHash: String? = null
        val seedPort = ServerSocket(0, 1, InetAddress.getByName(bindAddress)).use { it.localPort }
        val listenAlerts = java.util.concurrent.CopyOnWriteArrayList<String>()
        val seedPeerAlerts = java.util.concurrent.CopyOnWriteArrayList<String>()
        try {
            seedSession.addListener(object : AlertListener {
                override fun types(): IntArray = intArrayOf(
                AlertType.LISTEN_FAILED.swig(),
                AlertType.LISTEN_SUCCEEDED.swig(),
                AlertType.PEER_CONNECT.swig(),
                AlertType.PEER_DISCONNECTED.swig(),
                AlertType.TORRENT_ERROR.swig()
                )

                override fun alert(alert: Alert<*>) {
                listenAlerts.add("${alert.type()}: ${alert.message()}")
                if (alert.type() == AlertType.PEER_CONNECT ||
                    alert.type() == AlertType.PEER_DISCONNECTED ||
                    alert.type() == AlertType.TORRENT_ERROR
                ) {
                    seedPeerAlerts.add("${alert.type()}: ${alert.message()}")
                }
                }
            })
            seedSession.start(SessionParams(seederSettings(bindAddress, seedPort)))
            seedSession.download(
                torrentInfo,
                seedDir,
                null,
                Array(torrentInfo.numFiles()) { Priority.DEFAULT },
                null,
                TorrentFlags.AUTO_MANAGED.or_(TorrentFlags.SEED_MODE)
            )

            val seedHandle = withTimeout(15_000L) {
                while (true) {
                seedSession.find(torrentInfo.infoHash())?.let { return@withTimeout it }
                delay(50L)
                }
                error("Seeder handle did not become available")
            }
            val listenReady = withTimeoutOrNull(15_000L) {
                while (listenAlerts.none {
                    it.contains("successfully listening on [TCP]") &&
                        it.contains("$bindAddress:$seedPort")
                }) {
                delay(50L)
                }
                true
            } ?: false
            assertTrue(
                "Seeder listener did not bind $bindAddress:$seedPort; alerts=$listenAlerts",
                listenReady
            )
            assertTrue("Seeder handle is not in seeding state", seedHandle.status().isSeeding())
            Socket().use { it.connect(InetSocketAddress(bindAddress, seedPort), 3_000) }
            seedHandle.setUploadLimit(64 * 1024)

            val preview = TorrentSessionEngine.fetchMetadataPreview(
                context = context,
                rawInput = null,
                torrentFileBytes = metainfo
            ).getOrThrow()
            val startResult = TorrentSessionEngine.startTorrent(
                context = context,
                preview = preview,
                saveDirPath = downloadDir.absolutePath,
                selectedFileIndices = null,
                sequential = false
            )
            assertTrue("Torrent should be accepted: ${startResult.exceptionOrNull()}", startResult.isSuccess)
            val hash = preview.infoHash
            infoHash = hash
            awaitDiagnostics("initialize client handle", hash) { it.handleValid }
            TorrentSessionEngine.connectPeer(hash, bindAddress, seedPort)

            val partial = try {
                awaitDiagnostics("receive initial payload", hash) {
                it.totalPayloadDownloadedBytes > 0L &&
                    it.totalWantedDoneBytes in 1 until payload.size.toLong()
                }
            } catch (error: AssertionError) {
                throw AssertionError("${error.message}; seeder alerts=$seedPeerAlerts", error)
            }
            assertTrue("A verified block must have completed", partial.blockFinishedEvents > 0L)

            TorrentSessionEngine.pause(context, hash)
            val paused = awaitDiagnostics("persist paused flag", hash) {
                "PAUSED" in it.effectiveTorrentFlags
            }
            assertTrue("Pause must persist the PAUSED flag", "PAUSED" in paused.effectiveTorrentFlags)

            TorrentSessionEngine.resume(context, hash)
            awaitDiagnostics("resume transfer", hash) {
                "PAUSED" !in it.effectiveTorrentFlags &&
                it.totalWantedDoneBytes > partial.totalWantedDoneBytes
            }

            val complete = awaitDiagnostics("finish and hash-check payload", hash) {
                it.totalWantedBytes == payload.size.toLong() &&
                it.totalWantedDoneBytes == payload.size.toLong() &&
                it.completedPieces == torrentInfo.numPieces() &&
                it.totalPieces == torrentInfo.numPieces()
            }
            assertTrue(
                "Payload counter must remain positive and monotonic: partial=${partial.totalPayloadDownloadedBytes}, " +
                    "complete=${complete.totalPayloadDownloadedBytes}",
                complete.totalPayloadDownloadedBytes >= partial.totalPayloadDownloadedBytes &&
                    complete.totalPayloadDownloadedBytes > 0L
            )
            assertTrue("A completed piece event must be recorded", complete.lastSuccessfulPieceDownloadMs > 0L)
            assertEquals(0L, complete.hashFailures)

            val downloadedFile = File(downloadDir, filename)
            assertTrue("Downloaded file must exist", downloadedFile.isFile)
            assertEquals(payload.size.toLong(), downloadedFile.length())
            assertTrue(
                "Downloaded SHA-256 must match the seed",
                MessageDigest.isEqual(sha256(payload), sha256(downloadedFile.readBytes()))
            )
            val entity = TorrentRepository(AppDatabase.getInstance(context).torrentDao()).getByHash(hash)
            assertNotNull(entity)
            assertEquals(100, entity?.progressPercent)
        } finally {
            try {
                infoHash?.let { hash ->
                TorrentSessionEngine.cancel(context, hash, deleteFiles = true)
                withTimeout(10_000L) {
                    val repo = TorrentRepository(AppDatabase.getInstance(context).torrentDao())
                    while (repo.getByHash(hash) != null) delay(50L)
                }
                }
            } finally {
                seedSession.stop()
                root.deleteRecursively()
            }
        }
    }

    private suspend fun awaitDiagnostics(
        stage: String,
        infoHash: String,
        predicate: (com.example.data.model.TorrentDiagnosticsSnapshot) -> Boolean
    ): com.example.data.model.TorrentDiagnosticsSnapshot {
        var latest: com.example.data.model.TorrentDiagnosticsSnapshot? = null
        try {
            return withTimeout(30_000L) {
                while (true) {
                    val snapshot = withContext(Dispatchers.IO) {
                        val context = InstrumentationRegistry.getInstrumentation().targetContext
                        TorrentSessionEngine.getDiagnostics(context, infoHash)
                    }
                    latest = snapshot
                    if (predicate(snapshot)) return@withTimeout snapshot
                    delay(200L)
                }
                error("Diagnostics condition not reached for $infoHash")
            }
        } catch (error: TimeoutCancellationException) {
            throw AssertionError("Timed out at '$stage' for $infoHash; latest diagnostics=$latest", error)
        }
    }

    private fun seederSettings(bindAddress: String, port: Int): SettingsPack = SettingsPack().apply {
        setInteger(settings_pack.int_types.alert_mask.swigValue(), 0x7fffffff)
        setString(settings_pack.string_types.listen_interfaces.swigValue(), "$bindAddress:$port")
        setBoolean(settings_pack.bool_types.enable_dht.swigValue(), false)
        setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), false)
        setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), false)
        setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), false)
        setBoolean(settings_pack.bool_types.enable_outgoing_tcp.swigValue(), true)
        setBoolean(settings_pack.bool_types.enable_incoming_tcp.swigValue(), true)
        setBoolean(settings_pack.bool_types.enable_outgoing_utp.swigValue(), true)
        setBoolean(settings_pack.bool_types.enable_incoming_utp.swigValue(), true)
    }

    private fun createPrivateTorrent(name: String, payload: ByteArray): ByteArray {
        val pieceLength = 16 * 1024
        val hashes = ByteArrayOutputStream()
        var offset = 0
        while (offset < payload.size) {
            val end = (offset + pieceLength).coerceAtMost(payload.size)
            hashes.write(MessageDigest.getInstance("SHA-1").digest(payload.copyOfRange(offset, end)))
            offset = end
        }

        val info = ByteArrayOutputStream().apply {
            write("d6:lengthi${payload.size}e4:name${name.length}:$name".toByteArray(StandardCharsets.US_ASCII))
            write("12:piece lengthi${pieceLength}e6:pieces${hashes.size()}:".toByteArray(StandardCharsets.US_ASCII))
            write(hashes.toByteArray())
            write("7:privatei1ee".toByteArray(StandardCharsets.US_ASCII))
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            write("d4:info".toByteArray(StandardCharsets.US_ASCII))
            write(info)
            write('e'.code)
        }.toByteArray()
    }

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

}
