package com.example.engine.torrent

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import com.example.data.dao.DownloadDao
import com.example.data.database.AppDatabase
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaDownload
import com.example.data.model.MediaType
import com.example.data.model.TorrentDiagnosticsSnapshot
import com.example.data.model.TorrentEntity
import com.example.data.model.TorrentFileEntity
import com.example.data.model.TorrentPeerInfo
import com.example.data.model.TorrentPreviewFile
import com.example.data.model.TorrentPreviewInfo
import com.example.data.model.TorrentState
import com.example.data.model.TorrentTrackerStatus
import com.example.data.repository.TorrentRepository
import com.example.engine.downloader.DownloadForegroundService
import com.example.engine.downloader.DownloadNotificationHelper
import com.example.util.ErrorDiagnosticsHelper
import com.example.util.SecurityGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Operation
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.swig.peer_info
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.BlockFinishedAlert
import org.libtorrent4j.alerts.DhtStatsAlert
import org.libtorrent4j.alerts.FastresumeRejectedAlert
import org.libtorrent4j.alerts.FileErrorAlert
import org.libtorrent4j.alerts.HashFailedAlert
import org.libtorrent4j.alerts.ListenFailedAlert
import org.libtorrent4j.alerts.ListenSucceededAlert
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.PeerConnectAlert
import org.libtorrent4j.alerts.PeerDisconnectedAlert
import org.libtorrent4j.alerts.PeerErrorAlert
import org.libtorrent4j.alerts.PieceFinishedAlert
import org.libtorrent4j.alerts.SaveResumeDataAlert
import org.libtorrent4j.alerts.SaveResumeDataFailedAlert
import org.libtorrent4j.alerts.SessionErrorAlert
import org.libtorrent4j.alerts.StateUpdateAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.alerts.TrackerErrorAlert
import org.libtorrent4j.alerts.TrackerReplyAlert
import org.libtorrent4j.alerts.UdpErrorAlert
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

internal fun publicFallbackTrackerUrls(
    isPrivate: Boolean?,
    existingTrackerUrls: Collection<String>
): List<String> {
    if (isPrivate != false) return emptyList()

    val existing = existingTrackerUrls.map { it.trimEnd('/') }.toSet()
    return listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "https://tracker.tamersunion.org:443/announce"
    ).filterNot { it.trimEnd('/') in existing }
}

/**
 * Production BitTorrent P2P Session Engine powered by libtorrent4j (arvidn/libtorrent 2.x).
 * Runs outside the Main Thread using Kotlin Coroutines, supports DHT, PEX, Trackers,
 * Magnet metadata fetching, selective file download, sequential mode, pause/resume,
 * fastresume persistence, hash verification, speed limits, and seeding control.
 */
object TorrentSessionEngine {

    private class TorrentRuntimeMetrics {
        val lastPayloadBytes = AtomicLong(-1L)
        val lastPayloadReceivedMs = AtomicLong(0L)
        val lastSuccessfulPieceDownloadMs = AtomicLong(0L)
        val blockFinishedEvents = AtomicLong(0L)
        val diskWriteErrors = AtomicLong(0L)
        val hashFailures = AtomicLong(0L)
        val protocolErrors = ConcurrentLinkedDeque<String>()
        @Volatile var resumeDataStatus: String = "غير متاح"
    }

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var sessionManager: SessionManager? = null
    private var tickerJob: Job? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var isStarted = false

    private val lastDbPersistMs = ConcurrentHashMap<String, Long>()
    private val firstPeerAttemptMs = ConcurrentHashMap<String, Long>()
    private val lastReannounceMs = ConcurrentHashMap<String, Long>()
    private val trackerStatusesMap = ConcurrentHashMap<String, ConcurrentHashMap<String, TorrentTrackerStatus>>()
    private val recentAlertsQueue = ConcurrentLinkedDeque<String>()
    private val globalProtocolErrors = ConcurrentLinkedDeque<String>()
    private val actualListenEndpoints = ConcurrentHashMap<String, String>()
    private val pendingTorrentEntities = ConcurrentHashMap<String, TorrentEntity>()
    private val runtimeMetrics = ConcurrentHashMap<String, TorrentRuntimeMetrics>()

    @Volatile
    private var lastSuccessfulContactMs: Long = 0L

    @Volatile
    private var lastListenError: String? = null

    @Volatile
    private var lastDhtNodes: Long = 0L

    private fun recordAlert(msg: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        recentAlertsQueue.addFirst("[$ts] $msg")
        while (recentAlertsQueue.size > 50) {
            recentAlertsQueue.pollLast()
        }
    }

    private fun recordProtocolError(infoHash: String, message: String) {
        val hash = infoHash.lowercase()
        val metrics = runtimeMetrics.getOrPut(hash) { TorrentRuntimeMetrics() }
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val entry = "[$ts] $message"
        metrics.protocolErrors.addFirst(entry)
        while (metrics.protocolErrors.size > 25) metrics.protocolErrors.pollLast()
        recordGlobalProtocolError("[$hash] $message", entry)
    }

    private fun recordGlobalProtocolError(message: String, entry: String? = null) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        globalProtocolErrors.addFirst(entry ?: "[$ts] $message")
        while (globalProtocolErrors.size > 25) globalProtocolErrors.pollLast()
        recordAlert(message)
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun isNativeEngineAvailable(): Boolean {
        return runCatching {
            org.libtorrent4j.LibTorrent.version()
            true
        }.getOrDefault(false)
    }

    @Synchronized
    fun ensureStarted(context: Context): Boolean {
        appContext = context.applicationContext
        TorrentSettingsManager.init(context.applicationContext)
        if (isStarted && sessionManager?.isRunning == true) return true
        if (!isNativeEngineAvailable()) return false

        return runCatching {
            val sm = SessionManager()
            val settings = TorrentSettingsManager.settings.value
            val pack = buildSettingsPack(settings)
            actualListenEndpoints.clear()
            sm.addListener(createAlertListener())
            sm.start(SessionParams(pack))
            sessionManager = sm
            isStarted = true
            registerNetworkCallback(context.applicationContext)
            startTickerLoop()
            true
        }.onFailure { err ->
            ErrorDiagnosticsHelper.recordError("TORRENT_INIT", "libtorrent://session", err)
        }.getOrDefault(false)
    }

