# سجل التحقق وحالة حزم الاختبار والإصدار

**آخر تحديث:** 2026-12-31 بالتوقيت المحلي. **الحالة:** حزم اختبار فقط؛ الإصدار النهائي محجوب.

## التحقق المحلي لبناءات الاختبار

- قبل #98 نجح بناء APK التجريبي وحزمة اختبارات الأجهزة وتجميع Kotlin لوضع release. نجح 83 اختبار JVM و12 اختبار بروتوكول و14 اختبار Python لأدوات التحقق، منها 10 لحساب مؤشرات الوجه بمدخلات اصطناعية. يشمل ذلك إلغاء توصية قيد التحليل عند اكتمال المطلوب وعودة الأهلية عند منتصف الليل المحلي. لا تقيس هذه الأعداد دقة التعرّف.
- تطلّب #98 نجاح 42 اختبار Android لكل مستوى، منها اختبارات ترقية إعدادات المهل والتأجيل والإلغاء وسلوك الساعة والإيقاف من الإشعار. لم يتوفر جهاز أو محاكي محلي لتشغيلها. نتائج محاكي GitHub أدناه.
- نجح تقرير تشغيل WPF المحلي بتاريخ 30 ديسمبر 2026 الساعة 19:02 UTC في 129 فحصًا، منها تسميات قارئ الشاشة والتنقل في الاتجاهين داخل الإعدادات بالعربية والإنجليزية وبعد تبديل اللغة. استُخدمت قاعدة مهام مؤقتة. هذا فحص آلي وليس قبولًا يدويًا أو إثبات دعم Windows 10.
- قبل #99 نجح 88 اختبار JVM و26 اختبار Python محليًا، وبناء APK الاختبار وحزمة اختبارات الأجهزة وتجميع Kotlin لوضع release. تحقّق فحص الحزمة من نصّي الترخيص وغياب الأوزان. لم تُستخدم بيانات وجه فعلية.
- بعد #99 نجح 97 اختبار JVM، منها تسعة اختبارات لمسار الحراسة بمحرك اصطناعي، و26 اختبار Python. نجح بناء APK وحزمة اختبار Android وتجميع Kotlin لوضع release. تأكدنا من وجود نصّي الترخيص وغياب الأوزان في APK. لم تُستخدم كاميرا أو أوزان فعلية ولم يُقفل جهاز.
- بعد #100 نجح 106 اختبارات JVM منها 7 للمحاكاة و8 لمسار SFace، و26 اختبار Python. نجح بناء APK التجريبي وحزمة اختبارات Android وتجميع Kotlin لوضع release. تحقّقنا من غياب منطق المحاكاة ونصوصها في فئات الإنتاج، ومن وجود نصّي الترخيص دون أوزان في APK. طابقت [مدخلات SFace الاصطناعية](ANDROID_FACE_M2_STATUS.md#sface-input) مرجع OpenCV في 1,199 حالة، ولم تُقَس دقّة التعرّف.
- بعد #101 نجح 107 اختبارات JVM على Windows، منها [تبادل Kotlin و‎.NET‎](../protocol/PROTOCOL_V1.md#bridge-interop) باستخدام SQLite مؤقتة، و27 اختبار Python. نجح بناء طرف الاختبار وحزمتي Android للتطوير والاختبارات وتجميع Kotlin لوضع release. بقيت المحاكاة خارج منطق الإنتاج، وطابقت مراجع OpenCV الاصطناعية الست القيم المتوقعة.
- **المتبقي برمجيًا:** الانتقال من تجربة الخدمة المجدولة المرتبطة بالإعفاء في debug إلى حراسة إنتاجية وقفل فعلي بعد اعتمادها. **الهاتف والحاسوب:** قبول الخدمة والكاميرا وسلوك الفتح والوقت والاقتران والمزامنة على الشبكة المحلية وفق [دليل القبول](FIELD_ACCEPTANCE.md). **الحقوق:** اعتماد مصدر الأوزان وحقوق استخدامها وتوزيعها قبل تشغيلها أو تضمينها، ثم المعايرة والموافقة على أي تغيير للعتبة. **التوقيع:** يتطلب الإصدار مفتاح Android وشهادة توقيع Windows ومفتاحها ضمن بيئة توقيع معتمدة؛ توقيع debug ليس بديلًا. لا تحفظ الأسرار في المستودع.

## مصدر الأدلة

### مرشح الاختبار الحالي

