# مراجعة المشروع قبل الدفع — 2026-12-04

## مجلدات التطبيق

راجعت الوحدات الحالية `app` و`torrent-core` و`torrent-storage` و`torrent-service` و`torrent-diagnostics` و`torrent-ui`، ومسارات البناء وGit. آخر تحديث على `origin/main` كان `181a69b`. التغييرات المحلية تشمل إصلاح تنزيل YouTube/DASH، بعض إصلاحات Instagram، عرض الإعدادات، ومسارات تشخيص التنزيل. لا يوجد تغيير في `applicationId` أو `versionCode` أو `versionName` أو إعدادات التوقيع. `rust-engine/target` خرج بناء محلي، وملفا APK مخرجات محلية؛ أضفت تجاهلها إلى `.gitignore` حتى لا تدخل في الدفع.

## الإعدادات وواجهة المطور

بطاقة «عن IRQ Download» تعرض الشعار والاسم والوصف والإصدار وحقوق المطور في عمود وسطي بمسافات ثابتة، والنص العربي يلتف دون تقاطع. صورة التحقق على عرض 320dp وRTL: `reports/browser-fix/settings-ar-320dp.png`.

## اختبارات التطبيق

نجحت `:app:testDebugUnitTest` في 90 اختباراً، منها المتصفح والعداد والجلسات وYouTube وInstagram وTikTok وFacebook والمحركات العامة والواجهة. نجح `:app:assembleDebug`. الأمر المستقل الذي شمل التطبيق ووحدات التخزين والخدمة والتشخيص انتهى بـ `BUILD SUCCESSFUL`، وسجله المحلي `build/prepush-verified-tests.log`.

## اختبارات التورنت

نجح 19 اختباراً في `torrent-storage` و`torrent-service` و`torrent-diagnostics`. اختبار `V3FinalStabilizationTest` في `torrent-core` فشل مرتين في قياس `trackerMinIntervalSec` على tracker محلي، وكانت القيمة `null` (`tracker=0`) بعد انتظار الاختبار. لذلك لا توجد شهادة نجاح كاملة لنواة التورنت. محاولة اختبار الجهاز على محاكي Android 17 بحجم صفحة 16KB توقفت قبل تشغيل الاختبارات، لأن `libtorrent4j.so` المضمنة محاذاتها 4KB ولا تُحمّل على هذا المحاكي. هذا توافق مكتبة native يحتاج معالجة مستقلة؛ لم أغيّر محرك التورنت أثناء هذا الدفع. [توثيق Android الرسمي لتوافق 16KB](https://developer.android.com/guide/practices/page-sizes).

## بناء APK

الملف المحلي: `IRQ_Download_V2.4.apk`، الحجم 251,678,410 بايت. `apksigner verify` ناجح. SHA-256: `C7038267A38954672297DEB788FE5C11505391FD5D68F029D061657BA9226A45`. الحزمة `com.aistudio.mediaflowpro.laxakt` والإصدار `2.4 (24)`. توقيع debug موجود من المشروع وبصمته `03a3f9f1151b1bb5f7ddfcdf619aad67aa53d0e1051621362053bb81b2c730e5`. ملف APK أكبر من حد ملف GitHub العادي؛ يبقى محلياً ولا يدخل في commit. لم يُبنَ release بتوقيع النشر، ولا يمكن اعتبار هذا APK تحديثاً مباشراً لأي نسخة مثبتة بمفتاح توقيع مختلف.

## حدود التأكيد

نجاح اختبارات الوحدات والتجميع لا يثبت تشغيل كل منصة أو تنزيل كل جودة على جهاز حقيقي. لم تنجح اختبارات المتصفح الحية على المحاكي بسبب عائق `libtorrent4j` أعلاه؛ تسجيل الدخول الحقيقي، WebView، تنزيل YouTube الحي، دمج المسارات، واستعادة الجلسة ما زالت تحتاج اختبار جهاز متوافق. هذه القيود لا تُعرض كاختبارات ناجحة.
