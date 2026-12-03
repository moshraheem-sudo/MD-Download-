package com.irq.torrent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.irq.torrent.core.config.TorrentHostConfig
import com.irq.torrent.core.model.SourceAvailabilityStatus
import com.irq.torrent.core.model.StallReason
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TorrentTask
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class TorrentForegroundService : Service() {

  companion object {
    const val CHANNEL_ID = "irq_torrent_transfers"
    const val NOTIFICATION_ID = 4102
    const val ACTION_START = "com.irq.torrent.action.START"
    const val ACTION_PAUSE_ALL = "com.irq.torrent.action.PAUSE_ALL"
    const val ACTION_RESUME_ALL = "com.irq.torrent.action.RESUME_ALL"
    const val ACTION_STOP_SERVICE = "com.irq.torrent.action.STOP_SERVICE"
  }

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var observerJob: Job? = null
  private var wakeLock: PowerManager.WakeLock? = null
  private var wifiLock: WifiManager.WifiLock? = null

  override fun onCreate() {
    super.onCreate()
    val container = TorrentModuleProvider.get(applicationContext)
    val hostConfig = container.hostConfig
    createNotificationChannel(hostConfig)
    startForeground(hostConfig.notificationId, buildNotification(emptyList(), hostConfig))

    serviceScope.launch {
      container.orchestrator.ensureInitialized()
      observerJob =
          serviceScope.launch {
            container.orchestrator.tasks.collect { tasks ->
              val active = tasks.filter { it.status.isActiveTransfer }
              updateWakeAndWifiLocks(active.isNotEmpty(), hostConfig)
              val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
              nm.notify(hostConfig.notificationId, buildNotification(tasks, hostConfig))
            }
          }
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val container = TorrentModuleProvider.get(applicationContext)
    when (intent?.action) {
      ACTION_PAUSE_ALL -> {
        serviceScope.launch { container.orchestrator.pauseAll() }
      }
      ACTION_RESUME_ALL -> {
        serviceScope.launch { container.orchestrator.resumeAll() }
      }
      ACTION_STOP_SERVICE -> {
        serviceScope.launch {
          container.orchestrator.pauseAll()
          stopForeground(STOP_FOREGROUND_REMOVE)
          stopSelf()
        }
      }
    }
    return START_STICKY
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    // Android 15/16+ dataSync FGS timeout protection: checkpoint resume data cleanly and stop self.
    val container = TorrentModuleProvider.get(applicationContext)
    serviceScope.launch {
      runCatching { container.orchestrator.saveAllResumeDataAndStopEngine() }
      updateWakeAndWifiLocks(false, container.hostConfig)
      stopForeground(STOP_FOREGROUND_DETACH)
      stopSelf()
    }
  }

  override fun onDestroy() {
    observerJob?.cancel()
    val hostConfig = TorrentModuleProvider.get(applicationContext).hostConfig
    updateWakeAndWifiLocks(false, hostConfig)
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun updateWakeAndWifiLocks(active: Boolean, hostConfig: TorrentHostConfig) {
    if (active) {
      if (wakeLock == null) {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock =
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, hostConfig.wakeLockTag).apply {
              setReferenceCounted(false)
            }
      }
      if (wakeLock?.isHeld == false) {
        runCatching { wakeLock?.acquire(10 * 60 * 1000L) }
      }

      if (wifiLock == null) {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val lockType =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock =
            wm.createWifiLock(lockType, hostConfig.wifiLockTag).apply {
              setReferenceCounted(false)
            }
      }
      if (wifiLock?.isHeld == false) {
        runCatching { wifiLock?.acquire() }
      }
    } else {
      if (wakeLock?.isHeld == true) runCatching { wakeLock?.release() }
      if (wifiLock?.isHeld == true) runCatching { wifiLock?.release() }
    }
  }

  private fun buildNotification(
      tasks: List<TorrentTask>,
      hostConfig: TorrentHostConfig,
  ): Notification {
    val activeDownloading =
        tasks.filter {
          it.status.isActiveTransfer && it.status != TorrentStatus.SEEDING
        }
    val seedingCount = tasks.count { it.status == TorrentStatus.SEEDING }
    val dlRate = tasks.sumOf { it.downloadSpeedBytesPerSec }
    val ulRate = tasks.sumOf { it.uploadSpeedBytesPerSec }

    val title =
        when {
          activeDownloading.isNotEmpty() ->
              getString(R.string.notif_downloading_title, activeDownloading.size)
          seedingCount > 0 -> getString(R.string.notif_seeding_title, seedingCount)
          else -> getString(R.string.notif_idle_title)
        }

    val topTask = activeDownloading.firstOrNull() ?: tasks.firstOrNull()
    val isAccessDenied =
        topTask != null &&
            (topTask.stallReason == StallReason.TRACKER_ACCESS_DENIED ||
                topTask.sourceAvailabilityStatus == SourceAvailabilityStatus.TRACKER_ACCESS_DENIED ||
                topTask.sourceAvailabilityStatus == SourceAvailabilityStatus.PRIVATE_ACCESS_REQUIRED)
    val contentText =
        if (topTask != null && (activeDownloading.isNotEmpty() || seedingCount > 0)) {
          when {
            isAccessDenied -> "${topTask.name} • ${getString(R.string.notif_access_denied)}"
            !topTask.metadataReceived &&
                (topTask.status == TorrentStatus.FETCHING_METADATA ||
                    topTask.status == TorrentStatus.BOOTSTRAPPING_DHT ||
                    topTask.status == TorrentStatus.INITIALIZING) ->
                "${topTask.name} • ${getString(R.string.notif_fetching_metadata)}"
            else -> "${topTask.name} • ↓ ${formatRate(dlRate)}  ↑ ${formatRate(ulRate)}"
          }
        } else {
          getString(R.string.notif_idle_body)
        }

    val pauseIntent =
        PendingIntent.getService(
            this,
            1,
            Intent(this, TorrentForegroundService::class.java).apply { action = ACTION_PAUSE_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    val resumeIntent =
        PendingIntent.getService(
            this,
            2,
            Intent(this, TorrentForegroundService::class.java).apply { action = ACTION_RESUME_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    val stopIntent =
        PendingIntent.getService(
            this,
            3,
            Intent(this, TorrentForegroundService::class.java).apply { action = ACTION_STOP_SERVICE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    val activityIntent =
        hostConfig.launchActivityClassName
            ?.takeIf { it.isNotBlank() }
            ?.let { className ->
              Intent().setClassName(packageName, className).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
              }
            }
            ?: packageManager.getLaunchIntentForPackage(packageName)

    val launchIntent =
        activityIntent?.let {
          PendingIntent.getActivity(
              this,
              0,
              it,
              PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
          )
        }

    val builder =
        NotificationCompat.Builder(this, hostConfig.notificationChannelId)
            .setSmallIcon(hostConfig.notificationSmallIconRes)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(activeDownloading.isNotEmpty() || seedingCount > 0)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.notif_action_pause_all), pauseIntent)
            .addAction(0, getString(R.string.notif_action_resume_all), resumeIntent)
            .addAction(0, getString(R.string.notif_action_stop), stopIntent)

    if (launchIntent != null) {
      builder.setContentIntent(launchIntent)
    }

    if (topTask != null && activeDownloading.isNotEmpty()) {
      val indeterminate = !isAccessDenied && !topTask.metadataReceived && topTask.totalSize <= 0L
      builder.setProgress(
          100,
          if (indeterminate || isAccessDenied) 0 else (topTask.progress * 100).toInt().coerceIn(0, 100),
          indeterminate,
      )
    }

    return builder.build()
  }

  private fun createNotificationChannel(hostConfig: TorrentHostConfig) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel =
          NotificationChannel(
                  hostConfig.notificationChannelId,
                  getString(R.string.notif_channel_name),
                  NotificationManager.IMPORTANCE_LOW,
              )
              .apply { description = getString(R.string.notif_channel_desc) }
      val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      nm.createNotificationChannel(channel)
    }
  }

  private fun formatRate(bytesPerSec: Long): String {
    return when {
      bytesPerSec >= 1_048_576L -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / 1_048_576f)
      bytesPerSec >= 1024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024f)
      else -> "$bytesPerSec B/s"
    }
  }
}
