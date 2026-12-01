package com.example.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * OS-scheduled background JobService triggered automatically by Android whenever
 * new videos, audios, or downloads are added to MediaStore — even when MD Player
 * is closed or in the background.
 */
class MediaContentMonitorJobService : JobService() {

    private val jobScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runningTask: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        runningTask?.cancel()
        runningTask = jobScope.launch {
            try {
                if (MediaScanManager.hasStoragePermissions(applicationContext)) {
                    MediaScannerEngine.runQuickBackgroundSync(applicationContext)
                }
            } catch (_: Exception) {
            } finally {
                // Reschedule immediately so future downloads continue triggering background updates
                schedule(applicationContext)
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        runningTask?.cancel()
        schedule(applicationContext)
        return false
    }

    override fun onDestroy() {
        jobScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val JOB_ID = 4109

        fun schedule(context: Context) {
            try {
                val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
                val component = ComponentName(context, MediaContentMonitorJobService::class.java)

                val builder = JobInfo.Builder(JOB_ID, component)
                    .addTriggerContentUri(
                        JobInfo.TriggerContentUri(
                            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                            JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS
                        )
                    )
                    .addTriggerContentUri(
                        JobInfo.TriggerContentUri(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS
                        )
                    )
                    .addTriggerContentUri(
                        JobInfo.TriggerContentUri(
                            MediaStore.Files.getContentUri("external"),
                            JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS
                        )
                    )
                    .setTriggerContentUpdateDelay(1500L)
                    .setTriggerContentMaxDelay(5000L)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    builder.addTriggerContentUri(
                        JobInfo.TriggerContentUri(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS
                        )
                    )
                }

                scheduler.schedule(builder.build())
            } catch (_: Exception) {
                // Gracefully ignore if device OEM restricts JobScheduler
            }
        }
    }
}
