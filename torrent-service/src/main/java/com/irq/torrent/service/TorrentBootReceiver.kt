package com.irq.torrent.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.irq.torrent.core.model.TorrentStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class TorrentBootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
    val pendingResult = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val container = TorrentModuleProvider.get(context.applicationContext)
        val settings = container.settingsRepository.getCurrentSettings()
        if (!settings.sessionConfig.autoResumeOnBoot) return@launch

        val hasActiveOrQueued =
            container.repository.getAllEntities().any {
              val st = TorrentStatus.fromPersisted(it.status)
              st.isActiveTransfer ||
                  st == TorrentStatus.QUEUED ||
                  st == TorrentStatus.WAITING_FOR_NETWORK
            }
        if (hasActiveOrQueued) {
          val serviceIntent =
              Intent(context, TorrentForegroundService::class.java).apply {
                action = TorrentForegroundService.ACTION_START
              }
          try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
              context.startForegroundService(serviceIntent)
            } else {
              context.startService(serviceIntent)
            }
          } catch (_: Exception) {
            // Android 14/15/16 restricts starting dataSync FGS directly from BOOT_COMPLETED;
            // fall back to in-process orchestrator initialization without crashing.
            runCatching { container.orchestrator.ensureInitialized() }
          }
        }
      } finally {
        pendingResult.finish()
      }
    }
  }
}
