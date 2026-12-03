package com.irq.torrent.service

import android.content.Context
import com.irq.torrent.core.config.TorrentHostConfig
import com.irq.torrent.core.engine.EngineRouterTorrentEngine
import com.irq.torrent.core.engine.LibTorrent4jEngine
import com.irq.torrent.core.engine.TorrentEngine
import com.irq.torrent.core.rust.RustTorrentEngine
import com.irq.torrent.diagnostics.DiagnosticsRepository
import com.irq.torrent.storage.db.TorrentDatabase
import com.irq.torrent.storage.files.TorrentFileStorageManager
import com.irq.torrent.storage.repository.TorrentRepository
import com.irq.torrent.storage.settings.TorrentSettingsRepository

/**
 * Self-contained dependency container for the modular Torrent subsystem.
 * Any host application (standalone IRQ Torrent or IRQ Download) initializes this once.
 */
class TorrentModuleContainer(
    context: Context,
    val hostConfig: TorrentHostConfig = TorrentHostConfig(),
) {
  private val appContext = context.applicationContext

  val database: TorrentDatabase = TorrentDatabase.getInstance(appContext, hostConfig.databaseName)
  val repository: TorrentRepository = TorrentRepository(database.torrentDao())
  val settingsRepository: TorrentSettingsRepository =
      TorrentSettingsRepository(
          context = appContext,
          storeName = hostConfig.settingsStoreName,
          defaultSessionConfig = hostConfig.defaultSessionConfig,
      )
  val fileStorageManager: TorrentFileStorageManager =
      TorrentFileStorageManager(context = appContext, hostConfig = hostConfig)
  val diagnosticsRepository: DiagnosticsRepository = DiagnosticsRepository()
  val rustEngine: RustTorrentEngine =
      RustTorrentEngine(persistenceDirectory = fileStorageManager.getRustPersistenceDirectory())
  val legacyEngine: LibTorrent4jEngine =
      LibTorrent4jEngine(
          dhtStateFile = java.io.File(appContext.filesDir, hostConfig.dhtStateFileName)
      )
  val engine: TorrentEngine =
      EngineRouterTorrentEngine(
          rustEngine = rustEngine,
          legacyEngine = legacyEngine,
      )
  val orchestrator: TorrentOrchestrator =
      TorrentOrchestrator(
          context = appContext,
          engine = engine,
          repository = repository,
          settingsRepository = settingsRepository,
          fileStorageManager = fileStorageManager,
          diagnosticsRepository = diagnosticsRepository,
          hostConfig = hostConfig,
      )
}

object TorrentModuleProvider {
  @Volatile private var instance: TorrentModuleContainer? = null

  fun initialize(
      context: Context,
      hostConfig: TorrentHostConfig = TorrentHostConfig(),
  ): TorrentModuleContainer =
      synchronized(this) {
        val current = instance
        if (current != null && current.hostConfig == hostConfig) {
          current
        } else {
          TorrentModuleContainer(context, hostConfig).also { instance = it }
        }
      }

  fun get(context: Context): TorrentModuleContainer =
      instance
          ?: synchronized(this) {
            instance ?: TorrentModuleContainer(context).also { instance = it }
          }
}
