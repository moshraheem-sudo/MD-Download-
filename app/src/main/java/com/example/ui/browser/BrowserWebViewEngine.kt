package com.example.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.model.MediaType
import com.example.engine.extractor.multi.BrowserMediaCandidate
import com.example.engine.extractor.multi.BrowserMediaSnifferStore
import com.example.engine.extractor.multi.MediaSessionManager
import com.example.engine.extractor.tiktok.TikTokSmartUrlResolver
import com.example.util.BrowserSessionManager
import java.util.UUID

object BrowserWebViewEngine {

    private const val BRIDGE_NAME = "IrqMediaBridge"

    private val mediaExtRegex = Regex(
        """\.(mp4|webm|m3u8|mpd|mp3|m4a|aac|ogg|jpg|jpeg|png|webp)(?:\?|$)""",
        RegexOption.IGNORE_CASE
    )

    private val staticMediaCdnHints = listOf(
        "tiktokcdn", "byteoversea", "ibytedtos", "muscdn",
        "fbcdn.net", "cdninstagram.com", "twimg.com",
        "mycdn.me", "okcdn.ru", "dmcdn.net", "vimeocdn.com"
    )

    private val loginPageHints = listOf(
        "/login", "/accounts/login", "/i/flow/login", "servicelogin", "signin"
    )

