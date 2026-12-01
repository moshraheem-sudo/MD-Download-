# Third-Party Notices and Open-Source Attribution

This document contains licensing and copyright notices for third-party software components evaluated or utilized in **MediaFlow Pro**, developed for **Eng. Mohammed Shaheed Al-A'ajibi**.

---

## 1. Licensing Audit & Architectural Evaluation

| # | Repository | Original Language | Declared License | Status in MediaFlow Pro | Notes & Legal Boundary |
|---|------------|-------------------|------------------|-------------------------|-------------------------|
| 1 | `JunkFood02/Seal` | Kotlin | GNU General Public License v3.0 | Architectural Reference Only | Seal trademark & identity explicitly protected by author. No code directly copied to avoid license contamination; inspired clean UI architecture & format filtering ideas. |
| 2 | `Autsunset/VidBee_Flutter` | Dart (Flutter) | MIT License | Architecture Reference | Clean URL handling and format selection logic. Evaluated for Flutter vs Native comparison. |
| 3 | `fatuhsa/dlp-mobile` | Kotlin | No License Specified (All Rights Reserved default) | Excluded from codebase | Evaluated for Compose patterns; no code reused due to lack of open license. |
| 4 | `aliomar139/KDownloader` | Java | MIT License | Compatible Reference | MediaStore scanner, download queue entity structures, and lifecycle management patterns adapted. |
| 5 | `iam-sandipmaity/video-downloader` | Kotlin | MIT License | Compatible Reference | yt-dlp parameter handling patterns and media notification strategies. |
| 6 | `Hexer10/youtube_downloader_flutter` | Dart | BSD 3-Clause | Reference Only | Flutter-based extraction workflow analyzed. |
| 7 | `lig2222/seal` | Kotlin | GNU GPL v3.0 | Reference Only | Fork of Seal; subject to GPLv3. Excluded from direct copying. |
| 8 | `iCodeIN/Seal-Android` | Kotlin | GNU GPL v3.0 | Reference Only | Fork of Seal; subject to GPLv3. Excluded from direct copying. |
| 9 | `varungulatii/Kdownloader` | Kotlin | Apache License 2.0 | Compatible Pattern Adapter | Resumable chunked stream download architecture, Range header parsing, and Coroutine buffer streaming. |
| 10 | `ashishpipaliya/extractor` | Dart | MIT License | Reference Only | Direct media extraction patterns and metadata parsing regex approaches. |
| 11 | `yt-dlp/yt-dlp` | Python | The Unlicense (Public Domain) | Architecture Reference | Extractor schema specs, format ranking algorithms, and metadata fields. |
| 12 | `FFmpeg/FFmpeg` | C | LGPL v2.1+ / GPL v2+ | Optional External Engine | Stream muxing and format transcode specifications. |
| 13 | `aria2/aria2` | C++ | GNU GPL v2.0+ | Evaluated / Not bundled | Evaluated; native multi-connection engine deemed unnecessary for mobile battery efficiency over OkHttp streaming. |

---

## 2. Component Notices & Licenses

### Apache License, Version 2.0
Used by Android Jetpack libraries, OkHttp, and Kotlin Coroutines.
Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the License. You may obtain a copy of the License at:
http://www.apache.org/licenses/LICENSE-2.0

### MIT License
Used by VidBee, KDownloader (aliomar139), video-downloader (iam-sandipmaity).
Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software.

### The Unlicense / Public Domain
yt-dlp metadata schemas and public domain extraction heuristics are dedicated to the public domain under The Unlicense.

---

## 3. Legal and Compliance Statement

- **MediaFlow Pro** is an original implementation designed and engineered by **Eng. Mohammed Shaheed Al-A'ajibi**.
- All user-facing branding, assets, color palettes, vector graphics, and application code are uniquely authored.
- No copyrighted third-party names (including Seal) are used for branding or application identity.
- This application complies with standard Android platform security and Google Play policies. DRM circumvention, private authentication bypass, or unauthorized paywall breaches are strictly prohibited.
