package com.example.engine.downloader

import com.example.data.model.MediaDownload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap

data class DownloadDiagnosticsSnapshot(
    val extractionEngine: String,
    val downloadEngine: String,
    val failedTrackType: String = "UNKNOWN",
    val httpStatus: Int? = null,
    val urlExpiryStatus: String = "NOT_CHECKED",
    val recoveryAttempts: Int = 0,
    val recoveryResult: String = "NOT_ATTEMPTED",
    val fallbackAttempted: Boolean = false,
    val fallbackResult: String = "NOT_ATTEMPTED",
    val downloadedBytes: Long = 0L,
    val muxingResult: String = "NOT_REQUIRED",
    val finalFileVerification: String = "NOT_CHECKED",
    val result: String = "IN_PROGRESS",
    val failureReason: String? = null
)

object DownloadDiagnosticsStore {
    private val snapshots = ConcurrentHashMap<Long, DownloadDiagnosticsSnapshot>()
    private val latestDownloadId = AtomicLong(-1L)
    private val _latest = MutableStateFlow<DownloadDiagnosticsSnapshot?>(null)
    val latest = _latest.asStateFlow()

    fun begin(downloadId: Long, item: MediaDownload, engine: DownloadEngineKind) {
        val snapshot = DownloadDiagnosticsSnapshot(
            extractionEngine = item.extractionEngine.ifBlank { "UNKNOWN" },
            downloadEngine = engine.name,
            downloadedBytes = item.downloadedBytes
        )
        snapshots[downloadId] = snapshot
        latestDownloadId.set(downloadId)
        _latest.value = snapshot
        if (snapshots.size > 100) {
            snapshots.keys.minOrNull()?.takeIf { it != downloadId }?.let(snapshots::remove)
        }
    }

    fun recordFailure(
        downloadId: Long,
        failure: DownloadFailureInfo,
        failedTrackType: String = "UNKNOWN",
        urlExpiryStatus: String
    ) {
        update(downloadId) {
            val alreadyCaptured = it.httpStatus != null || it.failedTrackType != "UNKNOWN"
            it.copy(
                failedTrackType = if (alreadyCaptured && failedTrackType == "UNKNOWN") {
                    it.failedTrackType
                } else {
                    failedTrackType
                },
                httpStatus = failure.httpStatus ?: it.httpStatus,
                urlExpiryStatus = if (alreadyCaptured) it.urlExpiryStatus else urlExpiryStatus
            )
        }
    }

    fun recordRecovery(downloadId: Long, result: String) {
        update(downloadId) {
            it.copy(
                recoveryAttempts = it.recoveryAttempts + if (result == "REEXTRACTING") 1 else 0,
                recoveryResult = result
            )
        }
    }

    fun recordFallback(downloadId: Long, result: String) {
        update(downloadId) {
            it.copy(fallbackAttempted = true, fallbackResult = result)
        }
    }

    fun recordDownloadedBytes(downloadId: Long, bytes: Long) {
        update(downloadId) { it.copy(downloadedBytes = bytes.coerceAtLeast(0L)) }
    }

    fun recordMuxing(downloadId: Long, result: String) {
        update(downloadId) { it.copy(muxingResult = result) }
    }

    fun recordVerification(downloadId: Long, passed: Boolean) {
        update(downloadId) {
            it.copy(finalFileVerification = if (passed) "PASSED" else "FAILED")
        }
    }

    fun recordResult(downloadId: Long, result: String, failureReason: String? = null) {
        update(downloadId) { it.copy(result = result, failureReason = failureReason) }
    }

    fun get(downloadId: Long): DownloadDiagnosticsSnapshot? = snapshots[downloadId]

    private fun update(downloadId: Long, transform: (DownloadDiagnosticsSnapshot) -> DownloadDiagnosticsSnapshot) {
        val updated = snapshots.computeIfPresent(downloadId) { _, snapshot -> transform(snapshot) }
        if (updated != null && latestDownloadId.get() == downloadId) {
            _latest.value = updated
        }
    }
}
