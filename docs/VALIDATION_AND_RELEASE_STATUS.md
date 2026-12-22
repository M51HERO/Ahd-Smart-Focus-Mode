# سجل التحقق وحالة حزم الاختبار والإصدار

**آخر تحديث:** 2026-12-22. **الحالة:** حزم اختبار فقط؛ الإصدار النهائي محجوب.

## مصدر الأدلة

اجتاز CI #59 بتاريخ 2026-12-22 على commit 23ffd1f27c3bd879c7552dbc2f1d41f379e0dbbb جميع وظائف workflow. شمل ذلك اختبارات Python، وبناء واختبارات Android JVM، وبناء ونشر وتشغيل Windows، وتشغيل Android على API 29 و36. أثبتت سجلات المحاكي تشغيل الاختبارات العشرين الحالية في كل مستوى API بلا تخطٍ أو فشل. بعد نجاح الوظائف المطلوبة، تحققت وظيفة نشر الحزم من تنزيل ملفات هذا التشغيل، وعدم فراغها، ومطابقة نسخها staged byte-for-byte، ثم نشرت حزمتَي الاختبار. [تشغيل CI #59](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51072316208).

| حزمة أو دليل CI #59 | Artifact ID | SHA-256 للأرشيف |
|---|---:|---|
| حزمة Android للاختبار [Covenant-android-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51072316208/artifacts/17552814007) | 17552814007 | 15b153ff2bc35b4d6702cfe65bbe45778f3e4ed56e162d041586e59528b0e85f |
| حزمة Windows للاختبار [Covenant-windows-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51072316208/artifacts/17554970645) | 17554970645 | dcf7921134280e08354115f697e5e4d6959845aa47e025cf1883f8a64f5f8392 |
| نتائج Android runtime [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51072316208/artifacts/17554128280) | 17554128280 | c3af14e83069c35afde3c061b507d9e037d9e9daa00f0a6135531f4e4d1ab288 |
| نتائج Android runtime [API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51072316208/artifacts/17555315120) | 17555315120 | 9d9133d92c0f73f1cf3caecadaa1f85e8ad9be4b93b90d2e53750af485eb0320 |
| Android JVM tests [evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51072316208/artifacts/17554050115) | 17554050115 | 333845a64042e73d6f3ee9efec9f3a765c14a5d26920b402cb84581e2dfa0a6c |
| مرجع Python [protocol evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51072316208/artifacts/17552287401) | 17552287401 | e0ce57b149676581db3ce002de664f19688dfe944b18c2a3f9524e35dd6318e2 |
| Windows runtime [evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51072316208/artifacts/17552621913) | 17552621913 | ae6be1b604a64f6f7886d2f8cd98c787fa5c8be1e82428b85fa4f46bf942df5f |

تتحقق بوابة Android من 20 اختبار instrumentation: GuardianRuntimeTest (9)، وPairingCredentialStoreTest (5)، وFaceIdentityStoreTest (3)، وFaceModelArtifactsTest (3). أظهرت سجلات API 29 و36 20/20 و0 skipped و0 failed لكل مستوى. سجلات المحاكيات المحلية .ci-api29.zip و.ci-api36.zip قديمة ولا تعد دليلًا بديلًا: تقرير API 29 فيها يحتوي 8 اختبارات فقط، وتقرير API 36 يحتوي 8 اختبارات منها فشل واحد.

في CI #59 نُشرت حزم الاختبار باسمَي Covenant-android-test وCovenant-windows-test بعد نجاح جميع الوظائف السابقة. تحتوي الحزم على SHA256SUMS لبصمة التطبيق وBUILD-METADATA.txt لرقم التشغيل والـcommit المصدر. تنتهي صلاحية الحزم والأدلة في 2027-03-22. هذه حزم اختبار من فرع التطوير؛ workflow لا ينشئ GitHub Release ولا حزمًا نهائية.

## التحقق المحلي

- python -m unittest discover -s protocol/tests -v: نجح 12/12.
- python -m unittest discover -s .github/scripts -p test_*.py -v: نجح 4/4، بما فيها حالات التقرير الكامل والناقص والفاشل والمتخطى.
- تم تحليل YAML للـworkflow والتحقق من whitespace قبل الدفع؛ اجتاز workflow الفعلي جميع وظائف CI #57 و#58 و#59.
- لا يمكن تنفيذ بناء Android محليًا في هذه البيئة لعدم توفر Gradle وADB في PATH.
- لا يمكن تنفيذ بناء/نشر Windows محليًا: المضيف لديه .NET runtime 10.0.11 لكنه لا يملك .NET SDK.

## حالة التحقق الميداني وبوابات الإصدار

لم يُسجل اختبار ميداني كامل M0 على الهاتف والحاسوب. قالب الخطوات والنتائج في [M0_DEVICE_TEST.md](M0_DEVICE_TEST.md). توجد ملاحظة محلية غير متتبعة مؤرخة 2026-12-18 تسجل اختبارًا جزئيًا لحزمة Windows قديمة وفحصًا محليًا للمستمع؛ لم يُختبر هاتف أو اتصال LAN من الهاتف، ولم يُشغّل APK على Android. لا تمثل تلك الملاحظة قبولًا للحزمة الحالية. وتذكر أن قاعدة جدار ناري مؤقتة لـTCP/55381 ربما بقيت على جهاز Windows بعد فشل حذفها دون صلاحية إدارية؛ لم يُتحقق من حالتها الحالية ضمن هذا العمل.

قبول الوجه النهائي NOT RUN: التقاط الوجه والاستدلال من كاميرا Android والقفل التلقائي غير مكتملين، ولا يمكن تنفيذ معيار الوجه على APK الحالي. عند اكتمال التطبيق، تظل الأهداف الميدانية: 100 مقارنة مالك؛ 50 جلسة عبر خمسة ظروف، مع اكتشاف OWNER خلال خمس ثوانٍ في 95% على الأقل؛ و40 محاولة لشخصين آخرين بموافقتهما مع صفر أقفال خاطئة. الخطوات والأرقام في [M0_DEVICE_TEST.md](M0_DEVICE_TEST.md) و[PROJECT_MAP.md](../PROJECT_MAP.md).

كما أن pairing والمزامنة الفعلية بين Android وWindows غير مكتملين؛ BridgeCore غير مربوط بتطبيق WPF ولا يوجد تدفق Android مثبت للشهادة وتطبيق ذري للحالة. لا يعد CI أو إعادة نشر حزم الاختبار دليلًا على هذا التكامل. لذلك يظل الإصدار النهائي محجوبًا حتى استكمال M2 وM4، واجتياز اختبارات الأجهزة المطلوبة، وتسجيل قبول ميداني ناجح، وتجهيز توقيعات وحزم الإصدار.
