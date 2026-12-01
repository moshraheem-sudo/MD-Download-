package com.example.util

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.example.R
import com.example.data.model.DownloadStatus

@Composable
fun DownloadStatus.getLocalizedName(): String {
    return when (this) {
        DownloadStatus.PENDING -> stringResource(R.string.status_pending)
        DownloadStatus.ANALYZING -> stringResource(R.string.status_analyzing)
        DownloadStatus.QUEUED -> stringResource(R.string.status_queued)
        DownloadStatus.DOWNLOADING -> stringResource(R.string.status_downloading)
        DownloadStatus.PAUSED -> stringResource(R.string.status_paused)
        DownloadStatus.COMPLETED -> stringResource(R.string.status_completed)
        DownloadStatus.FAILED -> stringResource(R.string.status_failed)
        DownloadStatus.CANCELLED -> stringResource(R.string.status_cancelled)
    }
}
