# PHASE 02 — Modular Torrent Integration & Stabilization Report

**Project:** IRQ Download (`com.aistudio.mediaflowpro.laxakt`)  
**Repository:** `https://github.com/moshraheem-sudo/MD-Download-`  
**Date:** 2026-12-03  
**Primary Torrent Engine:** `libtorrent4j 2.1.0-35` (`EngineBackendPreference.LEGACY_LIBTORRENT4J`)

---

## 1. Executive Summary
The modular torrent subsystem from `remix-remix-irq-torrent-downloader` (`:torrent-core`, `:torrent-diagnostics`, `:torrent-storage`, `:torrent-service`, `:torrent-ui`, plus `:rust-engine` kept as an unactivated experimental component) has been integrated into the host **IRQ Download** application without replacing the host app identity, Application ID, signing configuration, legacy download database, or media extractors.

---

## 2. Architecture & Integration Changes

### A. Gradle & Module Wiring
- **`settings.gradle.kts`**: Added `:torrent-core`, `:torrent-diagnostics`, `:torrent-storage`, `:torrent-service`, `:torrent-ui`.
- **`gradle/libs.versions.toml`**: Added `android-library`, `kotlin-serialization`, `androidx-documentfile`, `kotlinx-serialization-json`, `libtorrent4j-linux`, and `libtorrent4j-windows` (for JVM unit testing on Windows).
- **`build.gradle.kts` & `app/build.gradle.kts`**: Wired `implementation(project(":torrent-*"))` while preserving `applicationId = "com.aistudio.mediaflowpro.laxakt"`, `signingConfigs`, and `jniLibs.useLegacyPackaging = false` (16KB page alignment compatibility).

### B. Host Configuration & Legacy Migration
- **`app/src/main/java/com/example/IrqDownloadApplication.kt`** (registered in `AndroidManifest.xml`):
  - Initializes `TorrentModuleProvider` **once** with isolated `TorrentHostConfig`:
    - `databaseName = "irq_download_torrents_db"`
    - `settingsStoreName = "irq_download_torrent_settings"`
    - `publicDownloadSubfolder = "IRQ Download"`
    - `workingDirFolderName = "irq_download_torrent_work"`
    - `notificationChannelId = "irq_download_torrent_channel"` (`notificationId = 7201`)
    - `defaultSessionConfig.engineBackendPreference = EngineBackendPreference.LEGACY_LIBTORRENT4J`
- **`app/src/main/java/com/example/engine/torrent/LegacyTorrentMigrationAdapter.kt`**:
  - Idempotently migrates legacy `AppDatabase` torrent tasks (`torrents` & `torrent_files`), `.torrent` files, and `.fastresume` blobs into `irq_download_torrents_db` with `EngineBackendId.LEGACY_LIBTORRENT4J`, preserving all files and download history.

### C. UI Integration (Single Bottom Navigation Bar Preserved)
- **`torrent-ui/src/main/java/com/irq/torrent/ui/TorrentAppRoot.kt`**:
  - Added `embeddedInHost: Boolean = false`. When embedded in IRQ Download, renders a top `SecondaryTabRow` (`Downloads`, `Completed`, `Add Torrent`, `Settings`) and inherits the host `MediaFlowTheme`, avoiding a duplicate bottom `NavigationBar`.
- **`app/src/main/java/com/example/MainActivity.kt` & `MediaFlowViewModel.kt`**:
  - Routes `AppNavScreen.TORRENT`, `magnet:` / `.torrent` external intents, and `openTorrentUri(uri)` into `TorrentAppRoot(embeddedInHost = true)` with live active-torrent badge count from `torrentContainer.orchestrator.tasks`.

---

## 3. Section 6 Stabilization Fixes Applied
1. **Removed `fallbackToDestructiveMigration` in Production:** Removed `.fallbackToDestructiveMigration(dropAllTables = true)` from `TorrentDatabase.kt`, retaining safe `MIGRATION_1_2` and ensuring parent database directories exist before opening.
2. **Default Backend Switched to `LEGACY_LIBTORRENT4J`:** Updated `TorrentSessionConfig` default in `torrent-core/.../TorrentModels.kt` and `IrqDownloadApplication.kt` from `AUTO_PREFER_RUST` to `LEGACY_LIBTORRENT4J`.
3. **Android 14/15/16 `TorrentBootReceiver` Safety:** Wrapped `startForegroundService` in `TorrentBootReceiver.kt` with a `try/catch` for `ForegroundServiceStartNotAllowedException` when triggered from `BOOT_COMPLETED`, falling back to `container.orchestrator.ensureInitialized()`.
4. **Experimental Rust Stubs Documented:** Documented `RustTorrentEngine.getTrackers` and `RustTorrentEngine.getPeers` as experimental Phase 02 stubs while `rust-engine` remains disabled.
5. **Private Torrent & Passkey Redaction Preserved:** Verified `LibTorrent4jEngine` enforces DHT/PEX/LSD disabled for private torrents and `TrackerPrivacySanitizer` masks passkeys/tokens across `DiagnosticsRepository`.