نجحت الوظائف الست في [CI #102](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52984436665) بتاريخ 31 ديسمبر 2026 UTC للالتزام `9450465f24ec72867fb1b5fd3506eb01dd3fa8fc` على الفرع `codex/m0-android-ci`.

| حزمة CI #102 | SHA-256 لأرشيف GitHub |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52984436665/artifacts/18337359221) | `6ad5d92d599323a7b6e4d806b03ba3fbff1a76d84da9732431e183b3a255d59d` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52984436665/artifacts/18339020170) | `f6de4af4e6fe78ead29658325e2bab45fc85b4baa2c0d37f32d03ab94d81c6c9` |

تنتهي صلاحية الحزمتين في 2027-03-31 UTC. هاتان الحزمتان لاختبار التطوير. تبقى [تجربة الاقتران الأولى](FIELD_ACCEPTANCE.md#m4-first-pair) وفحص M0 على حزمتَي #100 دون خلط البناءين.

اشترط CI نجاح [اختبار الربط الآلي](../protocol/PROTOCOL_V1.md#bridge-interop) في تقرير [JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52984436665/artifacts/18337896996) على Ubuntu. أرسل الاختبار ستة استعلامات وأربعة إقرارات. بقي التسليم محفوظًا بعد إعادة فتح قاعدة الكمبيوتر. لم تكفِ مهمة إلزامية واحدة للإعفاء، ولم تمنع المهمة الاختيارية المفتوحة الإعفاء بعد اكتمال الإلزاميتين. انتهى الإعفاء عند منتصف الليل المحلي. هذا تبادل بين الكودين دون اختبار الاقتران أو الشبكة أو تخزين Android الفعلي ضمن هذا السيناريو.

اجتاز كل من [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52984436665/artifacts/18337649669) و[API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52984436665/artifacts/18338745233) الاختبارات الـ47 المطلوبة. نجح فحص نصّي الترخيص وغياب أوزان الوجه في الحزمة، و129 فحص WPF و14 فحص BridgeCore و27 اختبار Python. تتوفر أدلة [WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52984436665/artifacts/18337439390) و[البروتوكول](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52984436665/artifacts/18338216517) وJVM والمحاكيين حتى 2027-01-30 UTC بحسب وقت الرفع. لا يعني ذلك قبولًا ميدانيًا أو اعتمادًا للتوزيع التجاري.

### المرشحون السابقون

#### CI #101 — محاكاة الحراسة ومحاذاة SFace v2

نجحت الوظائف الست في [CI #101](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52970771882) بتاريخ 31 ديسمبر 2026 UTC للالتزام `790c237414360b835661790ee3b117c243345b16` على الفرع `codex/m0-android-ci`.

| حزمة CI #101 | SHA-256 لأرشيف GitHub |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52970771882/artifacts/18332249661) | `9d1c50f526a2f702304d5ed168a7ebb3814877cfc0a5d538d207fdcb57f81d76` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52970771882/artifacts/18332249670) | `8ccb8290f6aff1a4d9456e2ed8cbbd51d3d79cc53780eacf37776e55d4c8d10e` |

تنتهي صلاحية الحزمتين في 2027-03-31 UTC. هاتان الحزمتان لاختبار التطوير. تبقى [تجربة الاقتران الأولى](FIELD_ACCEPTANCE.md#m4-first-pair) وفحص M0 على حزمتَي #100 دون خلط البناءين.

اجتاز كل من [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52970771882/artifacts/18332272619) و[API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52970771882/artifacts/18331564245) الاختبارات الـ47 المطلوبة، بما فيها [واجهة المحاكاة بالعربية](ANDROID_FACE_M2_STATUS.md#guard-simulation) وحماية قالب v1 من المقارنة أو الاستبدال مع v2 حتى تأكيد حذفه بعد المهلة. نجح فحص الحزمة لنصّي الترخيص وغياب الأوزان. نجح 129 فحص WPF و14 فحص BridgeCore و26 اختبار Python. تتوفر تقارير [JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52970771882/artifacts/18332675944) و[WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52970771882/artifacts/18332166780) و[Python](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52970771882/artifacts/18332760532) وتقارير المحاكيين حتى 2027-01-30 UTC بحسب وقت الرفع. هذا ليس قبولًا ميدانيًا.

#### CI #100 — مرجع أول اقتران وفحص M0

نجحت الوظائف الست في [CI #100](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52906219188) بتاريخ 31 ديسمبر 2026 UTC للالتزام `da42f2b63e09f365607c2f0b0e905f1c4e248a57` على الفرع `codex/m0-android-ci`.

| حزمة CI #100 | SHA-256 لأرشيف GitHub |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52906219188/artifacts/18306083535) | `ab60a004a11ed88903960ce5709435ef739a6b2bc8a90cf9a3bab6be3c14a2bc` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52906219188/artifacts/18305134041) | `ee858b14dc333e8ef56b2353ba91b0303036194ac1b16a34622ca9cb0fad6993` |

تنتهي صلاحية الحزمتين في 2027-03-31 UTC. طابق بصمة الأرشيف وبيانات البناء ومجموع التحقق للملف الداخلي وفق [دليل القبول](FIELD_ACCEPTANCE.md).

اجتاز كل من [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52906219188/artifacts/18305123204) و[API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52906219188/artifacts/18306606081) الاختبارات الـ45 المطلوبة. شمل ذلك محركًا اصطناعيًا بعقد مختلف مع قالب مشفّر، وإلغاء توصية معلّقة عند منح إعفاء محفوظ حتى منتصف الليل المحلي. نجحت فحوص الحزمة لنصّي الترخيص وغياب الأوزان. تتوفر تقارير [JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52906219188/artifacts/18305921115) و[WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52906219188/artifacts/18305548866) و[Python](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52906219188/artifacts/18305317296) وتقارير المحاكيين حتى 2027-01-30 UTC بحسب وقت الرفع. نجح 129 فحص WPF و14 اختبار BridgeCore و26 اختبار Python. تظل [التجربة الميدانية](ANDROID_FACE_M2_STATUS.md#guard-engine) معلّقة.

#### CI #99

نجحت الوظائف الست في [CI #99](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52872666710) بتاريخ 31 ديسمبر 2026 UTC للالتزام `b545505b3c864ebb1607274f80d09ec20e8c7ad4` على الفرع `codex/m0-android-ci`.

| حزمة CI #99 | SHA-256 لأرشيف GitHub |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52872666710/artifacts/18291437922) | `ad69efce9d22ebc9da59b21434b4840b00366f6004dc7bca7904fa4f422a209a` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52872666710/artifacts/18291417972) | `0d442088f9fd196c333ba6583333bf673accd65d52abff6478995c429267db6d` |

تنتهي صلاحية الحزمتين في 2027-03-31 UTC. طابق بصمة الأرشيف وبيانات البناء ومجموع التحقق للملف الداخلي وفق [دليل القبول](FIELD_ACCEPTANCE.md).

تحققت بوابة المحاكي من نجاح 43 اختبارًا على كل من [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52872666710/artifacts/18292660013) و[API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52872666710/artifacts/18291158015). تتوفر تقارير [JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52872666710/artifacts/18290239926) و[WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52872666710/artifacts/18291795822) و[Python](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52872666710/artifacts/18291950522) وتقارير المحاكيين حتى 2027-01-30 UTC بحسب وقت الرفع.

شملت الفحوص تجربة واجهة المعايرة بمدخلات اصطناعية ومسح العدّادات قبل التحقق، ومطابقة بصمتَي الترخيص وغياب الأوزان من APK. نجح 129 فحص WPF و14 اختبار BridgeCore و26 اختبار Python. تظل [المعايرة الميدانية](FIELD_ACCEPTANCE.md#threshold-study) معلّقة.

#### CI #98

نجحت الوظائف الست في [CI #98](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52866751720) بتاريخ 31 ديسمبر 2026 UTC للالتزام `1d06b032884e2202f28c76d8eee25ef0480da7b9` على الفرع `codex/m0-android-ci`.

| حزمة CI #98 | SHA-256 لأرشيف GitHub |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52866751720/artifacts/18289343451) | `3797593321a71e9e9873ac21421baa81ccdbefa2d3b9a39a7b32ebbaac1b0afc` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52866751720/artifacts/18289248873) | `f4ebc7654570f508a9533ee4c697952eb94f027c70e6740cacf1b3f9a6953c5c` |

تنتهي صلاحية الحزمتين في 2027-03-31 UTC. طابق بصمة الأرشيف وبيانات البناء ومجموع التحقق للملف الداخلي وفق [دليل القبول](FIELD_ACCEPTANCE.md).

تحققت بوابة المحاكي من نجاح 42 اختبارًا على كل من [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52866751720/artifacts/18288688219) و[API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52866751720/artifacts/18289582477). تتوفر تقارير [JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52866751720/artifacts/18288919203) و[WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52866751720/artifacts/18288068126) و[Python](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52866751720/artifacts/18289360825) وتقارير المحاكيين حتى 2027-01-30 UTC بحسب وقت الرفع.

شمل البناء اختبار الكاميرا المجدول دون قفل، وتعديل المهل وتأجيل إطالتها، وتحسين إتاحة إعدادات Windows بلوحة المفاتيح وقارئ الشاشة.

#### CI #97

نجح [CI #97](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52721951056) في 30 ديسمبر 2026 للالتزام `67527e9fa78778a0b04c7602494800f6f8824cae` على الفرع `codex/m0-android-ci`. يتيح طلب حذف قالب المالك وإلغاء الطلب وتأكيد الحذف بعد 12 ساعة. لا يُحذف القالب تلقائيًا. اختُبرت الواجهة والمهلة بأمثلة اصطناعية، بما فيها إعادة التشغيل وتغيّر الساعة ومنع تكرار الحذف بعد إعادة التسجيل. القفل التلقائي ما زال معطّلًا.

| حزمة CI #97 | SHA-256 لأرشيف GitHub |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52721951056/artifacts/18229228156) | `d0f06e4b71e6f66c7ffa70404e9b29c530c602e0952af57569f7935fd2ee574f` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52721951056/artifacts/18229511998) | `404c4e4cddde622955877c9490098ca33ede9da3d2fc48d0f979e1ed650e9ed0` |

تنتهي صلاحية الحزمتين في 30 مارس 2027 الساعة 09:32 UTC. طابق البصمة قبل فك الأرشيف، ثم راجع `BUILD-METADATA.txt` و`SHA256SUMS` وفق [دليل القبول الميداني](FIELD_ACCEPTANCE.md).

تشترط [بوابة المحاكي](../.github/scripts/verify_android_results.py) نجاح 39 اختبارًا على كل من [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52721951056/artifacts/18229835653) و[API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52721951056/artifacts/18229525954). تتوفر تقاريرهما وتقارير [JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52721951056/artifacts/18227334707) و[WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52721951056/artifacts/18229205480) و[Python](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52721951056/artifacts/18227618835) حتى 29 يناير 2027 حسب وقت رفع كل تقرير. لم يُجرَ القبول الميداني على الهاتف والحاسوب.

#### CI #96

نجح [CI #96](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52710489388) للالتزام `19c5e1666c526e0754e9aa2df8a0a3ef3536fa03`. تحقّق من موعد تغيير المنطقة حسب ساعة الجهاز ومؤقّت التشغيل ومن استمرار التأجيل عند تعارض خطة مجمّدة. شملت البوابة 36 اختبارًا مطلوبًا لكل محاكي.

#### CI #95

نجح [CI #95](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52667956536) في 30 ديسمبر 2026 للالتزام `a5ea34c8848cc53a2dd0a3052c3dad37ae34a14f`. يتجاهل اختبار الحضور المرئي نتائج الإطارات التي استغرق تحليلها ثانيتين أو أكثر، ويعيد بدء عدّاد الحضور من أدلة جديدة. لا تُعَدّ النتيجة المتأخرة مطابقة ولا تدخل في متوسط زمن المعالجة المعروض. ما زال القفل التلقائي معطّلًا.

| حزمة CI #95 | SHA-256 لأرشيف GitHub |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52667956536/artifacts/18205738840) | `1d7d6f8a3857f10f40ceba65d65d53e917c7f8860fc759aa9d03c4c7e08c6d9e` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52667956536/artifacts/18205883570) | `0dd138b82311606a7ef2d82e74cebc0f4d36a28b98de7712d6074ea82544607c` |

تنتهي صلاحية الحزمتين في 30 مارس 2027 الساعة 03:04 UTC. طابق البصمة قبل فك الأرشيف، ثم راجع `BUILD-METADATA.txt` و`SHA256SUMS` وفق [دليل القبول الميداني](FIELD_ACCEPTANCE.md). لم يُجرَ القبول على الهاتف والحاسوب.

اجتاز الفحص المحلي 75 اختبار JUnit و16 اختبار Python. تشترط [بوابة المحاكي](../.github/scripts/verify_android_results.py) نجاح 35 اختبارًا على كل من [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52667956536/artifacts/18207101186) و[API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52667956536/artifacts/18206458084). تتوفر تقاريرهما وتقارير [JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52667956536/artifacts/18205997754) و[WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52667956536/artifacts/18207280730) و[Python](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52667956536/artifacts/18206426501) حتى 29 يناير 2027 حسب وقت رفع كل تقرير.

#### CI #94

نجحت الوظائف الست في [CI #94](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52579094863) يوم 29 ديسمبر 2026 للالتزام `c8c8c32df56d6fdaf65f655f178b931710b5271d` على الفرع `codex/m0-android-ci`. اجتاز Android فحص البناء وJUnit وفحوص التشغيل على [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52579094863/job/162690982643) و[API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52579094863/job/162690983143)، بما فيها التبويبات وحفظ اللغة والمظهر وعرض خطة اليوم. نجح تشغيل WPF المنشور، بما فيه شاشة الإعدادات وتبديل الاتجاه والمظهر وحفظ التفضيلات. نجحت فحوص BridgeCore ومرجع Python أيضًا.

| حزمة CI #94 | SHA-256 لأرشيف GitHub |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52579094863/artifacts/18169557740) | `be3df43b17f63690ba3a15f2f8beb9344b5263bc993da2dd71ad722e46ed0ec1` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52579094863/artifacts/18170196653) | `d5697b65db7083abe22cb44a80e0de09d40171d0a50c1cdaaae9d34755d48a82` |

تنتهي صلاحية الحزمتين في 29 مارس 2027 الساعة 17:50 UTC. تحقّق من بصمتي الأرشيفين، ثم طابق الالتزام في `BUILD-METADATA.txt` والبصمة الداخلية في `SHA256SUMS`. تظل [تقارير API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52579094863/artifacts/18168024862) و[API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52579094863/artifacts/18170327227) و[Android JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52579094863/artifacts/18170047011) و[Windows WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52579094863/artifacts/18169780979) و[Python](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52579094863/artifacts/18168824201) متاحة حتى 28 يناير 2027 حسب وقت رفع كل تقرير.

اجتاز فحص Android المحلي 73 اختبار JUnit، واجتازت فحوص Python المحلية 16 اختبارًا. نجح بناء Windows محليًا في Debug وRelease مع تحذيرين. انتهت مهلة تشغيل WPF المخفي محليًا دون تقرير، ثم اجتاز البناء المنشور فحص WPF في CI. [القبول الميداني](FIELD_ACCEPTANCE.md) بحالة `NOT RUN`. حزم الاختبار تخلو من أوزان الوجه، والقفل التلقائي غير مفعّل.

#### CI #93

نجح [CI #93](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52557938193) على الالتزام `b1d9de848bc7df4e5a161242738c5010fc5f0926`، وفيه تغييرات واجهة Android قبل إضافة إعدادات Windows.

#### CI #92

نجحت وظائف [CI #92](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52456020232) الست في 2026-12-29 UTC للالتزام `60f2dc930863f1ca756aa02dca8c55a82c5203d5`. اجتازت نتائج [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52456020232/job/162273304688) و[API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52456020232/job/162273304209) بوابة الاختبارات المطلوبة الـ27 لكل محاكي. نجحت أيضًا فحوص Android JVM وPython وWindows، ثم نُشرت حزمتا الاختبار.

| حزمة CI #92 | SHA-256 لأرشيف GitHub |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52456020232/artifacts/18118255702) | `213660866ee28769a9c332f73fd2184bfdf8aeeaeb79181a7e68610679400eb1` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52456020232/artifacts/18116184328) | `86df237936987d7c04c9acbb48e57cf7a580324a92c2c85c0718bfd9cc7e81fa` |

تنتهي صلاحية الحزمتين في 2027-03-29 UTC. بعد التحقق من بصمة الأرشيف، افحص الحزمة الداخلية باستخدام `SHA256SUMS` وطابق الالتزام في `BUILD-METADATA.txt`. تنتهي صلاحية تقارير [Android API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52456020232/artifacts/18117742356) و[Android API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52456020232/artifacts/18117951744) و[Android JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52456020232/artifacts/18117706199) و[Windows WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52456020232/artifacts/18116304727) و[Python](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52456020232/artifacts/18118240475) في 2027-01-28 UTC.

محليًا في 2026-12-29 نجح 68 اختبار JVM عبر JUnit مباشرة، و12 اختبارًا لمرجع البروتوكول وأربعة لاختبارات بوابة التقارير. نجحت محاكاة تبادل خطة اليوم وإقرارها. مصدر إثبات البناء الكامل هو CI. لم يعرض ADB جهازًا متصلًا.

يتضمن المرشح الاقتران والمزامنة وإقرار الهاتف. يمكن استيراد أوزان YuNet وSFace بعد اعتمادها لتجربة الوجه داخل المعاينة. لا تتضمن الحزمة الأوزان ولا تفعّل القفل التلقائي. يظل [قبول الأجهزة](FIELD_ACCEPTANCE.md) بحالة `NOT RUN`.

#### CI #91

نجحت الوظائف الست في [CI #91](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52234200183) بتاريخ 2026-12-28 UTC على الالتزام `1ecf65cf2ff9f1140815d89efe17a453a87d9cdf`. نجحت اختبارات Python وAndroid JVM وفحوص BridgeCore وتشغيل WPF. أكدت سجلات [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52234200183/job/161528654303) و[API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52234200183/job/161528654345) نجاح الاختبارات المطلوبة الـ27 في كل محاكي، ومنها حفظ معرض العينات المشفّر واختيار أفضل تطابق ومنع الاستبدال والتحقق من تعطل الاستدلال عند غياب الملفات.

| حزمة اختبار CI #91 | SHA-256 لأرشيف GitHub |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52234200183/artifacts/18026415490) | `6be2c61d8c0fa0db128409303cebd43bdb9b6282bf9345d37a8db8fd6a181692` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52234200183/artifacts/18026171009) | `36c5b89808549bd4f5617b95948959565735901a0621595d9b57147831e9d855` |

تنتهي صلاحية الحزمتين في 2027-03-28 UTC. تحقّق من بصمة كل أرشيف قبل فكّه، ثم افحص الملف الداخلي باستخدام `SHA256SUMS` وطابق الالتزام في `BUILD-METADATA.txt`. تنتهي صلاحية تقارير [Android API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52234200183/artifacts/18026265839) و[Android API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52234200183/artifacts/18026620332) و[Android JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52234200183/artifacts/18025273092) و[Windows WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52234200183/artifacts/18025371791) و[Python](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52234200183/artifacts/18024649194) في 2027-01-27 UTC.

يتضمن #91 الاقتران ومزامنة الخطة وإقرار الهاتف. أُضيف مسار CameraX اليدوي لـYuNet وSFace. لا يضم هذا البناء أوزان الوجه ولا يفعّل القفل التلقائي. يظل [قبول الأجهزة](FIELD_ACCEPTANCE.md) بحالة `NOT RUN`.

محليًا في 2026-12-27 اجتاز 25 اختبارًا بتشغيل JUnit مباشرة و12 اختبارًا لمرجع Python وأربعة اختبارات لبوابة التقارير. جُهّز Temurin 17 وGradle 9.7.0 وAndroid SDK 37.1. انقطع تنزيل بعض تبعيات Gradle في المحاولة الأولى، وأُوقفت الإعادة بعد اكتمال CI. مصدر إثبات البناء الكامل هو التشغيل أعلاه. لم يعرض ADB جهازًا متصلًا.

### سجل التشغيل السابق

نجحت الوظائف الست في [CI #87](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51823437731) بتاريخ 2026-12-25 على الالتزام `61ea6e7e67c02cd1d85c83ec1639ff5144cffaf4`. نجحت اختبارات Python وAndroid JVM وفحوص BridgeCore وتشغيل WPF. أكدت سجلات [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51823437731/job/160215472347) و[API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51823437731/job/160215471946) نجاح الاختبارات المطلوبة الـ25 في كل محاكي، ومنها تأجيل تغيير المنطقة عند وجود التزام سابق لتاريخ الوجهة.

| حزمة اختبار CI #87 | SHA-256 لأرشيف GitHub |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51823437731/artifacts/17864110226) | `8e07f3d950cb4642dee5dae62f9fa5c0be8f8d24578a35c4847a0ba9378f7379` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51823437731/artifacts/17863103816) | `f500fe4f0c6ca8a495570a13395d8d1f0d82d2355702bb57cf85ba5cef8d503e` |

تنتهي صلاحية الحزمتين في 2027-03-25. تحقّق من بصمة كل أرشيف قبل فكّه، ثم افحص الملف الداخلي باستخدام `SHA256SUMS` وطابق الالتزام في `BUILD-METADATA.txt`. تنتهي صلاحية تقارير [Android API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51823437731/artifacts/17863362636) و[Android API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51823437731/artifacts/17864070723) و[Android JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51823437731/artifacts/17863416660) و[Windows WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51823437731/artifacts/17863218142) و[Python](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51823437731/artifacts/17862983978) في 2027-01-24.

يتضمن #87 الاقتران ومزامنة الخطة وإقرار الهاتف. لا يضم هذا البناء أوزان الوجه ولا يفعّل القفل التلقائي. يظل [قبول الأجهزة](FIELD_ACCEPTANCE.md) بحالة `NOT RUN`.

اجتاز [CI #86](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51821942089) الوظائف الست ونشر الحزمتين للالتزام `fe4438a833a2d7c51763a49eaa36eef739217109`. يسبق هذا التشغيل اختبار تعارض خطة تاريخ الوجهة.

نجحت الوظائف الست في [CI #85](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51819960703) على الالتزام `18f03842c0b489dc7e3706a0e7b3227b3cd53b4b`. شمل ذلك بناء Android واختبارات JVM، وفحصَي التشغيل على API 29 و36، وفحوص Windows BridgeCore وتشغيل WPF، ومرجع Python، ونشر الحزمتين. تبقى الحزمتان متاحتين حتى 2027-03-25. البصمات أدناه تخص أرشيفات GitHub. يحتوي كل أرشيف على `SHA256SUMS` و`BUILD-METADATA.txt` لفحص الملف الداخلي ومطابقة الالتزام.

| الحزمة | SHA-256 للأرشيف |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51819960703/artifacts/17861859656) | `f78aa6bd3ee175e1880bd9b441db1029476fa4f706265d69152c72f3bfa19fdc` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51819960703/artifacts/17862775812) | `f858f38f2f88d85e8eec1ce1bb7e5ed6774850e42d938d23582a866d402b0bcf` |

أدلة التشغيل [Android API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51819960703/artifacts/17861977324) و[Android API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51819960703/artifacts/17862191401) و[Android JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51819960703/artifacts/17861079640) و[Windows WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51819960703/artifacts/17862012655) و[Python](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51819960703/artifacts/17861237872).

نجح بناء التطبيقين واختبارا Android JVM وWindows WPF ومرجع Python في [CI #84](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51817674147) للالتزام `e9cc79df2edbbbd01a20480925d562dfc78a8998`. فشل اختبار جدولة المنطقة الزمنية على محاكيَي Android لأن دالة إعداد قيم SQLite لم تقبل عدّاد الإقلاع من نوع `Int`. تخطّى GitHub نشر حزم التحقق لذلك التشغيل. أُضيف دعم النوع وأُبقي الاختبار ضمن بوابة التحقق. راجع [دليل API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51817674147/artifacts/17860914637) و[دليل API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51817674147/artifacts/17861760623).

أكمل [CI #82](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51801497497) على الالتزام `87f0402d7e424dddd05667f47a666c1d125ea4f0` اختبارات Python وبناء Android واختبارات JVM وفحصَي المحاكي API 29 و36. نجح بناء Windows وفحوص BridgeCore، ثم فشل فحص WPF عند إقرار المزامنة. سجّل الاختبار طلبًا بالرقم التسلسلي 3 ثم أرسل إقرارًا بالرقم 2، فرفضه التطبيق وفق قاعدة ترتيب الرسائل. تخطّى GitHub نشر حزم الاختبار. يحفظ [تقرير تشغيل Windows](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51801497497/artifacts/17854633692) دليل الفشل.

صحّح الالتزام `efee33f1793603777b988f9a25015b2e1075e4d5` أرقام الإقرار في الاختبار. اجتازت وظائف Windows وAndroid وPython جميعها في [CI #83](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51809758690)، بما فيها تشغيل WPF ومحاكي Android على API 29 و36. نشر GitHub الحزمتين بعد نجاح تلك الوظائف. تنتهي صلاحية الحزمتين في 2027-03-25. البصمات أدناه هي بصمات الأرشيفات المسجلة لدى GitHub. لا يشمل هذا التشغيل تغييرات الاقتران اللاحقة أو قبول الأجهزة الفعلية.

| حزمة اختبار CI #83 | SHA-256 للأرشيف |
|---|---|
| [Android APK](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51809758690/artifacts/17857994502) | `6c9d84ccc5b993fe0a4a523ca601e0fdafdadf5b3757d0a4662c41d9612b5b58` |
| [Windows ZIP](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51809758690/artifacts/17858482095) | `b9577cb7ffe063d938638c488e0e4840b4759b0ae42454d8da87f25719b00cb2` |

أدلة التشغيل [Android API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51809758690/artifacts/17858920260) و[Android API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51809758690/artifacts/17858560784) و[Android JVM](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51809758690/artifacts/17858500091) و[Windows WPF](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51809758690/artifacts/17857807126) و[Python](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51809758690/artifacts/17858330451).

على commit `b2b6ff560d266c353cce22d5692734cb430e363f` أصلح commit `b2b6ff5` خطأ C# في `RuntimeSmokeCheck.cs` كان يمنع Windows publish في CI #76. أعيد تشغيل #77 مرتين، ثم شُغّل #78 باستخدام `validation_only: true`. انتهت المحاولات الثلاث بفشل جميع وظائف Android وWindows وPython خلال 7–18 ثانية قبل تنفيذ أي خطوة workflow، ولم تُنشأ سجلات قابلة للتنزيل (HTTP 404 عند طلب job logs). لذلك لا تثبت هذه التشغيلات فشلًا جديدًا في المصدر ولا نجاح البناء، ولم تُشغّل وظيفة نشر الحزم. [CI #77](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51778308730) و[CI #78](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51782230381).

شغّلت محليًا في 2026-12-25 اختبارات `test_verify_android_results` الأربعة واختبارات `protocol/tests` الاثني عشر باستخدام Python 3.15.0، ونجحت جميعها. هذه نتيجة محلية جزئية ولا تعوّض بناء Android أو Windows أو اختبارات instrumentation على CI.

شغّل التشغيل الضابط #80 على `main`، عند commit `c31f4ba97287b92d3e6c48d23c133af8b3dde031`، وفشل كذلك قبل تنفيذ خطوات الوظائف. فشل Android وWindows خلال 2–17 ثانية، ما يؤكد أن فشل بدء المشغلات يطال المستودع خارج فرع الإصلاح أيضًا. لا توجد حزمة صالحة للنشر من هذه التشغيلات. [CI #80](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51782935678).

اجتاز CI #68 جميع وظائف التحقق على commit `c3703804711381c5ffc9a00a9bc97e28999caf74`: اختبارات Python (12 اختبار بروتوكول و4 اختبارات للتحقق من التقارير)، بناء Android واختبارات JVM، فحوص بروتوكول وBridgeCore وبناء وتشغيل WPF على Windows، واختبارات Android instrumentation والتحقق الصارم على API 29 و36. هذا التشغيل استخدم `validation_only: true`، لذلك تخطت خطوات رفع artifacts وحزم الاختبار عمدًا؛ لا توجد حزم منشورة من #68. [تشغيل CI #68](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51517270860).

انتهى CI #69 على commit نفسه بالفشل. نجح بناء Android واختبارات JVM، وفحوص Windows protocol/BridgeCore ونشر وتشغيل WPF. كما نجح تشغيل Android instrumentation والتحقق الصارم على API 29 و36؛ لكن رفع أدلة Python وAndroid وWindows فشل بسبب تجاوز حصة artifact، فتخطت تجهيزات الحزم ووظيفة نشرها. سجل التشغيل 0 artifacts، ولا توجد حزم اختبار من #69. [تشغيل CI #69](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51519597070).

في #65 فشل تشغيل الدفع بسبب خطأ compile في Windows Bridge smoke وعدم توفر حصة رفع الأدلة. وفي #66 نجحت اختبارات Android runtime على API 29 و36 مع التحقق الصارم، لكن التشغيل فشل بسبب خطأ `BinaryPrimitives` في Windows. أصلح commit `c370380` مشكلة الاستيراد؛ اجتاز #68 التحقق بعده. أُلغي #67 بوصفه تشغيلًا زائدًا. هذه النتائج لا تغيّر حقيقة أن #68 لم ينشر حزمًا وأن #69 لم يكتمل نشره.

فشل CI #63، التشغيل 51247702005، على commit dae993436295d18ebd18515c77b153b69d5d97bd. نُزّلت تقارير XML الدقيقة من إعادة المحاولة الثانية، وتم التحقق من SHA-256 للأرشيفين: API 29، artifact 17629344881، البصمة `971439977B10C930758B90EC64879121C66491B4E6C69B5751DF727027183E27`؛ وAPI 36، artifact 17629761643، البصمة `943E0A87C783D84656488DA291A858DBEBBB0C296621237B095131643E4F3BF9`. يسجل كل تقرير 21 اختبارًا، وفشلًا واحدًا، و0 أخطاء و0 اختبارات متخطاة. الاختبار الفاشل في التقريرين هو `faceUiKeepsEnrollmentAndVerificationDisabledUntilPipelineIsReady`، وانتهى `test-result-exit-code=1`. فشلت أيضًا خطوات إطلاق المحاكي في الوظيفتين وتُخطيت خطوات `Verify instrumented tests actually ran`؛ لكن لا يصح اعتبار فشل الإطلاق وحده سبب فشل التشغيل أو تجاهل إخفاق الاختبار المثبت في XML. تخطت بوابة نشر الحزم عملها. [تشغيل CI #63](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51247702005).

فشل CI #64 على commit نفسه بعد نجاح خطوات اختبارات Python (12) وبناء Android واختبارات JVM ونشر تطبيق Windows على المشغّل واختبار تشغيله. فشلت خطوات رفع الأدلة في الوظائف الثلاث برسالة `Artifact storage quota has been hit`، فتخطى workflow تجهيز ملفات Android وWindows ورفعها، ولم تُشغّل مصفوفة Android runtime بسبب فشل وظيفة Android التي كانت تعتمد عليها. تم تخطي نشر حزم الاختبار، ولا توجد نتائج instrumentation لهذا التشغيل. نجح نشر الحزم لاحقًا في تشغيلات أخرى. [تشغيل CI #64](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51409476351).

**للتحقق دون رفع ملفات:** شغّل `workflow_dispatch` مع `validation_only: true` لتشغيل البناء والاختبارات، بما فيها instrumentation على API 29 و36 والتحقق من نتائجها، دون رفع artifacts أو نشر حزم اختبار. لم يُستخدم هذا الخيار في CI #64.

**لنشر حزم الاختبار:** ابدأ تشغيل نشر كاملًا مع `validation_only: false`. يحتفظ مسار البناء بملفَي التجهيز `Covenant-android` و`Covenant-windows` ليوم واحد، وتحتاج وظيفة النشر إلى تنزيلهما من التشغيل نفسه. بعد انقضائهما، لا تكفي إعادة تشغيل الوظائف الفاشلة فقط؛ يلزم تشغيل نشر كامل جديد لإعادة بناء الملفين ورفعهما.

اجتاز CI #60 بتاريخ 2026-12-22 على commit a3281056a8522a92d3c32489a370a08d0b3eef26 جميع وظائف workflow. شمل ذلك اختبارات Python، وبناء واختبارات Android JVM، وبناء ونشر وتشغيل Windows، وتشغيل Android على API 29 و36. أثبتت سجلات المحاكي تشغيل الاختبارات العشرين المطلوبة آنذاك في كل مستوى API بلا تخطٍ أو فشل. بعد نجاح الوظائف المطلوبة، تحققت وظيفة نشر الحزم من تنزيل ملفات هذا التشغيل، وعدم فراغها، ومطابقة نسخها staged byte-for-byte، ثم نشرت حزمتَي الاختبار. [تشغيل CI #60](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51078922249).

اجتاز CI #61 أيضًا كل الوظائف على commit 9e1d63cd8f98de1330e3fd608ea583cff7d62b48 بعد تحديث ملفات الحالة، بما فيها اختبارا API 29 و36 وبوابة نشر الحزم. [تشغيل CI #61](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51084825313).

اجتاز CI #62 كل الوظائف على commit c709ca95fc069c80a4a57c93402eb6dc2a2034e8: 20/20 اختبار Android على API 29 و36 كلٌّ على حدة بلا تخطٍّ أو فشل، ونجاح بناء Android واختبارات JVM وWindows/runtime وPython، ثم نشر حزمتَي الاختبار. [تشغيل CI #62](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437). تسبق هذه الأدلة تعديل عقد القالب `modelContractId`. تتضمن حزمة #87 هذا التعديل. تقارير #63 تثبت وجود 21 اختبارًا لكنها تسجل فشلًا، فلا تثبت نجاح التعديل. لم يحدث قبول ميداني.

| حزمة أو دليل CI #62 | Artifact ID | SHA-256 للأرشيف |
|---|---:|---|
| حزمة Android للاختبار [Covenant-android-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17560309867) | 17560309867 | fa59122efbfd1779c941e1d183c027290dcbb95019e996627f4c5e4d6bebed8c |
| حزمة Windows للاختبار [Covenant-windows-test](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17562088158) | 17562088158 | 54471f671479d356dd1dd5c4c356ca7d7ad8191ca888eed5415f41230a5403a6 |
| نتائج Android runtime [API 29](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17560374745) | 17560374745 | 946d07e178e2af25e5d1748419c354f8e099bc74ea2465e8fb7b3c41e62725d9 |
| نتائج Android runtime [API 36](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17563000467) | 17563000467 | f073df2a94ce6e75c8974f65184ed6a62e1d1a67c28cf05ce54c07a4ce6330c1 |
| Android JVM tests [evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17558714758) | 17558714758 | 0376bb8b911c9a72fc72c7570821c8866ab6f480118a9217f98808d1f47aefee |
| Python [protocol evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17560013905) | 17560013905 | 7dbf31e19ef76cebe8a02367ee94c88f5a466832bb679a42b67222c3a7f309c2 |
| Windows runtime [evidence](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/51090214437/artifacts/17560537723) | 17560537723 | 9a788464e1152ece2a7724007234f4ecda252f705a056451f17d0f9ca8ee09bc |

تتحقق بوابة Android في CI #62 من 20 اختبار instrumentation: GuardianRuntimeTest (9)، وPairingCredentialStoreTest (5)، وFaceIdentityStoreTest (3)، وFaceModelArtifactsTest (3). أظهرت سجلات API 29 و36 20/20 و0 skipped و0 failed لكل مستوى. تقارير #63 الموثقة أعلاه تسجل 21 اختبارًا في كلا المستويين، مع فشل testcase `faceUiKeepsEnrollmentAndVerificationDisabledUntilPipelineIsReady` في كليهما. ملفات .ci-api29.zip و.ci-api36.zip المحلية ليست أدلة #63: بصمتاهما هما `D28237FAD0638BDA3ADB72B364CC5DCACBC19200E3479F1CC8F2D8F0403EB49D` و`023013FBDF334BFDD509669DF38BB203FFE2C75373AD86338345DB23919BCFD4` على الترتيب؛ وتحتوي تقاريرهما على 8 اختبارات/0 فشل لـAPI 29 و8 اختبارات/فشل واحد لـAPI 36.

في CI #62 نُشرت حزم الاختبار باسمَي Covenant-android-test وCovenant-windows-test بعد نجاح جميع الوظائف السابقة. تحتوي الحزم على SHA256SUMS لبصمة التطبيق وBUILD-METADATA.txt لرقم التشغيل والـcommit المصدر. تنتهي صلاحية الحزم والأدلة في 2027-03-22. هذه حزم اختبار من فرع التطوير؛ workflow لا ينشئ GitHub Release ولا حزمًا نهائية.

## سجل التحقق المحلي السابق

- python -m unittest discover -s protocol/tests -v: نجح 12/12.
- python -m unittest discover -s .github/scripts -p test_*.py -v: نجح 4/4، بما فيها حالات التقرير الكامل والناقص والفاشل والمتخطى.
- تم تحليل YAML للـworkflow والتحقق من whitespace قبل الدفع؛ اجتاز workflow الفعلي جميع وظائف CI #57 و#58 و#59.
- يوجد ADB ضمن Android SDK خارج PATH، ولم يعرض هاتفًا متصلًا أو محاكيًا قيد التشغيل. لا تتوفر محليًا أدوات Gradle المهيأة أو SDK 37.1 المطلوبة للبناء المطابق لـCI.
- لا يمكن تنفيذ بناء/نشر Windows محليًا: المضيف لديه .NET runtime 10.0.11 لكنه لا يملك .NET SDK.

## حالة التحقق الميداني وبوابات الإصدار

لم يُسجل اختبار ميداني كامل M0 على الهاتف والحاسوب. قالب الخطوات والنتائج في [M0_DEVICE_TEST.md](M0_DEVICE_TEST.md). توجد ملاحظة محلية غير متتبعة مؤرخة 2026-12-18 تسجل اختبارًا جزئيًا لحزمة Windows قديمة وفحصًا محليًا للمستمع؛ لم يُختبر هاتف أو اتصال LAN من الهاتف، ولم يُشغّل APK على Android. لا تمثل تلك الملاحظة قبولًا للحزمة الحالية. وتذكر أن قاعدة جدار ناري مؤقتة لـTCP/55381 ربما بقيت على جهاز Windows بعد فشل حذفها دون صلاحية إدارية؛ لم يُتحقق من حالتها الحالية ضمن هذا العمل.

يبقى قبول الوجه `NOT RUN`. تتيح حزمة #102 [مقارنة العتبات](FIELD_ACCEPTANCE.md#threshold-study) بعد [اعتماد الحقوق](FACE_MODEL_RIGHTS.md) واستيراد الملفين والتسجيل. لم تُشغّل الأوزان في هذه المراجعة. تبقى الحراسة التلقائية والقفل بحاجة إلى استكمال. عند اكتمال التطبيق، تظل الأهداف الميدانية: 100 مقارنة مالك؛ 50 جلسة عبر خمسة ظروف، مع اكتشاف OWNER خلال خمس ثوانٍ في 95% على الأقل؛ و40 محاولة لشخصين آخرين بموافقتهما مع صفر أقفال خاطئة. الخطوات والأرقام في [M0_DEVICE_TEST.md](M0_DEVICE_TEST.md) و[PROJECT_MAP.md](../PROJECT_MAP.md).

اختير YuNet 2023mar وSFace 2021dec مؤقتًا للتطوير. يبقى استخدام الأوزان مشروطًا باعتماد الترخيص ومصدر بيانات التدريب وفق توجيه 2026-12-22. راجع [حالة M2](ANDROID_FACE_M2_STATUS.md).

يتضمن مرشح #102 ربط BridgeCore بتطبيق WPF، واقتران QR عبر HTTPS مع تثبيت بصمة الشهادة، وحفظ بيان اليوم والإقرار على Android. يبقى #100 المرجع المخصّص لتجربة الربط الأولى. تحقّق CI من التبادل بين منطق الهاتف ومعالج الكمبيوتر ببيانات وهمية دون شبكة، إضافة إلى فحوص كل تطبيق. يلزم التحقق الميداني من الاتصال على الشبكة الخاصة، واستمرار المزامنة بعد إعادة التشغيل وإعادة الاقتران، وسلوك الإعفاء عند تغيّر المنطقة قرب منتصف الليل. كما يلزم ربط الإعفاء بالحراسة التلقائية عند تفعيلها. يبقى الإصدار النهائي محجوبًا حتى استكمال الميزات المتبقية وتسجيل قبول ناجح على الأجهزة المطلوبة وتجهيز توقيعات وحزم الإصدار.
