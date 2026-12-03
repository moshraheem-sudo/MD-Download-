package com.example.util

import android.content.Context
import android.content.SharedPreferences
import android.webkit.CookieManager
import android.webkit.WebStorage
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

enum class BrowserAuthState(val label: String) {
    GUEST("زائر"), AUTHENTICATED("تم التحقق من تسجيل الدخول"),
    SESSION_EXPIRED("انتهت الجلسة"), AUTHENTICATION_REQUIRED("يلزم تسجيل الدخول"),
    UNKNOWN("جلسة موجودة؛ تسجيل الدخول غير مؤكد")
}

data class PlatformLoginState(
    val id: String, val name: String, val domain: String, val loginUrl: String,
    val isLoggedIn: Boolean, val accountHint: String = "", val savedCookiesCount: Int = 0,
    val status: BrowserAuthState = BrowserAuthState.GUEST
)

/** WebKit owns cookie persistence, domain/path/security attributes and expiry.
 * Never reconstruct its cookies from a lossy name/value preference map.
 */
object BrowserSessionManager {
    @Volatile private var prefs: SharedPreferences? = null
    @Volatile var isSaveLoginEnabled = true
        private set
    private val states = ConcurrentHashMap<String, BrowserAuthState>()
    private val responseCookies = ConcurrentHashMap<String, Cookie>()
    private val visitedOrigins = ConcurrentHashMap.newKeySet<String>()

    @Synchronized fun init(context: Context) {
        if (prefs != null) return
        val sp = context.applicationContext.getSharedPreferences("md_browser_login_sessions", Context.MODE_PRIVATE)
        prefs = sp
        isSaveLoginEnabled = sp.getBoolean("save_login_enabled", true)
        // Drop legacy fabricated sessions and lossy encrypted cookie snapshots.
        sp.edit().remove("domain_cookies_json").remove("logged_in_accounts_json").apply()
        CookieManager.getInstance().setAcceptCookie(true)
        if (!isSaveLoginEnabled) CookieManager.getInstance().removeAllCookies(null)
    }

    fun setSaveLoginEnabled(context: Context, enabled: Boolean) {
        init(context)
        isSaveLoginEnabled = enabled
        prefs?.edit()?.putBoolean("save_login_enabled", enabled)?.apply()
        if (!enabled) clearAllSessions(context) else CookieManager.getInstance().flush()
    }

    fun saveLastBrowserUrl(context: Context, url: String) {
        init(context)
        if (SecurityGuard.isSafeNetworkUrl(url)) prefs?.edit()?.putString("last_browser_url", url)?.apply()
    }
    fun getLastBrowserUrl(context: Context): String { init(context); return prefs?.getString("last_browser_url", "").orEmpty() }

    private fun host(url: String): String = runCatching { URI(if (url.contains("://")) url else "https://$url").host.orEmpty().lowercase() }.getOrDefault("")
    private fun belongs(h: String, d: String) = h == d || h.endsWith(".$d")
    private fun domain(url: String): String {
        val h = host(url)
        return listOf("tiktok.com", "instagram.com", "facebook.com", "youtube.com", "x.com", "ok.ru", "pinterest.com", "dailymotion.com", "vimeo.com", "threads.net").firstOrNull { belongs(h, it) } ?: h.removePrefix("www.")
    }

    fun saveCookiesForUrl(url: String, setCookieHeaders: List<String>) {
        if (!SecurityGuard.isSafeNetworkUrl(url)) return
        val cm = CookieManager.getInstance()
        visitedOrigins.add(url.substringBefore('?', url).substringBefore('#'))
        setCookieHeaders.forEach { cm.setCookie(url, it) }
        if (isSaveLoginEnabled) cm.flush()
    }

    /** Compatibility API: importing a token or clicking Save never authenticates a user. */
    fun savePlatformLoginSession(context: Context, platformOrUrl: String, accountIdentifier: String, customCookieOrToken: String = "") {
        init(context)
        syncFromWebKitCookieManager(context, platformOrUrl)
    }

    fun syncFromWebKitCookieManager(context: Context, url: String): Boolean {
        init(context)
        if (!SecurityGuard.isSafeNetworkUrl(url)) return false
        visitedOrigins.add(url.substringBefore('?').substringBefore('#'))
        val d = domain(url)
        val cookie = getCookieHeaderForUrl(url)
        val previous = states[d]
        states[d] = when {
            com.example.ui.browser.BrowserWebViewEngine.isLoginUrl(url) -> BrowserAuthState.AUTHENTICATION_REQUIRED
            cookie.isNullOrBlank() && previous == BrowserAuthState.AUTHENTICATED -> BrowserAuthState.SESSION_EXPIRED
            cookie.isNullOrBlank() -> BrowserAuthState.GUEST
            previous == BrowserAuthState.AUTHENTICATED -> previous
            previous == BrowserAuthState.SESSION_EXPIRED -> previous
            else -> BrowserAuthState.UNKNOWN
        }
        if (isSaveLoginEnabled) CookieManager.getInstance().flush()
        return states[d] == BrowserAuthState.AUTHENTICATED
    }

