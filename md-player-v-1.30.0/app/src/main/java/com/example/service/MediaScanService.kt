package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

class MediaScanService : Service() {

    companion object {
        const val ACTION_START_SCAN = "com.example.service.action.START_SCAN"
        const val ACTION_STOP_SCAN = "com.example.service.action.STOP_SCAN"

        const val NOTIFICATION_CHANNEL_ID = "md_player_media_scan_channel"
        const val NOTIFICATION_ID = 2002

        val SUPPORTED_VIDEO_EXTENSIONS: Set<String>
            get() = MediaScannerEngine.SUPPORTED_VIDEO_EXTENSIONS

        val SUPPORTED_AUDIO_EXTENSIONS: Set<String>
            get() = MediaScannerEngine.SUPPORTED_AUDIO_EXTENSIONS
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scanJob: Job? = null
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val isAr = Locale.getDefault().language.startsWith("ar")
        when (intent?.action) {
            ACTION_STOP_SCAN -> {
                stopScan()
            }
            ACTION_START_SCAN, null -> {
                val initialText = if (isAr) "جاري فحص ملفات الوسائط…" else "Scanning media files…"
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceCompat.startForeground(
                            this,
                            NOTIFICATION_ID,
                            buildNotification(initialText, -1, 0),
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, buildNotification(initialText, -1, 0))
                    }
                } catch (_: Exception) {
                    // Safe fallback if foreground start is restricted in background
                }
                startScan()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startScan() {
        if (scanJob?.isActive == true) return

        scanJob = serviceScope.launch {
            val isAr = Locale.getDefault().language.startsWith("ar")
            try {
                MediaScanManager.updateProgress(
                    MediaScanProgress(
                        isScanning = true,
                        stage = ScanStage.CHECKING_PERMISSIONS,
                        message = if (isAr) "جاري التحقق من أذونات التخزين…" else "Checking storage permissions…"
                    )
                )

                if (!MediaScanManager.hasStoragePermissions(applicationContext)) {
                    MediaScanManager.updateProgress(
                        MediaScanProgress(
                            isScanning = false,
                            stage = ScanStage.ERROR,
                            errorMessage = if (isAr) "لم يتم منح إذن الوصول للملفات" else "Storage permissions not granted"
                        )
                    )
                    return@launch
                }

                // Ensure OS-level background content monitor is scheduled
                MediaContentMonitorJobService.schedule(applicationContext)

                val summary = MediaScannerEngine.runFullScan(applicationContext) { stage, videoCount, audioCount, fileName, message ->
                    MediaScanManager.updateProgress(
                        MediaScanProgress(
                            isScanning = true,
                            stage = stage,
                            videoCount = videoCount,
                            audioCount = audioCount,
                            currentCount = videoCount + audioCount,
                            currentFileName = fileName,
                            message = message
                        )
                    )
                    updateNotification(message, -1, videoCount + audioCount)
                }

                val doneMsg = if (isAr) {
                    "اكتمل الفحص: ${summary.videoCount} فيديو، ${summary.audioCount} مقطع صوتي"
                } else {
                    "Scan complete: ${summary.videoCount} videos, ${summary.audioCount} audios"
                }

                MediaScanManager.updateProgress(
                    MediaScanProgress(
                        isScanning = false,
                        stage = ScanStage.COMPLETED,
                        videoCount = summary.videoCount,
                        audioCount = summary.audioCount,
                        totalCount = summary.videoCount + summary.audioCount,
                        currentCount = summary.videoCount + summary.audioCount,
                        progressFraction = 1f,
                        message = doneMsg
                    )
                )
                updateNotification(doneMsg, 100, 100)
            } catch (_: CancellationException) {
                MediaScanManager.updateProgress(
                    MediaScanProgress(
                        isScanning = false,
                        stage = ScanStage.IDLE,
                        message = if (isAr) "تم إيقاف الفحص" else "Scan cancelled"
                    )
                )
            } catch (e: Exception) {
                MediaScanManager.updateProgress(
                    MediaScanProgress(
                        isScanning = false,
                        stage = ScanStage.ERROR,
                        errorMessage = e.localizedMessage ?: if (isAr) "حدث خطأ أثناء الفحص" else "Unknown scanning error"
                    )
                )
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun stopScan() {
        val isAr = Locale.getDefault().language.startsWith("ar")
        scanJob?.cancel()
        MediaScanManager.updateProgress(
            MediaScanProgress(
                isScanning = false,
                stage = ScanStage.IDLE,
                message = if (isAr) "تم إيقاف الفحص" else "Scan cancelled"
            )
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val isAr = Locale.getDefault().language.startsWith("ar")
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                if (isAr) "فحص الوسائط" else "Media Scanner",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = if (isAr) "يعرض تقدم فحص الفيديوهات والملفات الصوتية" else "Shows progress while scanning local media files"
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(statusText: String, progressMax: Int, progressCurrent: Int): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(pendingIntent)
            .setOngoing(true)

        if (progressMax > 0) {
            builder.setProgress(progressMax, progressCurrent, false)
        } else {
            builder.setProgress(0, 0, true)
        }

        return builder.build()
    }

    private fun updateNotification(statusText: String, progressMax: Int, progressCurrent: Int) {
        try {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(statusText, progressMax, progressCurrent))
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
