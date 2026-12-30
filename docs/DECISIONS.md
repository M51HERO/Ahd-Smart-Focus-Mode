# سجل القرارات

يُسجّل كل قرار معتمد وتاريخه. تاريخ هذا السجل بتوقيت Asia/Damascus. تعديلات القرارات اللاحقة تُقدّم كفرق صغير مصحوب ببيان صريح بأن لا شيء آخر تغيّر.

| التاريخ | القرار المثبت | النطاق أو موضع التنفيذ |
|---|---|---|
| 2026-12-18 | الاسم العربي «العهد»، والاسم الإنجليزي **The Covenant** ترجمة لا تعريبًا؛ لا عنوان فرعي في الاسم، وSmart Focus Mode وصف في شاشة «حول» والمستودع. تثبت قيم الهوية أدناه ولا تُغيّر لاحقًا. | هوية المنتج؛ PROJECT_MAP.md |
| 2026-12-18 | Android `applicationId` وnamespace النهائيان `io.github.m51hero.covenant`. يبدآن مع M1، وتبقى معرّفات تطبيقي M0 الحالية كما هي. | Android؛ PROJECT_MAP.md |
| 2026-12-18 | مساحة أسماء Windows النهائية `Covenant`، واسم التنفيذ `Covenant.exe`، وعنوان النافذة وtray يتبعان لغة التطبيق («العهد» أو “The Covenant”). | Windows؛ PROJECT_MAP.md |
| 2026-12-18 | اسما الحزمتين النهائيتين `Covenant-android.apk` و`Covenant-windows.zip`. | مخرجات CI/التوزيع؛ PROJECT_MAP.md |
| 2026-12-18 | اسم المستودع الحالي يبقى كما هو. | GitHub repository |
| 2026-12-18 | M0 ينشئ تطبيقَي فحص وworkflow أدنى للبناء والتسليم؛ مدة 90 دقيقة هي للاختبار على هاتف المستخدم وحاسوبه فقط، ولا تشمل إعداد البناء أو تنزيل الحزم. لا تبدأ M1 حتى يرسل المستخدم نتائج اختبار M0. | بوابة M0/M1؛ PROJECT_MAP.md وM0_DEVICE_TEST.md |
| 2026-12-18 | يستخدم تطبيق Windows الاختباري مؤقتًا مستمع TCP/HTTP تشخيصيًا على المنفذ M0-only `55381`، مربوطًا بعنوان IPv4 خاص مكتشف فقط، ولا يعمل إلا عند بدء المستخدم له. يعيد محتوى ثابتًا `M0-OK`. يتحقق المستخدم من قاعدة واردة Private + LocalSubnet ومن وصول المتصفح على الهاتف، ثم يحذف القاعدة. هذا المنفذ والمستمع ليسا منفذ المنتج ولا بروتوكول M4. | أداة M0 اليدوية؛ PROJECT_MAP.md وM0_DEVICE_TEST.md |
| 2026-12-18 | إعادة الاقتران لا تمسح بيان اليوم المجمّد ولا تخفف الحماية؛ يثبت التنسيق الكامل للرسائل قبل M4. | `protocol/PROTOCOL_V1.md` قبل M4 |
| 2026-12-19 | استجابةً لهدف التسليم الآلي، تصبح بوابة M0 لهذا المسار تحققًا آليًا على GitHub Actions المجاني مع محاكاة/اختبارات تكاملية قابلة لإعادة التشغيل، ولا تتطلب تدخل المستخدم أو جهازًا فعليًا لقبول بدء M1. يظل اختبار `docs/M0_DEVICE_TEST.md` دليلًا اختياريًا على هاتف المستخدم وحاسوبه، ولا ندعي أن CI يثبت خصائص جهاز Xiaomi/HyperOS الفعلية. | بوابة M0/M1؛ PROJECT_MAP.md و`.github/workflows/m0-build.yml` |
| 2026-12-19 | بدأ تنفيذ M1 تحت بوابة M0 الآلية: Android بهوية `io.github.m51hero.covenant` وCompose/KSP/Room/CameraX وWindows بهوية `Covenant.exe`، مع اختبارات لمرجع البروتوكول في Python؛ تسمية المحاكاة السابقة لا تعني تشغيل Android. لا تُعد التوافقات منتهية حتى ينجح تشغيل CI لهذا الفرق. | M1؛ `android/` و`windows/` و`protocol/` و`.github/workflows/m0-build.yml` |

