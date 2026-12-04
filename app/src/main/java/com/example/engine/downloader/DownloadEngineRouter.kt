package com.example.engine.downloader

import android.content.Context
import com.example.data.model.MediaDownload
import com.example.engine.extractor.multi.MediaValidationEngine

enum class YouTubeDownloadMode {
    AUTOMATIC,
    NATIVE,
    YT_DLP
}

enum class DownloadEngineKind {
    NATIVE,
    DASH,
    HLS,
    YT_DLP
}

object YouTubeDownloadSettings {
    private const val PREFS_NAME = "youtube_download_settings"
    private const val MODE_KEY = "engine_mode"

    fun getMode(context: Context): YouTubeDownloadMode {
        val saved = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(MODE_KEY, YouTubeDownloadMode.AUTOMATIC.name)
        return YouTubeDownloadMode.entries.firstOrNull { it.name == saved }
            ?: YouTubeDownloadMode.AUTOMATIC
    }

    fun setMode(context: Context, mode: YouTubeDownloadMode) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(MODE_KEY, mode.name)
            .apply()
    }
}

object MultiDownloadEngineRouter {
    fun select(context: Context, item: MediaDownload): DownloadEngineKind {
        val isYouTube = item.sourceUrl.contains("youtube.com", true) ||
            item.sourceUrl.contains("youtu.be", true)
        val hasHls = item.downloadUrl.split(MediaMuxerHelper.MUX_SEPARATOR).any {
            it.substringBefore('#').substringBefore('?').endsWith(".m3u8", true)
        }
        val hasDashTracks = item.downloadUrl.contains(MediaMuxerHelper.MUX_SEPARATOR) ||
            item.downloadUrl.substringBefore('#').substringBefore('?').endsWith(".mpd", true)

        if (isYouTube) {
            when (YouTubeDownloadSettings.getMode(context)) {
                YouTubeDownloadMode.YT_DLP -> return DownloadEngineKind.YT_DLP
                YouTubeDownloadMode.NATIVE -> Unit
                YouTubeDownloadMode.AUTOMATIC -> return DownloadEngineKind.YT_DLP
            }
        }

        return when {
            hasHls -> DownloadEngineKind.HLS
            hasDashTracks -> DownloadEngineKind.DASH
            item.downloadUrl.startsWith("http", true) &&
                MediaValidationEngine.isWebpageShareUrl(item.downloadUrl, item.sourceUrl) ->
                DownloadEngineKind.NATIVE
            else -> DownloadEngineKind.NATIVE
        }
    }

    fun mayFallbackToYtDlp(kind: DownloadEngineKind, failure: DownloadFailureKind): Boolean =
        kind != DownloadEngineKind.YT_DLP && failure == DownloadFailureKind.UNSUPPORTED_PROTOCOL

    fun mayFallbackToYtDlp(
        context: Context,
        item: MediaDownload,
        currentEngine: DownloadEngineKind,
        failure: DownloadFailureKind
    ): Boolean {
        val isYouTube = item.sourceUrl.contains("youtube.com", true) ||
            item.sourceUrl.contains("youtu.be", true)
        if (!isYouTube || YouTubeDownloadSettings.getMode(context) != YouTubeDownloadMode.AUTOMATIC) return false
        return mayFallbackToYtDlp(currentEngine, failure)
    }
}
