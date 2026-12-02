package com.example.util

import android.content.Context
import android.content.SharedPreferences

/**
 * Runtime feature flags for IRQ Download.
 * Allows enabling/disabling the dedicated Facebook Media Extraction Engine
 * without affecting other platforms (YouTube, TikTok, Instagram, X, OK.ru, etc.).
 */
object FeatureFlags {
    private const val PREFS_NAME = "irq_feature_flags"
    private const val KEY_FACEBOOK_ENGINE_ENABLED = "facebook_engine_enabled"
    private const val KEY_OKRU_ENGINE_ENABLED = "okru_engine_enabled"
    private const val KEY_DAILYMOTION_ENGINE_ENABLED = "dailymotion_engine_enabled"
    private const val KEY_UNIVERSAL_REGISTRY_ENABLED = "universal_registry_enabled"
    private const val KEY_TORRENT_ENGINE_ENABLED = "torrent_engine_enabled"

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var inMemoryFacebookEngineEnabled: Boolean = true

    @Volatile
    private var inMemoryOkRuEngineEnabled: Boolean = true

    @Volatile
    private var inMemoryDailymotionEngineEnabled: Boolean = true

    @Volatile
    private var inMemoryUniversalRegistryEnabled: Boolean = true

    @Volatile
    private var inMemoryTorrentEngineEnabled: Boolean = true

    fun init(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    prefs = sp
                    inMemoryFacebookEngineEnabled = sp.getBoolean(KEY_FACEBOOK_ENGINE_ENABLED, true)
                    inMemoryOkRuEngineEnabled = sp.getBoolean(KEY_OKRU_ENGINE_ENABLED, true)
                    inMemoryDailymotionEngineEnabled = sp.getBoolean(KEY_DAILYMOTION_ENGINE_ENABLED, true)
                    inMemoryUniversalRegistryEnabled = sp.getBoolean(KEY_UNIVERSAL_REGISTRY_ENABLED, true)
                    inMemoryTorrentEngineEnabled = sp.getBoolean(KEY_TORRENT_ENGINE_ENABLED, true)
                }
            }
        }
    }

    fun isFacebookEngineEnabled(context: Context? = null): Boolean {
        if (context != null) init(context)
        return prefs?.getBoolean(KEY_FACEBOOK_ENGINE_ENABLED, inMemoryFacebookEngineEnabled)
            ?: inMemoryFacebookEngineEnabled
    }

    fun setFacebookEngineEnabled(context: Context? = null, enabled: Boolean) {
        if (context != null) init(context)
        inMemoryFacebookEngineEnabled = enabled
        prefs?.edit()?.putBoolean(KEY_FACEBOOK_ENGINE_ENABLED, enabled)?.apply()
    }

    fun isOkRuEngineEnabled(context: Context? = null): Boolean {
        if (context != null) init(context)
        return prefs?.getBoolean(KEY_OKRU_ENGINE_ENABLED, inMemoryOkRuEngineEnabled)
            ?: inMemoryOkRuEngineEnabled
    }

    fun setOkRuEngineEnabled(context: Context? = null, enabled: Boolean) {
        if (context != null) init(context)
        inMemoryOkRuEngineEnabled = enabled
        prefs?.edit()?.putBoolean(KEY_OKRU_ENGINE_ENABLED, enabled)?.apply()
    }

    fun isDailymotionEngineEnabled(context: Context? = null): Boolean {
        if (context != null) init(context)
        return prefs?.getBoolean(KEY_DAILYMOTION_ENGINE_ENABLED, inMemoryDailymotionEngineEnabled)
            ?: inMemoryDailymotionEngineEnabled
    }

    fun setDailymotionEngineEnabled(context: Context? = null, enabled: Boolean) {
        if (context != null) init(context)
        inMemoryDailymotionEngineEnabled = enabled
        prefs?.edit()?.putBoolean(KEY_DAILYMOTION_ENGINE_ENABLED, enabled)?.apply()
    }

    fun isUniversalRegistryEnabled(context: Context? = null): Boolean {
        if (context != null) init(context)
        return prefs?.getBoolean(KEY_UNIVERSAL_REGISTRY_ENABLED, inMemoryUniversalRegistryEnabled)
            ?: inMemoryUniversalRegistryEnabled
    }

    fun setUniversalRegistryEnabled(context: Context? = null, enabled: Boolean) {
        if (context != null) init(context)
        inMemoryUniversalRegistryEnabled = enabled
        prefs?.edit()?.putBoolean(KEY_UNIVERSAL_REGISTRY_ENABLED, enabled)?.apply()
    }

    fun isTorrentEngineEnabled(context: Context? = null): Boolean {
        if (context != null) init(context)
        return prefs?.getBoolean(KEY_TORRENT_ENGINE_ENABLED, inMemoryTorrentEngineEnabled)
            ?: inMemoryTorrentEngineEnabled
    }

    fun setTorrentEngineEnabled(context: Context? = null, enabled: Boolean) {
        if (context != null) init(context)
        inMemoryTorrentEngineEnabled = enabled
        prefs?.edit()?.putBoolean(KEY_TORRENT_ENGINE_ENABLED, enabled)?.apply()
    }
}
