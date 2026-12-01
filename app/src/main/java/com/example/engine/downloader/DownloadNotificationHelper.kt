package com.example.engine.downloader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import com.example.MainActivity
import com.example.R
import java.io.File

/**
 * Professional Android notification helper for MD Download.
 * Provides real-time progress updates, sound on completion, and quick action buttons
 * (Open & Share) directly from the notification shade.
 */
class DownloadNotificationHelper(private val context: Context) {

    private val notificationManager = NotificationManagerCompat.from(context)

    companion object {
        const val CHANNEL_DOWNLOADING_ID = "channel_md_downloading_v2"
        const val CHANNEL_COMPLETED_ID = "channel_md_completed"
    }

    init {
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return

            // Channel 1: Ongoing downloading progress (IMPORTANCE_DEFAULT with silent sound so Xiaomi/Android 15 always displays progress bar)
            val downloadingChannel = NotificationChannel(
                CHANNEL_DOWNLOADING_ID,
                context.getString(R.string.notification_channel_downloading),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Ongoing progress notifications for ${context.getString(R.string.app_name)}"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }

            // Channel 2: Finished downloads (alerts user with sound and banner)
            val completedChannel = NotificationChannel(
                CHANNEL_COMPLETED_ID,
                context.getString(R.string.notification_channel_completed),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Completed download alerts and actions"
                setShowBadge(true)
                enableVibration(true)
            }

            nm.createNotificationChannel(downloadingChannel)
            nm.createNotificationChannel(completedChannel)
        }
    }

    private fun buildActionPendingIntent(action: String, downloadId: Long, requestOffset: Int): PendingIntent {
        val intent = Intent(context, DownloadActionReceiver::class.java).apply {
            this.action = action
            putExtra(DownloadActionReceiver.EXTRA_DOWNLOAD_ID, downloadId)
        }
        return PendingIntent.getBroadcast(
            context,
            (downloadId * 10 + requestOffset).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Updates ongoing download notification with smooth progress, percentage, speed, ETA, and Pause/Cancel actions.
     */
    fun showProgressNotification(
        downloadId: Long,
        title: String,
        progress: Int,
        speed: String,
        eta: String
    ) {
        try {
            if (!notificationManager.areNotificationsEnabled()) return

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                downloadId.toInt(),
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val pct = progress.coerceIn(0, 100)
            val appName = context.getString(R.string.app_name)
            val statusText = if (speed.isNotBlank() && speed != "0 kB/s") {
                "$pct% • $speed • $eta"
            } else {
                "$pct% • $appName"
            }

            val pausePi = buildActionPendingIntent(DownloadActionReceiver.ACTION_NOTIFICATION_PAUSE, downloadId, 1)
            val cancelPi = buildActionPendingIntent(DownloadActionReceiver.ACTION_NOTIFICATION_CANCEL, downloadId, 2)

            val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOADING_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("$title ($pct%)")
                .setContentText(statusText)
                .setSubText(appName)
                .setProgress(100, pct, pct == 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(pendingIntent)
                .addAction(
                    android.R.drawable.ic_media_pause,
                    context.getString(R.string.notification_action_pause),
                    pausePi
                )
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    context.getString(R.string.notification_action_cancel),
                    cancelPi
                )
                .setColor(0xFF4F46E5.toInt())
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)

            notificationManager.notify(downloadId.toInt(), builder.build())
        } catch (ignored: SecurityException) {
            // Android 13+ permission denied gracefully
        } catch (ignored: Exception) {
            // Safe fallback
        }
    }

    /**
     * Shows a paused download notification with current progress bar and Resume/Cancel buttons.
     */
    fun showPausedNotification(
        downloadId: Long,
        title: String,
        progress: Int
    ) {
        try {
            if (!notificationManager.areNotificationsEnabled()) return

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                downloadId.toInt(),
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val pct = progress.coerceIn(0, 100)
            val resumePi = buildActionPendingIntent(DownloadActionReceiver.ACTION_NOTIFICATION_RESUME, downloadId, 3)
            val cancelPi = buildActionPendingIntent(DownloadActionReceiver.ACTION_NOTIFICATION_CANCEL, downloadId, 4)

            val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOADING_ID)
                .setSmallIcon(android.R.drawable.ic_media_pause)
                .setContentTitle(title)
                .setContentText("${context.getString(R.string.status_paused)} • $pct%")
                .setSubText(context.getString(R.string.app_name))
                .setProgress(100, pct, false)
                .setOngoing(false)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(pendingIntent)
                .addAction(
                    android.R.drawable.ic_media_play,
                    context.getString(R.string.notification_action_resume),
                    resumePi
                )
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    context.getString(R.string.notification_action_cancel),
                    cancelPi
                )
                .setColor(0xFFF59E0B.toInt())
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)

