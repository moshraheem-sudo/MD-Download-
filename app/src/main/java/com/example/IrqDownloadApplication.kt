package com.example

import android.app.Application
import com.example.engine.extractor.multi.YtDlpFallbackEngine
import com.example.engine.torrent.LegacyTorrentMigrationAdapter
import com.irq.torrent.core.config.TorrentHostConfig
import com.irq.torrent.core.model.EngineBackendPreference
import com.irq.torrent.core.model.TorrentSessionConfig
import com.irq.torrent.service.TorrentModuleContainer
import com.irq.torrent.service.TorrentModuleProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class IrqDownloadApplication : Application() {

    lateinit var torrentContainer: TorrentModuleContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()

        val hostConfig = TorrentHostConfig(
            appDisplayName = "IRQ Download",
            databaseName = "irq_download_torrents_db",
            settingsStoreName = "irq_download_torrent_settings",
            publicDownloadSubfolder = "IRQ Download",
            workingDirFolderName = "irq_download_torrent_work",
            rustSessionFolderName = "irq_download_rust_session",
            metadataCacheFolderName = "irq_download_torrent_meta",
            dhtStateFileName = "irq_download_dht_state.bin",
            notificationChannelId = "irq_download_torrent_channel",
            notificationId = 7201,
            notificationSmallIconRes = android.R.drawable.stat_sys_download,
            wakeLockTag = "IrqDownload::TorrentWakeLock",
            wifiLockTag = "IrqDownload::TorrentWifiLock",
            launchActivityClassName = MainActivity::class.java.name,
            fileProviderAuthority = "${packageName}.fileprovider",
            defaultSessionConfig = TorrentSessionConfig(
                dhtEnabled = true,
                pexEnabled = true,
                lsdEnabled = true,
                utpEnabled = true,
                tcpEnabled = true,
                stopSeedingOnComplete = false,
                autoResumeOnBoot = true,
                engineBackendPreference = EngineBackendPreference.LEGACY_LIBTORRENT4J,
            ),
        )

        torrentContainer = TorrentModuleProvider.initialize(
            context = applicationContext,
            hostConfig = hostConfig,
        )

        appScope.launch {
            LegacyTorrentMigrationAdapter.migrateIfNeeded(applicationContext, torrentContainer)
        }
        appScope.launch {
            YtDlpFallbackEngine.init(applicationContext)
        }
    }
}
