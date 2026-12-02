package com.example.engine.torrent

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.DhtStatsAlert
import org.libtorrent4j.alerts.FileErrorAlert
import org.libtorrent4j.alerts.ListenFailedAlert
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.PeerConnectAlert
import org.libtorrent4j.alerts.PeerDisconnectedAlert
import org.libtorrent4j.alerts.SaveResumeDataAlert
import org.libtorrent4j.alerts.StateUpdateAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.alerts.TrackerErrorAlert
import org.libtorrent4j.alerts.TrackerReplyAlert
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.TimeUnit

/**
 * Production BitTorrent P2P Session Engine powered by libtorrent4j (arvidn/libtorrent 2.x).
 * Runs outside the Main Thread using Kotlin Coroutines, supports DHT, PEX, Trackers,
 * Magnet metadata fetching, selective file download, sequential mode, pause/resume,
 * fastresume persistence, hash verification, speed limits, and seeding control.
 */
object TorrentSessionEngine {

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
            sm.addListener(createAlertListener())
            sm.start(SessionParams(pack))
            sessionManager = sm
            isStarted = true
            startTickerLoop()
            true
        }.onFailure { err ->
            ErrorDiagnosticsHelper.recordError("TORRENT_INIT", "libtorrent://session", err)
        }.getOrDefault(false)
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
            setString(settings_pack.string_types.listen_interfaces.swigValue(), "0.0.0.0:0,[::]:0")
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
        runCatching {
            sm.applySettings(buildSettingsPack(settings))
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
        val initialState = if (constraintError != null) TorrentState.PAUSED else if (preview.files.isEmpty()) TorrentState.FETCHING_METADATA else TorrentState.DOWNLOADING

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
            firstPeerAttemptMs[hash] = System.currentTimeMillis()
            var isPrivate = false
            val baseFlags = if (entity.sequentialDownload) {
                TorrentFlags.AUTO_MANAGED.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            } else {
                TorrentFlags.AUTO_MANAGED
            }
            if (torrentFile != null) {
                val ti = TorrentInfo(torrentFile)
                isPrivate = runCatching { ti.swig().priv() }.getOrDefault(false)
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
            findHandle(hash)?.let { th: TorrentHandle ->
                runCatching {
                    th.unsetFlags(TorrentFlags.PAUSED)
                    th.resume()
                    // Respect Private Torrent flag; only add fallback trackers if NOT private and torrent has no trackers
                    if (!isPrivate && th.trackers().isEmpty()) {
                        listOf(
                            "udp://tracker.opentrackr.org:1337/announce",
                            "udp://open.stealth.si:80/announce",
                            "udp://tracker.torrent.eu.org:451/announce",
                            "https://tracker.tamersunion.org:443/announce"
                        ).forEachIndexed { idx, url ->
                            th.addTracker(org.libtorrent4j.AnnounceEntry(url).apply { tier(idx.toShort()) })
                        }
                    }
                    th.forceReannounce()
                    recordAlert("Started handle $hash (private=$isPrivate, trackers=${th.trackers().size})")
                }
            }
            DownloadForegroundService.start(context, 1)
        }.onFailure { err ->
            ErrorDiagnosticsHelper.recordError("TORRENT_START", entity.sourceUri, err)
            engineScope.launch {
                val repo = TorrentRepository(AppDatabase.getInstance(context).torrentDao())
                repo.updateTorrent(entity.copy(state = TorrentState.FAILED.name, errorMessage = err.localizedMessage))
            }
        }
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
        val st = runCatching { th?.status() }.getOrNull()
        val trackers = infoHash?.let { trackerStatusesMap[it.lowercase()]?.values?.toList() }.orEmpty()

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
                th.saveResumeData()
                th.pause()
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
                runCatching { th.resume() }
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
                th.saveResumeData()
                th.pause()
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
                    AlertType.METADATA_RECEIVED -> {
                        val a = alert as? MetadataReceivedAlert ?: return
                        val th = a.handle() ?: return
                        val ti = th.torrentFile() ?: return
                        val hash = ti.infoHash().toHex().lowercase()
                        val tf = File(stateDir(ctx), "$hash.torrent")
                        runCatching { th.saveResumeData() }
                        engineScope.launch {
                            val repo = TorrentRepository(AppDatabase.getInstance(ctx).torrentDao())
                            val existing = repo.getByHash(hash) ?: return@launch
                            val fs = ti.files()
                            val fileEntities = (0 until fs.numFiles()).map { idx ->
                                val rel = fs.filePath(idx)
                                TorrentFileEntity(
                                    infoHash = hash,
                                    fileIndex = idx,
                                    relativePath = rel,
                                    sizeBytes = fs.fileSize(idx),
                                    priority = 4,
                                    mimeCategory = TorrentRepository.classifyMimeCategory(rel)
                                )
                            }
                            repo.upsertFiles(fileEntities)
                            repo.updateTorrent(
                                existing.copy(
                                    name = SecurityGuard.sanitizeFileName(ti.name()),
                                    totalBytes = ti.totalSize(),
                                    torrentFilePath = tf.absolutePath.takeIf { tf.exists() } ?: existing.torrentFilePath,
                                    state = TorrentState.DOWNLOADING.name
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
                        recordAlert("Peer disconnected: ${a.endpoint()} (${a.error().getMessage()})")
                    }

                    AlertType.LISTEN_FAILED -> {
                        val a = alert as? ListenFailedAlert ?: return
                        lastListenError = a.message()
                        recordAlert("Listen failed: ${a.message()}")
                    }

                    AlertType.DHT_STATS -> {
                        val a = alert as? DhtStatsAlert ?: return
                        lastDhtNodes = runCatching { sessionManager?.stats()?.dhtNodes() ?: lastDhtNodes }.getOrDefault(lastDhtNodes)
                    }

                    AlertType.FILE_ERROR -> {
                        val a = alert as? FileErrorAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        val msg = a.error().getMessage().ifBlank { "خطأ في الكتابة إلى الملف" }
                        recordAlert("File error [$hash]: $msg")
                        engineScope.launch {
                            val repo = TorrentRepository(AppDatabase.getInstance(ctx).torrentDao())
                            val existing = repo.getByHash(hash) ?: return@launch
                            repo.updateTorrent(existing.copy(state = TorrentState.ERROR.name, errorMessage = msg))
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

                            val pct = (st.progress() * 100f).toInt().coerceIn(0, 100)
                            val dlRate = st.downloadPayloadRate().toLong()
                            val ulRate = st.uploadPayloadRate().toLong()
                            val totalWanted = st.totalWanted().coerceAtLeast(1L)
                            val remaining = (totalWanted - st.totalWantedDone()).coerceAtLeast(0L)
                            val eta = if (dlRate > 0) remaining / dlRate else -1L
                            val isPaused = st.flags().and_(TorrentFlags.PAUSED).non_zero()
                            val isAutoManaged = st.flags().and_(TorrentFlags.AUTO_MANAGED).non_zero()
                            val ltState = st.state()
                            if (dlRate > 0L) {
                                lastSuccessfulContactMs = now
                                firstPeerAttemptMs[hash] = now
                            }
                            val attemptElapsed = now - (firstPeerAttemptMs[hash] ?: now)
                            val newState = when {
                                isPaused && isAutoManaged -> TorrentState.QUEUED.name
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
                                        downloadedBytes = st.totalWantedDone(),
                                        totalBytes = if (st.totalWanted() > 0) st.totalWanted() else existing.totalBytes,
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
                        runCatching {
                            val bytes = org.libtorrent4j.AddTorrentParams.writeResumeDataBuf(params)
                            File(stateDir(ctx), "$hash.fastresume").writeBytes(bytes)
                        }
                    }

                    AlertType.TORRENT_FINISHED -> {
                        val a = alert as? TorrentFinishedAlert ?: return
                        val th = a.handle() ?: return
                        val hash = th.infoHash().toHex().lowercase()
                        runCatching { th.saveResumeData() }
                        val seedAfter = TorrentSettingsManager.settings.value.seedAfterComplete
                        if (!seedAfter) {
                            runCatching { th.pause() }
                        }
                        engineScope.launch {
                            val db = AppDatabase.getInstance(ctx)
                            val repo = TorrentRepository(db.torrentDao())
                            val existing = repo.getByHash(hash) ?: return@launch
                            val files = repo.getFilesSync(hash)
                            repo.updateTorrent(
                                existing.copy(
                                    progressPercent = 100,
                                    downloadedBytes = existing.totalBytes,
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
                        val msg = a.error().getMessage().ifBlank { "خطأ في التورنت" }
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