    /** Only a platform's successful authenticated response may call this, never cookie presence. */
    fun markAuthenticated(url: String) { states[domain(url)] = BrowserAuthState.AUTHENTICATED }
    fun markDomainSessionExpired(context: Context, urlOrDomain: String) { init(context); states[domain(urlOrDomain)] = BrowserAuthState.SESSION_EXPIRED }
    fun isDomainSessionExpired(urlOrDomain: String) = states[domain(urlOrDomain)] == BrowserAuthState.SESSION_EXPIRED
    fun isDomainLoggedIn(urlOrDomain: String) = states[domain(urlOrDomain)] == BrowserAuthState.AUTHENTICATED
    fun getLoggedInAccountName(urlOrDomain: String): String? = if (isDomainLoggedIn(urlOrDomain)) "جلسة مؤكدة" else null

    fun getCookieHeaderForUrl(url: String): String? =
        if (!SecurityGuard.isSafeNetworkUrl(url)) null else runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()?.takeIf { it.isNotBlank() }

    fun getCookieMapForDomain(urlOrDomain: String): Map<String, String> {
        val url = if (urlOrDomain.contains("://")) urlOrDomain else "https://www.$urlOrDomain/"
        return getCookieHeaderForUrl(url).orEmpty().split(';').mapNotNull {
            val p = it.trim().split('=', limit = 2)
            if (p.size == 2) p[0] to p[1] else null
        }.toMap()
    }

    fun logoutPlatformSession(context: Context, platformOrUrl: String) {
        init(context)
        val d = domain(platformOrUrl)
        val cm = CookieManager.getInstance()
        val urls = visitedOrigins.filter { belongs(host(it), d) } + listOf("https://$d/", "https://www.$d/", "https://m.$d/")
        urls.distinct().forEach { url ->
            val names = getCookieMapForDomain(url).keys
            val path = runCatching { URI(url).path }.getOrDefault("/").orEmpty()
            val paths = mutableSetOf("/", path)
            var parent = path
            while (parent.contains('/') && parent.length > 1) {
                parent = parent.substringBeforeLast('/').ifEmpty { "/" }
                paths.add(parent); paths.add(parent.trimEnd('/') + "/")
            }
            names.forEach { name -> paths.forEach { p ->
                val expiry = "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=$p; Secure"
                cm.setCookie(url, "$name=; Path=$p; Secure")
                cm.setCookie(url, expiry)
                cm.setCookie(url, "$expiry; Domain=$d")
                cm.setCookie(url, "$expiry; Domain=${host(url)}")
            } }
            WebStorage.getInstance().deleteOrigin("https://${host(url)}")
        }
        responseCookies.entries.removeIf { belongs(it.value.domain, d) }
        states[d] = BrowserAuthState.GUEST
        cm.flush()
    }

    fun clearAllSessions(context: Context) {
        init(context)
        states.clear(); responseCookies.clear(); visitedOrigins.clear()
        CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() }
        WebStorage.getInstance().deleteAllData()
    }

    fun getSupportedPlatformStates(): List<PlatformLoginState> = listOf(
        Triple("tiktok", "TikTok", "https://www.tiktok.com/login"),
        Triple("instagram", "Instagram", "https://www.instagram.com/accounts/login/"),
        Triple("facebook", "Facebook", "https://www.facebook.com/login/"),
        Triple("x", "X", "https://x.com/i/flow/login"),
        Triple("youtube", "YouTube / Google", "https://accounts.google.com/ServiceLogin?service=youtube"),
        Triple("ok", "OK.ru", "https://ok.ru/"),
        Triple("pinterest", "Pinterest", "https://www.pinterest.com/login/"),
        Triple("dailymotion", "Dailymotion", "https://www.dailymotion.com/signin"),
        Triple("vimeo", "Vimeo", "https://vimeo.com/log_in"),
        Triple("threads", "Threads", "https://www.threads.net/login")
    ).map { (id, name, url) ->
        val d = if (id == "youtube") "youtube.com" else domain(url)
        val state = states[d] ?: if (getCookieHeaderForUrl("https://www.$d").isNullOrBlank()) BrowserAuthState.GUEST else BrowserAuthState.UNKNOWN
        PlatformLoginState(id, name, d, url, state == BrowserAuthState.AUTHENTICATED, status = state)
    }

    val persistentCookieJar: CookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            cookies.forEach { responseCookies["${it.domain}|${it.path}|${it.name}"] = it }
            saveCookiesForUrl(url.toString(), cookies.map { it.toString() })
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            responseCookies.entries.removeIf { it.value.expiresAt <= System.currentTimeMillis() }
            // WebKit selects cookies for this exact URL, preserving path, domain and Secure rules.
            val selected = getCookieMapForDomain(url.toString())
            return selected.mapNotNull { (name, value) -> runCatching {
                Cookie.Builder().name(name).value(value).hostOnlyDomain(url.host).path(url.encodedPath).apply {
                    if (url.isHttps) secure()
                }.build()
            }.getOrNull() }
        }
    }
}
