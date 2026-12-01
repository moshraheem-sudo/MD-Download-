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

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var inMemoryFacebookEngineEnabled: Boolean = true

    fun init(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    prefs = sp
                    inMemoryFacebookEngineEnabled = sp.getBoolean(KEY_FACEBOOK_ENGINE_ENABLED, true)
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
}
