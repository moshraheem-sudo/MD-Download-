# IRQ Download — TikTok Deep Fix V3 & Authenticated Browser Engine Report

## 1. Root Cause Analysis (`https://vt.tiktok.com/ZSsVGMAdU/` & Prior TikTok Failures)
1. **Why `ZSsVGMAdU` failed at `TikTokMultiStrategyExtractor.extract:132` -> `MediaExtractor$extract$2.invokeSuspend:131`**:
   - Live HTTP probing showed `https://vt.tiktok.com/ZSsVGMAdU/` redirects (`301`) -> `https://m.tiktok.com/v/7687903441758375188.html?_t=...` -> `301` -> `https://www.tiktok.com/@/video/7687903441758375188?_r=1&_t=...` (`HTTP 200`).
   - `TikTokSmartUrlResolver` previously did not normalize `/v/<id>.html` or empty-username `@/video/<id>` paths into `@tiktok/video/<id>`.
   - `tikwm.com/api/` returned `{"code":-1,"msg":"Url parsing is failed! Please check url."}`.
   - Cookie-free HTTP requests to `www.tiktok.com`, `embed/v2`, and `player/v1` received a `12–16` byte WAF/JS challenge (`x-gw-dst-psm: serverless.tiktok.desktop`), and local `yt-dlp` without browser cookies failed with `Unexpected response from webpage request`.
2. **Why the Built-in Browser Could Not Recover Authenticated or WAF-Gated Posts**:
   - `BrowserScreen.kt` previously used a static `LazyColumn` + OkHttp HTML parser (`fetchAndParseRealWebPage`) instead of a real `android.webkit.WebView`. It could not execute JavaScript WAF challenges, could not render official platform login pages, and could not intercept real network/DOM media streams (`shouldInterceptRequest` + `<video>`/`<audio>`/`<img>`/HLS/DASH).
   - `YtDlpFallbackEngine` previously had no embedded Python/`yt-dlp` Android runtime (`youtubedl-android`), so `isLocalYtDlpBinaryAvailable()` was always `false` on standard Android devices.

## 2. Implemented Changes & Architecture

### A. Real `yt-dlp` Android Runtime (`youtubedl-android:0.18.1`, GPL-3.0)
- `gradle/libs.versions.toml` & `app/build.gradle.kts`: Added `io.github.junkfood02.youtubedl-android:library:0.18.1` (Maven Central, GPL-3.0) and set `jniLibs.useLegacyPackaging = true` so `libpython.so` / `lib*.zip.so` unpack cleanly to `nativeLibraryDir`.
- `app/src/main/java/com/example/IrqDownloadApplication.kt`: Initializes `YtDlpFallbackEngine.init(applicationContext)` on startup.
- `app/src/main/java/com/example/engine/extractor/multi/YtDlpFallbackEngine.kt`: Executes `YoutubeDL.getInstance().execute(...)` with `--dump-single-json --no-warnings --no-playlist` and temporary Netscape cookie files (deleted immediately in `finally`, never logged), with host binary and Kotlin HTML/JSON rehydration fallbacks.

### B. Login Requirement Classifier & V3 Diagnostics
- `app/src/main/java/com/example/engine/extractor/multi/ExtractionErrorClassifier.kt`: Classifies all 12 required states (`AUTHENTICATION_REQUIRED`, `SESSION_EXPIRED`, `ACCESS_DENIED`, `PRIVATE_CONTENT`, `CONTENT_UNAVAILABLE`, `REGION_RESTRICTED`, `EXTRACTOR_FAILED`, `NO_MEDIA_FOUND`, `INVALID_MEDIA_URL`, `EXPIRED_MEDIA_URL`, `DRM_PROTECTED`, `NETWORK_ERROR`) without mislabeling general extractor failures as private content.
- `app/src/main/java/com/example/engine/extractor/tiktok/TikTokDiagnosticsReport.kt` & `MediaSessionManager.kt`: Captures all 21 diagnostic fields and redacts `token`, `auth_token`, `sig`, `cookie`, `sessionid`, `sid_tt`, `ds_user_id`, `c_user`, `xs`, `ct0`, etc.

