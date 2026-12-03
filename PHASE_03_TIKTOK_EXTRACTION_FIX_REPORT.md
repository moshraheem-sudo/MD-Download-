# PHASE 03 — Critical TikTok Multi-Strategy Extraction Fix Report

**Project:** IRQ Download (`com.aistudio.mediaflowpro.laxakt`)  
**Repository:** `https://github.com/moshraheem-sudo/MD-Download-`  
**Date:** 2026-12-03

---

## 1. Root Cause Analysis (`MediaExtractor$extract$2.invokeSuspend:266`)
1. **Control-Flow Fallthrough (`IllegalArgumentException` at line 266):**
   - In `MediaExtractor.extract(rawUrl)`, the TikTok branch called `extractTikTok(validUrl)` and only returned if `tiktokResult.isSuccess`. When `extractTikTok` returned `Result.failure(...)`, execution fell through YouTube, Universal Registry, Direct Probe, and Generic Fallback to line 266, throwing a generic `IllegalArgumentException("تعذر استخراج الوسائط من هذا الرابط...")`.
2. **Live Network Diagnosis of the 3 Reported URLs:**
   - `https://vt.tiktok.com/ZSsCnepfo/` → `301` → `https://www.tiktok.com/@rifun_em_sa/video/7714126027680664840`
   - `https://vt.tiktok.com/ZSsVV7Cpq/` → `301` → `https://www.tiktok.com/@xinyuan_eg/video/7713535841980714248`
   - `https://vt.tiktok.com/ZSsVqFteb/` → `301` → `https://www.tiktok.com/@meylishydyr/video/7713636257280167189`
   - Live probing showed:
     - `tikwm.com/api/` returned `{"code":-1,"msg":"Url parsing is failed! Please check url."}`.
     - `www.tiktok.com/@.../video/...`, `/embed/v2/...`, and `/player/v1/...` returned `HTTP 200` with a `12–16` byte WAF/JS challenge (`x-gw-dst-psm: serverless.tiktok.desktop`) to cookie-free HTTP clients.
     - Even local `yt-dlp 2026.06.09` (`yt-dlp --dump-single-json`) failed with `ERROR: [TikTok] 7714126027680664840: Unexpected response from webpage request`.

---

## 2. Isolated TikTok Files Added / Modified
- **Added `app/src/main/java/com/example/engine/extractor/tiktok/TikTokSmartUrlResolver.kt`**:
  - SSRF-safe redirect resolution for `vt.tiktok.com`, `vm.tiktok.com`, `www.tiktok.com`, and text-extracted URLs.
  - Strictly separates `sourceUrl`, `canonicalUrl`, `mediaId`, `redirectCount`, and `expectedMediaType` (`VIDEO` vs `GALLERY`).
- **Added `app/src/main/java/com/example/engine/extractor/tiktok/TikTokDiagnosticsReport.kt`**:
  - Captures all 19 diagnostic fields (`sourceUrl`, `canonicalUrl`, `redirectCount`, `httpStatus`, `contentType`, `mediaId`, `expectedMediaType`, `nativeExtractorStatus`, `ytDlpInitStatus`, `ytDlpVersion`, `fallbackAttempted`, `fallbackResult`, `videoCandidates`, `audioCandidates`, `imageCandidates`, `rejectedCandidates`, `failureReason`, `extractionDurationMs`, `finalErrorCode`) with automatic token/cookie redaction via `MediaSessionManager.redactSensitiveUrl`.
- **Added `app/src/main/java/com/example/engine/extractor/tiktok/TikTokMultiStrategyExtractor.kt`**:
  - Strategy 1: Native Kotlin TikWM API (HD/SD/WM Video, Audio MP3, Photo Slideshow, Cover separated as `isCoverOnly = true`).
  - Strategy 2: Web Page & Structured Media Data Extractor (Canonical + `embed/v2` + `player/v1` using `BrowserSessionManager` cookies + `__UNIVERSAL_DATA_FOR_REHYDRATION__` / `SIGI_STATE`, detecting `1–64` byte WAF/JS challenges explicitly as `TIKTOK_WAF_CHALLENGE`).
  - Strategy 3: `yt-dlp` fallback (invokes local `yt-dlp` binary with 20s timeout when present, or Kotlin `YtDlpFallbackEngine` JSON/rehydration bridge; avoids bundling heavy non-16KB Python `.so` runtimes into APK).
  - Strategy 4: Guides user to the built-in Browser (WebView) to pass TikTok's JS cookie challenge when WAF blocks headless HTTP, and NEVER passes a TikTok webpage URL as `streamUrl` to `DownloadEngine`.
- **Modified `app/src/main/java/com/example/engine/extractor/MediaExtractor.kt`**:
  - Updated ONLY the TikTok branch to delegate to `TikTokMultiStrategyExtractor.extract(validUrl)` and return directly.
  - **Untouched:** `InstagramUnifiedMediaEngine`, `:torrent-core`, `:torrent-storage`, `:torrent-service`, `:torrent-diagnostics`, `:torrent-ui`.
- **Added `app/src/test/java/com/example/TikTokPhase03Test.kt`**:
  - Tests `TikTokSmartUrlResolver` (SSRF, short links, `mediaId`, photo vs video intent), `TikTokDiagnosticsReport` redaction, and live extraction/diagnostics on the 3 reported `vt.tiktok.com` URLs.

---

## 3. Test & Build Verification
- **`:app:testDebugUnitTest`**: **53/53 passed** across 13 test suites (0 failures, 0 errors):
  - `TikTokPhase03Test` (3/3)
  - `InstagramPhase03Test` (3/3), `InstagramEngineTest` (3/3) — **Instagram regression verified**
  - `MultiEngineExtractionTest` (5/5), `TorrentFeatureTest` (5/5), `TorrentScreenUiTest` (4/4), `FacebookEngineTest` (6/6), `OdnoklassnikiEngineTest` (4/4), `DailymotionEngineTest` (3/3), `UniversalEngineTest` (2/2), `PlaylistAndTorrentTest` (2/2), `ExampleUnitTest` (3/3), `ExampleRobolectricTest` (10/10).
- **Built APK:** `app/build/outputs/apk/debug/app-debug.apk` (`88,287,606` bytes).
- **Honest Limitation:** For the 3 `vt.tiktok.com` links (`ZSsCnepfo`, `ZSsVV7Cpq`, `ZSsVqFteb`), TikTok's edge WAF currently blocks cookie-free HTTP requests (including `yt-dlp 2026.06.09`). On a real device, opening the link once in the built-in Browser (`BrowserScreen`) solves TikTok's JS challenge and stores `ttwid` cookies in `BrowserSessionManager` for subsequent extraction/sniffing.
