# العهد / The Covenant

Smart Focus Mode — هاتف يحرس وحاسوب يدير المهام عبر الشبكة المحلية، دون حسابات أو خدمة سحابية للمنتج.

المشروع قيد التطوير. آخر حزم اختبار منشورة جاءت من CI #62 بتاريخ 2026-12-22؛ وهي أقدم من تغييرات `modelContractId` الحالية. في CI #63، تقارير XML التي نُزّلت والتحقق منها ببصمات SHA-256 لكل من API 29 و36 تسجل 21 اختبارًا، وفشلًا واحدًا، و0 أخطاء أو اختبارات متخطاة؛ والاختبار الفاشل في كليهما هو `faceUiKeepsEnrollmentAndVerificationDisabledUntilPipelineIsReady`. انتهى Gradle بالرمز 1. فشلت خطوات تشغيل المحاكي نفسها وتُخطيت خطوات التحقق، ولا تمثل تلك الأسباب وحدها تفسير فشل التشغيل في ضوء تقارير الاختبارات. لم تُنشر حزم حالية تشمل تغييرات `modelContractId`، ولم يحدث قبول ميداني. في CI #64 منعت حصة تخزين GitHub Actions رفع الأدلة، فلم تُشغّل اختبارات Android runtime ولم تُنشر حزم جديدة. حراسة الوجه الفعلية، واقتران التطبيقين ومزامنتهما، واختبار الأجهزة والقبول الميداني لم تكتمل؛ لذلك يظل الإصدار النهائي محجوبًا. تفاصيل الأدلة في [سجل التحقق الحالي](docs/VALIDATION_AND_RELEASE_STATUS.md).

- [خريطة المشروع ونطاقه ومعايير القبول](PROJECT_MAP.md)
- [سجل القرارات](docs/DECISIONS.md)
- [حالة التحقق والأدلة](docs/M1_VERIFICATION.md)
- [سجل التحقق الحالي وحالة حزم الاختبار والقبول الميداني](docs/VALIDATION_AND_RELEASE_STATUS.md)
- [تقييم RetinaFace/AdaFace والترخيص وتكافؤ المنصتين](docs/FACE_MODEL_EVALUATION_2026-12-22.md)
- [مواصفة التصميم](docs/DESIGN_SYSTEM.md)
- [مواصفة البروتوكول وحالة التكامل M4](protocol/PROTOCOL_V1.md)
- [اختبار M0 الميداني وقالب النتائج](docs/M0_DEVICE_TEST.md)

## البناء والتحقق

يشغّل [GitHub Actions](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/workflows/m0-build.yml) البناءين واختبارات مرجع Python وتشغيل Android على API 29 و36 وواجهة Windows. يثبت workflow إصدارات SDK المطلوبة، ويستخدم Temurin 17 لـAndroid.

لإعادة التنفيذ بعد تثبيت أدوات البناء والإصدارات المحددة في الخريطة:

    python -m unittest discover -s protocol/tests -v
    python -m unittest discover -s .github/scripts -p test_*.py -v
    gradle --no-daemon -p android :app:assembleDebug
    gradle --no-daemon -p android :app:connectedDebugAndroidTest
    python .github/scripts/verify_android_results.py
    dotnet publish windows/SmartFocus.Test.csproj --configuration Release --runtime win-x64 --self-contained true --output artifacts/Covenant-windows

اختبار Android يحتاج محاكيًا مُشغّلًا. لا يستخدم workflow هاتف المستخدم. يُشغّل اختبار WPF المنشور بالأمر Covenant.exe --smoke-test <مسار-تقرير-JSON> على Windows.

بعد إتاحة تعديل workflow المحلي على GitHub، يستخدم التحقق دون رفع ملفات الخيار `validation_only: true`. لنشر حزم اختبار جديدة، حرّر سعة تخزين GitHub Actions وابدأ تشغيل نشر كاملًا مع `validation_only: false`؛ لا تكفي إعادة الوظائف الفاشلة وحدها بعد انتهاء ملفات التجهيز وصلاحيتها يوم واحد. راجع [سجل التحقق](docs/VALIDATION_AND_RELEASE_STATUS.md).

## تنزيل الحزم التجريبية

من [CI #62](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437)، نزّل [Covenant-android-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17560309867) للحصول على Covenant-android.apk وملفي SHA256SUMS وBUILD-METADATA.txt، ونزّل [Covenant-windows-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17562088158) للحصول على Covenant-windows.zip وملفي التحقق نفسيهما. تنتهي صلاحية الحزم في 2027-03-22. فك ZIP كاملًا ثم شغّل Covenant.exe. حزمة Android موقعة بمفتاح debug؛ كلا الملفين مخصصان للاختبار وليسا إصدارًا نهائيًا. يتطلب التنزيل الوصول إلى مستودع GitHub الخاص.
