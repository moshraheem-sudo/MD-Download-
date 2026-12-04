package com.example.engine.extractor.multi

import com.example.data.model.MediaDownload
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.downloader.DownloadFailureInfo
import com.example.engine.downloader.DownloadFailureKind
import com.example.engine.downloader.DownloadFailureClassifier
import com.example.engine.extractor.MediaExtractor
import com.example.engine.extractor.SaveTubeYouTubeEngine
import com.example.engine.extractor.dailymotion.DailymotionMediaExtractionEngine
import com.example.engine.extractor.facebook.FacebookMediaExtractionEngine
import com.example.engine.extractor.okru.OdnoklassnikiMediaExtractionEngine
import kotlinx.coroutines.delay

/**
 * Recovers expired CDN stream URLs or HTML-webpage responses by re-extracting
 * from the canonical sourceUrl using MultiEngineCoordinator with bounded exponential backoff.
 */
object SmartRecoveryEngine {

    private const val MAX_RECOVERY_ATTEMPTS = 3

    fun classifyDownloadFailure(error: Throwable, mediaUrl: String, stage: String = "DOWNLOAD"): DownloadFailureInfo =
        DownloadFailureClassifier.classify(error, mediaUrl, stage)

    fun shouldRecoverDownload(failure: DownloadFailureInfo): Boolean =
        failure.kind == DownloadFailureKind.URL_EXPIRED ||
            failure.kind == DownloadFailureKind.REQUEST_CONTEXT_MISMATCH ||
            failure.kind == DownloadFailureKind.INVALID_MEDIA_URL

    suspend fun recoverStreamUrl(
        item: MediaDownload,
        currentStreamUrl: String,
        isYouTube: Boolean
    ): String? {
        val source = item.sourceUrl.ifBlank { return null }
        if (!source.startsWith("http", ignoreCase = true)) return null

        for (attempt in 1..MAX_RECOVERY_ATTEMPTS) {
            if (attempt > 1) {
                delay(750L * (1L shl (attempt - 1)))
            }

            if (isYouTube) {
                val ytFresh = SaveTubeYouTubeEngine.resolveYouTubeStreamForDownload(
                    streamUrl = "",
                    sourceUrl = source,
                    isAudio = item.mediaType == MediaType.AUDIO,
                    preferredQuality = item.quality
                )
                if (!ytFresh.isNullOrBlank() &&
                    ytFresh != currentStreamUrl &&
                    !MediaValidationEngine.isWebpageShareUrl(ytFresh, source)
                ) {
                    return ytFresh
                }
            }

            FacebookMediaExtractionEngine.invalidateCache(source)
            OdnoklassnikiMediaExtractionEngine.invalidateCache(source)
            DailymotionMediaExtractionEngine.invalidateCache(source)

            val freshMeta = MediaExtractor.extract(source).getOrNull()
            val candidate = selectMatchingFormatUrl(freshMeta, item)
            if (!candidate.isNullOrBlank() &&
                candidate != currentStreamUrl &&
                !MediaValidationEngine.isWebpageShareUrl(candidate, source)
            ) {
                return candidate
            }
        }
        return null
    }

    fun selectMatchingFormatUrl(meta: MediaMetadata?, item: MediaDownload): String? {
        if (meta == null || meta.formats.isEmpty()) return null
        val sameType = meta.formats.filter {
            it.mediaType == item.mediaType &&
                !MediaValidationEngine.isWebpageShareUrl(it.streamUrl, item.sourceUrl)
        }
        val pool = sameType.ifEmpty {
            meta.formats.filter { !MediaValidationEngine.isWebpageShareUrl(it.streamUrl, item.sourceUrl) }
        }
        if (pool.isEmpty()) return null
        return pool.firstOrNull {
            it.resolutionOrQuality.equals(item.quality, ignoreCase = true) ||
                it.containerFormat.equals(item.containerFormat, ignoreCase = true)
        }?.streamUrl ?: pool.firstOrNull()?.streamUrl
    }
}
