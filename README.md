# العهد / The Covenant

Smart Focus Mode — هاتف يحرس وحاسوب يدير المهام عبر الشبكة المحلية، دون حسابات أو خدمة سحابية للمنتج.

المشروع قيد التطوير. نشر [CI #97](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52721951056) في 2026-12-30 UTC حزمتي اختبار Android وWindows بعد نجاح الوظائف الست. يتضمن هذا البناء الاقتران عبر QR ومزامنة خطة اليوم وإقرار الهاتف. ما زال القبول على جهازين حقيقيين معلقًا. أُضيف مسار التسجيل والفحص اليدويين باستخدام YuNet للكشف وSFace للتعرّف. لا تتضمن الحزمة الأوزان. تتيح نسخة الاختبار استيراد الملفين محليًا بعد اعتماد حقوق استخدامهما لتجربة التسجيل والتحقّق والحضور داخل المعاينة. يمكن طلب حذف قالب المالك من الإعدادات وإلغاء الطلب أو تأكيده بعد 12 ساعة ثم التسجيل مجددًا. القفل التلقائي معطّل. راجع [سجل التحقق وحالة الإصدار](docs/VALIDATION_AND_RELEASE_STATUS.md).

**تغييرات محلية بعد #97:** في نسخة Android التجريبية يمكن بدء [اختبار كاميرا مجدول بإشعار وإيقاف صريح](docs/ANDROID_FACE_M2_STATUS.md#scheduled-test) بعد اعتماد النماذج والتسجيل. يراعي الإعفاء والجدول ويعرض توصية فقط. لا يتضمن تنزيل #97 هذه الإضافة. أُضيف أيضًا تنقّل بلوحة المفاتيح وتسميات قارئ الشاشة لإعدادات Windows.

- [خريطة المشروع ونطاقه ومعايير القبول](PROJECT_MAP.md)
- [سجل القرارات](docs/DECISIONS.md)
- [حالة التحقق والأدلة](docs/M1_VERIFICATION.md)
- [سجل التحقق الحالي وحالة حزم الاختبار والقبول الميداني](docs/VALIDATION_AND_RELEASE_STATUS.md)
- [مسار الوجه على Android وحالة YuNet وSFace](docs/ANDROID_FACE_M2_STATUS.md)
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

من [CI #97](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52721951056)، نزّل [Covenant-android-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52721951056/artifacts/18229228156) للحصول على Covenant-android.apk وملفي SHA256SUMS وBUILD-METADATA.txt، ونزّل [Covenant-windows-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52721951056/artifacts/18229511998) للحصول على Covenant-windows.zip وملفي التحقق نفسيهما. تنتهي صلاحية الحزم في 2027-03-30 UTC. تحقّق من [بصمتي الأرشيفين](docs/VALIDATION_AND_RELEASE_STATUS.md) ومطابقة بيانات الحزمتين للالتزام `67527e9fa78778a0b04c7602494800f6f8824cae`. فك ZIP كاملًا ثم شغّل Covenant.exe. حزمة Android موقعة بمفتاح debug؛ كلا الملفين مخصصان للاختبار وليسا إصدارًا نهائيًا. يتطلب التنزيل الوصول إلى مستودع GitHub الخاص.
