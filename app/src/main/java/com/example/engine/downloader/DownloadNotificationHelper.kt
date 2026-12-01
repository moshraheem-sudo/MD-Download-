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
        const val CHANNEL_DOWNLOADING_ID = "channel_md_downloading"
        const val CHANNEL_COMPLETED_ID = "channel_md_completed"
    }

    init {
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return

            // Channel 1: Ongoing downloading progress (silent, no sound spam per frame)
            val downloadingChannel = NotificationChannel(
                CHANNEL_DOWNLOADING_ID,
                context.getString(R.string.notification_channel_downloading),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Ongoing progress notifications for ${context.getString(R.string.app_name)}"
                setShowBadge(false)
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

    /**
     * Updates ongoing download notification with smooth progress, speed, and ETA.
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

            val appName = context.getString(R.string.app_name)
            val statusText = if (speed.isNotBlank() && speed != "0 kB/s") {
                "$progress% • $speed • $eta"
            } else {
                "$progress% • $appName"
            }

            val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOADING_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(statusText)
                .setSubText(appName)
                .setProgress(100, progress.coerceIn(0, 100), false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pendingIntent)
                .setColor(0xFF4F46E5.toInt())
                .setPriority(NotificationCompat.PRIORITY_LOW)

            notificationManager.notify(downloadId.toInt(), builder.build())
        } catch (ignored: SecurityException) {
            // Android 13 permission denied gracefully
        } catch (ignored: Exception) {
            // Safe fallback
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
