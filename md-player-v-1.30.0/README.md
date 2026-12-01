# Aura Player (مشغل أورا للوسائط)

مشغل وسائط احترافي وعالي الأداء لنظام Android مبني بالكامل بلغة **Kotlin** وواجهة **Jetpack Compose (Material Design 3)**، ويعتمد على محرك **AndroidX Media3** الرسمي (البديل الحديث لـ ExoPlayer) كنواة أساسية لتشغيل الفيديو والصوت.

---

## 🌟 الميزات الرئيسية (Features)

### 🎬 مشغل الفيديو (Video Player)
* **دعم الصيغ والحاويات:** MP4, MKV, WebM, AVI, TS, وغيرها بحسب برامج فك الترميز بالجهاز.
* **الترميزات المدعومة:** H.264 (AVC), H.265 (HEVC), VP8, VP9, AV1.
* **البث الشبكي الحي:** دعم تشغيل روابط المباشرة HLS (`.m3u8`)، DASH (`.mpd`)، وروابط البث عبر HTTP/HTTPS.
* **التحكم بالإيماءات (Gestures):**
  * سحب عمودي على النصف الأيسر للتحكم في **السطوع**.
  * سحب عمودي على النصف الأيمن للتحكم في **مستوى الصوت**.
  * سحب أفقي للتقديم والترجيع السريع والدقيق.
  * نقر مزدوج على اليمين للتقديم (+10 ثوانٍ)، ونقر مزدوج على اليسار للترجيع (-10 ثوانٍ).
* **أبعاد الشاشة والتكبير:** ملاءمة الشاشة (Fit)، ملء الشاشة (Crop/Fill)، تكبير (Zoom)، ونسب الأبعاد الثابتة (16:9 و 4:3).
* **السرعة والترجمات ومسارات الصوت:**
  * التحكم في سرعة التشغيل (0.5x، 0.75x، 1x، 1.25x، 1.5x، 2x).
  * اختيار مسارات الصوت المتعددة واللغات.
  * اختيار الترجمات المدمجة مع دعم استيراد ملفات الترجمة الخارجية (`.srt`, `.vtt`) عبر منتقي الملفات الآمن (Storage Access Framework).
* **صورة داخل صورة (Picture-in-Picture - PiP):** استمرار المشاهدة أثناء تصفح التطبيقات الأخرى.
* **استكمال التشغيل (Resume Playback):** حفظ دقيق لآخر موضع توقف وسؤال المستخدم برفق عما إذا كان يرغب في المتابعة أو البدء من البداية.
* **قفل الشاشة:** زر لقفل عناصر التحكم لمنع اللمسات غير المقصودة.

### 🎵 مشغل الصوتيات (Audio Player)
* **دعم الصوت عالي الدقة:** MP3, AAC, FLAC, WAV, OGG, M4A.
* **شاشة خاصة للصوتيات:** أسطوانة كلاسيكية دوارة متحركة مع تأثير ضوئي تفاعلي وبيانات المقطع (العنوان، الفنان، الألبوم، المدة).
* **خدمة التشغيل في الخلفية (MediaSessionService):**
  * دعم إشعارات الوسائط التفاعلية (MediaNotification).
  * دعم أزرار سماعات الرأس وأجهزة Bluetooth وعجلة القيادة.
  * إيقاف تلقائي عند نزع السماعة (Audio Becoming Noisy).
* **أوضاع التشغيل:** تكرار مقطع واحد، تكرار القائمة، إيقاف التكرار، والتشغيل العشوائي (Shuffle).

### 📁 إدارة المكتبة والوسائط (Media Library)
* فحص آمن لملفات الذاكرة المحلية باستخدام MediaStore API المتوافق مع صلاحيات أندرويد الحديثة.
* البحث الفوري والتصفية والترتيب حسب: الاسم، التاريخ، الحجم، والمدة.
* قوائم التشغيل (Playlists): إنشاء وتسمية وحذف وإضافة المقاطع وتشغيل القوائم بالكامل بتسلسل سلس.
* قائمة المفضلة (Favorites) وسجل المشاهدة مع إمكانية مسحه.
* بطاقة تفاصيل الملف الفنية: الاسم، المسار، الحجم، المدة، الدقة، MIME type، وتاريخ الإضافة.
* فتح الملفات عبر Android Storage Access Framework وتمرير الروابط الخارجية عبر Intents.

### 🎨 الواجهة وتجربة المستخدم (Design & UX)
* واجهة عربية وإنجليزية كاملة مع دعم أصيل لمحاذاة اليمين إلى اليسار (RTL).
* دعم الوضع الداكن (Dark Theme)، الوضع الفاتح (Light Theme)، وتلقائي حسب النظام.
* زر رجوع واضح وبارز في كافة الشاشات لضمان سهولة التنقل.
* شريط تشغيل مصغر عائم (MiniPlayerBar) عند تصفح المكتبة.

---

## 🏛️ البنية المعمارية (Architecture)

تم بناء المشروع باتباع أفضل ممارسات Android الحديثة:
* **Pattern:** MVVM (Model-View-ViewModel) + Repository Pattern.
* **Data Layer:**
  * **Room Database:** لحفظ تفاصيل المقاطع، قوائم التشغيل، المفضلة، وسجل تقدم المشاهدة.
  * **DataStore Preferences:** لتخزين تفضيلات المستخدم وإعدادات المشغل بنمط آمن وسريع.
