package com.example.engine.extractor.multi

import com.example.data.model.ExtractionStatus
import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaIntentType
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType

/**
 * Validates extraction results against the expected [MediaIntentType].
 * - Never allows a cover thumbnail (og:image / display_url / thumbnail_src) to satisfy a VIDEO intent.
 * - Separates cover thumbnails into [MediaMetadata.coverFormat] while keeping explicit cover download possible.
 * - Marks Instagram Reels / Video posts without a real video stream as [ExtractionStatus.VIDEO_NOT_RESOLVED].
 */
object ExtractionResultValidator {

    fun isCoverLikeFormat(fmt: MediaFormatOption): Boolean {
        if (fmt.isCoverOnly) return true
        val idLower = fmt.formatId.lowercase()
        val labelLower = fmt.label.lowercase()
        return idLower.contains("cover") || labelLower.contains("cover thumbnail") || labelLower.contains("صورة الغلاف")
    }

    fun validate(
        metadata: MediaMetadata,
        expectedIntent: MediaIntentType,
        sourceUrl: String
    ): MediaMetadata {
        // 1. Filter out webpage/share URLs & invalid URLs
        val validStreamFormats = metadata.formats.filter { fmt ->
            fmt.streamUrl.startsWith("http", ignoreCase = true) &&
                !MediaValidationEngine.isWebpageShareUrl(fmt.streamUrl, sourceUrl)
        }

        val hasRealVideo = validStreamFormats.any { it.mediaType == MediaType.VIDEO }

        // 2. Separate cover thumbnails from primary formats when video exists OR when intent is VIDEO
        val explicitCover = metadata.coverFormat
            ?: validStreamFormats.firstOrNull { isCoverLikeFormat(it) }
            ?: if (expectedIntent == MediaIntentType.VIDEO && !hasRealVideo) {
                validStreamFormats.firstOrNull { it.mediaType == MediaType.IMAGE }?.copy(
                    isCoverOnly = true,
                    label = "صورة الغلاف فقط (Cover JPG)"
                )
            } else {
                null
            }

        val primaryFormats = if (expectedIntent == MediaIntentType.VIDEO) {
            // For VIDEO intent (e.g. Instagram Reel, TikTok Video), NEVER include cover-only images as primary formats
            validStreamFormats.filter { !isCoverLikeFormat(it) && (hasRealVideo || it.mediaType != MediaType.IMAGE) }
        } else {
            // For Photo/Carousel/Unknown, keep real photos & videos, exclude redundant cover thumbnails if real media exists
            val nonCover = validStreamFormats.filter { !isCoverLikeFormat(it) }
            nonCover.ifEmpty { validStreamFormats }
        }

        // 3. Determine accurate ExtractionStatus
        val status: ExtractionStatus
        val validationTag: String
        val msg: String?

        when {
            expectedIntent == MediaIntentType.VIDEO && !hasRealVideo -> {
                status = if (explicitCover != null || primaryFormats.isNotEmpty()) {
                    ExtractionStatus.VIDEO_NOT_RESOLVED
                } else {
                    ExtractionStatus.FAILED
                }
                validationTag = "VIDEO_NOT_RESOLVED"
                msg = "تعذر استخراج مسار الفيديو الحقيقي من هذا الرابط (الغلاف متاح فقط أو يتطلب تسجيل الدخول في المتصفح المدمج)."
            }
            primaryFormats.isEmpty() && explicitCover == null -> {
                status = ExtractionStatus.FAILED
                validationTag = "NO_VALID_FORMATS"
                msg = "لم يتم العثور على أي صيغة وسائط صالحة."
            }
            metadata.extractionStatus == ExtractionStatus.PARTIAL_SUCCESS -> {
                status = ExtractionStatus.PARTIAL_SUCCESS
                validationTag = "PARTIAL_SUCCESS"
                msg = metadata.statusMessage
            }
            else -> {
                status = ExtractionStatus.SUCCESS
                validationTag = "VALID"
                msg = null
            }
        }

        return metadata.copy(
            canonicalUrl = metadata.canonicalUrl.ifBlank { sourceUrl },
            intentType = expectedIntent,
            formats = primaryFormats,
            coverFormat = explicitCover,
            extractionStatus = status,
            validationStatus = validationTag,
            statusMessage = msg
        )
    }

    fun isCompleteSuccess(metadata: MediaMetadata): Boolean {
        return metadata.extractionStatus == ExtractionStatus.SUCCESS && metadata.formats.isNotEmpty()
    }
}
