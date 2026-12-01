package com.example.ui.util

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import com.example.data.model.MediaItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AudioMetadataUtils {

    // In-memory cache for audio durations so retriever is called at most once per file
    private val durationCache = LruCache<String, Long>(500)

    /**
     * Returns cached duration or extracts actual duration using MediaMetadataRetriever
     * for local audio files where MediaStore returned 0.
     */
    suspend fun getEffectiveDurationMs(context: Context, item: MediaItemEntity): Long = withContext(Dispatchers.IO) {
        if (item.durationMs > 0L) {
            return@withContext item.durationMs
        }

        val cacheKey = item.id
        val cached = durationCache.get(cacheKey)
        if (cached != null) {
            return@withContext cached
        }

        var durationMs = 0L
        var retriever: MediaMetadataRetriever? = null
        try {
            retriever = MediaMetadataRetriever()
            if (item.path.isNotBlank() && java.io.File(item.path).exists()) {
                retriever.setDataSource(item.path)
            } else {
                val uri = Uri.parse(item.uriString)
                retriever.setDataSource(context, uri)
            }

            val durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            durationMs = durStr?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            // Failed to extract duration
        } finally {
            try {
                retriever?.release()
            } catch (_: Exception) {}
        }

        if (durationMs > 0L) {
            durationCache.put(cacheKey, durationMs)
        }
        durationMs
    }

    /**
     * Synchronous lookup from cache only.
     */
    fun getCachedDurationMs(itemId: String): Long? {
        return durationCache.get(itemId)
    }
}