* **Playback Layer:**
  * `MediaPlaybackService`: يمتد من `MediaSessionService` التابع لمكتبة AndroidX Media3 1.5.1 لإدارة الجلسات والإشعارات والتشغيل بالخلفية.
  * `PlayerManager`: كائن لإدارة دورة حياة `ExoPlayer` والتحكم بالمسارات والترجمات والسرعات وتتبع التقدم اللحظي.
* **UI Layer:**
  * مبنية بالكامل باستخدام Jetpack Compose.
  * ألوان ومكونات Material Design 3.
  * Navigation Compose للتنقل السلس والآمن بين الشاشات.

```
app/src/main/java/com/example/
├── MainActivity.kt                 # النقطة المركزية، معالجة الصلاحيات والـ PiP وشريط التنقل
├── data/
│   ├── local/
│   │   ├── AppDatabase.kt          # قاعدة بيانات Room
│   │   ├── MediaDao.kt             # واجهة الاستعلامات لقوائم التشغيل والمفضلة والسجل
│   │   └── SettingsDataStore.kt    # حفظ التفضيلات عبر Preferences DataStore
│   ├── model/
│   │   └── MediaModels.kt          # كيانات البيانات (MediaItem, PlaybackProgress, Playlist...)
│   └── repository/
│       └── MediaRepository.kt      # فحص MediaStore، إدارة الذاكرة والتخزين، وتوفير البث التجريبي
├── playback/
│   ├── MediaPlaybackService.kt     # خدمة Media3 MediaSession للتشغيل بالخلفية والإشعارات
│   └── PlayerManager.kt            # كبسولة ExoPlayer وإدارة المسارات والإيماءات
├── service/
│   ├── MediaScanService.kt         # خدمة فحص الوسائط بالخلفية وحفظ البيانات بـ Room
│   ├── MediaScanManager.kt         # مدير حالة الفحص والصلاحيات
│   └── MediaScanState.kt           # كائنات حالة وتقدم الفحص اللحظي
└── ui/
    ├── components/                 # مكونات الواجهة (شريط تقدم الفحص، بطاقات الوسائط، أشرطة الأدوات)
    ├── navigation/Screen.kt        # مسارات التنقل
    ├── screens/                    # شاشات التطبيق (الرئيسية، الفيديو، الصوت، القوائم، الإعدادات...)
    ├── theme/                      # نسق الألوان Material 3 والخطوط
    ├── util/FormatUtils.kt         # دوال مساعدة لتنسيق الوقت والحجم والتاريخ
    └── viewmodel/                  # MediaViewModel و PlayerViewModel
```

---

## ⚖️ سبب اختيار AndroidX Media3 ومقارنته بالمحركات الأخرى

1. **AndroidX Media3:**
   * هو المعيار الرسمي والمستقبلي المعتمد من Google ليحل محل ExoPlayer القديم.
   * ترخيص مفتوح ومريح: **Apache License 2.0** لا يفرض قيودًا تعسفية على نشر وتوزيع التطبيق.
   * تكامل تام مع خدمات النظام (MediaSession, PiP, Audio Focus, NotificationManager, Jetpack Compose).
   * أداء ممتاز واستهلاك منخفض للموارد والبطارية مع الاستفادة القصوى من برامج فك الترميز العتادية (Hardware Codecs).

2. **LibVLC و mpv-android:**
   * على الرغم من قوتها في دعم بعض الحاويات النادرة جداً، إلا أن LibVLC تخضع لترخيص **LGPL v2.1+ / GPL** و mpv تخضع لـ **GPL v3**. استخدامها يفرض قيوداً قانونية على كود المشروع وإعادة توزيعه، بالإضافة إلى تضخيم حجم ملف الـ APK بعشرات الميجابايت بسبب مكتبات NDK/C++ الأصلية.
   * لذلك تم اعتماد AndroidX Media3 كخيار أساسي واحترافي يجمع بين الأداء والامتثال للتراخيص.

---

## 🚀 متطلبات التشغيل والبناء (Requirements & Build)

* **نظام التشغيل المدعوم:** Android 7.0 (API Level 24) فما فوق.
* **بيئة التطوير:** Android Studio Ladybug أو أحدث.
* **JDK:** Java 11 أو Java 17.
* **Gradle:** 8.x+ مع Android Gradle Plugin 9.1+.

### أوامر البناء والتشغيل عبر سطر الأوامر (Terminal Commands)

1. **بناء نسخة التصحيح (Debug APK):**
   ```bash
   gradle assembleDebug
   ```
   سيتوفر ملف الـ APK في المسار:
   `app/build/outputs/apk/debug/app-debug.apk`

2. **تشغيل اختبارات الوحدة (Unit Tests):**
   ```bash
   gradle :app:testDebugUnitTest
   ```

3. **تثبيت التطبيق على هاتف موصول أو محاكي:**
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

4. **تشغيل شاشة التطبيق الرئيسية مباشرة:**
   ```bash
   adb shell am start -n com.aistudio.auraplayer.kvptzr/com.example.MainActivity
   ```

---

## 📜 التراخيص والمصادر (Licenses & Credits)

* **AndroidX Media3:** [androidx/media](https://github.com/androidx/media) - Apache License 2.0
* **Next Player Reference:** [anilbeesetti/nextplayer](https://github.com/anilbeesetti/nextplayer) - GPL-3.0 (مستوحى منها أفكار واجهة الإيماءات مع إعادة كتابتها بالكامل بـ Compose)
* **Coil Image Loader:** Apache License 2.0
* **Google Material Symbols & Icons:** Apache License 2.0
