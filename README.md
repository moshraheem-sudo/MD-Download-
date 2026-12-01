# IRQ Download

تطبيق أندرويد متكامل لاستخراج وتحميل وتشغيل الفيديوهات والصوتيات والصور وقوائم التشغيل والتورنت من مختلف المنصات العالمية.

## المميزات الرئيسية

- **محرك الاستخراج العالمي (`UniversalMediaExtractionEngine`)**:
  - **YouTube**: تحميل الفيديو حتى `1080p` والصوت (`MP3` / `M4A`) وصورة الغلاف + دعم قوائم التشغيل (`PlaylistExtractionEngine`).
  - **Facebook**: محرك مخصص (`FacebookMediaExtractionEngine`) يدعم روابط `fb.watch` و`share/v` و`share/r` و`share/p` ودمج DASH (`4K/1080p`) والصوت والصور.
  - **Instagram**: محرك موحّد (`InstagramUnifiedMediaEngine`) للريلز والصور الفردية والكاروسيل المتعدد والصوت.
  - **TikTok**: تحميل بدون علامة مائية + وضع الصور المتعددة (Slideshow) + الصوت.
  - **Dailymotion**: محرك مخصص (`DailymotionMediaExtractionEngine`) لبث HLS والفيديوهات العمودية والأفقية والصوت (`M4A`/`MP3`) والغلاف.
  - **OK.ru (Odnoklassniki)**: محرك مخصص (`OdnoklassnikiMediaExtractionEngine`) لبث MP4 وHLS والصوت والغلاف.
  - **X (Twitter) & Pinterest & Universal Sites**: دعم Reddit وVimeo وVK وSoundCloud وRumble وBilibili وTumblr وSnapchat وArchive.org وWikimedia، بالإضافة إلى ملفات **Torrent / Magnet** والروابط المباشرة.
- **مشاركة سريعة فوق التطبيقات (`QuickShareActivity`)**: بطاقة خفيفة بـ 4 تبويبات (`الكل`، `فيديوهات`، `صوتيات`، `صور`) مع تنزيل متعدد للصور دفعة واحدة.
- **مركز التنزيلات والإشعارات**:
  - إشعارات تقدم حية في مركز الإشعارات مع نسبة التحميل وأزرار **إيقاف مؤقت / استئناف / إلغاء**.
  - استئناف فعلي للتنزيلات المباشرة ومقاطع HLS (`.hls.idx`) وDASH.
  - تشخيص ونسخ تقارير الأخطاء للتطوير (`ErrorDiagnosticsHelper`).
- **مشغل وعارض وسائط مدمج (`MDMediaPlayerDialog`)**:
  - مشغل فيديو متكامل + مشغل صوتيات + عارض صور مدمج (`InAppImageViewer`) يدعم التكبير والتحريك والتدوير والتنقل بين الصور.
- **الأمان والخصوصية (`SecurityGuard`)**:
  - تشفير جلسات الدخول (`AES-256-GCM`)، تعطيل النسخ الاحتياطي وسحب البيانات (`allowBackup="false"`), وحماية ضد `SSRF` و`Path Traversal` والمخططات غير الآمنة.

## البناء والاختبار

```bash
./gradlew testDebugUnitTest assembleDebug --no-daemon
```
