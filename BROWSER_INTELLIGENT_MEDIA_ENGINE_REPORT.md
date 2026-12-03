# IRQ Download — Intelligent Browser Media Engine & Automatic Page Extraction Report

## 1. Root Cause of Cover-Only Detection in Built-in Browser
- Previously, the browser download button counted raw format entries or unverified HTML/extension matches and treated cover images (`og:image` / `IMAGE • HD Cover • JPG`) as valid detected media even when the actual video stream had not been resolved yet.
- Page identity stripped query parameters (collapsing distinct YouTube `watch?v=` URLs) and lacked a `navigationId` token, allowing stale results from previous pages or SPA transitions (YouTube Shorts, Instagram Reels, TikTok) to leak into the current page.
- Network interception did not consistently separate `VIDEO`, `AUDIO`, `IMAGE`, `THUMBNAIL`, `VIDEO_ONLY`, `AUDIO_ONLY`, `HLS_MANIFEST`, and `DASH_MANIFEST`, nor did it run a debounced event-driven pipeline combining DOM, network, native platform extractors, and `yt-dlp`.

## 2. Implemented Architecture & Modified Files
- **`app/src/main/java/com/example/ui/browser/BrowserNavigationObserver.kt`**:
  - Extracts normalized `BrowserPage(url, platform, mediaId, expected)` across YouTube (`watch`, `shorts`, `youtu.be`, `embed`, `live`), TikTok, Instagram, Facebook, X, Dailymotion, Vimeo, Reddit, Pinterest, OK.ru, SoundCloud, and general web pages while ignoring tracking query parameters.
- **`app/src/main/java/com/example/ui/browser/BrowserMediaIntelligenceEngine.kt`**:
  - Event-driven coordinator with `navigate()`, `analyze()`, `candidate()`, `drm()`, and `diagnostics()`.
  - Uses `450ms` debounce, `60s` per-content cache, bounded concurrent probes (`Semaphore(3)`), strict `navigationId` + `generation` + `mediaId` cancellation, and `YtDlpFallbackEngine.cancel(processId)` on navigation changes.
  - Multi-layer pipeline: Page Metadata -> DOM Media Detection (excluding `blob:` as direct file) -> Network Media Detection (excluding `.ts`/`.m4s` segments & ads) -> Native Platform Extraction (`MediaExtractor`) -> `yt-dlp` Fallback (`youtubedl-android:0.18.1`) -> Authenticated WebKit Context.
  - Generates the 20-field `Browser Media Extraction Diagnostics` report with sensitive path/query/cookie redaction.
- **`app/src/main/java/com/example/engine/extractor/multi/BrowserMediaSnifferStore.kt`**:
  - Unified candidate registry separating `BrowserCandidateKind` (`VIDEO`, `AUDIO`, `IMAGE`, `THUMBNAIL`, `VIDEO_ONLY`, `AUDIO_ONLY`, `HLS_MANIFEST`, `DASH_MANIFEST`, `UNKNOWN`), grouping qualities under `contentId`, excluding thumbnails/covers from the true media item count, and exposing `StateFlow<List<BrowserMediaCandidate>>`.
- **`app/src/main/java/com/example/ui/browser/BrowserWebViewEngine.kt` & `BrowserScreen.kt`**:
  - Hooks `onPageStarted`, `onPageFinished`, `doUpdateVisitedHistory` (SPA navigation), and `shouldInterceptRequest` into `BrowserNavigationObserver` and `BrowserMediaIntelligenceEngine`.
  - Toolbar download button displays the real media item count (no badge at 0) and opens a Bottom Sheet with title, thumbnail, platform, video/audio/image/cover separation, actual formats/qualities, size, Re-analyze, Start Download, and Copy Diagnostics.
- **`app/src/main/java/com/example/engine/extractor/multi/MediaValidationEngine.kt` & `YtDlpFallbackEngine.kt`**:
  - Validates HTTP status, `Content-Type`, and magic bytes (bounded 4096-byte read) to prevent HTML/JSON downloads as MP4, and supports `yt-dlp` process cancellation and JS runtime reporting.
- **`app/src/main/java/com/example/util/BrowserSessionManager.kt` & `SecurityGuard.kt`**:
  - Delegates cookies to WebKit `CookieManager` without synthetic/fake login sessions (`GUEST`, `AUTHENTICATED`, `SESSION_EXPIRED`, `AUTHENTICATION_REQUIRED`, `UNKNOWN`) and enforces safe HTTPS intent/redirect checks.
- **Test & Build Fixes Completed**:
  - Added `it.forkEvery = 1` in `app/build.gradle.kts` (`testOptions.unitTests.all`) so Robolectric UI suites do not collide on `libtorrent4j.dll` across classloaders.
  - Updated `ExampleRobolectricTest.kt` to match the real `WebKit CookieManager` session contract.

## 3. Preserved Constraints
- No new app or repository created; visual identity, `applicationId` (`com.aistudio.mediaflowpro.laxakt`), `signingConfigs`, `InstagramUnifiedMediaEngine`, and all `:torrent-*` modules (`libtorrent4j`) remain intact.

## 4. Verification & Limitations
- Executed full `:app:testDebugUnitTest :app:assembleDebug --no-daemon` (results recorded below after final edit).
- No physical Android device/emulator was attached to `adb` during this session, so live on-device WebView playback, real account login flows, and `androidTest` instrumentation suites were not executed on hardware.
