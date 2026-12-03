package com.example.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.webkit.*
import android.widget.Toast
import com.example.data.model.MediaType
import com.example.engine.extractor.multi.BrowserMediaCandidate
import com.example.engine.extractor.multi.BrowserMediaSnifferStore
import com.example.engine.extractor.multi.MediaSessionManager
import com.example.engine.extractor.tiktok.TikTokSmartUrlResolver
import com.example.util.BrowserSessionManager
import com.example.util.SecurityGuard
import org.json.JSONObject
import java.util.UUID

object BrowserWebViewEngine {
    private data class Binding(val read: (JSONObject) -> Unit, var pending: Boolean = false)
    private val bindings = java.util.WeakHashMap<WebView, Binding>()
    private val mediaExtRegex = Regex("""\.(mp4|webm|m3u8|mpd|mp3|m4a|aac|ogg|jpg|jpeg|png|webp)(?:\?|$)""", RegexOption.IGNORE_CASE)
    private val staticMediaCdnHints = listOf("tiktokcdn", "byteoversea", "ibytedtos", "muscdn", "fbcdn.net", "cdninstagram.com", "twimg.com", "mycdn.me", "okcdn.ru", "dmcdn.net", "vimeocdn.com", ".googlevideo.com/")
    fun isLoginUrl(url: String) = listOf("/login", "/accounts/login", "/i/flow/login", "servicelogin", "signin").any { url.contains(it, true) }