---

## 4. TikTok & Media Extraction Status (Verified)
- **TikTok Root Cause Fixed:** Removed the `streamUrl = url` webpage-as-stream fallback in `MediaExtractor.fallbackTikTokOEmbed`, enforced `SmartUrlResolver` (SSRF-safe hop-by-hop redirect resolution for `vt.tiktok.com` / `vm.tiktok.com`), `MediaValidationEngine.isWebpageShareUrl`, `YtDlpFallbackEngine` (HTML/JSON rehydration & yt-dlp JSON bridge), `MultiEngineCoordinator`, and `SmartRecoveryEngine`.
- **Media Extractors Preserved:** YouTube, Facebook, Instagram, X, OK.ru, Dailymotion, Pinterest, Universal Registry, Browser, and Media Player remain intact.

---

## 5. Test Results (Local JVM / Robolectric vs Real Device)

> **Distinction:** All tests below were executed locally on Windows JVM / Robolectric with `libtorrent4j.dll` (`2.1.0-35`). **No physical Android device or emulator was attached to `adb` during this session**, so on-device Android 15/16 background/boot/storage behavior must be verified directly on hardware.

| Module | Suite Summary | Passed | Failed | Notes |
|---|---|---:|---:|---|
| `:app` | 11 suites (`MultiEngineExtractionTest` 5, `TorrentFeatureTest` 5, `TorrentScreenUiTest` 4, `FacebookEngineTest` 6, `OdnoklassnikiEngineTest` 4, `DailymotionEngineTest` 3, `InstagramEngineTest` 3, `UniversalEngineTest` 2, `PlaylistAndTorrentTest` 2, `ExampleUnitTest` 3, `ExampleRobolectricTest` 10) | **47** | **0** | Includes legacy-to-modular migration test (`testLegacyTorrentMigrationAdapterMigratesLegacyTasksSafely`) and TikTok regression tests |
| `:torrent-storage` | `TorrentStorageRobolectricTest` | **6** | **0** | Room persistence, migration, DataStore settings |
| `:torrent-diagnostics` | `DiagnosticsRepositoryTest` | **7** | **0** | Diagnostics formatting, passkey/token redaction |
| `:torrent-service` | `TorrentOrchestratorRobolectricTest` | **6** | **0** | Real `LibTorrent4jEngine` orchestrator e2e with `TorrentHostConfig`, deduplication, backoff, pause/resume/restore |
| `:torrent-core` | `EngineRouterAndSecurityTest` (3/3), `LibTorrent4jEngineTest` (8/8), `TrackerIntelligenceV3Test` (8/8), `V3FinalStabilizationTest` (4/5) | **23** | **1** | 1 failure: `V3FinalStabilizationTest > V3 tracker min interval and next announce use accurate seconds and respect cooldown` (`trackerMinIntervalSec` returned `null`, `tracker=0` on Windows JVM) |
| `:torrent-ui` | Compiles cleanly; Compose UI covered by `:app:TorrentScreenUiTest` | **0** | **0** | No standalone unit tests in `:torrent-ui` |
| **Total** | **18 XML test suites** | **89** | **1** | **APK built successfully** |

- **Built APK:** `app/build/outputs/apk/debug/app-debug.apk` (`87,945,085` bytes).

---

## 6. Remaining Items & Readiness for Next Phase
1. **Remaining Issue:** Investigate `V3FinalStabilizationTest` `trackerMinIntervalSec` returning `0` on Windows JVM `ServerSocket` test.
2. **On-Device Verification Pending:** Install `app-debug.apk` on a physical Android 15/16 device to verify live P2P peer connections, `TorrentBootReceiver` under OS background restrictions, SAF storage export, and live `vt.tiktok.com` extraction.
3. **Readiness:** The app is ready for Phase 03 (on-device stabilization and optional Python/`yt-dlp` or Rust engine activation once independent benchmarks pass).
