package com.example.ui.util

import android.net.Uri

object WebVideoUtils {

    fun isWebPageUrl(urlStr: String?): Boolean {
        if (urlStr.isNullOrBlank()) return false
        val lower = urlStr.trim().lowercase()

        // Content URIs, file URIs, and local device paths must ALWAYS play in ExoPlayer
        if (lower.startsWith("content:") || lower.startsWith("file:") || lower.startsWith("/")) {
            return false
        }

        // Must be an http or https URL to be a web/YouTube page
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false
        }

        return lower.contains("youtube.com") ||
               lower.contains("youtu.be") ||
               lower.contains("tiktok.com") ||
               lower.contains("vimeo.com") ||
               lower.contains("dailymotion.com") ||
               lower.contains("facebook.com") ||
               lower.contains("fb.watch") ||
               lower.contains("instagram.com") ||
               lower.contains("x.com") ||
               lower.contains("twitter.com") ||
               (!lower.contains(".mp4") && !lower.contains(".m3u8") && !lower.contains(".mpd") &&
                !lower.contains(".mkv") && !lower.contains(".webm") && !lower.contains(".avi") &&
                !lower.contains(".3gp") && !lower.contains(".flv") && !lower.contains(".mp3"))
    }

    fun getEmbeddableUrl(urlStr: String): String {
        val lower = urlStr.lowercase()
        return when {
            lower.contains("youtube.com/watch") || lower.contains("youtu.be") || lower.contains("youtube.com/shorts") -> {
                val videoId = extractYouTubeVideoId(urlStr)
                if (videoId.isNotBlank()) {
                    "https://www.youtube.com/embed/$videoId?autoplay=1&enablejsapi=1&rel=0&modestbranding=1"
                } else {
                    urlStr
                }
            }
            lower.contains("tiktok.com") -> {
                val videoId = extractTikTokVideoId(urlStr)
                if (videoId.isNotBlank()) {
                    "https://www.tiktok.com/embed/v2/$videoId"
                } else {
                    urlStr
                }
            }
            else -> urlStr
        }
    }

    private fun extractYouTubeVideoId(urlStr: String): String {
        try {
            if (urlStr.contains("youtu.be/")) {
                val path = urlStr.substringAfter("youtu.be/").substringBefore("?").substringBefore("/")
                if (path.isNotBlank()) return path
            }
            if (urlStr.contains("/shorts/")) {
                val path = urlStr.substringAfter("/shorts/").substringBefore("?").substringBefore("/")
                if (path.isNotBlank()) return path
            }
            val uri = Uri.parse(urlStr)
            val vParam = uri.getQueryParameter("v")
            if (!vParam.isNullOrBlank()) return vParam
        } catch (_: Exception) {}
        return ""
    }

    private fun extractTikTokVideoId(urlStr: String): String {
        try {
            if (urlStr.contains("/video/")) {
                val id = urlStr.substringAfter("/video/").substringBefore("?").substringBefore("/")
                if (id.isNotBlank()) return id
            }
        } catch (_: Exception) {}
        return ""
    }
}