### C. TikTok Multi-Strategy Deep Repair V3
- `app/src/main/java/com/example/engine/extractor/tiktok/TikTokSmartUrlResolver.kt`: Supports `vt.tiktok.com`, `vm.tiktok.com`, `m.tiktok.com/v/<id>.html`, `@/video/<id>`, and `/photo/<id>` slideshows; separates `sourceUrl`, `canonicalUrl`, `mediaId`, `redirectCount`, and `expectedMediaType`.
- `app/src/main/java/com/example/engine/extractor/tiktok/TikTokMultiStrategyExtractor.kt`: Chains:
  1. Strategy 0: `BrowserMediaSnifferStore` (verified streams captured by the authenticated WebView)
  2. Strategy 1: Native Kotlin TikWM API
  3. Strategy 2: Structured Web/Rehydration (`canonicalUrl`, `embed/v2`, `player/v1`, `m.tiktok.com/v/<id>.html`)
  4. Strategy 3: Real `yt-dlp` Universal Fallback (`youtubedl-android` with isolated TikTok session cookies)
  5. Classified failure output (`ClassifiedExtractionException`) with full V3 diagnostics — never passes webpage URLs to `DownloadEngine`.

### D. Secure Session Manager & Real WebView Browser Extraction
- `app/src/main/java/com/example/util/BrowserSessionManager.kt`: Platform-isolated cookie storage (`tiktok.com`, `instagram.com`, `facebook.com`, `x.com`, `youtube.com`), `WebKit CookieManager` sync, 14-day/explicit session expiration detection (`isDomainSessionExpired`), per-platform logout, and `clearAllSessions` (clearing `CookieManager` + `WebStorage`). No passwords are ever requested or stored by IRQ Download.
- `app/src/main/java/com/example/ui/browser/BrowserWebViewEngine.kt`: Real `WebView` configuration with `shouldInterceptRequest` + JS DOM media/DRM observer (`MP4`, `WebM`, `HLS/M3U8`, `DASH/MPD`, `MP3`, `M4A`, `AAC`, `JPG`, `PNG`, `WebP`, multi-image posts), ad/tracker filtering, cover separation, and DRM detection (`MediaKeys`).
- `app/src/main/java/com/example/engine/extractor/multi/BrowserMediaSnifferStore.kt`: Thread-safe store linking captured WebView media to `MediaExtractor` and `BrowserScreen`.
- `app/src/main/java/com/example/ui/screens/BrowserScreen.kt`: Embeds real `AndroidView(WebView)`, auto-returns to `pendingAuthReturnUrl` after official login completion, enables Smart Browser Download FAB only when valid media exists, displays media counts + Re-detect button, and removes manual cookie/password inputs in favor of official WebView login pages.
- `app/src/main/java/com/example/ui/viewmodel/MediaFlowViewModel.kt` & `app/src/main/java/com/example/ui/screens/HomeScreen.kt`: Surfaces `ExtractionFailureInfo` with Retry, Open in Browser, Official Login (when `loginRequired == true`), and Copy Diagnostic Report.

## 3. Preserved Subsystems (Untouched)
- `InstagramUnifiedMediaEngine` and Instagram extraction paths were NOT modified.
- Modular torrent subsystem (`:torrent-core`, `:torrent-storage`, `:torrent-service`, `:torrent-diagnostics`, `:torrent-ui`, `libtorrent4j 2.1.0-35`) was NOT modified.
- `applicationId` (`com.aistudio.mediaflowpro.laxakt`) and `signingConfigs` were NOT modified.

## 4. Verification & Remaining Limitations
- Unit tests (`:app:testDebugUnitTest`) and APK build (`:app:assembleDebug`) are executed and verified in `TikTokDeepFixV3Test.kt` and `TikTokPhase03Test.kt`.
- **Remaining limitation on headless/device-less CI**: No physical Android device/emulator was attached via `adb`, so `WebView` JS challenge execution, `youtubedl-android` native `libpython.so` execution on ARM64 Android 15, and real user account login flows require on-device verification.
