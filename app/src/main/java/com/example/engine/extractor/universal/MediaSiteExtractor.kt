package com.example.engine.extractor.universal

import com.example.data.model.MediaMetadata

/**
 * Contract for every platform-specific or protocol-specific media extractor
 * registered in [ExtractorRegistry].
 */
interface MediaSiteExtractor {
    val id: String
    val displayName: String
    /** Higher priority extractors are evaluated first before generic fallbacks. */
    val priority: Int
    fun supports(url: String): Boolean
    suspend fun extract(url: String): Result<MediaMetadata>
}
