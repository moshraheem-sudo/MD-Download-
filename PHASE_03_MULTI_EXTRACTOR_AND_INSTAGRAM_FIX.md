# PHASE 03 — Advanced Multi-Extractor Engine & Instagram Reels Fix Report

**Project:** IRQ Download (`com.aistudio.mediaflowpro.laxakt`)  
**Repository:** `https://github.com/moshraheem-sudo/MD-Download-`  
**Date:** 2026-12-03

---

## 1. Root Cause of the Instagram Reels Cover-as-Video Bug
When extracting `https://www.instagram.com/reel/Df83SljuefB/`, `InstagramUnifiedMediaEngine`:
1. Checked `if (formats.isEmpty())` between strategies (GraphQL -> `/embed/captioned/` -> Crawler -> Mirror) and `if (formats.isNotEmpty()) break`.
2. In `parseEmbedHtml(...)`, when `video_url` / `og:video` was absent or hidden, the parser still appended `og:image` / `display_url` as `MediaType.IMAGE` (`"Original Photo (HD JPG)"`) and returned `formatsOut.isNotEmpty()` = **`true`**.
3. This caused the extraction pipeline to stop early and report `Result.success` with `Videos: 0, Audio: 0, Images: 1 (Original Photo HD JPG)` in both `HomeScreen` and `QuickShareActivity`.

---

## 2. Implemented Fixes & Modular Architecture

### A. Media Intent Classification & Validation
- **`app/src/main/java/com/example/engine/extractor/multi/MediaIntentClassifier.kt`**:
  - Classifies URLs into `VIDEO`, `AUDIO`, `IMAGE`, `GALLERY`, `CAROUSEL`, `PLAYLIST`, `LIVE_STREAM`, `DIRECT_FILE`, or `UNKNOWN`.
  - Classifies `/reel/`, `/reels/`, `/tv/`, `/share/reel/`, `vt.tiktok.com`, `vm.tiktok.com`, `youtube.com/shorts/`, `facebook.com/reel` as `MediaIntentType.VIDEO`.
- **`app/src/main/java/com/example/engine/extractor/multi/ExtractionResultValidator.kt`**:
  - Enforces intent validation: for `VIDEO` intent, cover thumbnails (`isCoverOnly`, `og:image`, `display_url`, `thumbnail_src`) are separated into `MediaMetadata.coverFormat` and NEVER satisfy a `VIDEO` extraction.
  - If no real `MediaType.VIDEO` stream is found, classifies the result as `ExtractionStatus.VIDEO_NOT_RESOLVED` (never `SUCCESS`).
- **`app/src/main/java/com/example/data/model/MediaDownload.kt`**:
  - Extended `MediaMetadata` and `MediaFormatOption` with `canonicalUrl`, `mediaId`, `intentType`, `extractionStatus`, `coverFormat`, `extractorName`, `validationStatus`, `statusMessage`, `isCoverOnly`, `backupUrls`, `expiresAtMs`, `requestHeaders`, `protocol`, `videoCodec`, `audioCodec`, `width`, `height`.

### B. Instagram Reels & Multi-Extractor Pipeline
- **`app/src/main/java/com/example/engine/extractor/instagram/InstagramUnifiedMediaEngine.kt`**:
  - Uses `hasSatisfiedIntent()` instead of `formats.isNotEmpty()` so cover thumbnails never halt fallback strategies on Reels/Videos.
  - Added `video_versions` JSON array, `video_dash_manifest` `<BaseURL>` XML, `GraphVideo`, and `is_video` parsing in `parseEmbedHtml`.
- **`app/src/main/java/com/example/engine/extractor/MediaExtractor.kt`**:
  - If `InstagramUnifiedMediaEngine` returns `VIDEO_NOT_RESOLVED`, continues through legacy Instagram extraction and `MultiEngineCoordinator.runFallback(...)` (`YtDlpFallbackEngine`) before surfacing an honest `VIDEO_NOT_RESOLVED` state.
- **`app/src/main/java/com/example/engine/extractor/multi/YtDlpFallbackEngine.kt`**:
  - Pure-Kotlin `yt-dlp` JSON bridge + HTML/JSON rehydration engine (preserving 16KB page-size alignment and APK size without bundling heavy non-16KB Python `.so` runtimes).

### C. Unified UI (`HomeScreen` & `QuickShareActivity`)
- **`app/src/main/java/com/example/ui/components/UniversalMediaOptionsBottomSheet.kt`**:
  - Displays an explicit error/warning banner when `extractionStatus == VIDEO_NOT_RESOLVED` or `PARTIAL_SUCCESS` with a separate **"تنزيل صورة الغلاف فقط (Cover JPG)"** button when `coverFormat` is available.
  - Fixed RTL tab chip wrapping (`maxLines = 1`, `softWrap = false`).

---

## 3. Verification & Test Results

### Executed Local Tests (Windows JVM / Robolectric)
- **`:app:testDebugUnitTest`**: **50/50 passed** across 12 test suites (0 failures, 0 errors):
  - `InstagramPhase03Test` (3/3): verifies cover-only Reel returns `false` from `parseEmbedHtmlForTest` and `ExtractionStatus.VIDEO_NOT_RESOLVED`, `video_versions` Reel resolves `VIDEO` + `AUDIO`, and `MediaIntentClassifier` handles Reels/Carousel/Playlist/Short links.
  - `MultiEngineExtractionTest` (5/5): verifies TikTok `vt.tiktok.com` webpage-as-stream regression, TikTok HTML rehydration, yt-dlp JSON bridge, magic bytes & HTML rejection, SSRF & token redaction.
  - `TorrentFeatureTest` (5/5), `TorrentScreenUiTest` (4/4), `FacebookEngineTest` (6/6), `OdnoklassnikiEngineTest` (4/4), `DailymotionEngineTest` (3/3), `InstagramEngineTest` (3/3), `UniversalEngineTest` (2/2), `PlaylistAndTorrentTest` (2/2), `ExampleUnitTest` (3/3), `ExampleRobolectricTest` (10/10).
- **Torrent Modules**: `:torrent-storage` (6/6), `:torrent-diagnostics` (7/7), `:torrent-service` (6/6) all passed; `:torrent-core` remains untouched from Phase 02.
- **Built APK**: `app/build/outputs/apk/debug/app-debug.apk` (`88,287,606` bytes).
- **Real Device Limitation:** No physical Android device was attached to `adb` during this session; live network extraction of `https://www.instagram.com/reel/Df83SljuefB/` and `https://vt.tiktok.com/ZSsCnepfo/` should be verified on a real device with internet access.
