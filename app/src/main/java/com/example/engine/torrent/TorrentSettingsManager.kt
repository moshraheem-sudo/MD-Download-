package com.example.engine.torrent

import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class TorrentSettings(
    val wifiOnly: Boolean = false,
    val maxDownloadRateKbps: Int = 0, // 0 = unlimited
    val maxUploadRateKbps: Int = 0,   // 0 = unlimited
    val maxConnections: Int = 120,
    val maxActiveDownloads: Int = 3,
    val savePath: String = "",
    val dhtEnabled: Boolean = true,
    val pexEnabled: Boolean = true,
    val seedAfterComplete: Boolean = false,
    val autoResumeOnStart: Boolean = true,
    val downloadOnLowBattery: Boolean = false
)

object TorrentSettingsManager {

    private const val PREFS_NAME = "irq_torrent_settings"
    private const val KEY_WIFI_ONLY = "wifi_only"
    private const val KEY_MAX_DL_KBPS = "max_dl_kbps"
    private const val KEY_MAX_UL_KBPS = "max_ul_kbps"
    private const val KEY_MAX_CONN = "max_connections"
    private const val KEY_MAX_ACTIVE = "max_active_downloads"
    private const val KEY_SAVE_PATH = "save_path"
    private const val KEY_DHT = "dht_enabled"
    private const val KEY_PEX = "pex_enabled"
    private const val KEY_SEED_AFTER = "seed_after_complete"
    private const val KEY_AUTO_RESUME = "auto_resume_on_start"
    private const val KEY_LOW_BATTERY = "download_on_low_battery"

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _settings = MutableStateFlow(TorrentSettings())
    val settings: StateFlow<TorrentSettings> = _settings.asStateFlow()

    fun getDefaultSaveDir(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "downloads")
        val dir = File(base, "Torrents")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun init(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    prefs = sp
                    val defaultPath = getDefaultSaveDir(context).absolutePath
                    _settings.value = TorrentSettings(
                        wifiOnly = sp.getBoolean(KEY_WIFI_ONLY, false),
                        maxDownloadRateKbps = sp.getInt(KEY_MAX_DL_KBPS, 0),
                        maxUploadRateKbps = sp.getInt(KEY_MAX_UL_KBPS, 0),
                        maxConnections = sp.getInt(KEY_MAX_CONN, 120),
                        maxActiveDownloads = sp.getInt(KEY_MAX_ACTIVE, 3),
                        savePath = sp.getString(KEY_SAVE_PATH, defaultPath)?.ifBlank { defaultPath } ?: defaultPath,
                        dhtEnabled = sp.getBoolean(KEY_DHT, true),
                        pexEnabled = sp.getBoolean(KEY_PEX, true),
                        seedAfterComplete = sp.getBoolean(KEY_SEED_AFTER, false),
                        autoResumeOnStart = sp.getBoolean(KEY_AUTO_RESUME, true),
                        downloadOnLowBattery = sp.getBoolean(KEY_LOW_BATTERY, false)
                    )
                }
            }
        }
    }

    fun update(context: Context? = null, transform: (TorrentSettings) -> TorrentSettings) {
        if (context != null) init(context)
        val updated = transform(_settings.value).let { s ->
            s.copy(
                maxDownloadRateKbps = s.maxDownloadRateKbps.coerceAtLeast(0),
                maxUploadRateKbps = s.maxUploadRateKbps.coerceAtLeast(0),
                maxConnections = s.maxConnections.coerceIn(10, 500),
                maxActiveDownloads = s.maxActiveDownloads.coerceIn(1, 10)
            )
        }
        _settings.value = updated
        prefs?.edit()?.apply {
            putBoolean(KEY_WIFI_ONLY, updated.wifiOnly)
            putInt(KEY_MAX_DL_KBPS, updated.maxDownloadRateKbps)
            putInt(KEY_MAX_UL_KBPS, updated.maxUploadRateKbps)
            putInt(KEY_MAX_CONN, updated.maxConnections)
            putInt(KEY_MAX_ACTIVE, updated.maxActiveDownloads)
            putString(KEY_SAVE_PATH, updated.savePath)
            putBoolean(KEY_DHT, updated.dhtEnabled)
            putBoolean(KEY_PEX, updated.pexEnabled)
            putBoolean(KEY_SEED_AFTER, updated.seedAfterComplete)
            putBoolean(KEY_AUTO_RESUME, updated.autoResumeOnStart)
            putBoolean(KEY_LOW_BATTERY, updated.downloadOnLowBattery)
            apply()
        }
    }
}
