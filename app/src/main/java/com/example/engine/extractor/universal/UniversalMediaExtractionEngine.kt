package com.example.engine.extractor.universal

import com.example.data.model.MediaMetadata
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Central Universal Media Extraction Engine orchestrating [ExtractorRegistry]
 * with Metadata Cache and Request Deduplication.
 * Preserves specialized platform engines (Facebook, Instagram, TikTok, YouTube, OK.ru, Dailymotion, X)
 * at top priority while seamlessly supporting Reddit, Vimeo, Archive.org, Wikimedia, VK, Rumble,
 * SoundCloud, Bilibili, Tumblr, Snapchat, and more.
 */
object UniversalMediaExtractionEngine {

    private const val CACHE_TTL_MS = 4 * 60 * 1000L
    private const val MAX_CACHE_ENTRIES = 64

    private data class CachedEntry(val metadata: MediaMetadata, val cachedAtMs: Long)
    private val cache = ConcurrentHashMap<String, CachedEntry>()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Result<MediaMetadata>>>()

    @Volatile
    private var initialized = false

    fun ensureInitialized() {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    ExtractorRegistry.register(RedditSiteExtractor)
                    ExtractorRegistry.register(VimeoSiteExtractor)
                    ExtractorRegistry.register(ArchiveOrgSiteExtractor)
                    ExtractorRegistry.register(WikimediaSiteExtractor)
                    ExtractorRegistry.register(SocialOpenGraphExtractor)
                    initialized = true
                }
            }
        }
    }

    fun isSupportedByRegistry(url: String): Boolean {
        ensureInitialized()
        return ExtractorRegistry.findMatchingExtractors(url).isNotEmpty()
    }

    suspend fun extractWithRegistry(
        url: String,
        bypassCache: Boolean = false
    ): Result<MediaMetadata>? = withContext(Dispatchers.IO) {
        ensureInitialized()
        val matching = ExtractorRegistry.findMatchingExtractors(url)
        if (matching.isEmpty()) return@withContext null

        val cacheKey = url.trim()
        if (!bypassCache) {
            cache[cacheKey]?.let { entry ->
                if (System.currentTimeMillis() - entry.cachedAtMs <= CACHE_TTL_MS) {
                    return@withContext Result.success(entry.metadata)
                }
                cache.remove(cacheKey)
            }
        }

        val deferred = CompletableDeferred<Result<MediaMetadata>>()
        val existing = inFlight.putIfAbsent(cacheKey, deferred)
        if (existing != null) {
            return@withContext existing.await()
        }

        try {
            var lastFailure: Result<MediaMetadata>? = null
            for (extractor in matching) {
                val res = extractor.extract(url)
                if (res.isSuccess) {
                    res.getOrNull()?.let { meta ->
                        if (cache.size >= MAX_CACHE_ENTRIES) {
                            cache.entries.minByOrNull { it.value.cachedAtMs }?.key?.let { cache.remove(it) }
                        }
                        cache[cacheKey] = CachedEntry(meta, System.currentTimeMillis())
                    }
                    deferred.complete(res)
                    return@withContext res
                }
                lastFailure = res
            }
            val finalResult = lastFailure ?: Result.failure(IllegalStateException("Unable to extract media"))
            deferred.complete(finalResult)
            finalResult
        } finally {
            inFlight.remove(cacheKey, deferred)
        }
    }
}
