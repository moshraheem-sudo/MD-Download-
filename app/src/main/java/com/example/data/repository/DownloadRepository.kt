package com.example.data.repository

import com.example.data.dao.DownloadDao
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaDownload
import kotlinx.coroutines.flow.Flow

class DownloadRepository(private val downloadDao: DownloadDao) {

    val allDownloads: Flow<List<MediaDownload>> = downloadDao.getAllDownloads()

    val activeDownloads: Flow<List<MediaDownload>> =
        downloadDao.getDownloadsByStatuses(listOf(DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED))

    val completedDownloads: Flow<List<MediaDownload>> =
        downloadDao.getDownloadsByStatus(DownloadStatus.COMPLETED)

    val failedDownloads: Flow<List<MediaDownload>> =
        downloadDao.getDownloadsByStatus(DownloadStatus.FAILED)

    val activeCount: Flow<Int> = downloadDao.getActiveDownloadsCount()
    val completedCount: Flow<Int> = downloadDao.getCompletedDownloadsCount()
    val totalDownloadedBytes: Flow<Long> = downloadDao.getTotalBytesDownloaded()

    fun getRecentDownloads(limit: Int = 5): Flow<List<MediaDownload>> =
        downloadDao.getRecentDownloads(limit)

    fun getDownloadById(id: Long): Flow<MediaDownload?> =
        downloadDao.getDownloadById(id)

    suspend fun getDownloadByIdSync(id: Long): MediaDownload? =
        downloadDao.getDownloadByIdSync(id)

    suspend fun insert(download: MediaDownload): Long =
        downloadDao.insert(download)

    suspend fun update(download: MediaDownload) =
        downloadDao.update(download)

    suspend fun delete(download: MediaDownload) =
        downloadDao.delete(download)

    suspend fun deleteById(id: Long) =
        downloadDao.deleteById(id)

    suspend fun clearCompleted() =
        downloadDao.clearCompletedDownloads()

    suspend fun clearAll() =
        downloadDao.clearAll()
}