    private fun resolveActiveListenInterfaces(): String {
        val endpoints = mutableListOf<String>()
        runCatching {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                    val host = addr.hostAddress?.substringBefore('%') ?: continue
                    if (addr is java.net.Inet4Address) {
                        endpoints.add("$host:0")
                    }
                }
            }
        }
        return if (endpoints.isNotEmpty()) endpoints.joinToString(",") else "0.0.0.0:6881"
    }

    private fun registerNetworkCallback(ctx: Context) {
        runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    lastListenError = null
                    actualListenEndpoints.clear()
                    applySettings(TorrentSettingsManager.settings.value)
                    runCatching { sessionManager?.reopenNetworkSockets() }
                }
            })
        }
    }

    private fun buildSettingsPack(s: TorrentSettings): SettingsPack {
        return SettingsPack().apply {
            setInteger(settings_pack.int_types.alert_mask.swigValue(), 0x7fffffff)
            setBoolean(settings_pack.bool_types.enable_dht.swigValue(), s.dhtEnabled)
            setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_outgoing_tcp.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_incoming_tcp.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_outgoing_utp.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_incoming_utp.swigValue(), true)
            setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
            setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true)
            setInteger(
                settings_pack.int_types.download_rate_limit.swigValue(),
                if (s.maxDownloadRateKbps > 0) s.maxDownloadRateKbps * 1024 else 0
            )
            setInteger(
                settings_pack.int_types.upload_rate_limit.swigValue(),
                if (s.maxUploadRateKbps > 0) s.maxUploadRateKbps * 1024 else 0
            )
            setInteger(settings_pack.int_types.connections_limit.swigValue(), s.maxConnections.coerceAtLeast(100))
            setInteger(settings_pack.int_types.active_downloads.swigValue(), s.maxActiveDownloads.coerceAtLeast(3))
            setInteger(settings_pack.int_types.active_limit.swigValue(), (s.maxActiveDownloads * 4).coerceAtLeast(12))
            setInteger(settings_pack.int_types.active_seeds.swigValue(), 5)
            setString(settings_pack.string_types.listen_interfaces.swigValue(), resolveActiveListenInterfaces())
            setString(settings_pack.string_types.user_agent.swigValue(), "IRQDownload/2.4")
            if (s.dhtEnabled) {
                setString(
                    settings_pack.string_types.dht_bootstrap_nodes.swigValue(),
                    "router.bittorrent.com:6881,router.utorrent.com:6881,dht.transmissionbt.com:6881,dht.aelitis.com:6881"
                )
            }
        }
    }

    fun applySettings(settings: TorrentSettings) {
        val sm = sessionManager ?: return
        if (!sm.isRunning) return
        try {
            lastListenError = null
            sm.applySettings(buildSettingsPack(settings))
        } catch (err: Exception) {
            recordGlobalProtocolError("Failed to apply libtorrent settings: ${err.localizedMessage}")
            ErrorDiagnosticsHelper.recordError("TORRENT_SETTINGS", "libtorrent://settings", err)
            return
        }
        engineScope.launch {
            val repo = TorrentRepository(AppDatabase.getInstance(appContext ?: return@launch).torrentDao())
            for (entity in repo.getAllSync()) {
                val handle = findHandle(entity.infoHash) ?: continue
                applyDiscoveryFlags(handle, handle.torrentFile()?.isPrivate(), settings)
            }
        }
    }

    private fun stateDir(context: Context): File {
        val dir = File(context.filesDir, "torrent_state")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun isSafeChildPath(baseDir: File, relativePath: String): Boolean {
        if (relativePath.contains("..")) return false
        return runCatching {
            val baseCanonical = baseDir.canonicalFile
            val targetCanonical = File(baseCanonical, relativePath).canonicalFile
            targetCanonical.path.startsWith(baseCanonical.path + File.separator) || targetCanonical == baseCanonical
        }.getOrDefault(false)
    }

    fun checkConstraintsSatisfied(context: Context, settings: TorrentSettings): String? {
        if (settings.wifiOnly) {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork
            val caps = cm?.getNetworkCapabilities(network)
            val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            if (!isWifi) {
                return "التحميل مقيد بشبكة Wi-Fi فقط في إعدادات التورنت."
            }
        }
        if (!settings.downloadOnLowBattery) {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            if (!isCharging && level in 0..15 && scale > 0 && (level * 100 / scale) <= 15) {
                return "تم إيقاف التورنت مؤقتاً لأن البطارية منخفضة (<=15%)."
            }
        }
        return null
    }

    suspend fun fetchMetadataPreview(
        context: Context,
        rawInput: String?,
        torrentFileBytes: ByteArray? = null
    ): Result<TorrentPreviewInfo> = withContext(Dispatchers.IO) {
        try {
            if (torrentFileBytes != null && torrentFileBytes.isNotEmpty()) {
                return@withContext parseBytesToPreview("file://local.torrent", torrentFileBytes)
            }

            val trimmed = rawInput?.trim().orEmpty()
            if (trimmed.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("يرجى إدخال رابط Magnet أو ملف .torrent صالح."))
            }

            if (trimmed.startsWith("magnet:?", ignoreCase = true)) {
                val parsed = TorrentParser.parseMagnetUri(trimmed)
                    ?: return@withContext Result.failure(IllegalArgumentException("رابط Magnet غير صالح."))

                if (ensureStarted(context)) {
                    val sm = sessionManager
                    val tempDir = File(context.cacheDir, "magnet_meta")
                    if (!tempDir.exists()) tempDir.mkdirs()
                    val fetchedBytes = runCatching { sm?.fetchMagnet(trimmed, 25, tempDir) }.getOrNull()
                    if (fetchedBytes != null && fetchedBytes.isNotEmpty()) {
                        val preview = parseBytesToPreview(trimmed, fetchedBytes)
                        if (preview.isSuccess) return@withContext preview
                    }
                }

                // Fallback preview from Magnet metadata (files will be populated once peers deliver metadata)
                return@withContext Result.success(
                    TorrentPreviewInfo(
                        infoHash = parsed.infoHashHex.lowercase(),
                        name = parsed.name,
                        totalBytes = 0L,
                        sourceUri = trimmed,
                        trackers = parsed.trackers,
                        files = emptyList(),
                        torrentFileBytes = null
                    )
                )
            }

            if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
                return@withContext Result.failure(
                    IllegalArgumentException("يرجى إدخال رابط Magnet أو http/https صالح، أو اختيار ملف .torrent عبر زر «اختيار ملف .torrent».")
                )
            }

            val safeUrl = SecurityGuard.sanitizeExternalUrl(trimmed)
                ?: return@withContext Result.failure(IllegalArgumentException("الرابط غير صالح أو غير آمن."))
            val req = Request.Builder().url(safeUrl).header("User-Agent", "IRQDownload/2.4").build()
            val bytes = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.bytes()
            } ?: return@withContext Result.failure(IllegalStateException("تعذر تنزيل ملف .torrent من الرابط."))

            parseBytesToPreview(safeUrl, bytes)
        } catch (t: Throwable) {
            ErrorDiagnosticsHelper.recordError("TORRENT_PREVIEW", rawInput.orEmpty(), t)
            Result.failure(t)
        }
    }

    private fun parseBytesToPreview(sourceUri: String, bytes: ByteArray): Result<TorrentPreviewInfo> {
        // Try native TorrentInfo first if available, else fallback to pure-Kotlin TorrentParser
        if (isNativeEngineAvailable()) {
            val nativeRes = runCatching {
                val ti = TorrentInfo.bdecode(bytes)
                val fs = ti.files()
                val filesList = (0 until fs.numFiles()).map { idx ->
                    val rel = fs.filePath(idx)
                    TorrentPreviewFile(
                        fileIndex = idx,
                        relativePath = rel,
                        sizeBytes = fs.fileSize(idx),
                        selected = true,
                        mimeCategory = TorrentRepository.classifyMimeCategory(rel)
                    )
                }
                val trackers = TorrentParser.parseTorrentBytes(sourceUri, bytes)?.trackers.orEmpty()
                TorrentPreviewInfo(
                    infoHash = ti.infoHash().toHex().lowercase(),
                    name = ti.name().ifBlank { "Torrent_${ti.infoHash().toHex().take(8)}" },
                    totalBytes = ti.totalSize(),
                    sourceUri = sourceUri,
                    trackers = trackers,
                    files = filesList,
                    torrentFileBytes = bytes
                )
            }
            if (nativeRes.isSuccess) return nativeRes
        }

        val parsed = TorrentParser.parseTorrentBytes(sourceUri, bytes)
            ?: return Result.failure(IllegalArgumentException("ملف التورنت تالف أو غير صالح."))
        val filesList = parsed.files.mapIndexed { idx, f ->
            TorrentPreviewFile(
                fileIndex = idx,
                relativePath = f.path,
                sizeBytes = f.lengthBytes,
                selected = true,
                mimeCategory = TorrentRepository.classifyMimeCategory(f.path)
            )
        }
        return Result.success(
            TorrentPreviewInfo(
                infoHash = parsed.infoHashHex.lowercase(),
                name = parsed.name,
                totalBytes = parsed.totalBytes,
                sourceUri = sourceUri,
                trackers = parsed.trackers,
                files = filesList,
                torrentFileBytes = bytes
            )
        )
    }

    suspend fun startTorrent(
        context: Context,
        preview: TorrentPreviewInfo,
        saveDirPath: String,
        selectedFileIndices: Set<Int>?,
        sequential: Boolean
    ): Result<TorrentEntity> = withContext(Dispatchers.IO) {
        val ctx = context.applicationContext
        TorrentSettingsManager.init(ctx)
        val settings = TorrentSettingsManager.settings.value
        val db = AppDatabase.getInstance(ctx)
        val repo = TorrentRepository(db.torrentDao())

        val normalizedHash = preview.infoHash.lowercase()
        if (normalizedHash.length < 32) {
            return@withContext Result.failure(IllegalArgumentException("InfoHash غير صالح."))
        }
        if (preview.files.isNotEmpty() && selectedFileIndices != null &&
            preview.files.none { it.fileIndex in selectedFileIndices }
        ) {
            return@withContext Result.failure(IllegalArgumentException("اختر ملفاً واحداً على الأقل للتنزيل."))
        }

        // Duplicate prevention via Info Hash
        val existing = repo.getByHash(normalizedHash)
        if (existing != null && existing.state != TorrentState.CANCELLED.name) {
            return@withContext Result.failure(IllegalStateException("هذا التورنت مضاف مسبقاً (${existing.name})."))
        }

        val constraintError = checkConstraintsSatisfied(ctx, settings)
        val targetSaveDir = File(saveDirPath.ifBlank { settings.savePath.ifBlank { TorrentSettingsManager.getDefaultSaveDir(ctx).absolutePath } })
        if (!targetSaveDir.exists()) targetSaveDir.mkdirs()

        // Path traversal validation for all known files
        for (f in preview.files) {
            if (!isSafeChildPath(targetSaveDir, f.relativePath)) {
                return@withContext Result.failure(SecurityException("مسار ملف غير آمن داخل التورنت: ${f.relativePath}"))
            }
        }

        // Storage space check
        val requiredBytes = if (preview.files.isEmpty()) {
            preview.totalBytes
        } else {
            preview.files.filter { selectedFileIndices == null || selectedFileIndices.contains(it.fileIndex) }.sumOf { it.sizeBytes }
        }
        val availableBytes = getAvailableStorageBytes(targetSaveDir.absolutePath)
        if (requiredBytes > 0L && availableBytes in 1L until requiredBytes) {
            return@withContext Result.failure(
                IllegalStateException(
                    "مساحة التخزين غير كافية: المطلوب ${com.example.util.FormatUtils.formatBytes(requiredBytes)} والمتوفر ${com.example.util.FormatUtils.formatBytes(availableBytes)}"
                )
            )
        }

        // Save .torrent file to app state dir if bytes available
        var savedTorrentPath: String? = null
        if (preview.torrentFileBytes != null && preview.torrentFileBytes.isNotEmpty()) {
            val tf = File(stateDir(ctx), "$normalizedHash.torrent")
            tf.writeBytes(preview.torrentFileBytes)
            savedTorrentPath = tf.absolutePath
        }

        val resumeFile = File(stateDir(ctx), "$normalizedHash.fastresume")
        val initialState = when {
            constraintError != null -> TorrentState.PAUSED
            preview.files.isEmpty() -> TorrentState.FETCHING_METADATA
            else -> TorrentState.INITIALIZING
        }

        val entity = TorrentEntity(
            infoHash = normalizedHash,
            name = SecurityGuard.sanitizeFileName(preview.name),
            sourceUri = preview.sourceUri,
            saveDir = targetSaveDir.absolutePath,
            totalBytes = preview.totalBytes,
            state = initialState.name,
            sequentialDownload = sequential,
            errorMessage = constraintError,
            resumeDataPath = resumeFile.absolutePath,
            torrentFilePath = savedTorrentPath,
            trackersJson = JSONArray(preview.trackers).toString()
        )
        repo.upsertTorrent(entity)

        if (preview.files.isNotEmpty()) {
            val fileEntities = preview.files.map { pf ->
                val isSel = selectedFileIndices == null || selectedFileIndices.contains(pf.fileIndex)
                TorrentFileEntity(
                    infoHash = normalizedHash,
                    fileIndex = pf.fileIndex,
                    relativePath = pf.relativePath,
                    sizeBytes = pf.sizeBytes,
                    priority = if (isSel) 4 else 0,
                    mimeCategory = pf.mimeCategory
                )
            }
            repo.upsertFiles(fileEntities)
        }

        if (constraintError != null) {
            return@withContext Result.success(entity)
        }

        if (!ensureStarted(ctx)) {
            val failed = entity.copy(state = TorrentState.FAILED.name, errorMessage = "تعذر تشغيل محرك libtorrent4j على هذا الجهاز.")
            repo.updateTorrent(failed)
            return@withContext Result.failure(IllegalStateException(failed.errorMessage))
        }

        launchTorrentHandle(ctx, entity, repo.getFilesSync(normalizedHash))
        DownloadNotificationHelper(ctx).showProgressNotification(
            downloadId = normalizedHash.hashCode().toLong(),
            title = entity.name,
            progress = 0,
            speed = "0 KB/s",
            eta = "--:--"
        )
        Result.success(entity)
    }

    private fun launchTorrentHandle(context: Context, entity: TorrentEntity, files: List<TorrentFileEntity>) {
        val sm = sessionManager ?: return
        val saveDir = File(entity.saveDir).apply { if (!exists()) mkdirs() }
        val torrentFile = entity.torrentFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val resumeFile = entity.resumeDataPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }

        runCatching {
            val hash = entity.infoHash.lowercase()
            val existingHandle = findHandle(hash)
            firstPeerAttemptMs[hash] = System.currentTimeMillis()
            var isPrivate: Boolean? = null
            val baseFlags = if (entity.sequentialDownload) {
                TorrentFlags.AUTO_MANAGED.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            } else {
                TorrentFlags.AUTO_MANAGED
            }
            pendingTorrentEntities[hash] = entity
            if (torrentFile != null) {
                val ti = TorrentInfo(torrentFile)
                isPrivate = ti.isPrivate()
                val priorities = if (files.isNotEmpty()) {
                    Array(ti.numFiles()) { idx ->
                        val p = files.firstOrNull { it.fileIndex == idx }?.priority ?: 4
                        intToPriority(p)
                    }
                } else {
                    Array(ti.numFiles()) { Priority.DEFAULT }
                }
                sm.download(ti, saveDir, resumeFile, priorities, null, baseFlags)
            } else {
                sm.download(entity.sourceUri, saveDir, baseFlags)
            }
            existingHandle?.let { handle ->
                pendingTorrentEntities.remove(hash)
                prepareDownloadHandle(handle, hash, isPrivate)
            }
            DownloadForegroundService.start(context, 1)
        }.onFailure { err ->
            pendingTorrentEntities.remove(entity.infoHash.lowercase())
            ErrorDiagnosticsHelper.recordError("TORRENT_START", entity.sourceUri, err)
            engineScope.launch {
                val repo = TorrentRepository(AppDatabase.getInstance(context).torrentDao())
                repo.updateTorrent(entity.copy(state = TorrentState.FAILED.name, errorMessage = err.localizedMessage))
            }
        }
    }

    private fun prepareDownloadHandle(handle: TorrentHandle, hash: String, isPrivate: Boolean?) {
        if (!handle.isValid) return

        deduplicateTrackers(handle, hash)
        val flags = handle.getFlags()
        val wasSeedMode = flags.and_(TorrentFlags.SEED_MODE).non_zero()
        val flagsToClear = listOf(
            TorrentFlags.SEED_MODE,
            TorrentFlags.UPLOAD_MODE,
            TorrentFlags.SHARE_MODE,
            TorrentFlags.STOP_WHEN_READY,
            TorrentFlags.PAUSED,
            TorrentFlags.DEFAULT_DONT_DOWNLOAD
        ).reduce { combined, flag -> combined.or_(flag) }
        handle.unsetFlags(flagsToClear)
        handle.setFlags(TorrentFlags.AUTO_MANAGED)

        applyDiscoveryFlags(handle, isPrivate, TorrentSettingsManager.settings.value)

        handle.resume()
        if (wasSeedMode) {
            recordAlert("Stale seed_mode flag found for $hash; forcing a hash check")
            handle.forceRecheck()
        }
        if (isPrivate == false) addPublicFallbackTrackers(handle, false)
        handle.forceReannounce()
        recordAlert(
            "Torrent handle ready $hash (private=${isPrivate ?: "unknown"}, " +
                "filePriorities=${handle.filePriorities().count { it != Priority.IGNORE }}, " +
                "trackers=${handle.trackers().size})"
        )
    }

    private fun applyDiscoveryFlags(
        handle: TorrentHandle,
        isPrivate: Boolean?,
        settings: TorrentSettings
    ) {
        when (isPrivate) {
            true -> handle.setFlags(
                TorrentFlags.DISABLE_DHT
                    .or_(TorrentFlags.DISABLE_LSD)
                    .or_(TorrentFlags.DISABLE_PEX)
            )
            false -> {
                if (settings.dhtEnabled) handle.unsetFlags(TorrentFlags.DISABLE_DHT)
                else handle.setFlags(TorrentFlags.DISABLE_DHT)
                handle.unsetFlags(TorrentFlags.DISABLE_LSD)
                if (settings.pexEnabled) handle.unsetFlags(TorrentFlags.DISABLE_PEX)
                else handle.setFlags(TorrentFlags.DISABLE_PEX)
            }
            null -> Unit
        }
    }

    private fun pauseHandle(handle: TorrentHandle) {
        handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
        handle.pause()
        handle.saveResumeData()
    }

    private fun addPublicFallbackTrackers(handle: TorrentHandle, isPrivate: Boolean?): Boolean {
        val trackerUrls = publicFallbackTrackerUrls(isPrivate, handle.trackers().map { it.url() })
        trackerUrls.forEachIndexed { idx, url ->
            handle.addTracker(org.libtorrent4j.AnnounceEntry(url).apply { tier(idx.toShort()) })
        }
        return trackerUrls.isNotEmpty()
    }

    private fun deduplicateTrackers(handle: TorrentHandle, hash: String) {
        val trackers = handle.trackers()
        val seen = HashSet<String>()
        val unique = trackers.filter { tracker ->
            val url = tracker.url().trim().trimEnd('/')
            url.isNotEmpty() && seen.add(url)
        }
        if (unique.size != trackers.size) {
            handle.replaceTrackers(unique)
            recordAlert("Removed ${trackers.size - unique.size} duplicate/empty tracker entries for $hash")
        }
    }

    internal fun connectPeer(infoHash: String, address: String, port: Int) {
        require(port in 1..65535) { "Peer port must be between 1 and 65535" }
        val handle = findHandle(infoHash.lowercase())
            ?: error("Torrent handle is not available for $infoHash")
        require(handle.isValid) { "Torrent handle is invalid for $infoHash" }
        handle.swig().connect_peer(org.libtorrent4j.TcpEndpoint(address, port).swig())
    }

    fun reannounce(context: Context, infoHash: String): String {
        val hash = infoHash.lowercase()
        val now = System.currentTimeMillis()
        val last = lastReannounceMs[hash] ?: 0L
        if (now - last < 15_000L) {
            val waitSec = ((15_000L - (now - last)) / 1000L).coerceAtLeast(1L)
            return "يرجى الانتظار $waitSec ثانية احتراماً لحدود خادم التتبع."
        }
        val th = findHandle(hash) ?: return "المهمة غير محملة في الجلسة — اضغط استئناف."
        lastReannounceMs[hash] = now
        firstPeerAttemptMs[hash] = now
        return runCatching {
            th.forceReannounce()
            recordAlert("Manual reannounce triggered for $hash")
            "تم إرسال طلب إعادة الاتصال بالمتتبعات والأقران."
        }.getOrElse { err ->
            recordAlert("Reannounce error: ${err.localizedMessage}")
            "تعذر إعادة الاتصال: ${err.localizedMessage}"
        }
    }

    fun getDiagnostics(context: Context, infoHash: String? = null): TorrentDiagnosticsSnapshot {
        val sm = sessionManager
        val settings = TorrentSettingsManager.settings.value
        val saveDirPath = settings.savePath.ifBlank { TorrentSettingsManager.getDefaultSaveDir(context).absolutePath }
        val saveDir = File(saveDirPath)
        val writable = runCatching { (saveDir.exists() || saveDir.mkdirs()) && saveDir.canWrite() }.getOrDefault(false)
        val version = runCatching { org.libtorrent4j.LibTorrent.version() }.getOrDefault("Unavailable")
        val dhtNodes = runCatching { sm?.stats()?.dhtNodes() ?: lastDhtNodes }.getOrDefault(lastDhtNodes)
        lastDhtNodes = dhtNodes

        val th = infoHash?.let { findHandle(it.lowercase()) }
        val st = runCatching { th?.status(TorrentHandle.QUERY_PIECES) }.getOrNull()
        val metrics = infoHash?.lowercase()?.let { runtimeMetrics[it] }
        val trackers = infoHash?.let { trackerStatusesMap[it.lowercase()]?.values?.toList() }.orEmpty()
        val peerInfos = runCatching { th?.peerInfo().orEmpty() }.getOrDefault(emptyList())
        val downloadQueue = runCatching { th?.downloadQueue.orEmpty() }.getOrDefault(emptyList())
        val info = runCatching { th?.torrentFile() }.getOrNull()
        val fileStorage = runCatching { info?.files() }.getOrNull()
        val filePriorities = runCatching {
            val priorities = th?.filePriorities().orEmpty()
            priorities.mapIndexed { index, priority ->
                val path = fileStorage?.let { storage ->
                    if (index < storage.numFiles()) storage.filePath(index) else ""
                }.orEmpty()
                "$index: $priority${if (path.isBlank()) "" else " ($path)"}"
            }
        }.getOrDefault(emptyList())
        val piecePriorities = runCatching { th?.piecePriorities().orEmpty() }.getOrDefault(emptyArray())
        val piecePrioritySummary = piecePriorities
            .groupingBy { it.name }
            .eachCount()
            .entries
            .sortedBy { it.key }
            .joinToString(", ") { "${it.key}=${it.value}" }
        val effectiveFlags = runCatching {
            val flags = th?.getFlags() ?: return@runCatching emptyList()
            listOf(
                "AUTO_MANAGED" to TorrentFlags.AUTO_MANAGED,
                "PAUSED" to TorrentFlags.PAUSED,
                "SEED_MODE" to TorrentFlags.SEED_MODE,
                "UPLOAD_MODE" to TorrentFlags.UPLOAD_MODE,
                "SHARE_MODE" to TorrentFlags.SHARE_MODE,
                "STOP_WHEN_READY" to TorrentFlags.STOP_WHEN_READY,
                "DEFAULT_DONT_DOWNLOAD" to TorrentFlags.DEFAULT_DONT_DOWNLOAD,
                "DISABLE_DHT" to TorrentFlags.DISABLE_DHT,
                "DISABLE_LSD" to TorrentFlags.DISABLE_LSD,
                "DISABLE_PEX" to TorrentFlags.DISABLE_PEX,
                "SEQUENTIAL_DOWNLOAD" to TorrentFlags.SEQUENTIAL_DOWNLOAD
            ).filter { (_, flag) -> flags.and_(flag).non_zero() }
                .map { (name, _) -> name }
        }.getOrDefault(emptyList())
        val peerFlagCounts = peerInfos.map { it.flags() }
        fun hasPeerFlag(flags: Int, flag: org.libtorrent4j.swig.peer_flags_t): Boolean =
            flags and flag.to_int() != 0

        val requestedPieces = downloadQueue.count { it.requested() > 0 }
        val requestedBlocks = downloadQueue.sumOf { it.requested() }
        val pendingBlocks = downloadQueue.sumOf {
            (it.blocksInPiece() - it.finished() - it.writing()).coerceAtLeast(0)
        }
        val totalPieces = info?.numPieces() ?: st?.numPieces() ?: 0
        val metadataStatus = when {
            st?.hasMetadata() == true -> "مستلمة ($totalPieces قطعة)"
            st != null && st.state() == TorrentStatus.State.DOWNLOADING_METADATA -> "جارٍ تنزيل البيانات الوصفية"
            th != null -> "بانتظار البيانات الوصفية"
            else -> "غير متاح"
        }
        val establishedPeerFlags = peerFlagCounts.filterNot { hasPeerFlag(it, peer_info.handshake) }

        val stopReason = when {
            sm == null || !sm.isRunning -> "جلسة libtorrent متوقفة حالياً."
            lastListenError != null -> "خطأ منفذ الاستماع: $lastListenError"
            !writable -> "مجلد الحفظ غير قابل للكتابة: $saveDirPath"
            st != null && st.numPeers() == 0 && st.numSeeds() == 0 ->
                if (trackers.any { it.lastError != null }) {
                    "فشل الاتصال بالمتتبعات: ${trackers.firstOrNull { it.lastError != null }?.lastError}"
                } else {
                    "جاري البحث عن بذور (Seeds) وأقران عبر المتتبعات وDHT..."
                }
            else -> null
        }

        return TorrentDiagnosticsSnapshot(
            sessionRunning = sm?.isRunning == true,
            libtorrentVersion = version,
            dhtRunning = sm?.isDhtRunning == true,
            dhtNodes = dhtNodes,
            listenError = lastListenError,
            lastSuccessfulContactMs = lastSuccessfulContactMs,
            handleState = st?.state()?.name ?: "NONE",
            handleValid = th?.isValid == true,
            connectedPeers = st?.numPeers() ?: 0,
            availableSeeds = st?.numSeeds() ?: 0,
            actualPayloadDownloadSpeedBytesPerSec = st?.downloadPayloadRate() ?: 0,
            totalPayloadDownloadedBytes = st?.totalPayloadDownload() ?: 0L,
            totalWantedBytes = st?.totalWanted() ?: 0L,
            totalWantedDoneBytes = st?.totalWantedDone() ?: 0L,
            completedPieces = st?.pieces()?.count() ?: 0,
            totalPieces = totalPieces,
            requestedPieces = requestedPieces,
            requestedBlocks = requestedBlocks,
            pendingBlocks = pendingBlocks,
            metadataStatus = metadataStatus,
            handshakePeers = peerFlagCounts.count { hasPeerFlag(it, peer_info.handshake) },
            peersRemoteChoked = establishedPeerFlags.count { hasPeerFlag(it, peer_info.remote_choked) },
            peersRemoteUnchoked = establishedPeerFlags.count { !hasPeerFlag(it, peer_info.remote_choked) },
            peersInterestedInUs = establishedPeerFlags.count { hasPeerFlag(it, peer_info.remote_interested) },
            peersWeAreInterestedIn = establishedPeerFlags.count { hasPeerFlag(it, peer_info.interesting) },
            activeDownloadingPeers = peerInfos.count { it.downSpeed() > 0 },
            filePriorities = filePriorities,
            piecePrioritySummary = piecePrioritySummary,
            effectiveTorrentFlags = effectiveFlags,
            globalDownloadLimitBytesPerSec = sm?.downloadRateLimit() ?: 0,
            globalUploadLimitBytesPerSec = sm?.uploadRateLimit() ?: 0,
            torrentDownloadLimitBytesPerSec = th?.downloadLimit ?: 0,
            torrentUploadLimitBytesPerSec = th?.uploadLimit ?: 0,
            diskWriteErrors = metrics?.diskWriteErrors?.get() ?: 0L,
            hashFailures = metrics?.hashFailures?.get() ?: 0L,
            availableDiskSpaceBytes = getAvailableStorageBytes(saveDirPath),
            lastSuccessfulPieceDownloadMs = metrics?.lastSuccessfulPieceDownloadMs?.get() ?: 0L,
            lastPayloadReceivedMs = metrics?.lastPayloadReceivedMs?.get() ?: 0L,
            blockFinishedEvents = metrics?.blockFinishedEvents?.get() ?: 0L,
            actualListenEndpoints = actualListenEndpoints.values.sorted(),
            socketProtocolErrors = (metrics?.protocolErrors?.toList().orEmpty() + globalProtocolErrors.toList())
                .distinct()
                .take(25),
            resumeDataStatus = metrics?.resumeDataStatus ?: "غير متاح",
            savePath = saveDirPath,
            savePathWritable = writable,
            trackerStatuses = trackers,
            recentAlerts = recentAlertsQueue.toList(),
            stopOrStallReason = stopReason
        )
    }

    fun getAvailableStorageBytes(path: String): Long {
        return runCatching {
            val dir = File(path).apply { if (!exists()) mkdirs() }
            val stat = android.os.StatFs(dir.absolutePath)
            stat.availableBytes
        }.getOrDefault(-1L)
    }

    fun pauseAll(context: Context) {
        val ctx = context.applicationContext
        engineScope.launch {
            val repo = TorrentRepository(AppDatabase.getInstance(ctx).torrentDao())
            val active = repo.getAllSync().filter {
                it.state == TorrentState.DOWNLOADING.name ||
                    it.state == TorrentState.FETCHING_METADATA.name ||
                    it.state == TorrentState.INITIALIZING.name ||
                    it.state == TorrentState.FINDING_PEERS.name ||
                    it.state == TorrentState.CONNECTING.name ||
                    it.state == TorrentState.STALLED.name ||
                    it.state == TorrentState.SEEDING.name ||
                    it.state == TorrentState.QUEUED.name
            }
            active.forEach { pause(ctx, it.infoHash) }
        }
    }

    fun resumeAll(context: Context) {
        val ctx = context.applicationContext
        engineScope.launch {
            val repo = TorrentRepository(AppDatabase.getInstance(ctx).torrentDao())
            val paused = repo.getAllSync().filter {
                it.state == TorrentState.PAUSED.name ||
                    it.state == TorrentState.FAILED.name ||
                    it.state == TorrentState.QUEUED.name
            }
            paused.forEach { resume(ctx, it.infoHash) }
        }
    }

    fun pause(context: Context, infoHash: String) {
        val hash = infoHash.lowercase()
        findHandle(hash)?.let { th ->
            runCatching {
                pauseHandle(th)
            }
        }
        engineScope.launch {
            val repo = TorrentRepository(AppDatabase.getInstance(context).torrentDao())
            val entity = repo.getByHash(hash) ?: return@launch
            repo.updateTorrent(entity.copy(state = TorrentState.PAUSED.name, downloadRateBytesPerSec = 0L, uploadRateBytesPerSec = 0L))
            DownloadNotificationHelper(context).showPausedNotification(hash.hashCode().toLong(), entity.name, entity.progressPercent)
        }
    }

    fun resume(context: Context, infoHash: String) {
        val hash = infoHash.lowercase()
        engineScope.launch {
            TorrentSettingsManager.init(context)
            val settings = TorrentSettingsManager.settings.value
            val repo = TorrentRepository(AppDatabase.getInstance(context).torrentDao())
            val entity = repo.getByHash(hash) ?: return@launch
            val constraintError = checkConstraintsSatisfied(context, settings)
            if (constraintError != null) {
                repo.updateTorrent(entity.copy(state = TorrentState.PAUSED.name, errorMessage = constraintError))
                return@launch
            }
            if (!ensureStarted(context)) return@launch
            val th = findHandle(hash)
            if (th != null) {
                prepareDownloadHandle(th, hash, th.torrentFile()?.isPrivate())
                repo.updateTorrent(entity.copy(state = TorrentState.DOWNLOADING.name, errorMessage = null))
                DownloadForegroundService.start(context, 1)
            } else {
                repo.updateTorrent(entity.copy(state = TorrentState.DOWNLOADING.name, errorMessage = null))
                launchTorrentHandle(context, entity, repo.getFilesSync(hash))
            }
        }
    }

    fun cancel(context: Context, infoHash: String, deleteFiles: Boolean = false) {
        val hash = infoHash.lowercase()
        val sm = sessionManager
        findHandle(hash)?.let { th ->
            runCatching {
                if (deleteFiles) {
                    sm?.remove(th, org.libtorrent4j.SessionHandle.DELETE_FILES)
                } else {
                    sm?.remove(th)
                }
            }
        }
        engineScope.launch {
            val repo = TorrentRepository(AppDatabase.getInstance(context).torrentDao())
            val entity = repo.getByHash(hash)
            entity?.resumeDataPath?.let { runCatching { File(it).delete() } }
            entity?.torrentFilePath?.let { runCatching { File(it).delete() } }
            repo.deleteTorrent(hash)
            DownloadNotificationHelper(context).cancelNotification(hash.hashCode().toLong())
        }
    }

    fun recheckHash(context: Context, infoHash: String) {
        val hash = infoHash.lowercase()
        findHandle(hash)?.let { th ->
            runCatching { th.forceRecheck() }
        }
        engineScope.launch {
            val repo = TorrentRepository(AppDatabase.getInstance(context).torrentDao())
            val entity = repo.getByHash(hash) ?: return@launch
            repo.updateTorrent(entity.copy(state = TorrentState.CHECKING.name))
        }
    }

    fun stopSeeding(context: Context, infoHash: String) {
        val hash = infoHash.lowercase()
        findHandle(hash)?.let { th ->
            runCatching {
                pauseHandle(th)
            }
        }
        engineScope.launch {
            val repo = TorrentRepository(AppDatabase.getInstance(context).torrentDao())
            val entity = repo.getByHash(hash) ?: return@launch
            repo.updateTorrent(entity.copy(state = TorrentState.COMPLETED.name, downloadRateBytesPerSec = 0L, uploadRateBytesPerSec = 0L))
        }
    }

    fun setSequential(context: Context, infoHash: String, enabled: Boolean) {
        val hash = infoHash.lowercase()
        findHandle(hash)?.let { th ->
            runCatching {
                if (enabled) th.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                else th.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            }
        }
        engineScope.launch {
            val repo = TorrentRepository(AppDatabase.getInstance(context).torrentDao())
            val entity = repo.getByHash(hash) ?: return@launch
            repo.updateTorrent(entity.copy(sequentialDownload = enabled))
        }
    }

    fun setFilePriority(context: Context, infoHash: String, fileIndex: Int, priority: Int) {
        val hash = infoHash.lowercase()
        findHandle(hash)?.let { th ->
            runCatching { th.filePriority(fileIndex, intToPriority(priority)) }
        }
        engineScope.launch {
            val repo = TorrentRepository(AppDatabase.getInstance(context).torrentDao())
            repo.updateFilePriority(hash, fileIndex, priority)
        }
    }

    fun getLivePeers(infoHash: String): List<TorrentPeerInfo> {
        val th = findHandle(infoHash.lowercase()) ?: return emptyList()
        return runCatching {
            th.peerInfo().map { p ->
                TorrentPeerInfo(
                    ip = p.ip(),
                    port = 0,
                    client = p.client().ifBlank { "BitTorrent Peer" },
                    downSpeedBytes = p.downSpeed().toLong(),
                    upSpeedBytes = p.upSpeed().toLong(),
                    progress = p.progress()
                )
            }
        }.getOrDefault(emptyList())
    }

    fun restoreTorrentsOnStartup(context: Context) {
        val ctx = context.applicationContext
        TorrentSettingsManager.init(ctx)
        val settings = TorrentSettingsManager.settings.value
        if (!settings.autoResumeOnStart) return

        engineScope.launch {
            val repo = TorrentRepository(AppDatabase.getInstance(ctx).torrentDao())
            val all = repo.getAllSync()
            val toResume = all.filter {
                it.state == TorrentState.DOWNLOADING.name ||
                    it.state == TorrentState.FETCHING_METADATA.name ||
                    it.state == TorrentState.INITIALIZING.name ||
                    it.state == TorrentState.FINDING_PEERS.name ||
                    it.state == TorrentState.CONNECTING.name ||
                    it.state == TorrentState.STALLED.name ||
                    it.state == TorrentState.QUEUED.name
            }
            if (toResume.isEmpty()) return@launch
            if (checkConstraintsSatisfied(ctx, settings) != null) return@launch
            if (!ensureStarted(ctx)) return@launch

            for (entity in toResume) {
                if (findHandle(entity.infoHash) == null) {
                    launchTorrentHandle(ctx, entity, repo.getFilesSync(entity.infoHash))
                }
            }
        }
    }

    private fun findHandle(infoHash: String): TorrentHandle? {
        val sm = sessionManager ?: return null
        return runCatching {
            val sha = Sha1Hash.parseHex(infoHash)
            val h = sm.find(sha)
            if (h != null && h.isValid) h else null
        }.getOrNull()
    }

    private fun intToPriority(p: Int): Priority {
        return when {
            p <= 0 -> Priority.IGNORE
            p <= 2 -> Priority.LOW
            p >= 6 -> Priority.TOP_PRIORITY
            else -> Priority.DEFAULT
        }
    }

    private fun startTickerLoop() {
        tickerJob?.cancel()
        tickerJob = engineScope.launch {
            while (isActive) {
                runCatching { sessionManager?.postTorrentUpdates() }
                delay(1200L)
            }
        }
    }

    private fun createAlertListener(): AlertListener {
        return object : AlertListener {
            override fun types(): IntArray? = null

            override fun alert(alert: Alert<*>) {
                val ctx = appContext ?: return
                when (alert.type()) {
                    AlertType.ADD_TORRENT -> {
                        val a = alert as? AddTorrentAlert ?: return
                        val hash = runCatching {
                            a.params()?.getInfoHashes()?.getBest()?.toHex()?.lowercase()
                                ?: a.handle()?.infoHash()?.toHex()?.lowercase()
                        }.getOrNull()
                        if (hash == null) {
                            recordAlert("Torrent add alert without a usable info hash: ${a.message()}")
                            return
                        }

                        val error = a.error()
                        if (error.isError) {
                            val message = "Torrent add failed [$hash]: ${error.getMessage()}"
                            recordAlert(message)
                            runtimeMetrics.getOrPut(hash) { TorrentRuntimeMetrics() }.resumeDataStatus =
                                "إضافة التورنت فشلت: ${error.getMessage()}"
                            val entity = pendingTorrentEntities.remove(hash)
                            engineScope.launch {
                                val repo = TorrentRepository(AppDatabase.getInstance(ctx).torrentDao())
                                val existing = entity ?: repo.getByHash(hash) ?: return@launch
                                repo.updateTorrent(
                                    existing.copy(
                                        state = TorrentState.FAILED.name,
                                        errorMessage = error.getMessage()
                                    )
                                )
                                DownloadNotificationHelper(ctx).showFailedNotification(
                                    hash.hashCode().toLong(),
                                    existing.name,
                                    error.getMessage()
                                )
                            }
                            return
                        }

                        pendingTorrentEntities.remove(hash)
                        val th = a.handle() ?: findHandle(hash)
                        if (th == null || !th.isValid) {
                            val message = "Torrent add completed without a valid handle [$hash]"
                            recordAlert(message)
                            recordProtocolError(hash, message)
                            return
                        }
                        prepareDownloadHandle(th, hash, th.torrentFile()?.isPrivate())
                    }

                    AlertType.METADATA_RECEIVED -> {
                        val a = alert as? MetadataReceivedAlert ?: return
                        val th = a.handle() ?: return
                        val ti = th.torrentFile() ?: return
                        val hash = ti.infoHash().toHex().lowercase()
                        prepareDownloadHandle(th, hash, ti.isPrivate())
                        val tf = File(stateDir(ctx), "$hash.torrent")
                        runCatching { th.saveResumeData() }
                        engineScope.launch {
                            val repo = TorrentRepository(AppDatabase.getInstance(ctx).torrentDao())
                            val existing = repo.getByHash(hash) ?: return@launch
                            val fs = ti.files()
                            val previousFiles = repo.getFilesSync(hash).associateBy { it.fileIndex }
                            val fileEntities = (0 until fs.numFiles()).map { idx ->
                                val rel = fs.filePath(idx)
                                val priority = previousFiles[idx]?.priority ?: 4
                                th.filePriority(idx, intToPriority(priority))
                                TorrentFileEntity(
                                    infoHash = hash,
                                    fileIndex = idx,
                                    relativePath = rel,
                                    sizeBytes = fs.fileSize(idx),
                                    priority = priority,
                                    mimeCategory = TorrentRepository.classifyMimeCategory(rel)
                                )
                            }
                            repo.upsertFiles(fileEntities)
                            repo.updateTorrent(
                                existing.copy(
                                    name = SecurityGuard.sanitizeFileName(ti.name()),
                                    totalBytes = ti.totalSize(),
                                    torrentFilePath = tf.absolutePath.takeIf { tf.exists() } ?: existing.torrentFilePath,
                                    state = TorrentState.INITIALIZING.name,
                                    errorMessage = null
                                )
                            )
                        }
                    }

                    AlertType.TRACKER_REPLY -> {
                        val a = alert as? TrackerReplyAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        val url = a.trackerUrl().orEmpty()
                        lastSuccessfulContactMs = System.currentTimeMillis()
                        trackerStatusesMap.getOrPut(hash) { ConcurrentHashMap() }[url] =
                            TorrentTrackerStatus(url = url, status = "متصل (${a.numPeers()} أقران)", peers = a.numPeers())
                        recordAlert("Tracker reply [$url]: ${a.numPeers()} peers")
                    }

                    AlertType.TRACKER_ERROR -> {
                        val a = alert as? TrackerErrorAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        val url = a.trackerUrl().orEmpty()
                        val err = a.errorMessage().ifBlank { a.error().getMessage() }
                        trackerStatusesMap.getOrPut(hash) { ConcurrentHashMap() }[url] =
                            TorrentTrackerStatus(url = url, status = "خطأ", lastError = err)
                        recordAlert("Tracker error [$url]: $err")
                    }

                    AlertType.PEER_CONNECT -> {
                        val a = alert as? PeerConnectAlert ?: return
                        lastSuccessfulContactMs = System.currentTimeMillis()
                        recordAlert("Peer connected: ${a.endpoint()}")
                    }

                    AlertType.PEER_DISCONNECTED -> {
                        val a = alert as? PeerDisconnectedAlert ?: return
                        val message =
                            "Peer disconnected: ${a.endpoint()} (${a.operation()}, ${a.error().getMessage()}, ${a.reason()})"
                        if (a.error().isError) recordProtocolError(a.handle()?.infoHash()?.toHex().orEmpty(), message)
                        else recordAlert(message)
                    }

                    AlertType.PEER_ERROR -> {
                        val a = alert as? PeerErrorAlert ?: return
                        val hash = a.handle()?.infoHash()?.toHex().orEmpty()
                        recordProtocolError(hash, "Peer protocol error ${a.endpoint()} (${a.operation()}): ${a.error().getMessage()}")
                    }

                    AlertType.UDP_ERROR -> {
                        val a = alert as? UdpErrorAlert ?: return
                        recordGlobalProtocolError(
                            "UDP socket error ${a.endpoint()} (${a.operation()}): ${a.error().getMessage()}"
                        )
                    }

                    AlertType.SESSION_ERROR -> {
                        val a = alert as? SessionErrorAlert ?: return
                        recordGlobalProtocolError("libtorrent session error: ${a.error().getMessage()}")
                    }

                    AlertType.LISTEN_FAILED -> {
                        val a = alert as? ListenFailedAlert ?: return
                        actualListenEndpoints.remove("${a.socketType().name}/${a.address()}")
                        if (a.operation() == Operation.ENUM_ROUTE) {
                            recordGlobalProtocolError(
                                "Route enumeration unavailable; libtorrent is using best-effort listening: ${a.message()}"
                            )
                        } else {
                            lastListenError = a.message()
                            recordGlobalProtocolError("Listen failed (${a.operation()}, ${a.socketType()}): ${a.message()}")
                        }
                    }

                    AlertType.LISTEN_SUCCEEDED -> {
                        val a = alert as? ListenSucceededAlert ?: return
                        val address = a.address().toString()
                        val socketType = a.socketType().name
                        actualListenEndpoints["$socketType/$address"] = "$socketType $address:${a.port()}"
                        if (socketType == "TCP") lastListenError = null
                        recordAlert("Listen succeeded [$socketType] $address:${a.port()}")
                    }

                    AlertType.DHT_STATS -> {
                        val a = alert as? DhtStatsAlert ?: return
                        lastDhtNodes = runCatching { sessionManager?.stats()?.dhtNodes() ?: lastDhtNodes }.getOrDefault(lastDhtNodes)
                    }

                    AlertType.FILE_ERROR -> {
                        val a = alert as? FileErrorAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        val msg = "${a.operation()} ${a.filename()}: ${a.error().getMessage().ifBlank { "خطأ في الملف" }}"
                        if (a.operation() == Operation.FILE_WRITE ||
                            a.operation() == Operation.FILE_FALLOCATE ||
                            a.operation() == Operation.FILE_TRUNCATE
                        ) {
                            runtimeMetrics.getOrPut(hash) { TorrentRuntimeMetrics() }.diskWriteErrors.incrementAndGet()
                        }
                        recordProtocolError(hash, "File error: $msg")
                        engineScope.launch {
                            val repo = TorrentRepository(AppDatabase.getInstance(ctx).torrentDao())
                            val existing = repo.getByHash(hash) ?: return@launch
                            repo.updateTorrent(existing.copy(state = TorrentState.ERROR.name, errorMessage = msg))
                        }
                    }

                    AlertType.HASH_FAILED -> {
                        val a = alert as? HashFailedAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        runtimeMetrics.getOrPut(hash) { TorrentRuntimeMetrics() }.hashFailures.incrementAndGet()
                        recordProtocolError(hash, "Piece hash failed: piece=${a.pieceIndex()}")
                    }

                    AlertType.BLOCK_FINISHED -> {
                        val a = alert as? BlockFinishedAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        val count = runtimeMetrics.getOrPut(hash) { TorrentRuntimeMetrics() }
                            .blockFinishedEvents.incrementAndGet()
                        if (count == 1L || count % 100L == 0L) {
                            recordAlert("Block finished [$hash]: piece=${a.pieceIndex()} block=${a.blockIndex()} total=$count")
                        }
                    }

                    AlertType.PIECE_FINISHED -> {
                        val a = alert as? PieceFinishedAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        runtimeMetrics.getOrPut(hash) { TorrentRuntimeMetrics() }
                            .lastSuccessfulPieceDownloadMs.set(System.currentTimeMillis())
                        recordAlert("Piece finished [$hash]: ${a.pieceIndex()}")
                    }

                    AlertType.FASTRESUME_REJECTED -> {
                        val a = alert as? FastresumeRejectedAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        val message = "Fast resume rejected (${a.operation()}): ${a.error().getMessage()}"
                        runtimeMetrics.getOrPut(hash) { TorrentRuntimeMetrics() }.resumeDataStatus =
                            "مرفوض: ${a.error().getMessage()}"
                        recordProtocolError(hash, message)
                        engineScope.launch {
                            val repo = TorrentRepository(AppDatabase.getInstance(ctx).torrentDao())
                            val entity = repo.getByHash(hash) ?: return@launch
                            entity.resumeDataPath?.let { File(it).delete() }
                            repo.updateTorrent(entity.copy(state = TorrentState.CHECKING_FILES.name))
                        }
                    }

                    AlertType.STATE_UPDATE -> {
                        val a = alert as? StateUpdateAlert ?: return
                        val statuses = a.status() ?: return
                        val now = System.currentTimeMillis()
                        for (st in statuses) {
                            val hash = st.getInfoHashes().getBest().toHex().lowercase()
                            val last = lastDbPersistMs[hash] ?: 0L
                            if (now - last < 900L) continue
                            lastDbPersistMs[hash] = now

                            val dlRate = st.downloadPayloadRate().toLong()
                            val ulRate = st.uploadPayloadRate().toLong()
                            val totalWanted = st.totalWanted()
                            val totalWantedDone = st.totalWantedDone()
                            val pct = if (totalWanted > 0L) {
                                ((totalWantedDone * 100L) / totalWanted).toInt().coerceIn(0, 100)
                            } else {
                                0
                            }
                            val remaining = (totalWanted - totalWantedDone).coerceAtLeast(0L)
                            val eta = if (dlRate > 0) remaining / dlRate else -1L
                            val isPaused = st.flags().and_(TorrentFlags.PAUSED).non_zero()
                            val isAutoManaged = st.flags().and_(TorrentFlags.AUTO_MANAGED).non_zero()
                            val ltState = st.state()
                            val metrics = runtimeMetrics.getOrPut(hash) { TorrentRuntimeMetrics() }
                            val previousPayloadBytes = metrics.lastPayloadBytes.getAndSet(st.totalPayloadDownload())
                            if (previousPayloadBytes < 0L || st.totalPayloadDownload() > previousPayloadBytes) {
                                metrics.lastPayloadReceivedMs.set(now)
                            }
                            if (dlRate > 0L) {
                                lastSuccessfulContactMs = now
                                firstPeerAttemptMs[hash] = now
                            }
                            val attemptElapsed = now - (firstPeerAttemptMs[hash] ?: now)
                            val newState = when {
                                isPaused && isAutoManaged && st.queuePosition() >= 0 -> TorrentState.QUEUED.name
                                isPaused -> TorrentState.PAUSED.name
                                ltState == TorrentStatus.State.CHECKING_FILES || ltState == TorrentStatus.State.CHECKING_RESUME_DATA -> TorrentState.CHECKING_FILES.name
                                ltState == TorrentStatus.State.DOWNLOADING_METADATA -> TorrentState.FETCHING_METADATA.name
                                st.isFinished -> if (TorrentSettingsManager.settings.value.seedAfterComplete) TorrentState.SEEDING.name else TorrentState.COMPLETED.name
                                dlRate > 0L -> TorrentState.DOWNLOADING.name
                                st.numPeers() > 0 || st.numSeeds() > 0 -> if (attemptElapsed > 35_000L) TorrentState.STALLED.name else TorrentState.CONNECTING.name
                                attemptElapsed > 35_000L -> TorrentState.STALLED.name
                                else -> TorrentState.FINDING_PEERS.name
                            }

                            engineScope.launch {
                                val repo = TorrentRepository(AppDatabase.getInstance(ctx).torrentDao())
                                val existing = repo.getByHash(hash) ?: return@launch
                                if (existing.state == TorrentState.CANCELLED.name) return@launch
                                repo.updateTorrent(
                                    existing.copy(
                                        downloadedBytes = totalWantedDone,
                                        totalBytes = if (totalWanted > 0) totalWanted else existing.totalBytes,
                                        uploadedBytes = st.allTimeUpload(),
                                        progressPercent = pct,
                                        downloadRateBytesPerSec = dlRate,
                                        uploadRateBytesPerSec = ulRate,
                                        etaSeconds = eta,
                                        seeders = st.numSeeds(),
                                        peers = st.numPeers(),
                                        state = newState
                                    )
                                )
                                if (newState == TorrentState.DOWNLOADING.name || newState == TorrentState.FINDING_PEERS.name || newState == TorrentState.CONNECTING.name) {
                                    val speedStr = "${dlRate / 1024} KB/s"
                                    val etaStr = if (eta >= 0) "${eta / 60}:${"%02d".format(eta % 60)}" else "--:--"
                                    DownloadNotificationHelper(ctx).showProgressNotification(
                                        downloadId = hash.hashCode().toLong(),
                                        title = existing.name,
                                        progress = pct,
                                        speed = speedStr,
                                        eta = etaStr
                                    )
                                }
                            }
                        }
                    }

                    AlertType.SAVE_RESUME_DATA -> {
                        val a = alert as? SaveResumeDataAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        val params = a.params() ?: return
                        try {
                            val bytes = org.libtorrent4j.AddTorrentParams.writeResumeDataBuf(params)
                            File(stateDir(ctx), "$hash.fastresume").writeBytes(bytes)
                            runtimeMetrics.getOrPut(hash) { TorrentRuntimeMetrics() }.resumeDataStatus =
                                "تم حفظه (${bytes.size} بايت)"
                        } catch (err: Exception) {
                            val message = "Fast resume save failed: ${err.localizedMessage}"
                            runtimeMetrics.getOrPut(hash) { TorrentRuntimeMetrics() }.resumeDataStatus =
                                "فشل الحفظ: ${err.localizedMessage}"
                            recordProtocolError(hash, message)
                        }
                    }

                    AlertType.SAVE_RESUME_DATA_FAILED -> {
                        val a = alert as? SaveResumeDataFailedAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        val message = "Fast resume save failed: ${a.error().getMessage()}"
                        runtimeMetrics.getOrPut(hash) { TorrentRuntimeMetrics() }.resumeDataStatus =
                            "فشل الحفظ: ${a.error().getMessage()}"
                        recordProtocolError(hash, message)
                    }

                    AlertType.TORRENT_FINISHED -> {
                        val a = alert as? TorrentFinishedAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        val seedAfter = TorrentSettingsManager.settings.value.seedAfterComplete
                        val status = th.status()
                        if (seedAfter) th.saveResumeData() else pauseHandle(th)
                        engineScope.launch {
                            val db = AppDatabase.getInstance(ctx)
                            val repo = TorrentRepository(db.torrentDao())
                            val existing = repo.getByHash(hash) ?: return@launch
                            val files = repo.getFilesSync(hash)
                            repo.updateTorrent(
                                existing.copy(
                                    progressPercent = 100,
                                    downloadedBytes = status.totalWantedDone(),
                                    totalBytes = status.totalWanted().takeIf { it > 0L } ?: existing.totalBytes,
                                    downloadRateBytesPerSec = 0L,
                                    state = if (seedAfter) TorrentState.SEEDING.name else TorrentState.COMPLETED.name,
                                    completedAt = System.currentTimeMillis()
                                )
                            )
                            publishCompletedMediaToLibrary(ctx, db.downloadDao(), existing, files)
                        }
                    }

                    AlertType.TORRENT_ERROR -> {
                        val a = alert as? TorrentErrorAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        val msg = "${a.filename()}: ${a.error().getMessage().ifBlank { "خطأ في التورنت" }}"
                        recordProtocolError(hash, "Torrent error: $msg")
                        engineScope.launch {
                            val repo = TorrentRepository(AppDatabase.getInstance(ctx).torrentDao())
                            val existing = repo.getByHash(hash) ?: return@launch
                            repo.updateTorrent(existing.copy(state = TorrentState.FAILED.name, errorMessage = msg))
                            DownloadNotificationHelper(ctx).showFailedNotification(hash.hashCode().toLong(), existing.name, msg)
                        }
                    }

                    else -> Unit
                }
            }
        }
    }

    private suspend fun publishCompletedMediaToLibrary(
        context: Context,
        downloadDao: DownloadDao,
        torrent: TorrentEntity,
        files: List<TorrentFileEntity>
    ) {
        val nh = DownloadNotificationHelper(context)
        val saveDir = File(torrent.saveDir)
        var notified = false

        for (tf in files.filter { it.priority > 0 }) {
            if (!isSafeChildPath(saveDir, tf.relativePath)) continue
            val localFile = File(saveDir, tf.relativePath)
            if (!localFile.exists() || localFile.length() == 0L) continue

            val mediaType = when (tf.mimeCategory) {
                "VIDEO" -> MediaType.VIDEO
                "AUDIO" -> MediaType.AUDIO
                "IMAGE" -> MediaType.IMAGE
                else -> continue
            }

            val ext = localFile.extension.lowercase().ifBlank { "mp4" }
            downloadDao.insert(
                MediaDownload(
                    title = localFile.nameWithoutExtension,
                    sourceUrl = torrent.sourceUri,
                    downloadUrl = localFile.absolutePath,
                    mediaType = mediaType,
                    quality = "Torrent",
                    containerFormat = ext,
                    thumbnailUrl = null,
                    localFilePath = localFile.absolutePath,
                    totalBytes = localFile.length(),
                    downloadedBytes = localFile.length(),
                    progressPercent = 100,
                    status = DownloadStatus.COMPLETED,
                    downloadSpeed = "0 kB/s",
                    eta = "00:00",
                    completedAt = System.currentTimeMillis()
                )
            )
            if (!notified) {
                nh.showCompletedNotification(
                    downloadId = torrent.infoHash.hashCode().toLong(),
                    title = torrent.name,
                    file = localFile,
                    mediaTypeIsAudio = mediaType == MediaType.AUDIO,
                    mediaTypeIsImage = mediaType == MediaType.IMAGE
                )
                notified = true
            }
        }
    }
}
