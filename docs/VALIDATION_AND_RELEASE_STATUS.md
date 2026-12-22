# سجل التحقق وحالة حزم الاختبار والإصدار

**آخر تحديث:** 2026-12-22. **الحالة:** حزم اختبار فقط؛ الإصدار النهائي محجوب.

## مصدر الأدلة

اجتاز CI #57 على commit 82dae1022a5d3492547cbf20c093feadc6002135 في 2026-12-22 بناء Android، واختبار مرجع Python، ونشر/تشغيل Windows مع BridgeCore smoke، وتشغيل Android على API 29 و36. تحقق مدقق النتائج من الاختبارات العشرين المطلوبة في كل API بلا فشل أو تخطٍ. بعد نجاح هذه الوظائف، نجحت وظيفة نشر حزم الاختبار والتحقق من وجود الملفات ومطابقة النسخ staged. [تفاصيل تشغيل CI #57](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51061613526). أُجري CI #58 بعد تحديثات توثيقية فقط، واجتاز كل الوظائف نفسها ونشر حزم اختبار جديدة؛ لم تتغير ملفات التطبيق أو workflow منذ #57. هذه الأدلة على محاكيات ومشغلات مستضافة؛ لا تثبت القبول على هاتف المستخدم أو حاسوبه.

| حزم وأدلة CI #57 | Artifact ID | SHA-256 للأرشيف |
|---|---:|---|
| حزمة Android الاختبارية [Covenant-android-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51061613526/artifacts/17548484112) | 17548484112 | 9abf39d0f6d4f6077239c7dd56eb3104cfb78644d70f2ce60b255317431ca00d |
| حزمة Windows الاختبارية [Covenant-windows-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51061613526/artifacts/17548479228) | 17548479228 | d4e5ff40a8adcb771dc6b74a3d6b97dd107b62a3fea39a544b19677a09ca5cd0 |
| تقرير تشغيل [Windows](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51061613526/artifacts/17548920432) | 17548920432 | ac80425192b05246b13bedfd538f992f474864245cce21a1011008b85de1d9b8 |
| Android runtime [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51061613526/artifacts/17550430969) | 17550430969 | 6dc9291c27925cced6c4af7be2843ec781be457a7a7e848467f60e0234ca700f |
| Android runtime [API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51061613526/artifacts/17548494279) | 17548494279 | 3f155b79ea3997186dfdda193b97e19c45989a6da6e63e78f48e9f28a2e6f0d5 |
| Android JVM unit-test [results](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51061613526/artifacts/17547168869) | 17547168869 | 7cb35ebac742aeddacc18dfe79dc40cc1b998653eb98fd3efb32def5b2ca528a |
| Python protocol simulation [evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51061613526/artifacts/17548198088) | 17548198088 | bca0dd8f82082a8e16fc3bb119644b81bd50af173c1c38ca4c3adade1d770260 |

يتحقق المدقق من 20 اختبار instrumentation عبر GuardianRuntimeTest (9)، وPairingCredentialStoreTest (5)، وFaceIdentityStoreTest (3)، وFaceModelArtifactsTest (3). في CI #57 اجتاز API 29 و36 كل هذه الحالات، وسجّل كل تقرير 0 skipped و0 failed. سجلات .ci-api29.zip و.ci-api36.zip المحلية قديمة ولا تعد دليلًا بديلًا: تقرير API 29 فيها يحتوي 8 اختبارات فقط، وتقرير API 36 يحتوي 8 اختبارات منها فشل واحد.

نجحت وظيفة test-packages في CI #57 بعد نجاح كل الوظائف المطلوبة. حمّلت APK وZIP من التشغيل نفسه، تحققت من وجودهما، أعادت نسخهما byte-for-byte، ثم نشرت الاسمين Covenant-android-test وCovenant-windows-test. داخل كل حزمة ملف SHA256SUMS لبصمة ملف التطبيق وBUILD-METADATA.txt لرقم التشغيل والـcommit المصدر. تنتهي صلاحية artifacts في 2027-03-22. هذه وظيفة نشر حزم اختبار ولا تنشئ إصدار GitHub أو حزمة نهائية.

## التحقق المحلي الحالي

- python -m unittest discover -s protocol/tests -v: نجح 12/12.
- python -m unittest discover -s .github/scripts -p "test_*.py" -v: نجح 4/4، بما فيها حالات التقرير الكامل والناقص والفاشل والمتخطى.
- تم تحليل YAML للـworkflow بعد إضافة وظيفة حزم الاختبار وبيانات provenance. كما اجتاز workflow التشغيل الفعلي في CI #57.
- لم يمكن تشغيل بناء Android محليًا لأن Gradle وADB غير متاحين في PATH.
- لم يمكن تشغيل بناء/نشر Windows محليًا: المضيف يملك .NET runtime 10.0.11 لكنه لا يملك .NET SDK.

تشغيل CI #57 هو دليل البناء والنشر الآلي الحالي. لا تُمثّل نتيجة اختبارات Python المحلية بديلًا عن التشغيل الكامل، وسجلات المحاكيات المحفوظة في مساحة العمل أقدم من اختبارات المصدر الحالية.

## حالة التحقق الميداني وبوابات الإصدار

لم يُسجل اختبار ميداني كامل M0 على الهاتف والحاسوب. قالب الخطوات والنتائج في [M0_DEVICE_TEST.md](M0_DEVICE_TEST.md). توجد في مساحة العمل ملاحظة محلية غير متتبعة بتاريخ 2026-12-18 تسجل تشغيلًا جزئيًا لحزمة Windows قديمة وفحصًا محليًا للمستمع؛ لم يُختبر هاتف أو اتصال LAN من الهاتف، ولم يُشغّل APK على Android. لا تمثل تلك الملاحظة قبولًا للحزمة الحالية. كما تذكر أن قاعدة جدار ناري مؤقتة لـTCP/55381 ربما بقيت على جهاز Windows بعد فشل حذفها دون صلاحية إدارية؛ لم يُتحقق من حالتها الحالية ضمن هذا العمل.

قبول الوجه النهائي NOT RUN: دورة التقاط الوجه والاستدلال من الكاميرا والقفل التلقائي غير مكتملة، ولا يمكن تنفيذ معيار الوجه على APK الحالي. عند اكتمالها، تظل الأهداف الميدانية: 100 مقارنة مالك، و50 جلسة عبر خمسة ظروف مع OWNER خلال خمس ثوانٍ في 95% على الأقل، و40 محاولة لشخصين آخرين بموافقتهما مع صفر أقفال خاطئة. تفاصيل الخطوات والأرقام في docs/M0_DEVICE_TEST.md وPROJECT_MAP.md.

كما يبقى pairing والمزامنة الفعلية بين Android وWindows غير مكتملين؛ BridgeCore غير مربوط بتطبيق WPF ولا يوجد تدفق Android مثبت للشهادة وتطبيق ذري للحالة. لا يعد CI أو إعادة نشر حزم الاختبار دليلًا على هذا التكامل. لذلك يظل الإصدار النهائي محجوبًا حتى استكمال M2 وM4، وإجراء اختبارات الأجهزة المطلوبة، وتوثيق قبول ميداني ناجح، وتجهيز التوقيعات والحزم النهائية.