            notificationManager.notify(downloadId.toInt(), builder.build())
        } catch (ignored: SecurityException) {
        } catch (ignored: Exception) {
        }
    }

    /**
     * Alerts the user that the media has finished downloading, with Open and Share action buttons.
     */
    fun showCompletedNotification(
        downloadId: Long,
        title: String,
        file: File,
        mediaTypeIsAudio: Boolean,
        mediaTypeIsImage: Boolean = false
    ) {
        try {
            // Dismiss ongoing download notification first
            notificationManager.cancel(downloadId.toInt())

            if (!notificationManager.areNotificationsEnabled()) return

            val mimeType = when {
                mediaTypeIsImage -> "image/*"
                mediaTypeIsAudio -> "audio/*"
                else -> "video/*"
            }
            val fileUri: Uri = try {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
            } catch (e: Exception) {
                Uri.fromFile(file)
            }

            // Action: Open File
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(fileUri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val viewPendingIntent = PendingIntent.getActivity(
                context,
                (downloadId + 1000).toInt(),
                viewIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Action: Share File
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, fileUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val sharePendingIntent = PendingIntent.getActivity(
                context,
                (downloadId + 2000).toInt(),
                Intent.createChooser(shareIntent, context.getString(R.string.share)),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val completedTitle = context.getString(R.string.notification_download_finished_title)
            val builder = NotificationCompat.Builder(context, CHANNEL_COMPLETED_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(completedTitle)
                .setContentText(title)
                .setSubText(context.getString(R.string.app_name))
                .setAutoCancel(true)
                .setOngoing(false)
                .setContentIntent(viewPendingIntent)
                .addAction(
                    android.R.drawable.ic_media_play,
                    context.getString(R.string.notification_action_open),
                    viewPendingIntent
                )
                .addAction(
                    android.R.drawable.ic_menu_share,
                    context.getString(R.string.notification_action_share),
                    sharePendingIntent
                )
                .setColor(0xFF10B981.toInt())
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)

            // Use distinct ID for completed so multiple finished notifications can coexist
            notificationManager.notify((downloadId + 10000).toInt(), builder.build())
        } catch (ignored: SecurityException) {
            // Android 13 permission denied gracefully
        } catch (ignored: Exception) {
            // Safe fallback
        }
    }

    /**
     * Alerts the user if download failed with reason.
     */
    fun showFailedNotification(
        downloadId: Long,
        title: String,
        reason: String
    ) {
        try {
            notificationManager.cancel(downloadId.toInt())

            if (!notificationManager.areNotificationsEnabled()) return

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                downloadId.toInt(),
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val failedTitle = context.getString(R.string.notification_download_failed_title)
            val builder = NotificationCompat.Builder(context, CHANNEL_COMPLETED_ID)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(failedTitle)
                .setContentText("$title: $reason")
                .setSubText(context.getString(R.string.app_name))
                .setAutoCancel(true)
                .setOngoing(false)
                .setContentIntent(pendingIntent)
                .setColor(0xFFEF4444.toInt())
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)

            notificationManager.notify((downloadId + 20000).toInt(), builder.build())
        } catch (ignored: SecurityException) {
            // Safe fallback
        } catch (ignored: Exception) {
            // Safe fallback
        }
    }

    /**
     * Clears notification for cancelled downloads.
     */
    fun cancelNotification(downloadId: Long) {
        try {
            notificationManager.cancel(downloadId.toInt())
        } catch (ignored: Exception) {}
    }
}