    fun isLoginUrl(url: String): Boolean {
        val lower = url.lowercase()
        return loginPageHints.any { lower.contains(it) }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun configureWebView(
        webView: WebView,
        context: Context,
        getCurrentPageUrl: () -> String,
        getCurrentPageTitle: () -> String,
        onPageStarted: (String) -> Unit,
        onPageFinished: (String, String, Boolean) -> Unit,
        onProgressChanged: (Int) -> Unit,
        onCandidateCaptured: (BrowserMediaCandidate) -> Unit,
        onDrmDetected: (String) -> Unit
    ) {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(webView, true)

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = MediaSessionManager.MOBILE_UA
        }

        webView.addJavascriptInterface(
            object {
                @JavascriptInterface
                fun onDomMedia(
                    streamUrl: String,
                    kind: String,
                    mimeType: String,
                    width: Int,
                    height: Int,
                    title: String,
                    posterUrl: String
                ) {
                    val pageUrl = getCurrentPageUrl()
                    val clean = streamUrl.trim()
                    if (!clean.startsWith("http", true)) return
                    val mediaType = when (kind.lowercase()) {
                        "audio" -> MediaType.AUDIO
                        "image" -> MediaType.IMAGE
                        else -> MediaType.VIDEO
                    }
                    val ext = detectExtension(clean, mimeType, mediaType)
                    val isCover = mediaType == MediaType.IMAGE && width in 1..250 && height in 1..250
                    val quality = when (mediaType) {
                        MediaType.AUDIO -> "Audio (${ext.uppercase()})"
                        MediaType.IMAGE -> if (width > 0 && height > 0) "${width}x${height} ${ext.uppercase()}" else "Photo (${ext.uppercase()})"
                        MediaType.VIDEO -> if (height > 0) "${height}p ${ext.uppercase()}" else ext.uppercase()
                    }
                    val candidate = BrowserMediaCandidate(
                        id = UUID.randomUUID().toString(),
                        pageUrl = pageUrl,
                        streamUrl = clean,
                        title = title.ifBlank { getCurrentPageTitle() }.ifBlank { "Browser Media" },
                        thumbnailUrl = posterUrl.takeIf { it.startsWith("http", true) },
                        mediaType = mediaType,
                        mimeType = mimeType.ifBlank { defaultMimeFor(mediaType, ext) },
                        containerFormat = ext,
                        qualityLabel = quality,
                        width = width,
                        height = height,
                        hasAudio = mediaType != MediaType.IMAGE,
                        hasVideo = mediaType == MediaType.VIDEO,
                        isCoverOrThumbnail = isCover,
                        isManifest = ext == "m3u8" || ext == "mpd",
                        mediaIdHint = TikTokSmartUrlResolver.extractMediaId(pageUrl)
                    )
                    if (BrowserMediaSnifferStore.recordCandidate(candidate)) {
                        onCandidateCaptured(candidate)
                    }
                }

                @JavascriptInterface
                fun onDrmFound(reason: String) {
                    val pageUrl = getCurrentPageUrl()
                    BrowserMediaSnifferStore.markDrmDetected(pageUrl)
                    onDrmDetected(reason)
                }
            },
            BRIDGE_NAME
        )

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                onProgressChanged(newProgress)
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank()) {
                    onPageStarted(url)
                }
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val reqUrl = request?.url?.toString().orEmpty()
                if (reqUrl.startsWith("http", true)) {
                    val candidate = classifyNetworkRequest(
                        reqUrl = reqUrl,
                        acceptHeader = request?.requestHeaders?.get("Accept").orEmpty(),
                        pageUrl = getCurrentPageUrl(),
                        pageTitle = getCurrentPageTitle()
                    )
                    if (candidate != null && BrowserMediaSnifferStore.recordCandidate(candidate)) {
                        onCandidateCaptured(candidate)
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url.isNullOrBlank()) return
                val loggedInNow = BrowserSessionManager.syncFromWebKitCookieManager(context, url)
                val title = view?.title.orEmpty()
                onPageFinished(url, title, loggedInNow)
                view?.let { injectMediaDetector(it) }
            }
        }
    }

    fun injectMediaDetector(webView: WebView) {
        val js = """
            (function() {
              try {
                var title = document.title || '';
                var ogImgEl = document.querySelector('meta[property="og:image"]');
                var posterFallback = ogImgEl ? (ogImgEl.content || '') : '';
                if (window.MediaKeys && document.querySelector('video')) {
                  var vids = document.querySelectorAll('video');
                  for (var i = 0; i < vids.length; i++) {
                    if (vids[i].mediaKeys) {
                      $BRIDGE_NAME.onDrmFound('EME MediaKeys active');
                    }
                  }
                }
                document.querySelectorAll('video').forEach(function(v) {
                  var src = v.currentSrc || v.src || '';
                  var p = v.poster || posterFallback;
                  if (src && src.indexOf('http') === 0) {
                    $BRIDGE_NAME.onDomMedia(src, 'video', 'video/mp4', v.videoWidth || 0, v.videoHeight || 0, title, p);
                  }
                  v.querySelectorAll('source').forEach(function(s) {
                    if (s.src && s.src.indexOf('http') === 0) {
                      $BRIDGE_NAME.onDomMedia(s.src, 'video', s.type || 'video/mp4', v.videoWidth || 0, v.videoHeight || 0, title, p);
                    }
                  });
                });
                document.querySelectorAll('audio').forEach(function(a) {
                  var src = a.currentSrc || a.src || '';
                  if (src && src.indexOf('http') === 0) {
                    $BRIDGE_NAME.onDomMedia(src, 'audio', 'audio/mpeg', 0, 0, title, posterFallback);
                  }
                });
                document.querySelectorAll('img').forEach(function(img) {
                  var src = img.currentSrc || img.src || '';
                  var w = img.naturalWidth || img.width || 0;
                  var h = img.naturalHeight || img.height || 0;
                  if (src && src.indexOf('http') === 0 && w >= 420 && h >= 420) {
                    $BRIDGE_NAME.onDomMedia(src, 'image', 'image/jpeg', w, h, title, src);
                  }
                });
                if (window.performance && performance.getEntriesByType) {
                  performance.getEntriesByType('resource').forEach(function(r) {
                    var u = r.name || '';
                    if (u.indexOf('http') === 0 && /\.(mp4|webm|m3u8|mpd|mp3|m4a|aac)(\?|$)/i.test(u)) {
                      var k = /\.(mp3|m4a|aac)(\?|$)/i.test(u) ? 'audio' : 'video';
                      $BRIDGE_NAME.onDomMedia(u, k, '', 0, 0, title, posterFallback);
                    }
                  });
                }
              } catch (e) {}
            })();
        """.trimIndent()
        runCatching { webView.evaluateJavascript(js, null) }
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

        val ext = extMatch ?: "mp4"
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
