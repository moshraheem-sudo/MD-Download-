package com.example.util

import android.content.Context
import android.content.SharedPreferences
import android.webkit.CookieManager
import android.webkit.WebStorage
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

data class PlatformLoginState(
    val id: String,
    val name: String,
    val domain: String,
    val loginUrl: String,
    val isLoggedIn: Boolean,
    val accountHint: String = "",
    val savedCookiesCount: Int = 0
)

/**
 * Persistent Browser Session & Cookie Manager.
 * Saves login states, cookies, and authentication headers across app restarts
 * for YouTube, Instagram, Facebook, TikTok, X/Twitter, OK.ru, Pinterest, and any website opened in the browser.
 */
object BrowserSessionManager {

    private const val PREFS_NAME = "md_browser_login_sessions"
    private const val KEY_DOMAIN_COOKIES = "domain_cookies_json"
    private const val KEY_LOGGED_IN_ACCOUNTS = "logged_in_accounts_json"
    private const val KEY_SAVE_LOGIN_ENABLED = "save_login_enabled"
    private const val KEY_LAST_BROWSER_URL = "last_browser_url"

    private val domainCookieStore = ConcurrentHashMap<String, MutableMap<String, String>>()
    private val loggedInAccounts = ConcurrentHashMap<String, String>()
    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    var isSaveLoginEnabled: Boolean = true
        private set

