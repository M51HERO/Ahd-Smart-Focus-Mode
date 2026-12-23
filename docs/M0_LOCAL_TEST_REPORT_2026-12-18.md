# تقرير اختبار M0 في البيئة المحلية — 2026-12-18

**آخر تحديث:** 2026-12-19

## الحالة

**الحالة الإجمالية: BLOCKED / غير مكتمل.** اجتاز تطبيق Windows سابقًا فحص الإقلاع والـlistener المحلي، لكن تعذر بناء المشروع دون .NET SDK. فُحص APK محليًا وثُبتت بصمته وتوقيعه وبياناته؛ لم يُثبّت أو يُشغّل على Android لعدم وجود جهاز ADB أو صورة نظام/AVD. لا تمثل النتائج اجتياز بوابة M0؛ اختبار الهاتف الفعلي وHyperOS والوصول عبر الشبكة المنزلية ما زال مطلوبًا.

## البناء والحزم

- تشغيل CI رقم 7، commit `93632be`؛ بنى الحزمتين ونشرهما، ولا يشغّل مجموعة اختبارات آلية.
- `Covenant-windows.zip` — SHA-256: `1A96BF2FC469F1D8C3D731F4310388B7413EAFC0DFF26E52BA4EC007ED9735D3`
- `Covenant-android.zip` — SHA-256: `E6E2DFB3FB26F717153CF8236BA56AD1C54F0B1A6E3BF77ADBFB6D5A1DD91461`
- `Covenant-android.apk` — SHA-256: `8B790D6E666ACDFA8CD5A3E5EF301F4786C2B9E05FE95619F7CB2B1C7A14692D`
- بيانات APK: الحزمة `com.example.smartfocus.test`، الإصدار `0.1.0`، `minSdk 29` و`targetSdk 36`. تحقق توقيع APK محليًا (v2)، ببصمة شهادة debug `90c092e71d2cf0e61e4117128943b25cfd1eef22e3093c37704f5bed48ca5b8f`.
- لا يحتوي المستودع على مشروع اختبارات منفصل أو حلّ لـ`dotnet test`. أُعيد تشغيل `dotnet build windows\SmartFocus.Test.csproj --no-restore` في 2026-12-19، لكنه لم يبدأ لأن الجهاز لا يحتوي .NET SDK (`No .NET SDKs were found`)؛ يتوفر runtime فقط.

## Windows

- نجح تشغيل `SmartFocus.Test.exe` من حزمة Windows.
- اختيرت واجهة Wi-Fi خاصة بعنوان `192.168.1.101`؛ بدأ التطبيق مستمع TCP على `192.168.1.101:55381` بعد إضافة قاعدة جدار ناري واردة ومقيدة إلى `Private` و`LocalSubnet`.
- أعاد طلب محلي HTTP 200 والنص `M0-OK`.
- فحص لاحق أكد عدم وجود عملية تستمع على المنفذ 55381.
- قاعدة `Covenant M0 temporary TCP 55381` ما زالت موجودة وفق `netsh`: مفعلة، واردة، TCP، Profile=`Private`، RemoteIP=`LocalSubnet`، Action=`Allow`. محاولة حذفها السابقة لم تنجح لاحتياجها صلاحية إدارية. يجب حذفها بعد استعادة صلاحية الإدارة.
- لم يُختبر وصول هاتف أو جهاز آخر على الشبكة. فحص HTTP المحلي لا يثبت نجاح firewall من طرف إلى طرف.
- المضيف: Windows 10 Pro، 22H2، build `19045.7943`. حالة ESU لم تُتحقق.
- شاشة التطبيق توضح أن حزمة M0 لا توفر pairing أو خدمة الشبكة الخاصة بالمنتج؛ المستمع أداة تشخيص فقط.

## Android

- فُحص APK الموجود في `%TEMP%\Covenant-android.apk` في 2026-12-19. بصمة SHA-256 المحسوبة هي `8B790D6E666ACDFA8CD5A3E5EF301F4786C2B9E05FE95619F7CB2B1C7A14692D`، مطابقة للقيمة المسجلة أعلاه. تحقّق `apksigner` من التوقيع؛ بصمة شهادة debug هي `90c092e71d2cf0e61e4117128943b25cfd1eef22e3093c37704f5bed48ca5b8f`. أكد `aapt dump badging` الحزمة `com.example.smartfocus.test`، الإصدار `0.1.0`، `minSdk 29`، `targetSdk 36`، وأذونات الإشعارات وخدمة foreground وwake lock وغيرها. هذه فحوص ساكنة فقط؛ لم يُثبّت APK أو يُشغّل.
- أدوات Android Emulator وADB موجودة، كما توجد منصتا SDK `android-35` و`android-37.0` وأدوات build-tools `35.0.0` و`36.0.0`. لا توجد مجلدات system image أو AVD. أظهر `adb devices -l` قائمة أجهزة فارغة.
- أداة command-line tools الرسمية موجودة تحت `C:\Users\okile\AppData\Local\Android\Sdk\cmdline-tools\latest`، لكنها تحاول bootstrap لأداة Android CLI ثم يفشل التنزيل باتصال مُعاد ضبطه. جرت محاولة تنزيل أرشيف Google الرسمي السابق للإصدار الحالي إلى مجلد مؤقت كي يتوفر `sdkmanager` التقليدي؛ لم تُنفذ المحاولة لأن مراجعة التنفيذ التلقائي لم تكتمل. لذلك لم يُثبّت system image أو AVD.
- لذلك لم تُنفذ اختبارات الإشعارات، Device Admin و`lockNow()`، التهدئة، heartbeat، إزالة Recents، WorkManager، force-stop، المنطقة الزمنية، أو إعادة التشغيل.
- محاكي AOSP، إن جُهّز، لا يثبت سلوك Xiaomi/HyperOS أو الوصول الحقيقي من هاتف على الشبكة.

## ما تبقى لإكمال M0

1. توفير أداة تنزيل Android SDK قابلة للتشغيل، ثم تثبيت صورة نظام وإنشاء AVD وتشغيل سيناريوهات Android العامة.
2. حذف قاعدة جدار Windows المؤقتة من جلسة إدارية.
3. استكمال ما يتطلب الهاتف المدعوم: اختبارات HyperOS وDevice Admin وإعادة التشغيل والوصول إلى listener عبر الشبكة المنزلية، وتسجيل حالة ESU من إعدادات Windows.

