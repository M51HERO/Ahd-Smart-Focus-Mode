# سجل التحقق وحالة حزم الاختبار والإصدار

**آخر تحديث:** 2026-12-22. **الحالة:** حزم اختبار فقط؛ الإصدار النهائي محجوب.

## مصدر الأدلة

اجتاز CI #60 بتاريخ 2026-12-22 على commit a3281056a8522a92d3c32489a370a08d0b3eef26 جميع وظائف workflow. شمل ذلك اختبارات Python، وبناء واختبارات Android JVM، وبناء ونشر وتشغيل Windows، وتشغيل Android على API 29 و36. أثبتت سجلات المحاكي تشغيل الاختبارات العشرين الحالية في كل مستوى API بلا تخطٍ أو فشل. بعد نجاح الوظائف المطلوبة، تحققت وظيفة نشر الحزم من تنزيل ملفات هذا التشغيل، وعدم فراغها، ومطابقة نسخها staged byte-for-byte، ثم نشرت حزمتَي الاختبار. [تشغيل CI #60](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51078922249).

اجتاز CI #61 أيضًا كل الوظائف على commit 9e1d63cd8f98de1330e3fd608ea583cff7d62b48 بعد تحديث ملفات الحالة، بما فيها اختبارا API 29 و36 وبوابة نشر الحزم. [تشغيل CI #61](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51084825313). تبقى روابط وبصمات الحزم المسجلة هنا من CI #60، الذي كان مصدر بيانات هذا التحديث.

اجتاز CI #62 كل الوظائف على commit c709ca95fc069c80a4a57c93402eb6dc2a2034e8: 20/20 اختبار Android على API 29 و36 بلا تخطٍّ أو فشل، ونجاح بناء Android/JVM وWindows/runtime وPython، ثم نشر حزمتَي الاختبار. [تشغيل CI #62](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437). هذه الأدلة تسبق تعديل عقد القالب modelContractId؛ يلزم تشغيل CI تالٍ لتأكيد ذلك التغيير.

| حزمة أو دليل CI #62 | Artifact ID | SHA-256 للأرشيف |
|---|---:|---|
| حزمة Android للاختبار [Covenant-android-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17560309867) | 17560309867 | fa59122efbfd1779c941e1d183c027290dcbb95019e996627f4c5e4d6bebed8c |
| حزمة Windows للاختبار [Covenant-windows-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17562088158) | 17562088158 | 54471f671479d356dd1dd5c4c356ca7d7ad8191ca888eed5415f41230a5403a6 |
| نتائج Android runtime [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17560374745) | 17560374745 | 946d07e178e2af25e5d1748419c354f8e099bc74ea2465e8fb7b3c41e62725d9 |
| نتائج Android runtime [API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17563000467) | 17563000467 | f073df2a94ce6e75c8974f65184ed6a62e1d1a67c28cf05ce54c07a4ce6330c1 |
| Android JVM tests [evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17558714758) | 17558714758 | 0376bb8b911c9a72fc72c7570821c8866ab6f480118a9217f98808d1f47aefee |
| Python [protocol evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17560013905) | 17560013905 | 7dbf31e19ef76cebe8a02367ee94c88f5a466832bb679a42b67222c3a7f309c2 |
| Windows runtime [evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17560537723) | 17560537723 | 9a788464e1152ece2a7724007234f4ecda252f705a056451f17d0f9ca8ee09bc |

| حزمة أو دليل CI #60 | Artifact ID | SHA-256 للأرشيف |
|---|---:|---|
| حزمة Android للاختبار [Covenant-android-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51078922249/artifacts/17556567611) | 17556567611 | 8255769336d79b2a82e6de3b6b9c05c534800a4cb54430f4f191fb4d38f4bde5 |
| حزمة Windows للاختبار [Covenant-windows-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51078922249/artifacts/17555554248) | 17555554248 | 73f6f9c8c3a1d41de299970dcf80050e6cf13f0686f89b8196692841381f1c18 |
| نتائج Android runtime [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51078922249/artifacts/17556924100) | 17556924100 | d9f0f207ccb147d8b156403bea965a0ad318540545cfc6b3004c767cb7b7a4e7 |
| نتائج Android runtime [API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51078922249/artifacts/17557891283) | 17557891283 | 0aa5bed74055d74995151cdd8558788e6301cd0538b93c223e117a5544c0f95b |
| Android JVM tests [evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51078922249/artifacts/17556117420) | 17556117420 | 294a47d526ce1aeac8aec3550ae89a322da09e8ba32125c5d805d3425ef30924 |
| مرجع Python [protocol evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51078922249/artifacts/17554837459) | 17554837459 | b7ab8d3f922926892553478e62555cbb28a9eecc0402f150d37d69bcf5894d61 |
| Windows runtime [evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51078922249/artifacts/17554084250) | 17554084250 | f2c09117f5d2dc37cea4699b967b10b8a1f5d2ac376a80a775ced047a5c5e52a |

