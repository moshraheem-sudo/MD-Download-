package com.irq.torrent.core.config

import com.irq.torrent.core.model.TorrentSessionConfig

/**
 * Host application integration configuration for decoupling the Torrent subsystem
 * from any standalone demo branding, Application ID, or storage paths.
 *
 * Host applications such as `IRQ Download` instantiate this once and pass it to
 * `TorrentModuleProvider.initialize(context, config)`. Standalone defaults keep
 * existing standalone behavior intact.
 */
data class TorrentHostConfig(
    val appDisplayName: String = "IRQ Torrent",
    val databaseName: String = "irq_torrent_db",
    val settingsStoreName: String = "irq_torrent_settings",
    val publicDownloadSubfolder: String = "IRQ Torrent",
    val workingDirFolderName: String = "irq_torrent_work",
    val rustSessionFolderName: String = "irq_rust_session",
    val metadataCacheFolderName: String = "irq_torrent_meta",
    val dhtStateFileName: String = "dht_session_state.bin",
    val notificationChannelId: String = "irq_torrent_transfers",
    val notificationId: Int = 4102,
    val notificationSmallIconRes: Int = android.R.drawable.stat_sys_download,
    val wakeLockTag: String = "IrqTorrent::TransferWakeLock",
    val wifiLockTag: String = "IrqTorrent::TransferWifiLock",
    val launchActivityClassName: String? = null,
    val fileProviderAuthority: String? = null,
    val defaultSessionConfig: TorrentSessionConfig = TorrentSessionConfig(),
) {
  fun resolveFileProviderAuthority(packageName: String): String =
      fileProviderAuthority?.takeIf { it.isNotBlank() } ?: "$packageName.fileprovider"

  fun defaultPublicDisplayRoot(): String = "Download/$publicDownloadSubfolder/"
}
