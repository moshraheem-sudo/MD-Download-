package com.irq.torrent.storage.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.irq.torrent.core.model.EngineBackendPreference
import com.irq.torrent.core.model.TorrentSessionConfig
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class AppThemeMode {
  SYSTEM,
  LIGHT,
  DARK,
}

enum class AppLanguageMode(val tag: String) {
  SYSTEM("system"),
  ARABIC("ar"),
  ENGLISH("en"),
}

data class TorrentAppSettings(
    val sessionConfig: TorrentSessionConfig = TorrentSessionConfig(),
    val customSaveTreeUri: String? = null,
    val customSaveDisplayName: String? = null,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val languageMode: AppLanguageMode = AppLanguageMode.SYSTEM,
)

class TorrentSettingsRepository(
    private val context: Context,
    private val storeName: String = DEFAULT_STORE_NAME,
    private val defaultSessionConfig: TorrentSessionConfig = TorrentSessionConfig(),
) {

  companion object {
    const val DEFAULT_STORE_NAME = "irq_torrent_settings"
    private val storesByName = ConcurrentHashMap<String, DataStore<Preferences>>()

    private fun getDataStore(context: Context, storeName: String): DataStore<Preferences> {
      val resolved = storeName.ifBlank { DEFAULT_STORE_NAME }
      storesByName[resolved]?.let { return it }
      return synchronized(this) {
        storesByName.getOrPut(resolved) {
          val appContext = context.applicationContext
          PreferenceDataStoreFactory.create(
              produceFile = { appContext.preferencesDataStoreFile(resolved) },
          )
        }
      }
    }
  }

  private val dataStore: DataStore<Preferences>
    get() = getDataStore(context, storeName)

  private object Keys {
    val DOWNLOAD_LIMIT_KB = intPreferencesKey("download_limit_kb")
    val UPLOAD_LIMIT_KB = intPreferencesKey("upload_limit_kb")
    val MAX_CONNECTIONS = intPreferencesKey("max_connections")
    val MAX_ACTIVE_DOWNLOADS = intPreferencesKey("max_active_downloads")
    val DHT_ENABLED = booleanPreferencesKey("dht_enabled")
    val PEX_ENABLED = booleanPreferencesKey("pex_enabled")
    val LSD_ENABLED = booleanPreferencesKey("lsd_enabled")
    val UTP_ENABLED = booleanPreferencesKey("utp_enabled")
    val TCP_ENABLED = booleanPreferencesKey("tcp_enabled")
    val IPV6_ENABLED = booleanPreferencesKey("ipv6_enabled")
    val STOP_SEEDING_ON_COMPLETE = booleanPreferencesKey("stop_seeding_on_complete")
    val AUTO_RESUME_ON_BOOT = booleanPreferencesKey("auto_resume_on_boot")
    val ENGINE_BACKEND = stringPreferencesKey("engine_backend")
    val CUSTOM_SAVE_TREE_URI = stringPreferencesKey("custom_save_tree_uri")
    val CUSTOM_SAVE_DISPLAY = stringPreferencesKey("custom_save_display")
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val LANGUAGE_MODE = stringPreferencesKey("language_mode")
  }

  val settings: Flow<TorrentAppSettings> =
      dataStore.data.map { prefs ->
        TorrentAppSettings(
            sessionConfig =
                TorrentSessionConfig(
                    downloadLimitKb = prefs[Keys.DOWNLOAD_LIMIT_KB] ?: defaultSessionConfig.downloadLimitKb,
                    uploadLimitKb = prefs[Keys.UPLOAD_LIMIT_KB] ?: defaultSessionConfig.uploadLimitKb,
                    maxConnections = prefs[Keys.MAX_CONNECTIONS] ?: defaultSessionConfig.maxConnections,
                    maxActiveDownloads = prefs[Keys.MAX_ACTIVE_DOWNLOADS] ?: defaultSessionConfig.maxActiveDownloads,
                    dhtEnabled = prefs[Keys.DHT_ENABLED] ?: defaultSessionConfig.dhtEnabled,
                    pexEnabled = prefs[Keys.PEX_ENABLED] ?: defaultSessionConfig.pexEnabled,
                    lsdEnabled = prefs[Keys.LSD_ENABLED] ?: defaultSessionConfig.lsdEnabled,
                    utpEnabled = prefs[Keys.UTP_ENABLED] ?: defaultSessionConfig.utpEnabled,
                    tcpEnabled = prefs[Keys.TCP_ENABLED] ?: defaultSessionConfig.tcpEnabled,
                    ipv6Enabled = prefs[Keys.IPV6_ENABLED] ?: defaultSessionConfig.ipv6Enabled,
                    stopSeedingOnComplete =
                        prefs[Keys.STOP_SEEDING_ON_COMPLETE] ?: defaultSessionConfig.stopSeedingOnComplete,
                    autoResumeOnBoot = prefs[Keys.AUTO_RESUME_ON_BOOT] ?: defaultSessionConfig.autoResumeOnBoot,
                    listenPortStart = defaultSessionConfig.listenPortStart,
                    listenPortEnd = defaultSessionConfig.listenPortEnd,
                    engineBackendPreference =
                        runCatching {
                              EngineBackendPreference.valueOf(
                                  prefs[Keys.ENGINE_BACKEND]
                                      ?: defaultSessionConfig.engineBackendPreference.name
                              )
                            }
                            .getOrDefault(defaultSessionConfig.engineBackendPreference),
                ),
            customSaveTreeUri = prefs[Keys.CUSTOM_SAVE_TREE_URI],
            customSaveDisplayName = prefs[Keys.CUSTOM_SAVE_DISPLAY],
            themeMode =
                runCatching {
                      AppThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: AppThemeMode.SYSTEM.name)
                    }
                    .getOrDefault(AppThemeMode.SYSTEM),
            languageMode =
                runCatching {
                      AppLanguageMode.valueOf(prefs[Keys.LANGUAGE_MODE] ?: AppLanguageMode.SYSTEM.name)
                    }
                    .getOrDefault(AppLanguageMode.SYSTEM),
        )
      }

  suspend fun getCurrentSettings(): TorrentAppSettings = settings.first()

  suspend fun updateSessionConfig(transform: (TorrentSessionConfig) -> TorrentSessionConfig) {
    val current = getCurrentSettings().sessionConfig
    val next = transform(current)
    dataStore.edit { prefs ->
      prefs[Keys.DOWNLOAD_LIMIT_KB] = next.downloadLimitKb
      prefs[Keys.UPLOAD_LIMIT_KB] = next.uploadLimitKb
      prefs[Keys.MAX_CONNECTIONS] = next.maxConnections
      prefs[Keys.MAX_ACTIVE_DOWNLOADS] = next.maxActiveDownloads
      prefs[Keys.DHT_ENABLED] = next.dhtEnabled
      prefs[Keys.PEX_ENABLED] = next.pexEnabled
      prefs[Keys.LSD_ENABLED] = next.lsdEnabled
      prefs[Keys.UTP_ENABLED] = next.utpEnabled
      prefs[Keys.TCP_ENABLED] = next.tcpEnabled
      prefs[Keys.IPV6_ENABLED] = next.ipv6Enabled
      prefs[Keys.STOP_SEEDING_ON_COMPLETE] = next.stopSeedingOnComplete
      prefs[Keys.AUTO_RESUME_ON_BOOT] = next.autoResumeOnBoot
      prefs[Keys.ENGINE_BACKEND] = next.engineBackendPreference.name
    }
  }

  suspend fun setCustomSaveFolder(treeUri: String?, displayName: String?) {
    dataStore.edit { prefs ->
      if (treeUri.isNullOrBlank()) {
        prefs.remove(Keys.CUSTOM_SAVE_TREE_URI)
        prefs.remove(Keys.CUSTOM_SAVE_DISPLAY)
      } else {
        prefs[Keys.CUSTOM_SAVE_TREE_URI] = treeUri
        prefs[Keys.CUSTOM_SAVE_DISPLAY] = displayName ?: treeUri
      }
    }
  }

  suspend fun setThemeMode(mode: AppThemeMode) {
    dataStore.edit { prefs -> prefs[Keys.THEME_MODE] = mode.name }
  }

  suspend fun setLanguageMode(mode: AppLanguageMode) {
    dataStore.edit { prefs -> prefs[Keys.LANGUAGE_MODE] = mode.name }
  }
}
