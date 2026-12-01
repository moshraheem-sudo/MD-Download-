package com.example.service

enum class ScanStage {
    IDLE,
    CHECKING_PERMISSIONS,
    SCANNING_VIDEOS,
    SCANNING_AUDIO,
    SAVING_DATABASE,
    COMPLETED,
    ERROR
}

data class MediaScanProgress(
    val isScanning: Boolean = false,
    val stage: ScanStage = ScanStage.IDLE,
    val currentCount: Int = 0,
    val totalCount: Int = 0,
    val videoCount: Int = 0,
    val audioCount: Int = 0,
    val currentFileName: String = "",
    val progressFraction: Float = -1f, // -1f for indeterminate, 0..1 for determinate
    val message: String = "",
    val errorMessage: String? = null
)