    @SuppressLint("SetJavaScriptEnabled")
    fun configureWebView(webView: WebView, context: Context, getCurrentPageUrl: () -> String,
        getCurrentPageTitle: () -> String, onPageStarted: (String) -> Unit,
        onPageFinished: (String, String, Boolean) -> Unit, onProgressChanged: (Int) -> Unit,
        onCandidateCaptured: (BrowserMediaCandidate) -> Unit, onDrmDetected: (String) -> Unit,
        onMetadata: (String, String?) -> Unit = { _, _ -> }) {
        CookieManager.getInstance().apply { setAcceptCookie(true); setAcceptThirdPartyCookies(webView, false) }
        with(webView.settings) {
            javaScriptEnabled = true; domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false; useWideViewPort = true; loadWithOverviewMode = true
            builtInZoomControls = true; displayZoomControls = false
            allowFileAccess = false; allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = MediaSessionManager.MOBILE_UA
        }
        // No addJavascriptInterface: untrusted frames receive no native app methods.
        bindings[webView] = Binding(read = { data ->
            val page = data.optString("page"); val token = data.optLong("token", -1)
            if (BrowserMediaSnifferStore.isCurrent(page, token)) {
                onMetadata(data.optString("title"), data.optString("poster").takeIf { SecurityGuard.isSafeNetworkUrl(it) })
                if (data.optBoolean("drm")) {
                    BrowserMediaSnifferStore.markDrmDetected(page); onDrmDetected("DRM_PROTECTED")
                } else {
                    val list = data.optJSONArray("items")
                    for (i in 0 until minOf(list?.length() ?: 0, 48)) {
                        val item = list?.optJSONObject(i) ?: continue
                        val url = item.optString("url")
                        if (!SecurityGuard.isSafeNetworkUrl(url)) continue
                        val type = when(item.optString("kind")) { "audio" -> MediaType.AUDIO; "image" -> MediaType.IMAGE; else -> MediaType.VIDEO }
                        val ext = detectExtension(url, item.optString("mime"), type)
                        onCandidateCaptured(BrowserMediaCandidate(id = url, pageUrl = page, streamUrl = url,
                            title = data.optString("title"), thumbnailUrl = data.optString("poster").takeIf { it.startsWith("https://") },
                            mediaType = type, mimeType = item.optString("mime"), containerFormat = ext,
                            qualityLabel = item.optInt("height").takeIf { it > 0 }?.let { "${it}p" } ?: ext.uppercase(),
                            width = item.optInt("width"), height = item.optInt("height"),
                            hasAudio = type != MediaType.IMAGE, hasVideo = type == MediaType.VIDEO,
                            navigationId = token, contentId = item.optString("group")))
                    }
                }
            }
        })
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) { onProgressChanged(newProgress) }
            override fun onConsoleMessage(message: ConsoleMessage?): Boolean {
                if (message?.message() == "IRQ_MEDIA_CHANGED") { scheduleSnapshot(webView); return true }
                return false
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank()) { BrowserMediaSnifferStore.beginPage(url, force = true); onPageStarted(url) }
            }
            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                if (url.isNullOrBlank()) return
                if (!BrowserMediaSnifferStore.isCurrent(url, BrowserMediaSnifferStore.navigationId)) {
                    BrowserMediaSnifferStore.beginPage(url); onPageStarted(url)
                    onPageFinished(url, view?.title.orEmpty(), false)
                    view?.let { injectMediaDetector(it) }
                }
            }
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val page = request?.requestHeaders?.entries?.firstOrNull { it.key.equals("Referer", true) }?.value.orEmpty()
                val token = BrowserMediaSnifferStore.navigationId
                if (page.isNotBlank() && BrowserMediaSnifferStore.isCurrent(page, token)) {
                    val c = classifyNetworkRequest(request?.url.toString(), "", page, "Browser Media")
                    if (c != null && c.mediaType != MediaType.IMAGE) webView.post {
                        if (BrowserMediaSnifferStore.isCurrent(page, token)) onCandidateCaptured(c.copy(navigationId = token,
                            contentId = BrowserNavigationObserver.describe(page).key, id = "network:" + c.id))
                    }
                }
                return null
            }
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?) = handleNavigation(view, request?.url?.toString().orEmpty(), context)
            @Deprecated("Legacy WebView callback")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?) = handleNavigation(view, url.orEmpty(), context)
            override fun onPageFinished(view: WebView?, url: String?) {
                if (url.isNullOrBlank() || !BrowserMediaSnifferStore.isCurrent(url, BrowserMediaSnifferStore.navigationId)) return
                onPageFinished(url, view?.title.orEmpty(), BrowserSessionManager.syncFromWebKitCookieManager(context, url))
                view?.let { injectMediaDetector(it) }
            }
        }
    }
    internal fun safeFallback(rawUrl: String): String? {
        if (!rawUrl.startsWith("intent:", true)) return null
        val fallback = runCatching { Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url") }.getOrNull() ?: return null
        val safe = SecurityGuard.sanitizeExternalUrl(fallback) ?: return null
        val uri = runCatching { java.net.URI(safe) }.getOrNull() ?: return null
        return safe.takeIf { uri.scheme.equals("https", true) && uri.userInfo == null && !uri.host.isNullOrBlank() }
    }
    private fun handleNavigation(view: WebView?, url: String, context: Context): Boolean {
        if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
            if (SecurityGuard.isSafeNetworkUrl(url)) return false
        } else { safeFallback(url)?.let { view?.loadUrl(it); return true } }
        Toast.makeText(context, "هذا الرابط يحتاج تطبيقاً خارجياً؛ تم الاحتفاظ بالصفحة الحالية", Toast.LENGTH_SHORT).show()
        return true
    }
    fun release(webView: WebView) {
        bindings.remove(webView)
        webView.evaluateJavascript("window.__irqStop && window.__irqStop()", null)
    }
    private fun scheduleSnapshot(webView: WebView) {
        val binding = bindings[webView] ?: return
        if (binding.pending) return
        binding.pending = true
        webView.postDelayed({
            if (bindings[webView] !== binding) return@postDelayed
            binding.pending = false
            webView.evaluateJavascript("JSON.stringify(window.__irqCollect ? window.__irqCollect() : {})") { raw ->
                if (bindings[webView] !== binding || raw.length > 128_000) return@evaluateJavascript
                runCatching {
                    val decoded = org.json.JSONTokener(raw).nextValue() as? String ?: return@runCatching
                    binding.read(JSONObject(decoded))
                }
            }
        }, 250)
    }
    fun injectMediaDetector(webView: WebView) {
        val token = BrowserMediaSnifferStore.navigationId
        val js = """
          (function() {
            if (window.__irqStop) window.__irqStop();
            var page = location.href, token = $token, ids = new WeakMap(), next = 0;
            var signal = function() { console.debug('IRQ_MEDIA_CHANGED'); };
            window.__irqCollect = function() {
              var items = [], drm = false;
              document.querySelectorAll('video,audio').forEach(function(v) {
                var r = v.getBoundingClientRect();
                if (!r.width || r.bottom < 0 || r.top > innerHeight) return;
                if (v.mediaKeys) { drm = true; return; }
                if (!ids.has(v)) ids.set(v, 'element-' + (++next));
                function add(src, mime) {
                  if (/^https?:/i.test(src) && items.length < 48) items.push({url:src, mime:mime || '',
                    kind:v.tagName.toLowerCase(), group:ids.get(v), width:v.videoWidth || 0, height:v.videoHeight || 0});
                }
                add(v.currentSrc || v.src, v.type);
                v.querySelectorAll('source').forEach(function(s) { add(s.src, s.type); });
              });
              document.querySelectorAll('a[download] img').forEach(function(img) {
                if (items.length < 48 && img.complete && img.naturalWidth) items.push({url:img.parentElement.href,
                  kind:'image', group:img.parentElement.href, width:img.naturalWidth, height:img.naturalHeight});
              });
              var poster = document.querySelector('meta[property="og:image"]');
              return {page:page, token:token, title:document.title, poster:poster ? poster.content : '', items:items, drm:drm};
            };
            var observer = new MutationObserver(function(changes) {
              if (changes.some(function(c) { return /^(VIDEO|AUDIO|SOURCE|TITLE)$/.test(c.target.tagName) ||
                Array.prototype.some.call(c.addedNodes, function(n) { return n.nodeType === 1 &&
                  (/^(VIDEO|AUDIO|SOURCE)$/.test(n.tagName) || n.querySelector('video,audio')); }); })) signal();
            });
            observer.observe(document.documentElement, {subtree:true, childList:true, attributes:true, attributeFilter:['src']});
            ['loadedmetadata','play','encrypted'].forEach(function(e) { document.addEventListener(e, signal, true); });
            window.__irqStop = function() {
              observer.disconnect();
              ['loadedmetadata','play','encrypted'].forEach(function(e) { document.removeEventListener(e, signal, true); });
              delete window.__irqCollect;
            };
          })();
        """.trimIndent()
        webView.evaluateJavascript(js) { scheduleSnapshot(webView) }
    }
    internal fun classifyNetworkRequest(
        reqUrl: String,
        acceptHeader: String,
        pageUrl: String,
        pageTitle: String
    ): BrowserMediaCandidate? {
        val lower = reqUrl.lowercase()
        val adHints = listOf("doubleclick.net", "googlesyndication", "google-analytics", "adservice", "/ads/", "/ad/", "/rsrc.php/", "static.cdninstagram.com/rsrc")
        if (adHints.any { lower.contains(it) }) return null
        val extMatch = mediaExtRegex.find(lower)?.groupValues?.getOrNull(1)?.lowercase()
        val looksLikeCdnVideo = staticMediaCdnHints.any { lower.contains(it) } &&
            (lower.contains("video") || lower.contains("mime_type=video") || acceptHeader.contains("video", true))

        if (extMatch == null && !looksLikeCdnVideo) return null
        if (lower.contains(".js") || lower.contains(".css") || lower.contains(".svg") || lower.contains(".woff")) {
            return null
        }

        val ext = extMatch ?: if (lower.contains("mime=audio")) "m4a" else "mp4"
        val mediaType = when (ext) {
            "mp3", "m4a", "aac", "ogg" -> MediaType.AUDIO
            "jpg", "jpeg", "png", "webp" -> MediaType.IMAGE
            else -> MediaType.VIDEO
        }
        val isManifest = ext == "m3u8" || ext == "mpd"
        val isCover = mediaType == MediaType.IMAGE &&
            (lower.contains("thumb") || lower.contains("cover") || lower.contains("avatar") || lower.contains("100x100"))

        return BrowserMediaCandidate(
            id = UUID.randomUUID().toString(),
            pageUrl = pageUrl,
            streamUrl = reqUrl,
            title = pageTitle.ifBlank { "Browser Media" },
            mediaType = mediaType,
            mimeType = defaultMimeFor(mediaType, ext),
            containerFormat = ext,
            qualityLabel = when {
                isManifest -> "Stream (${ext.uppercase()})"
                mediaType == MediaType.AUDIO -> "Audio (${ext.uppercase()})"
                mediaType == MediaType.IMAGE -> "Photo (${ext.uppercase()})"
                else -> "Video (${ext.uppercase()})"
            },
            hasAudio = mediaType != MediaType.IMAGE,
            hasVideo = mediaType == MediaType.VIDEO,
            isCoverOrThumbnail = isCover,
            isManifest = isManifest,
            mediaIdHint = TikTokSmartUrlResolver.extractMediaId(pageUrl)
        )
    }

    private fun detectExtension(url: String, mimeType: String, mediaType: MediaType): String {
        val extFromUrl = mediaExtRegex.find(url.lowercase())?.groupValues?.getOrNull(1)
        if (!extFromUrl.isNullOrBlank()) return extFromUrl
        val m = mimeType.lowercase()
        return when {
            m.contains("mpegurl") -> "m3u8"
            m.contains("dash") -> "mpd"
            m.contains("webm") -> "webm"
            m.contains("mp4") -> "mp4"
            m.contains("mpeg") || m.contains("mp3") -> "mp3"
            m.contains("aac") -> "aac"
            m.contains("png") -> "png"
            m.contains("webp") -> "webp"
            mediaType == MediaType.AUDIO -> "m4a"
            mediaType == MediaType.IMAGE -> "jpg"
            else -> "mp4"
        }
    }

    private fun defaultMimeFor(type: MediaType, ext: String): String = when (type) {
        MediaType.AUDIO -> if (ext == "mp3") "audio/mpeg" else "audio/mp4"
        MediaType.IMAGE -> "image/$ext"
        MediaType.VIDEO -> when (ext) {
            "m3u8" -> "application/x-mpegURL"
            "mpd" -> "application/dash+xml"
            "webm" -> "video/webm"
            else -> "video/mp4"
        }
    }
}

