# العهد / The Covenant

Smart Focus Mode — هاتف يحرس وحاسوب يدير المهام عبر الشبكة المحلية، دون حسابات أو خدمة سحابية للمنتج.

المشروع قيد التطوير. اجتازت [CI #34](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/50797426680) اختبارات البناء والتشغيل الآلي على Android API 29/36 وWindows. الحزم الحالية مرشحة للاختبار فقط؛ حراسة الوجه والاقتران الفعلي والتحقق الميداني لم تكتمل، لذلك لا يوجد إصدار نهائي.

- [خريطة المشروع ونطاقه ومعايير القبول](PROJECT_MAP.md)
- [سجل القرارات](docs/DECISIONS.md)
- [حالة التحقق والأدلة](docs/M1_VERIFICATION.md)
- [مواصفة التصميم](docs/DESIGN_SYSTEM.md)
- [مواصفة البروتوكول قبل M4](protocol/PROTOCOL_V1.md)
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

افتح تشغيل CI الناجح المطابق للنسخة المرادة، ثم قسم **Artifacts**. تحتوي `Covenant-android` على `Covenant-android.apk`، وتحتوي `Covenant-windows` على `Covenant-windows.zip`. فك حزمة Windows كاملة ثم شغّل `Covenant.exe`. أدلة التشغيل في artifacts منفصلة. قد يتطلب تنزيل artifacts تسجيل الدخول إلى GitHub، وهي مؤقتة وليست قناة الإصدار النهائي.
