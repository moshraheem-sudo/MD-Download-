package com.example.engine.downloader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.database.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles Pause / Resume / Cancel action buttons directly from the Notification Center.
 */
class DownloadActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val downloadId = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
        if (downloadId <= 0L) return

        val pendingResult = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = AppDatabase.getInstance(appCtx).downloadDao()
                val engine = DownloadEngine(appCtx, dao)
                when (action) {
                    ACTION_NOTIFICATION_PAUSE -> engine.pauseDownload(downloadId)
                    ACTION_NOTIFICATION_RESUME -> engine.resumeDownload(downloadId)
                    ACTION_NOTIFICATION_CANCEL -> engine.cancelDownload(downloadId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_NOTIFICATION_PAUSE = "com.example.action.NOTIFICATION_PAUSE"
        const val ACTION_NOTIFICATION_RESUME = "com.example.action.NOTIFICATION_RESUME"
        const val ACTION_NOTIFICATION_CANCEL = "com.example.action.NOTIFICATION_CANCEL"
        const val EXTRA_DOWNLOAD_ID = "extra_download_id"
    }
}