| 2026-12-19 | نجح بناء Android وWindows ومرجع Python على `286413e` في CI رقم 20. لا يعد ذلك إثبات تشغيل التطبيقين أو اكتمال M1–M4. | [دليل البناء](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/50518886501)؛ docs/M1_VERIFICATION.md |
| 2026-12-19 | يستخدم AGP دعم Kotlin المدمج، وتحاذي إضافة Compose compiler 2.4.21 إصدار KGP. يتطلب المكدس compileSdk 37.1 بصيغة minorApiLevel؛ يبقى targetSdk 36 وminSdk 29. | [Kotlin المدمج](https://developer.android.com/build/migrate-to-built-in-kotlin#kotlin-version)؛ android/ |
| 2026-12-19 | فُصل `FrozenManifest` الثابت عن حالات `TaskStatus` المتغيرة. يبدأ bootstrap بـ`manifestHash: null`، ويعيد غياب الخطة `manifest: null` بلا بيان فارغ أو إعفاء؛ إعادة الاقتران تحفظ البيان والحماية. | `protocol/PROTOCOL_V1.md` ومرجع Python والاختبارات |
| 2026-12-19 | بوابة تشغيل M1: اختبارات تطبيق Android مثبت فعليًا على محاكي API 29 و36، وتشغيل نافذة WPF المنشورة بالعربية والإنجليزية. يرفض CI التقارير المفقودة والاختبارات المتخطاة أو الناقصة والفاشلة. لا يبدأ M2/M3 قبل نجاح هذه البوابة. | .github/workflows/m0-build.yml؛ اختبارات التطبيقين |
| 2026-12-19 | محاكاة Python دليل على المرجع فقط. اختبار M0 اليدوي اختياري لبدء M1؛ متطلبات القبول الميداني النهائي لا تزال معلقة ولا ينسب نجاحها إلى المحاكي. | PROJECT_MAP.md؛ docs/M1_VERIFICATION.md |
| 2026-12-21 | أثبت CI رقم 34 تشغيل Android على API 29 و36 (9/9 لكل منهما)، وWindows (21/21)، وبناء الحزم ومرجع Python على commit da39212dd17e585657606bf6d36ab88e735898cf. تُسجّل النتيجة كمرشح اختبار فقط؛ لا تغلق M2 أو M4 أو القبول الميداني أو التسليم النهائي. | docs/M1_VERIFICATION.md؛ CI #34 |
| 2026-12-21 | راجعت حزمة Windows ووجدت أن مستمع TCP/55381 وسجل ACTION_TIMEZONE_CHANGED غير منفذين. عُدّل دليل M0 ليضعهما BLOCKED ويمنع إنشاء قاعدة firewall لهما بدل ادعاء نجاح غير موجود. | docs/M0_DEVICE_TEST.md؛ PROJECT_MAP.md |
| 2026-12-27 | اختيار YuNet للكشف وSFace للتعرّف في المسار اليدوي. يظل استخدام الأوزان مشروطًا باعتماد الحقوق. لم تتغير عتبة المقارنة في الكود أو شروط القفل والقبول. | [حالة M2](ANDROID_FACE_M2_STATUS.md) |

| 2026-12-28 | أضفنا استيراد زوج YuNet وSFace المصرّح به داخل debug مع التحقق من الحجم والبصمة واختبار الجلستين بمدخل اصطناعي. تجربة الحضور محدودة بدقيقة في المعاينة وتعرض توصية فقط. لا أوزان في حزمة CI ولا تغيير للعتبة أو القفل. | [حالة M2](ANDROID_FACE_M2_STATUS.md) |
| 2026-12-29 | توحيد حفظ اللغة والمظهر على Android وWindows، وفصل الحراسة عن الخطة والسجل والإعدادات في الهاتف. | [مواصفة الواجهة](DESIGN_SYSTEM.md) |
| 2026-12-30 | يستبعد اختبار الحضور الإطارات التي انتهت نافذتها عند اكتمال التحليل. يتطلب إصدار توصية جديدة جمع أدلة حديثة. لم تتغير عتبة التشابه أو صلاحيات القفل. | [CI #95](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52667956536) |
| 2026-12-30 | يظهر أقرب موعد لتغيير المنطقة وفق الساعتين، ويظهر سبب التأجيل عند تعارضه مع خطة مجمّدة. | [CI #96](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52710489388) |
| 2026-12-30 | يتطلب حذف القالب تأكيدًا يدويًا بعد 12 ساعة. يظل الإلغاء ممكنًا حتى التأكيد. تُستهلك الموافقة مع حذف المجموعة، فلا تنطبق على تسجيل لاحق. | [حالة M2](ANDROID_FACE_M2_STATUS.md) |

## مصادر المكدس ذات الصلة

روابط المصادر الرسمية محفوظة كاملة في جدول [TECH_STACK] في PROJECT_MAP.md. المصادر المتعلقة بإصدارات اللغة والبناء وKSP:

- Kotlin 2.4.21: https://github.com/JetBrains/kotlin/releases/tag/v2.4.21 — روجع 2026-12-18.
- إرشاد KSP: https://kotlinlang.org/docs/ksp-overview.html — روجع 2026-12-17.
- إعداد Gradle/Kotlin: https://kotlinlang.org/docs/gradle-configure-project.html — روجع 2026-12-17.
- إصدار AGP: https://developer.android.com/build/releases/gradle-plugin — روجع 2026-12-17.
- Gradle 9.7.0: https://docs.gradle.org/9.7.0/release-notes.html — روجع 2026-12-17.
- إعداد Java في GitHub Actions: https://github.com/actions/setup-java — روجع 2026-12-17.
