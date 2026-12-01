package com.example.service

sealed interface ConversionState {
    object Idle : ConversionState
    data class Converting(
        val mediaId: String,
        val videoTitle: String,
        val progress: Float = 0f // 0.0f to 1.0f
    ) : ConversionState
    data class Completed(
        val videoTitle: String,
        val audioTitle: String
    ) : ConversionState
    data class Error(
        val videoTitle: String,
        val errorMessage: String
    ) : ConversionState
}