تتحقق بوابة Android في CI #62 من 20 اختبار instrumentation: GuardianRuntimeTest (9)، وPairingCredentialStoreTest (5)، وFaceIdentityStoreTest (3)، وFaceModelArtifactsTest (3). أظهرت سجلات API 29 و36 20/20 و0 skipped و0 failed لكل مستوى. أضيف بعد #62 اختبار رابع لـFaceIdentityStoreTest للتحقق من رفض تبديل عقد النموذج؛ ينتظر CI التالي لتأكيد إجمالي 21 اختبارًا. سجلات المحاكيات المحلية .ci-api29.zip و.ci-api36.zip قديمة ولا تعد دليلًا بديلًا: تقرير API 29 فيها يحتوي 8 اختبارات فقط، وتقرير API 36 يحتوي 8 اختبارات منها فشل واحد.

في CI #62 نُشرت أحدث حزم الاختبار المسجلة هنا باسمَي Covenant-android-test وCovenant-windows-test بعد نجاح جميع الوظائف السابقة. تحتوي الحزم على SHA256SUMS لبصمة التطبيق وBUILD-METADATA.txt لرقم التشغيل والـcommit المصدر. تنتهي صلاحية الحزم والأدلة في 2027-03-22. هذه حزم اختبار من فرع التطوير؛ workflow لا ينشئ GitHub Release ولا حزمًا نهائية.

## التحقق المحلي

- python -m unittest discover -s protocol/tests -v: نجح 12/12.
- python -m unittest discover -s .github/scripts -p test_*.py -v: نجح 4/4، بما فيها حالات التقرير الكامل والناقص والفاشل والمتخطى.
- تم تحليل YAML للـworkflow والتحقق من whitespace قبل الدفع؛ اجتاز workflow الفعلي جميع وظائف CI #57 و#58 و#59.
- لا يمكن تنفيذ بناء Android محليًا في هذه البيئة لعدم توفر Gradle وADB في PATH.
- لا يمكن تنفيذ بناء/نشر Windows محليًا: المضيف لديه .NET runtime 10.0.11 لكنه لا يملك .NET SDK.

## حالة التحقق الميداني وبوابات الإصدار

لم يُسجل اختبار ميداني كامل M0 على الهاتف والحاسوب. قالب الخطوات والنتائج في [M0_DEVICE_TEST.md](M0_DEVICE_TEST.md). توجد ملاحظة محلية غير متتبعة مؤرخة 2026-12-18 تسجل اختبارًا جزئيًا لحزمة Windows قديمة وفحصًا محليًا للمستمع؛ لم يُختبر هاتف أو اتصال LAN من الهاتف، ولم يُشغّل APK على Android. لا تمثل تلك الملاحظة قبولًا للحزمة الحالية. وتذكر أن قاعدة جدار ناري مؤقتة لـTCP/55381 ربما بقيت على جهاز Windows بعد فشل حذفها دون صلاحية إدارية؛ لم يُتحقق من حالتها الحالية ضمن هذا العمل.

قبول الوجه النهائي NOT RUN: التقاط الوجه والاستدلال من كاميرا Android والقفل التلقائي غير مكتملين، ولا يمكن تنفيذ معيار الوجه على APK الحالي. عند اكتمال التطبيق، تظل الأهداف الميدانية: 100 مقارنة مالك؛ 50 جلسة عبر خمسة ظروف، مع اكتشاف OWNER خلال خمس ثوانٍ في 95% على الأقل؛ و40 محاولة لشخصين آخرين بموافقتهما مع صفر أقفال خاطئة. الخطوات والأرقام في [M0_DEVICE_TEST.md](M0_DEVICE_TEST.md) و[PROJECT_MAP.md](../PROJECT_MAP.md).

توجيه المستخدم بتاريخ 2026-12-22: لا تُستخدم أوزان YuNet/SFace إلا بعد اعتماد الترخيص ومصدر بيانات التدريب. لا تُضمّن الأوزان أو يُفعّل الاستدلال والقفل التلقائي قبل حسم ذلك.

كما أن pairing والمزامنة الفعلية بين Android وWindows غير مكتملين؛ BridgeCore غير مربوط بتطبيق WPF ولا يوجد تدفق Android مثبت للشهادة وتطبيق ذري للحالة. لا يعد CI أو إعادة نشر حزم الاختبار دليلًا على هذا التكامل. لذلك يظل الإصدار النهائي محجوبًا حتى استكمال M2 وM4، واجتياز اختبارات الأجهزة المطلوبة، وتسجيل قبول ميداني ناجح، وتجهيز توقيعات وحزم الإصدار.
