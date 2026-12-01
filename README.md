# MediaFlow Pro

**Next-Gen Media Downloader & Stream Manager for Android**  
*Designed and developed by Eng. Mohammed Shaheed Al-A'ajibi*

---

## 1. Project Overview

**MediaFlow Pro** is a modern, high-performance, open-source media downloading and streaming management application for Android. Built from the ground up using **Kotlin**, **Jetpack Compose**, and **Material Design 3**, it consolidates the best architectural paradigms from leading media downloader repositories (`Seal`, `KDownloader`, `VidBee`, `yt-dlp`, and `varungulatii/Kdownloader`) into a single, cohesive, legal, and battery-efficient application.

### Key Capabilities
- **Universal URL Extraction & Analysis:** Inspects direct media streams (MP4, WebM, MP3, M4A, OGG, WAV, HLS/M3U8) and video platforms with real-time format extraction, duration, thumbnail resolution, and file size estimation.
- **Resumable Chunked Download Engine:** Powered by OkHttp and Kotlin Coroutines, supporting real pause, resume (via HTTP `Range: bytes=X-` headers), cancellation, and retry.
- **Accurate Telemetry:** Displays actual transfer progress, instantaneous speed calculation (kB/s, MB/s), remaining byte count, and ETA timer.
- **Persistent Database History:** Backed by Android Jetpack Room with full offline persistence, real-time reactive `Flow` updates, and library management.
- **Native Android MediaStore Integration:** Automatically scans and indexes completed downloads so they immediately appear in system media players and gallery apps.
- **System Sharing Support:** Receives shared links directly from YouTube, Twitter/X, Chrome, and any Android app via `ACTION_SEND` intent filter.
- **Bilingual Interface:** Full English (LTR) and native Arabic (العربية - RTL) support with instant layout mirroring.
- **Distinctive Visual Identity:** Deep Navy Blue (`#0B132B`) with vibrant Purple (`#8B5CF6`) and Cyan stream (`#38BDF8`) accents, rounded cards, and smooth animations.

---

## 2. Technology Selection & Rationale

| Evaluation Area | Flutter / Dart | Native Android (Kotlin + Jetpack Compose) [SELECTED] |
|-----------------|----------------|-----------------------------------------------------|
| **Environment** | Flutter runtime not installed in Android container | 100% native compatibility with Android Gradle 9.3 & Kotlin 2.2 |
| **Storage & MediaStore** | Requires external plugins & platform channels | Direct first-class MediaStore & Scoped Storage integration |
| **System Intents** | Complex JNI method channels | Direct `ACTION_SEND` and `ACTION_VIEW` intent filters |
| **UI System** | Skia / Impeller custom rendering | Native Material Design 3 with dynamic colors and RTL |
| **Build Stability** | Fragile multi-toolchain dependencies | Deterministic Gradle builds with Robolectric test suite |

---

## 3. Project Structure

```
├── app/
│   ├── src/
│   │   ├── main/
│   │   │   ├── AndroidManifest.xml          # Permissions, FileProvider, Intent Filters
│   │   │   ├── java/com/example/
│   │   │   │   ├── MainActivity.kt          # Edge-to-edge entry point, RTL, Intent handler
│   │   │   │   ├── data/
│   │   │   │   │   ├── dao/DownloadDao.kt   # Room Reactive Flow DAO
│   │   │   │   │   ├── database/AppDatabase.kt # Room Database & TypeConverters
│   │   │   │   │   ├── model/MediaDownload.kt  # Entities & Format Models
│   │   │   │   │   └── repository/DownloadRepository.kt
│   │   │   │   ├── engine/
│   │   │   │   │   ├── downloader/DownloadEngine.kt # Resumable chunked streaming engine
│   │   │   │   │   └── extractor/MediaExtractor.kt  # Direct & web metadata extractor
│   │   │   │   ├── ui/
│   │   │   │   │   ├── components/          # TopBar, NavBar, TaskCards, StatCards
│   │   │   │   │   ├── screens/             # Home, Analyze, Downloads, Library, Settings
│   │   │   │   │   ├── theme/               # Color, Theme, Type
│   │   │   │   │   └── viewmodel/MediaFlowViewModel.kt # State management
│   │   │   │   └── util/
│   │   │   │       ├── FormatUtils.kt       # Bytes, duration, speed formatting
│   │   │   │       └── StorageUtils.kt      # FileProvider, Intent launching, storage info
│   │   │   └── res/
│   │   │       ├── values/strings.xml       # English localization
│   │   │       ├── values-ar/strings.xml    # Arabic RTL localization
│   │   │       └── xml/file_paths.xml       # FileProvider path definitions
│   │   └── test/
│   │       └── java/com/example/ExampleRobolectricTest.kt # Automated JVM tests
├── THIRD_PARTY_NOTICES.md                   # Open-source licensing audit
├── AUDIT_AND_ARCHITECTURE.md                # 13 repository comparative matrix
└── README.md                                # Setup & documentation
```

---

## 4. Build Instructions

### Prerequisites
- JDK 17 or JDK 21
- Android SDK Platform 36 (minSdk 24, targetSdk 36)
- Gradle 9.3+

### Building the Debug APK
To compile and generate the debug APK:
```bash
gradle :app:assembleDebug
```
**Output Path:**
`app/build/outputs/apk/debug/app-debug.apk`

### Building the Signed Release APK
To assemble the release APK:
```bash
gradle :app:assembleRelease
```
**Output Path:**
`app/build/outputs/apk/release/app-release-unsigned.apk` (or signed if keystore configured)

To sign with your custom release keystore:
```bash
jarsigner -verbose -sigalg SHA256withRSA -digestalg SHA-256 \
  -keystore /path/to/your-release-key.jks \
  app/build/outputs/apk/release/app-release-unsigned.apk alias_name

zipalign -v 4 \
  app/build/outputs/apk/release/app-release-unsigned.apk \
  app/build/outputs/apk/release/MediaFlowPro-release.apk
```

### Running Unit & Robolectric Tests
```bash
gradle :app:testDebugUnitTest
```

---

## 5. Known Limitations & Compliance Boundaries

1. **DRM Protected Content:** MediaFlow Pro strictly complies with platform terms of service and Google Play policy. Widevine, FairPlay, or DRM-encrypted streams cannot and will not be decrypted.
2. **Private Paywalls & Cookies:** The application does not store or leak private user authentication cookies.
3. **Network Stability:** Downloads rely on the remote host supporting HTTP Range headers for resuming. When a host does not provide Range support, interrupted downloads safely restart from byte 0.

---

## 6. Credits & Developer Attribution

Designed, architected, and engineered for:  
**Eng. Mohammed Shaheed Al-A'ajibi**  
*MediaFlow Pro — 2026*