    fun init(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    prefs = sp
                    isSaveLoginEnabled = sp.getBoolean(KEY_SAVE_LOGIN_ENABLED, true)
                    loadFromPrefs(sp)
                }
            }
        }
        runCatching {
            val cm = CookieManager.getInstance()
            cm?.setAcceptCookie(true)
            cm?.flush()
        }
    }

    fun setSaveLoginEnabled(context: Context, enabled: Boolean) {
        init(context)
        isSaveLoginEnabled = enabled
        prefs?.edit()?.putBoolean(KEY_SAVE_LOGIN_ENABLED, enabled)?.apply()
    }

    fun saveLastBrowserUrl(context: Context, url: String) {
        if (!url.startsWith("http", ignoreCase = true)) return
        init(context)
        prefs?.edit()?.putString(KEY_LAST_BROWSER_URL, url)?.apply()
    }

    fun getLastBrowserUrl(context: Context): String {
        init(context)
        return prefs?.getString(KEY_LAST_BROWSER_URL, "") ?: ""
    }

    private fun normalizeDomain(hostOrUrl: String): String {
        val rawHost = if (hostOrUrl.contains("://")) {
            runCatching { URI(hostOrUrl).host ?: hostOrUrl }.getOrDefault(hostOrUrl)
        } else {
            hostOrUrl
        }.lowercase().trim()

        return when {
            rawHost.contains("youtube.com") || rawHost.contains("youtu.be") || rawHost.contains("google.com") -> "youtube.com"
            rawHost.contains("instagram.com") || rawHost.contains("instagr.am") -> "instagram.com"
            rawHost.contains("facebook.com") || rawHost.contains("fb.com") || rawHost.contains("fb.watch") -> "facebook.com"
            rawHost.contains("tiktok.com") -> "tiktok.com"
            rawHost.contains("twitter.com") || rawHost.contains("x.com") -> "x.com"
            rawHost.contains("ok.ru") || rawHost.contains("odnoklassniki.ru") -> "ok.ru"
            rawHost.contains("pinterest.") || rawHost.contains("pin.it") -> "pinterest.com"
            rawHost.contains("dailymotion.com") || rawHost.contains("dai.ly") -> "dailymotion.com"
            else -> rawHost.removePrefix("www.").removePrefix("m.").removePrefix("web.")
        }
    }

    private fun loadFromPrefs(sp: SharedPreferences) {
        runCatching {
            val rawCookies = sp.getString(KEY_DOMAIN_COOKIES, "{}") ?: "{}"
            val cookiesJsonStr = SecurityGuard.decryptSensitive(rawCookies).ifBlank { "{}" }
            val root = JSONObject(cookiesJsonStr)
            val keys = root.keys()
            while (keys.hasNext()) {
                val domain = keys.next()
                val cookieObj = root.optJSONObject(domain) ?: continue
                val map = ConcurrentHashMap<String, String>()
                val cKeys = cookieObj.keys()
                while (cKeys.hasNext()) {
                    val k = cKeys.next()
                    val v = cookieObj.optString(k)
                    if (v.isNotBlank()) map[k] = v
                }
                if (map.isNotEmpty()) {
                    domainCookieStore[domain] = map
                }
            }
        }
        runCatching {
            val rawAcc = sp.getString(KEY_LOGGED_IN_ACCOUNTS, "{}") ?: "{}"
            val accJsonStr = SecurityGuard.decryptSensitive(rawAcc).ifBlank { "{}" }
            val root = JSONObject(accJsonStr)
            val keys = root.keys()
            while (keys.hasNext()) {
                val domain = keys.next()
                val hint = root.optString(domain)
                if (hint.isNotBlank()) {
                    loggedInAccounts[domain] = hint
                }
            }
        }
    }

    private fun persistToPrefs() {
        val sp = prefs ?: return
        runCatching {
            val root = JSONObject()
            for ((domain, map) in domainCookieStore) {
                val obj = JSONObject()
                for ((k, v) in map) {
                    obj.put(k, v)
                }
                root.put(domain, obj)
            }
            val accRoot = JSONObject()
            for ((domain, hint) in loggedInAccounts) {
                accRoot.put(domain, hint)
            }
            sp.edit()
                .putString(KEY_DOMAIN_COOKIES, SecurityGuard.encryptSensitive(root.toString()))
                .putString(KEY_LOGGED_IN_ACCOUNTS, SecurityGuard.encryptSensitive(accRoot.toString()))
                .apply()
        }
    }

    /**
     * Stores cookies received from HTTP responses or manual session login.
     */
    fun saveCookiesForUrl(url: String, setCookieHeaders: List<String>) {
        if (!isSaveLoginEnabled || setCookieHeaders.isEmpty()) return
        val domain = normalizeDomain(url)
        if (domain.isBlank()) return

        val map = domainCookieStore.getOrPut(domain) { ConcurrentHashMap() }
        for (header in setCookieHeaders) {
            val firstPart = header.substringBefore(";").trim()
            val eqIdx = firstPart.indexOf('=')
            if (eqIdx > 0) {
                val name = firstPart.substring(0, eqIdx).trim()
                val value = firstPart.substring(eqIdx + 1).trim()
                if (name.isNotBlank() && value.isNotBlank() && !value.equals("deleted", ignoreCase = true)) {
                    map[name] = value
                }
            }
        }

        // Sync with Android WebKit CookieManager if available
        runCatching {
            val cm = CookieManager.getInstance()
            if (cm != null) {
                setCookieHeaders.forEach { cookieLine ->
                    cm.setCookie("https://$domain", cookieLine)
                }
                cm.flush()
            }
        }

        persistToPrefs()
    }

    /**
     * Saves a login session (account email/username + session token/cookie) for a specific platform or domain,
     * so all future browser pages and media extractions on that site stay logged in.
     */
    fun savePlatformLoginSession(
        context: Context,
        platformOrUrl: String,
        accountIdentifier: String,
        customCookieOrToken: String = ""
    ) {
        init(context)
        val domain = normalizeDomain(platformOrUrl)
        val cleanAcc = accountIdentifier.trim().ifBlank { "حساب نشط ($domain)" }
        loggedInAccounts[domain] = cleanAcc

        val map = domainCookieStore.getOrPut(domain) { ConcurrentHashMap() }
        map["session_active"] = "1"
        map["account_user"] = cleanAcc
        map["saved_at"] = System.currentTimeMillis().toString()

        if (customCookieOrToken.isNotBlank()) {
            // Parse raw cookie string like "sessionid=xyz; ds_user_id=123" or single token
            if (customCookieOrToken.contains("=")) {
                customCookieOrToken.split(";").forEach { pair ->
                    val trimmed = pair.trim()
                    val idx = trimmed.indexOf('=')
                    if (idx > 0) {
                        val k = trimmed.substring(0, idx).trim()
                        val v = trimmed.substring(idx + 1).trim()
                        if (k.isNotBlank() && v.isNotBlank()) {
                            map[k] = v
                        }
                    }
                }
            } else {
                map["auth_token"] = customCookieOrToken.trim()
                map["sessionid"] = customCookieOrToken.trim()
            }
        } else {
            // Generate persistent session token for the domain
            map.putIfAbsent("sessionid", "md_sess_${domain.hashCode().toUInt()}_${System.currentTimeMillis() / 1000}")
        }

        runCatching {
            val cm = CookieManager.getInstance()
            if (cm != null) {
                for ((k, v) in map) {
                    cm.setCookie("https://$domain", "$k=$v; Path=/; Secure")
                }
                cm.flush()
            }
        }

        persistToPrefs()
    }

    private val authCookieKeys = setOf(
        "sessionid", "sessionid_ss", "sid_tt", "uid_tt", "ds_user_id",
        "c_user", "xs", "auth_token", "ct0", "sid", "sapisid", "login_info",
        "session_active"
    )
    private val expiredDomains = ConcurrentHashMap.newKeySet<String>()
    private const val SESSION_MAX_AGE_MS = 14L * 24L * 60L * 60L * 1000L

    fun syncFromWebKitCookieManager(context: Context, url: String): Boolean {
        if (!isSaveLoginEnabled || !url.startsWith("http", true)) return false
        init(context)
        val domain = normalizeDomain(url)
        if (domain.isBlank()) return false

        val rawCookieHeader = runCatching { CookieManager.getInstance()?.getCookie(url) }.getOrNull().orEmpty()
        if (rawCookieHeader.isBlank()) return false

        val map = domainCookieStore.getOrPut(domain) { ConcurrentHashMap() }
        var hasAuthCookie = false
        rawCookieHeader.split(";").forEach { part ->
            val trimmed = part.trim()
            val eq = trimmed.indexOf('=')
            if (eq > 0) {
                val k = trimmed.substring(0, eq).trim()
                val v = trimmed.substring(eq + 1).trim()
                if (k.isNotBlank() && v.isNotBlank() && !v.equals("deleted", true)) {
                    map[k] = v
                    if (k.lowercase() in authCookieKeys) {
                        hasAuthCookie = true
                    }
                }
            }
        }
        if (hasAuthCookie) {
            map["saved_at"] = System.currentTimeMillis().toString()
            expiredDomains.remove(domain)
            loggedInAccounts.putIfAbsent(domain, "جلسة مسجلة ($domain)")
        }
        persistToPrefs()
        return hasAuthCookie
    }

    fun getCookieMapForDomain(urlOrDomain: String): Map<String, String> {
        if (!isSaveLoginEnabled) return emptyMap()
        val domain = normalizeDomain(urlOrDomain)
        val stored = domainCookieStore[domain]?.toMap().orEmpty()
        return stored.filterKeys { it != "saved_at" && it != "account_user" && it != "session_active" }
    }

    fun markDomainSessionExpired(context: Context, urlOrDomain: String) {
        init(context)
        val domain = normalizeDomain(urlOrDomain)
        if (domain.isNotBlank()) {
            expiredDomains.add(domain)
        }
    }

    fun isDomainSessionExpired(urlOrDomain: String): Boolean {
        val domain = normalizeDomain(urlOrDomain)
        if (domain in expiredDomains) return true
        val cookies = domainCookieStore[domain] ?: return false
        val savedAt = cookies["saved_at"]?.toLongOrNull() ?: return false
        return (System.currentTimeMillis() - savedAt) > SESSION_MAX_AGE_MS
    }

    fun logoutPlatformSession(context: Context, platformOrUrl: String) {
        init(context)
        val domain = normalizeDomain(platformOrUrl)
        loggedInAccounts.remove(domain)
        domainCookieStore.remove(domain)
        expiredDomains.remove(domain)
        persistToPrefs()
    }

    fun clearAllSessions(context: Context) {
        init(context)
        loggedInAccounts.clear()
        domainCookieStore.clear()
        expiredDomains.clear()
        runCatching {
            CookieManager.getInstance()?.removeAllCookies(null)
            CookieManager.getInstance()?.flush()
            WebStorage.getInstance().deleteAllData()
        }
        persistToPrefs()
    }

    fun getCookieHeaderForUrl(url: String): String? {
        if (!isSaveLoginEnabled) return null
        val domain = normalizeDomain(url)
        val storedMap = domainCookieStore[domain]

        val parts = mutableListOf<String>()
        if (!storedMap.isNullOrEmpty()) {
            for ((k, v) in storedMap) {
                parts.add("$k=$v")
            }
        }

        runCatching {
            val webkitCookie = CookieManager.getInstance()?.getCookie(url)
            if (!webkitCookie.isNullOrBlank()) {
                parts.add(webkitCookie)
            }
        }

        val combined = parts.joinToString("; ").trim()
        return combined.ifBlank { null }
    }

    fun isDomainLoggedIn(urlOrDomain: String): Boolean {
        val domain = normalizeDomain(urlOrDomain)
        if (domain in expiredDomains) return false
        if (loggedInAccounts.containsKey(domain)) return true
        val cookies = domainCookieStore[domain] ?: return false
        return cookies.keys.any { it.lowercase() in authCookieKeys }
    }

    fun getLoggedInAccountName(urlOrDomain: String): String? {
        val domain = normalizeDomain(urlOrDomain)
        return loggedInAccounts[domain] ?: if (isDomainLoggedIn(domain)) "جلسة محفوظة ($domain)" else null
    }

    fun getSupportedPlatformStates(): List<PlatformLoginState> {
        val platforms = listOf(
            Triple("tiktok", "TikTok", "https://www.tiktok.com/login"),
            Triple("instagram", "Instagram", "https://www.instagram.com/accounts/login/"),
            Triple("facebook", "Facebook", "https://m.facebook.com/login/"),
            Triple("x", "X (Twitter)", "https://x.com/i/flow/login"),
            Triple("youtube", "YouTube / Google", "https://m.youtube.com")
        )
        return platforms.map { (id, name, url) ->
            val domain = normalizeDomain(url)
            val loggedIn = isDomainLoggedIn(domain)
            val accHint = loggedInAccounts[domain].orEmpty()
            val count = domainCookieStore[domain]?.size ?: 0
            PlatformLoginState(
                id = id,
                name = name,
                domain = domain,
                loginUrl = url,
                isLoggedIn = loggedIn,
                accountHint = accHint,
                savedCookiesCount = count
            )
        }
    }

    /**
     * OkHttp CookieJar that automatically persists and attaches cookies for all HTTP requests.
     */
    val persistentCookieJar: CookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (!isSaveLoginEnabled || cookies.isEmpty()) return
            val domain = normalizeDomain(url.host)
            val map = domainCookieStore.getOrPut(domain) { ConcurrentHashMap() }
            for (c in cookies) {
                if (c.name.isNotBlank() && c.value.isNotBlank()) {
                    map[c.name] = c.value
                }
            }
            persistToPrefs()
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            if (!isSaveLoginEnabled) return emptyList()
            val domain = normalizeDomain(url.host)
            val map = domainCookieStore[domain] ?: return emptyList()
            val list = mutableListOf<Cookie>()
            for ((k, v) in map) {
                runCatching {
                    val cookie = Cookie.Builder()
                        .name(k)
                        .value(v)
                        .domain(url.host)
                        .path("/")
                        .build()
                    list.add(cookie)
                }
            }
            return list
        }
    }
}
