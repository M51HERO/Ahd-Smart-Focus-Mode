# العهد / The Covenant

Smart Focus Mode — هاتف يحرس وحاسوب يدير المهام عبر الشبكة المحلية، دون حسابات أو خدمة سحابية للمنتج.

المشروع قيد التطوير. اجتاز [CI #57](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51061613526) بتاريخ 2026-12-22 جميع الاختبارات على commit 82dae1022a5d3492547cbf20c093feadc6002135: Android API 29 و36 (20/20 لكل منهما)، وبناء Android، ونشر/تشغيل Windows مع BridgeCore smoke، ومرجع Python، ثم نشر حزمتي Covenant-android-test وCovenant-windows-test بعد نجاح الوظائف السابقة. هذه حزم اختبار من فرع التطوير وليست حزم إصدار نهائي. حراسة الوجه الفعلية، واقتران التطبيقين، وتجربة الأجهزة والقبول الميداني لم تكتمل؛ لذلك لا يوجد إصدار نهائي. تفاصيل الأدلة والتنزيل في [سجل التحقق الحالي](docs/VALIDATION_AND_RELEASE_STATUS.md).

- [خريطة المشروع ونطاقه ومعايير القبول](PROJECT_MAP.md)
- [سجل القرارات](docs/DECISIONS.md)
- [حالة التحقق والأدلة](docs/M1_VERIFICATION.md)
- [سجل التحقق الحالي وحالة حزم الاختبار والقبول الميداني](docs/VALIDATION_AND_RELEASE_STATUS.md)
- [مواصفة التصميم](docs/DESIGN_SYSTEM.md)
- [مواصفة البروتوكول وحالة التكامل M4](protocol/PROTOCOL_V1.md)
- [اختبار M0 الميداني وقالب النتائج](docs/M0_DEVICE_TEST.md)

## البناء والتحقق

يشغّل [GitHub Actions](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/workflows/m0-build.yml) البناءين واختبارات مرجع Python وتشغيل Android على API 29 و36 وواجهة Windows. يثبت workflow إصدارات SDK المطلوبة، ويستخدم Temurin 17 لـAndroid.

لإعادة التنفيذ بعد تثبيت أدوات البناء والإصدارات المحددة في الخريطة:

```text
python -m unittest discover -s protocol/tests -v
python -m unittest discover -s .github/scripts -p "test_*.py" -v
gradle --no-daemon -p android :app:assembleDebug
gradle --no-daemon -p android :app:connectedDebugAndroidTest
python .github/scripts/verify_android_results.py
dotnet publish windows/SmartFocus.Test.csproj --configuration Release --runtime win-x64 --self-contained true --output artifacts/Covenant-windows
```

اختبار Android يحتاج محاكيًا مُشغّلًا. لا يستخدم workflow هاتف المستخدم. يُشغّل اختبار WPF المنشور بالأمر `Covenant.exe --smoke-test <مسار-تقرير-JSON>` على Windows.

## تنزيل الحزم التجريبية

افتح [CI #57](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51061613526) ثم قسم **Artifacts**. نزّل Covenant-android-test للحصول على Covenant-android.apk وملفي SHA256SUMS وBUILD-METADATA.txt، ونزّل Covenant-windows-test للحصول على Covenant-windows.zip وملفي التحقق نفسيهما. تنتهي صلاحية هذه artifacts في 2027-03-22. فك ZIP كاملًا ثم شغّل Covenant.exe. حزمة Android موقعة بمفتاح debug؛ كلا الملفين مخصصان للاختبار وليسا إصدارًا نهائيًا. يتطلب التنزيل الوصول إلى مستودع GitHub الخاص.
