# العهد / The Covenant

Smart Focus Mode — هاتف يحرس وحاسوب يدير المهام عبر الشبكة المحلية، دون حسابات أو خدمة سحابية للمنتج.

المشروع قيد التطوير. نشر [CI #102](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52984436665) في 2026-12-31 UTC حزمتي اختبار Android وWindows بعد نجاح الوظائف الست. نجح [اختبار الربط الآلي](protocol/PROTOCOL_V1.md#bridge-interop) بين كود الهاتف والكمبيوتر ببيانات وهمية دون اتصال شبكي. تتضمّن الحزمة [محاكاة الحراسة دون قفل](docs/ANDROID_FACE_M2_STATUS.md#guard-simulation) في نسخة التطوير و[محاذاة SFace بإصدار v2](docs/ANDROID_FACE_M2_STATUS.md#sface-input). ما زال القبول على جهازين حقيقيين معلقًا. أُضيف مسار التسجيل والفحص اليدويين باستخدام YuNet للكشف وSFace للتعرّف. لا تتضمن الحزمة الأوزان. تتيح نسخة الاختبار استيراد الملفين محليًا بعد اعتماد حقوق استخدامهما لتجربة التسجيل والتحقّق والحضور داخل المعاينة. يمكن طلب حذف قالب المالك من الإعدادات وإلغاء الطلب أو تأكيده بعد 12 ساعة ثم التسجيل مجددًا. القفل التلقائي معطّل. راجع [سجل التحقق وحالة الإصدار](docs/VALIDATION_AND_RELEASE_STATUS.md).

أضاف البناء #98 [اختبار كاميرا مجدولًا بإشعار وإيقاف صريح](docs/ANDROID_FACE_M2_STATUS.md#scheduled-test) يراعي الإعفاء والجدول ويعرض توصية فقط، وتحسينات للتنقل بلوحة المفاتيح وقارئ الشاشة في Windows. أضاف #99 نصّي الترخيص و[أداة معايرة العتبة](docs/FIELD_ACCEPTANCE.md#threshold-study) في نسخة Android التجريبية. فصل #100 [محرك الوجه عن قرار الحراسة](docs/ANDROID_FACE_M2_STATUS.md#guard-engine) واختبر إلغاء التوصية عند بدء الإعفاء. يبقى YuNet 2023mar وSFace 2021dec خيار التطوير المؤقت. ما زال تشغيل النموذجين وتوزيعهما بانتظار [استكمال مراجعة الحقوق](docs/FACE_MODEL_RIGHTS.md).

- [خريطة المشروع ونطاقه ومعايير القبول](PROJECT_MAP.md)
- [سجل القرارات](docs/DECISIONS.md)
- [حالة التحقق والأدلة](docs/M1_VERIFICATION.md)
- [سجل التحقق الحالي وحالة حزم الاختبار والقبول الميداني](docs/VALIDATION_AND_RELEASE_STATUS.md)
- [مسار الوجه على Android وحالة YuNet وSFace](docs/ANDROID_FACE_M2_STATUS.md)
- [سجل اختيار النماذج وتتبّع مصدر الأوزان والبدائل](docs/FACE_MODEL_CANDIDATES.md)
- [التقييم السابق لـRetinaFace/AdaFace](docs/FACE_MODEL_EVALUATION_2026-12-22.md)
- [مواصفة التصميم](docs/DESIGN_SYSTEM.md)
- [مواصفة البروتوكول وحالة التكامل M4](protocol/PROTOCOL_V1.md)
- [اختبار M0 الميداني وقالب النتائج](docs/M0_DEVICE_TEST.md)
- [قبول الهاتف والحاسوب والاقتران الميداني](docs/FIELD_ACCEPTANCE.md)

## البناء والتحقق

يشغّل [GitHub Actions](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/workflows/m0-build.yml) البناءين واختبارات مرجع Python وتشغيل Android على API 29 و36 وواجهة Windows. يثبت workflow إصدارات SDK المطلوبة، ويستخدم Temurin 17 لـAndroid.

لإعادة التنفيذ بعد تثبيت أدوات البناء والإصدارات المحددة في الخريطة:

    python -m unittest discover -s protocol/tests -v
    python -m unittest discover -s .github/scripts -p test_*.py -v
    gradle --no-daemon -p android :app:assembleDebug :app:testDebugUnitTest
    gradle --no-daemon -p android :app:connectedDebugAndroidTest
    python .github/scripts/verify_android_results.py
    dotnet publish windows/SmartFocus.Test.csproj --configuration Release --runtime win-x64 --self-contained true --output artifacts/Covenant-windows

اختبار Android يحتاج محاكيًا مُشغّلًا. لا يستخدم workflow هاتف المستخدم. يُشغّل اختبار WPF المنشور بالأمر Covenant.exe --smoke-test <مسار-تقرير-JSON> على Windows.

للبناء والاختبار دون رفع ملفات، شغّل `workflow_dispatch` مع `validation_only: true`. لنشر حزم اختبار، استخدم `validation_only: false`. إذا انتهت صلاحية ملفات التجهيز بعد يوم، أعد التشغيل كاملًا.

## تنزيل الحزم التجريبية

**للاقتران الأول وفحص M0:** استخدم [حزمتَي #100](docs/M0_DEVICE_TEST.md#حزم-الاختبار-المعتمدة-لهذا-الفحص) وفق [دليل الربط](docs/FIELD_ACCEPTANCE.md#m4-first-pair). لا تخلط حزم بناءين مختلفين.

**لاختبار التطوير والمحاكاة:** من [CI #102](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52984436665)، نزّل [Covenant-android-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52984436665/artifacts/18337359221) للحصول على Covenant-android.apk وملفي SHA256SUMS وBUILD-METADATA.txt، ونزّل [Covenant-windows-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52984436665/artifacts/18339020170) للحصول على Covenant-windows.zip وملفي التحقق نفسيهما. تنتهي صلاحية الحزم في 2027-03-31 UTC. تحقّق من [بصمتي الأرشيفين](docs/VALIDATION_AND_RELEASE_STATUS.md) ومطابقة بيانات الحزمتين للالتزام `9450465f24ec72867fb1b5fd3506eb01dd3fa8fc`. فك ZIP كاملًا ثم شغّل Covenant.exe. حزمة Android موقعة بمفتاح debug؛ كلا الملفين مخصصان للاختبار وليسا إصدارًا نهائيًا. يتطلب التنزيل الوصول إلى مستودع GitHub الخاص.
