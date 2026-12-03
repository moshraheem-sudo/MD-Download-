package com.example.engine.extractor.multi

import com.example.data.model.MediaIntentType

/**
 * Classifies the expected media intent from a URL, platform structure, or user hint.
 * Ensures Instagram Reels, TikTok videos, and Facebook Reels are classified as VIDEO
 * so a cover image alone is never mistaken for a complete extraction.
 */
object MediaIntentClassifier {

    fun classify(
        url: String,
        isVideoHint: Boolean? = null,
        isCarouselHint: Boolean? = null
    ): MediaIntentType {
        if (isCarouselHint == true) return MediaIntentType.CAROUSEL
        if (isVideoHint == true) return MediaIntentType.VIDEO

        val lower = url.trim().lowercase()
        return when {
            lower.contains("list=") || lower.contains("/playlist") -> MediaIntentType.PLAYLIST
            lower.contains(".m3u8") || lower.contains("/live/") -> MediaIntentType.LIVE_STREAM
            Regex("""\.(mp4|mkv|webm|mov|mp3|m4a|ogg|jpg|jpeg|png|webp)(\?|$)""").containsMatchIn(lower) ->
                MediaIntentType.DIRECT_FILE
            lower.contains("instagram.com/reel/") ||
                lower.contains("instagram.com/reels/") ||
                lower.contains("instagram.com/tv/") ||
                lower.contains("instagram.com/share/reel/") -> MediaIntentType.VIDEO
            lower.contains("instagram.com/p/") || lower.contains("instagram.com/share/p/") ->
                MediaIntentType.CAROUSEL
            lower.contains("tiktok.com/") && lower.contains("/photo/") -> MediaIntentType.GALLERY
            lower.contains("tiktok.com") -> MediaIntentType.VIDEO
            lower.contains("youtube.com/watch") ||
                lower.contains("youtube.com/shorts/") ||
                lower.contains("youtu.be/") -> MediaIntentType.VIDEO
            lower.contains("facebook.com/reel") ||
                lower.contains("facebook.com/watch") ||
                lower.contains("facebook.com/share/v/") ||
                lower.contains("facebook.com/share/r/") ||
                lower.contains("fb.watch/") -> MediaIntentType.VIDEO
            lower.contains("facebook.com/share/p/") || lower.contains("facebook.com/photo") ->
                MediaIntentType.IMAGE
            lower.contains("dailymotion.com") || lower.contains("dai.ly") ||
                lower.contains("vimeo.com") || lower.contains("ok.ru") ||
                lower.contains("rumble.com") || lower.contains("bilibili.com") -> MediaIntentType.VIDEO
            lower.contains("pinterest.") || lower.contains("pin.it") ||
                lower.contains("wikimedia.org") -> MediaIntentType.IMAGE
            lower.contains("soundcloud.com") -> MediaIntentType.AUDIO
            lower.contains("reddit.com/gallery") -> MediaIntentType.GALLERY
            lower.contains("x.com/") || lower.contains("twitter.com/") -> MediaIntentType.VIDEO
            else -> MediaIntentType.UNKNOWN
        }
    }
}
