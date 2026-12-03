package com.example.engine.extractor.multi

import android.content.Context
import com.example.data.model.MediaMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

data class EngineHealthRecord(
    val platform: String,
    val primaryEngine: String,
    val fallbackEngine: String,
    val version: String,
    val lastSuccessAtMs: Long = 0L,
    val lastFailureReason: String? = null,
    val fallbackEnabled: Boolean = true
)

/**
 * Coordinates the 4-level extraction pipeline:
 *  Level 1: Specialized Kotlin extractors
 *  Level 2: YtDlpFallbackEngine (HTML/JSON rehydration & yt-dlp JSON bridge)
 *  Level 3: Authorized WebView media sniffer (user-initiated)
 *  Level 4: Gallery/Album photo extraction
 *
 * Also maintains per-platform health diagnostics for the Engine Management Center.
 */
object MultiEngineCoordinator {

    private const val PREFS_NAME = "irq_engine_management_prefs"
    private const val KEY_FALLBACK_ENABLED = "fallback_enabled"

    private val _fallbackEnabled = MutableStateFlow(true)
    val fallbackEnabled: StateFlow<Boolean> = _fallbackEnabled.asStateFlow()

    private val _records = MutableStateFlow<List<EngineHealthRecord>>(defaultRecords())
    val records: StateFlow<List<EngineHealthRecord>> = _records.asStateFlow()

    private val healthMap = ConcurrentHashMap<String, EngineHealthRecord>().apply {
        defaultRecords().forEach { put(it.platform, it) }
    }

    private fun defaultRecords(): List<EngineHealthRecord> = listOf(
        EngineHealthRecord("TikTok", "Kotlin TikWM + Rehydration", "YtDlpFallbackEngine", YtDlpFallbackEngine.ENGINE_VERSION),
        EngineHealthRecord("YouTube", "SaveTube + Invidious + Piped", "YtDlpFallbackEngine", YtDlpFallbackEngine.ENGINE_VERSION),
        EngineHealthRecord("Facebook", "FacebookMediaExtractionEngine", "YtDlpFallbackEngine", YtDlpFallbackEngine.ENGINE_VERSION),
        EngineHealthRecord("Instagram", "InstagramUnifiedMediaEngine", "YtDlpFallbackEngine", YtDlpFallbackEngine.ENGINE_VERSION),
        EngineHealthRecord("X", "Kotlin X/Twitter Extractor", "YtDlpFallbackEngine", YtDlpFallbackEngine.ENGINE_VERSION),
        EngineHealthRecord("OK.ru", "OdnoklassnikiMediaExtractionEngine", "YtDlpFallbackEngine", YtDlpFallbackEngine.ENGINE_VERSION),
        EngineHealthRecord("Dailymotion", "DailymotionMediaExtractionEngine", "YtDlpFallbackEngine", YtDlpFallbackEngine.ENGINE_VERSION),
        EngineHealthRecord("Pinterest", "Kotlin Pinterest Extractor", "YtDlpFallbackEngine", YtDlpFallbackEngine.ENGINE_VERSION),
        EngineHealthRecord("Universal", "UniversalMediaExtractionEngine", "YtDlpFallbackEngine", YtDlpFallbackEngine.ENGINE_VERSION)
    )

    fun init(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_FALLBACK_ENABLED, true)
        _fallbackEnabled.value = enabled
        updateAllFallbackFlag(enabled)
    }

    fun setFallbackEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FALLBACK_ENABLED, enabled)
            .apply()
        _fallbackEnabled.value = enabled
        updateAllFallbackFlag(enabled)
    }

    private fun updateAllFallbackFlag(enabled: Boolean) {
        healthMap.keys.forEach { k ->
            healthMap[k]?.let { rec -> healthMap[k] = rec.copy(fallbackEnabled = enabled) }
        }
        _records.value = healthMap.values.sortedBy { it.platform }
    }

    fun recordSuccess(platform: String) {
        val key = if (healthMap.containsKey(platform)) platform else "Universal"
        val cur = healthMap[key] ?: return
        healthMap[key] = cur.copy(
            lastSuccessAtMs = System.currentTimeMillis(),
            lastFailureReason = null
        )
        _records.value = healthMap.values.sortedBy { it.platform }
    }

    fun recordFailure(platform: String, reason: String) {
        val key = if (healthMap.containsKey(platform)) platform else "Universal"
        val cur = healthMap[key] ?: return
        healthMap[key] = cur.copy(
            lastFailureReason = MediaSessionManager.redactSensitiveUrl(reason).take(160)
        )
        _records.value = healthMap.values.sortedBy { it.platform }
    }

    /**
     * Filters out any format whose streamUrl is a webpage/share URL instead of a real media stream.
     */
    fun sanitizeMetadataFormats(meta: MediaMetadata, sourceUrl: String): MediaMetadata? {
        val validFormats = meta.formats.filter { fmt ->
            fmt.streamUrl.startsWith("http", ignoreCase = true) &&
                !MediaValidationEngine.isWebpageShareUrl(fmt.streamUrl, sourceUrl)
        }
        if (validFormats.isEmpty()) return null
        return meta.copy(formats = validFormats)
    }

    /**
     * Runs Level-2 fallback when Level-1 primary extraction fails or returns no valid stream URLs.
     */
    fun runFallback(resolved: ResolvedUrlInfo): Result<MediaMetadata> {
        if (!_fallbackEnabled.value) {
            val msg = "المحرك الاحتياطي معطل من إعدادات مركز المحركات."
            recordFailure(resolved.platform, msg)
            return Result.failure(IllegalStateException(msg))
        }
        val res = YtDlpFallbackEngine.extract(resolved)
        res.onSuccess { meta ->
            val sanitized = sanitizeMetadataFormats(meta, resolved.sourceUrl)
            if (sanitized != null) {
                recordSuccess(resolved.platform)
                return Result.success(sanitized)
            }
            val msg = "لم يتم العثور على رابط وسائط مباشر صالح."
            recordFailure(resolved.platform, msg)
            return Result.failure(IllegalStateException(msg))
        }.onFailure { err ->
            recordFailure(resolved.platform, err.localizedMessage ?: "Fallback failed")
        }
        return res
    }
}
