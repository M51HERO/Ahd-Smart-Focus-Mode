# العهد / The Covenant

Smart Focus Mode — هاتف يحرس وحاسوب يدير المهام عبر الشبكة المحلية، دون حسابات أو خدمة سحابية للمنتج.

المشروع قيد التطوير. يظل [CI #47](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/50977766688) على commit b2e14eb35c02e5ecf7b76ffa00590fefb5d58152 آخر تشغيل أخضر بالكامل: اجتاز البناء واختبارات التشغيل على Android API 29 و36 وWindows واختبارات Python، وسجّل API 29 و36 عدد 15 اختبارًا ناجحًا لكل منهما بلا إخفاق. فشل [CI #48](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/50979689895) على eab3412bd3f650eaaf5a57e4068c3b2607e9a534 في اختبار واحد على API 36: لم يظهر إشعار خدمة الحارس خلال مهلة 10 ثوانٍ (14/15 ناجحة)؛ واجتازت وظائف API 29 وWindows وPython وبناء Android. يجري [CI #49](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/50983566330) على 977471d5812b5d1032c6f9fa694d0c2eb07f7542، ولم يتحقق هذا التغيير بعد. لا تعتبر حزم #48 مؤهلة للنشر. حراسة الوجه الفعلية، واقتران التطبيقين، وتجربة الأجهزة والقبول الميداني لم تكتمل؛ لذلك لا يوجد إصدار نهائي.

- [خريطة المشروع ونطاقه ومعايير القبول](PROJECT_MAP.md)
- [سجل القرارات](docs/DECISIONS.md)
- [حالة التحقق والأدلة](docs/M1_VERIFICATION.md)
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

افتح تشغيل CI الناجح المطابق للنسخة المرادة، ثم قسم **Artifacts**. تحتوي `Covenant-android` على `Covenant-android.apk`، وتحتوي `Covenant-windows` على `Covenant-windows.zip`. فك حزمة Windows كاملة ثم شغّل `Covenant.exe`. أدلة التشغيل في artifacts منفصلة. قد يتطلب تنزيل artifacts تسجيل الدخول إلى GitHub، وهي مؤقتة وليست قناة الإصدار النهائي.
