package com.example.engine.extractor.universal

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Extensible priority-ordered registry of media extractors.
 * Allows adding new platform extractors cleanly without affecting existing ones.
 */
object ExtractorRegistry {

    private val extractors = CopyOnWriteArrayList<MediaSiteExtractor>()

    fun register(extractor: MediaSiteExtractor) {
        extractors.removeAll { it.id == extractor.id }
        extractors.add(extractor)
    }

    fun getOrderedExtractors(): List<MediaSiteExtractor> {
        return extractors.sortedByDescending { it.priority }
    }

    fun findMatchingExtractors(url: String): List<MediaSiteExtractor> {
        return getOrderedExtractors().filter { it.supports(url) }
    }

    fun clear() {
        extractors.clear()
    }
}
