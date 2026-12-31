# سجل اختيار نماذج الوجه في العهد

**قرار 31 ديسمبر 2026:** يبقى YuNet 2023mar للكشف وSFace 2021dec للتعرّف خيار التطوير الحالي. لا ننتظر بديلًا لمواصلة برمجة الحراسة واختبار قراراتها بمدخلات اصطناعية. الاختيار التقني ليس إذنًا جديدًا لتشغيل الأوزان أو توزيعها. مرجع كل ملف هو [سجل الحقوق](FACE_MODEL_RIGHTS.md)، ثم [دليل المعايرة والقبول](FIELD_ACCEPTANCE.md#threshold-study). لم تُختبر البدائل على الهاتف.

## تتبّع الوزن المختار بعد البناء 100 — 31 ديسمبر 2026

### YuNet: حُدّد ملف التدريب المقابل بدرجة ثقة عالية

الرابط القديم في وصف OpenCV يحيل إلى [ملف حجمه 344799 بايت](https://github.com/ShiqiYu/YuNet.train/blob/a61a428929148171b488f024b5d6774f93cdbc13/tasks/task1/onnx/yunet.onnx)، وليس الملف المختار. البديل الأدق لتتبّع الأصل هو [إصدار المؤلف بتاريخ 23 ديسمبر 2022](https://github.com/ShiqiYu/YuNet.train/commit/2b5e61dee21441ef4676505f835ab63ee53bae1e). اسم مارس 2023 في OpenCV لا يحدّد تاريخ التدريب.

| الملف في مستودع التدريب | الحجم بالبايت | SHA-256 المحسوب محليًا |
|---|---:|---|
| [onnx/yunet_s_640_640.onnx](https://github.com/ShiqiYu/YuNet.train/blob/2b5e61dee21441ef4676505f835ab63ee53bae1e/onnx/yunet_s_640_640.onnx) | 232589 | `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4` |
| [weights/yunet_s.pth](https://github.com/ShiqiYu/YuNet.train/blob/2b5e61dee21441ef4676505f835ab63ee53bae1e/weights/yunet_s.pth) | 560340 | `f2688fecd5aef7d204d04ca12ff377b724978abbe5955740bc67280d99ffe4d6` |

1. بصمة ONNX وحجمه يطابقان [كتالوج العهد](../android/app/src/main/java/io/github/m51hero/covenant/FaceModelArtifacts.kt). فُحص الملفان في الذاكرة فقط دون فتح جلسة استدلال أو تنفيذ الكود المرفق أو فك تسلسل pickle تنفيذيًا.
2. قورنت المصفوفات الثابتة في ONNX بمخازن الأرقام من أرشيف PTH. تطابقت 76 مصفوفة بالاسم والبايتات، وفسّر دمج التطبيع الدفعي في 15 طبقة التفاف 30 مصفوفة أخرى (وزن وانحياز لكل طبقة، إبسيلون 0.00001، أكبر فرق مطلق أقل من 0.00000032). الست الباقية ثوابت لتغيير الحجم والشكل وليست معاملات تدريب. هذا فحص منشأ لا قياس دقة.
3. يسجّل الإعداد المحفوظ داخل PTH مسار صور التدريب `data/widerface/WIDER_train/images/` وملف الوسوم `data/widerface/labelv2/train/labelv2.txt`، لا التقييم فقط. يتوافق مع [إعداد التدريب المنشور](https://github.com/ShiqiYu/YuNet.train/blob/2b5e61dee21441ef4676505f835ab63ee53bae1e/configs/yunet_s.py#L20-L35). قيمتا `load_from` و`resume_from` فارغتان؛ هذا وحده لا ينفي أي تدريب سابق.

**ما نحتاجه الآن:** تأكيد من صاحب الصلاحية يربط هذه البصمة بصور WIDER FACE ووسوم labelv2 ومصدرها وأي بيانات أو أوزان إضافية، ويوضّح أساس السماح بالتقييم الداخلي لمنتج تجاري والتوزيع المدفوع. نطلب أيضًا توضيح إشعارات الملف نفسه: [ملف الترخيص في مستودع التدريب](https://github.com/ShiqiYu/YuNet.train/blob/2b5e61dee21441ef4676505f835ab63ee53bae1e/LICENSE) يحمل Apache-2.0، بينما ينشر OpenCV الملف ضمن مجلد MIT. اختلاف النصين لا يثبت منعًا أو تعارضًا بحد ذاته. لا يثبت مسار محلي قائمة الصور الفعلية أو حقوقها.

لإعادة الفحص: افحص مفاتيح `state_dict` ومواضع التخزين في `archive/data.pkl` قراءةً فقط عبر `pickletools.genops`، ثم قارن المخازن مع `raw_data` في `graph.initializer`. للمصفوفات المدمجة احسب لكل قناة خرج `scale = gamma / sqrt(running_var + 1e-5)` ثم `kernel = weight * scale` و`bias_out = (bias - running_mean) * scale + beta`. طابق كل زوج مع زوج مختلف من الوزن والانحياز في الرسم. لا تحتاج المقارنة إلى تحميل النموذج بمحرك تعرّف أو صور من المستخدم.

### SFace: معاملات سبتمبر وديسمبر متطابقة، ومصدر التدريب لم يُحسم

يصف [الإدراج الأول](https://github.com/opencv/opencv_zoo/commit/703a132e32f528ed6fb6c5f3741c00d3becdc1d4) التحويل من مشروع المؤلف. بصمة الملف الأصلي `face_recognition_sface.onnx` هي `a9279be00242f4240ba4de7b6b93837fdd5a17b98d2f278f63711d55b65b4312` وحجمه 38696080 بايت، وهي نفسها لنسخة سبتمبر التي استبدلها [تغيير ديسمبر](https://github.com/opencv/opencv_zoo/commit/ba91a3b91d00d76e86540d4013f944bd6b514e39) بالملف المختار ذي الحجم 38696353 بايت.

طابقتُ بصمتَي الملفين قبل قراءة الرسمين دون استدلال. تحقّقت من النتيجة بطريقتين: قراءة حقول Protobuf مباشرة ثم إعادة المقارنة بمكتبة ONNX 1.24.0. تطابقت **المصفوفات المشتركة الـ174 بالاسم وبايتات كل القيم الـ9,667,074**. بقي شكل 147 مصفوفة كما هو وتغيّر شكل 27 من معاملات `relu_gamma` من `[C]` إلى `[C,1,1]`. تغيّر opset من 14 إلى 11، وانتقلت قيمة `dropout5_ratio` الوحيدة غير المشتركة من مدخل ثابت إلى خاصية بقيمة 0.4. لا يعني ذلك أن الرسمين متطابقان أو أن نتيجتي الاستدلال متطابقتان.

لإعادة المقارنة، اقرأ `graph.initializer` من كل ملف، واستبعد `dropout5_ratio` من النسخة الأولى فقط بعد التحقق من قيمته. تحقّق من تساوي مجموعتي الأسماء وطابق بايتات كل مصفوفة FP32 دون أبعادها. بصمة SHA-256 لتتابع القيم بترتيب الأسماء تصاعديًا وبترميز little-endian دون فواصل هي `8ee47147c2052c9cd26a66e84fa88af363c9b2b08fb8d68e301167ddb951f73b` في النسختين. هذه بصمة مقارنة، **لا** تحل محل بصمة الملف في التطبيق.

طابقت بصمة [الملف في مرآة OpenCV](https://huggingface.co/opencv/opencv_zoo/blob/39a1451d0f9b23fc4ebaed06a277127efa0374d0/models/face_recognition_sface/face_recognition_sface_2021dec.onnx) في الذاكرة بصمة الكتالوج `0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79`. في فحص بنية ONNX بلا تشغيل، اسم الرسم `mxnet_converted_model` ولا توجد حقول `metadata_props` تحدد بيانات التدريب. تذكر [تعليمات MXNet للمؤلف](https://github.com/zhongyy/SFace/blob/main/SFace_mxnet/README.md) تجارب على CASIA-WebFace وVGGFace2 وMS1MV2. لا يربط اسم الرسم أيًّا منها بملفنا، لذلك لا ننسبها إليه.

**تمييز البنية قبل طلب دليل التدريب:** يذكر [وصف OpenCV](https://github.com/opencv/opencv_zoo/blob/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_recognition_sface/README.md) MobileFaceNet، بينما سمّى [المؤلف في 28 نوفمبر 2022](https://github.com/opencv/opencv_zoo/issues/107#issuecomment-1328503766) MobileNet. في رسم ديسمبر 27 طبقة التفاف، منها 13 عمقية و13 بقياس 1×1، ووزن `pre_fc1_weight` أبعاده `[128,50176]`. لا يطابق ذلك طبقة الإسقاط ذات 512 مدخلًا في [MobileFaceNet في مستودع المؤلف](https://github.com/zhongyy/SFace/blob/cb5ffb3c4863eecb3abf6a80529daffb05a0e820/SFace_torch/backbone/model_mobilefacenet.py#L62-L77). كما يستدعي [سكربت MXNet المنشور](https://github.com/zhongyy/SFace/blob/cb5ffb3c4863eecb3abf6a80529daffb05a0e820/SFace_mxnet/train_SFace.py#L153) بنية fresnet. لا نستند إلى أوامر تدريب هذه النماذج لنسب بياناتها إلى ملف OpenCV.

يبدأ رسم ديسمبر بطرح 127.5 من المدخل ثم الضرب في 0.0078125، أي القسمة على 128. هذا يدعم ترك قيم RGB في المجال 0–255 كما يفعل Android، من دون تطبيعها مرة ثانية قبل الشبكة. يبقى تطبيع متجه الخرج بمعيار L2 خطوة مختلفة. راجع [فحص مدخل SFace](ANDROID_FACE_M2_STATUS.md#sface-input).

أصبح هدف البحث الآن نقطة حفظ MobileNet التي حوّلها Chengrui Wang قبل [إدراج سبتمبر](https://github.com/opencv/opencv_zoo/pull/3)، لا افتراض إعادة تدريب في ديسمبر. نتابع [سؤال المؤلف 10](https://github.com/zhongyy/SFace/issues/10) و[سؤال 11](https://github.com/zhongyy/SFace/issues/11) دون نشر استفسار جديد.

## ما الذي يصلح بديلًا؟

بدءًا من [البناء 100](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52906219188) يتولى [FaceBackend](../android/app/src/main/java/io/github/m51hero/covenant/FaceBackend.kt) اختيار المحرك. عدد الأبعاد 128 يخص المحرك الحالي فقط. يمكن توفير محرك آخر بعقد جديد وطول متجه مختلف مع فحص التسجيل والتخزين والمقارنة. ليس هذا تبديلًا مباشرًا لملف ONNX في شاشة الاستيراد؛ لا تزال تلك الشاشة تفحص ملفات الزوج الحالي. [سياسة الخصوصية](../PROJECT_MAP.md#التوافق-والخصوصية) تمنع قياس الاستخدام أيضًا، لا رفع الصور فقط.

المطلوب معالجة محلية على Android دون شبكة. يحتاج المسار الحالي إحداثيات العينين والأنف وزاويتي الفم لمحاذاة الوجه، ثم صورة RGB بقياس 112×112 ومتجه هوية من 128 قيمة. راجع [المحاذاة](../android/app/src/main/java/io/github/m51hero/covenant/SFace.kt) و[جلسات الاستدلال](../android/app/src/main/java/io/github/m51hero/covenant/OnnxFacePipeline.kt). تطابق الأبعاد لا يعني تطابق المعالجة أو صلاحية قوالب المالك. عند تغيير محرك الهوية أو المحاذاة يجب تمييز إصدار القالب، وعدم مقارنة متجهات من مسارين مختلفين، وإعادة التسجيل والمعايرة قبل التفعيل. لا ننقل عتبة 0.80 تلقائيًا.

## نتائج الفرز

| المرشّح | الدليل والقرار | ما يغيّر القرار |
|---|---|---|
| SCRFD-500M-BN من jeandudey للكشف | [بطاقة الإصدار](https://huggingface.co/jeandudey/scrfd-500m-bn/tree/1bd90c42698478600241e0ca9fff64442082077c) توثّق التدريب من الصفر على Open Images V7 وتنشر سجلّين للإسناد. بعد مطابقة البصمتين، أظهر فحص رسمَي FP32 وINT8 ستة مخارج فقط: درجة وصندوق لكل من الخطوات 8 و16 و32. لا توجد نقاط وجه. | مرشّح للكشف إن توفّر مكوّن محاذاة مستقل موثّق الحقوق. لا نعمّم معلومات هذا التدريب على أوزان SCRFD الأخرى. |
| FaceDetector من shalev396 للكشف | [بطاقة التدريب](https://huggingface.co/shalev396/face-recognition/blob/c895eabb59415dab429526d18034299a78907968/README.md) تصف النقاط الخمس المطلوبة، لكن التدريب يشمل 5000 صورة من LFW إلى جانب Open Images، ووسومًا من MTCNN. الملف المنشور بصيغة safetensors لا ONNX. | حسم نطاق استخدام صور LFW والوسوم والتصدير أولًا. لا نعتمد القصّ الوسطي عند غياب الوجه. |
| FaceX Nano للتعرّف | بعد مطابقة بصمة [الملف 1.0](https://github.com/facex-engine/facex/releases/tag/facex-nano-1.0)، أثبت الفحص الساكن مدخلًا واحدًا `[1,3,112,112]` ومخرجًا `[1,256]` دون بيانات وصفية للتدريب. يذكر [المشروع](https://github.com/facex-engine/facex) MS1M-RefineV2 في وصفة التدريب؛ ليست دليلًا على البيانات الفعلية لهذا الملف. | يلزم ربط البصمة بمصدر التدريب والإذن، ثم عقد جديد للتطبيع و256 قيمة. صغر الملف وحده لا يثبت ملاءمة الهاتف. |
| Qualcomm MobileFaceNet v0.70.0 للتعرّف | تسمّي [البطاقة](https://huggingface.co/qualcomm/MobileFaceNet/blob/23c442e2a1683bc69f2871d76010314a12425850/README.md) MS-Celeb-1M. يحيل [التنفيذ](https://github.com/qualcomm/ai-hub-models/blob/v0.70.0/src/qai_hub_models/models/mobile_facenet/model.py#L89-L119) إلى أوزان [foamliu](https://github.com/foamliu/MobileFaceNet#dataset). يستقبل صورتين RGB في المجال 0–1 ويجمع نتيجة كل صورة وانعكاسها. ليس بديلًا مباشرًا رغم أن المتجه 128 قيمة. | توثيق حقوق النسخة المنقّحة من البيانات للغرضين، ثم مراجعة التصدير وطريقة إدخال صورة منفردة. لم تُفحص أوزانه محليًا. |
| Metrika FaceDetector للكشف | يصف [الفريق](https://github.com/metrika-labs/FaceDetector) استخدام Open Images، وأكد [رد المطوّر](https://github.com/opencv/opencv_zoo/issues/326#issuecomment-7920366699) السماح بالتوزيع المدفوع وفق Apache-2.0 وعدم استخدام WIDER أو أوزان مدرّبة عليه. إعدادات النسخ الثلاث أدناه تحدد `use_kps: false`؛ لذلك لا يحل أيّ منها وحده محل YuNet الحالي. | إصدار بنقاط الوجه المطلوبة أو مكوّن محاذاة مستقل موثّق الحقوق، ثم استكمال مراجعة مصادر الصور وأي أوزان أولية. |
| TinyFaceMatch للتعرّف | قرأنا حقل `base_model` داخل [الملف المنشور v0.3.0](https://github.com/yuvrajraina/tinyfacematch/releases/tag/v0.3.0) بعد مطابقة بصمته: يشير إلى `buffalo_s/w600k_mbf.onnx`، ويسجّل إسقاط PCA إلى 128 بُعدًا. يكتب [سكربت التصدير](https://github.com/yuvrajraina/tinyfacematch/blob/3309650d497c54e683a6c761e82758810c655679/training/export_pca_onnx.py#L140-L143) هذه الحقول. [سياسة InsightFace](https://github.com/deepinsight/insightface/tree/master/python-package#license) تقصر نماذجها العامة على البحث غير التجاري. لا يكفي MIT للمستودع لاعتماد الملف. | تأكيد هوية الوزن الأساسي ومصدر بيانات الإسقاط وإذن يشمل الاشتقاق والتقييم التجاري والتوزيع. |
| Google ML Kit للكشف | يتيح [نموذجًا مضمّنًا](https://developers.google.com/ml-kit/vision/face-detection/android) و[نقاطًا للعينين والأنف والفم](https://developers.google.com/ml-kit/vision/face-detection/face-detection-concepts). لكن [شروط الخدمة](https://developers.google.com/ml-kit/terms) تنص على إرسال مقاييس الأداء والاستخدام إلى Google رغم معالجة الصور محليًا. هذا يخالف شرط المشروع بعدم قياس الاستخدام. | لا يُعتمد ما لم تتوفر آلية موثقة تمنع القياس مع استيفاء بقية شروط البيانات والحقوق. |
| dlib ResNet v1 للتعرّف | [المؤلف](https://github.com/davisking/dlib-models/blob/fd81b6308a6a73d4ce08859eb2f4b628a21e27a2/README.md) يتيح أوزانه للعموم ويذكر FaceScrub وVGG وصورًا جُمعت من الإنترنت. هذا لا يحسم حقوق مصادر التدريب المطلوبة للمشروع. | توثيق إضافي يربط مصادر التدريب ونطاق الإذن بالوزن المعني. ليس أولوية حاليًا. |
| AuraFace v1 للتعرّف | [بطاقة النموذج](https://huggingface.co/fal/AuraFace-v1/tree/af6d057c9b0ec4071d4c49c80e3539258798b609) لا تحدد مجموعات التدريب بالتفصيل المطلوب. ملف التعرّف وحده نحو 261 ميغابايت، ولم يُقَس على الجهاز. | استكمال توثيق البيانات قبل اختبار الحجم والزمن واستهلاك الذاكرة. |
| [InsightFace التجاري](https://www.insightface.ai/solutions/face-recognition-licensing) و[Luxand FaceSDK](https://www.luxand.com/facesdk/) | مساران احتياطيان، لا ترخيص مُقتنى ولا اعتماد. الأول يتيح بحث ترخيص أوزان مستقلة، والثاني حزمة تطوير يحتاج دمجها إلى تغيير مسار الاستدلال. | عرض مكتوب يحدد الطراز وحقوق التدريب والتقييم والتضمين في APK مدفوع، والتكلفة وشروط التفعيل دون شبكة وعدم نقل بيانات الوجه. لا تواصل أو شراء دون إذن المستخدم. |

### مسارات إضافية قيد البحث — 31 ديسمبر 2026

- **Qualcomm FaceDetLite للكشف:** تصف [بطاقة النموذج](https://huggingface.co/qualcomm/Lightweight-Face-Detection/blob/c6ac9bfbffbfa1a0da21ce0f75da212cfd493525/README.md) البيانات بأنها خاصة وتسمّي نقطة حفظ `qfd360_sl_model.pt`، بينما يختار [تنفيذ الإصدار نفسه](https://github.com/qualcomm/ai-hub-models/blob/v0.70.0/src/qai_hub_models/models/face_det_lite/model.py#L39) افتراضيًا `QFD_V3_superlite_060525_50_pickled.pt`. نحتاج ربط التصدير الفعلي بنقطة الحفظ والتحقق من ترتيب المعالم وحقوق البيانات والوزن.
- **Intel face-reidentification-retail-0095 للتعرّف:** يثبّت [بيان الإصدار](https://github.com/openvinotoolkit/open_model_zoo/blob/2023.0.0/models/intel/face-reidentification-retail-0095/model.yml) ملفات وبصمات وترخيصًا. يصف [دليل النموذج](https://github.com/openvinotoolkit/open_model_zoo/blob/2023.0.0/models/intel/face-reidentification-retail-0095/README.md) مدخل BGR وخرجًا من 256 قيمة؛ ليس بديلًا مباشرًا لعقد SFace. يُذكر LFW للتقييم ولا يحدّد ذلك بيانات التدريب.
- **SeetaFace6 للكشف والتعرّف:** يسرد [فهرس الإصدار](https://github.com/SeetaFace6Open/index#model) ملفات منفصلة للكشف والمعالم الخمسة والتعرّف الخفيف. يلزم إثبات مصدر التدريب ونطاق حق التوزيع لكل ملف خارجي، لا الاكتفاء بترخيص الشفرة.

هذه مراجعة لوثائق النشر فقط؛ لم تُستورد هذه الأوزان إلى التطبيق ولم تُختبر أو تُعتمد.

<a id="commercial-review"></a>
### مراجعة التوزيع بالتوازي مع اختبار الربط — 31 ديسمبر 2026

**النتيجة:** لا بديل معتمد للتوزيع بعد. لم تحسم المناقشات [329](https://github.com/opencv/opencv_zoo/issues/329) و[331](https://github.com/opencv/opencv_zoo/issues/331) و[332](https://github.com/opencv/opencv_zoo/issues/332) مصدر الملفين وإذن استخدامهما. راجعنا بطاقات الناشرين والفهارس فقط في هذه الجولة، من دون تنزيل الأوزان أو تشغيلها أو التواصل مع المورّدين.

| المسار | ماذا أثبت الناشر؟ | القرار في العهد |
|---|---|---|
| كشف ثم تحديد المعالم | يوفّر [SCRFD من jeandudey](https://huggingface.co/jeandudey/scrfd-500m-bn/tree/1bd90c42698478600241e0ca9fff64442082077c) صناديق دون معالم. يتوقّع [Intel landmarks-regression-retail-0009](https://github.com/openvinotoolkit/open_model_zoo/blob/27a654e312e7aa89ad72648784753d522e3a0a4e/models/intel/landmarks-regression-retail-0009/README.md) قصّة محكمة BGR بقياس 48×48 ويعيد النقاط الخمس. يذكر [البيان](https://github.com/openvinotoolkit/open_model_zoo/blob/27a654e312e7aa89ad72648784753d522e3a0a4e/models/intel/landmarks-regression-retail-0009/model.yml) بيانات داخلية وبصمات ملفّي XML وBIN ويحيل إلى [Apache-2.0](https://github.com/openvinotoolkit/open_model_zoo/blob/27a654e312e7aa89ad72648784753d522e3a0a4e/LICENSE). | أولوية البحث المفتوح للكشف. يلزم توثيق حقوق البيانات الداخلية وتوافق القصّ والإحداثيات وتصدير OpenVINO إلى مسار الهاتف. لا يكفي ملف BIN وحده، ولا يعالج هذا التعرّف على المالك. |
| كاشف NXP بنقاط خمس | تنسب [بطاقة NXP](https://huggingface.co/nxp/scrfd-500m-imx/blob/0dc6bbdc076e0af9458ed4a688a13a5052dfb47f/README.md) الترخيص MIT صراحةً إلى أوزان أعادت تدريبها على WIDER FACE، لا إلى الشفرة فقط. | يبقى سؤال بيانات التدريب. نسخة Vela أدناه مخصّصة لـ i.MX93 وليست ملف ONNX للهاتف. |
| تعرّف خفيف | يضع [Sabi](https://huggingface.co/sabi-vision/face-embedding/tree/ca95a356b854dd361185f80f10bdb4ef84d81132) وسم Apache-2.0 دون ربط ملف MobileFaceNet بسجل تدريب كافٍ. أما [Face100K-Edge](https://huggingface.co/sraivante/Face100K-Edge/blob/9afcc7a10e536f29e9eebc7d1a0cd9bd85d039af/README.md) فتدرّب لتصنيف عائلي مغلق، واستخدم DigiFace-1M ضمن الأمثلة السلبية. | نعلّق الأول ونستبعد الثاني من المسار التجاري في غياب إذن مستقل: يشمل [اتفاق DigiFace، 2.1 و5.5](https://github.com/microsoft/DigiFace1M/blob/1d173f305de9afefafb8589ce8e726ec685863e5/LICENSE) النماذج المدرّبة ضمن النتائج المقيّدة، فلا نعتمد على وسم المستودع وحده. |
| حزمة مدفوعة للكشف والتعرّف | يدرج [دليل Luxand](https://www.luxand.com/facesdk/documentation/redistributables.php) مكتبة Android ضمن ملفات إعادة التوزيع. يضع [اتفاق الترخيص](https://www.luxand.com/download/Luxand_FaceSDK_License_Agreement.pdf#page=4) شروطًا تتعلق بالتطبيق الواحد ونوع الترخيص والرسوم وضرورة المكتبة لتشغيل التطبيق. | نحتاج توضيحًا مكتوبًا لانطباق شرط الضرورة مع إمكان تشغيل المهام دون الوجه، ولحق التوزيع المدفوع ومصدر التدريب والتفعيل دون شبكة أو قياس استخدام. ليست إذنًا لتوزيع أوزان منفصلة. لا شراء أو مراسلة دون موافقة. |

**استبعاد التكرار:** تتطابق بصمة [LibreFaceRec للكشف](https://huggingface.co/LibreYOLO/librefacerec-det/tree/eb70d4437e23eb3662f26700288a3c544778ce3c) وحجمه مع YuNet المختار، وبصمة [LibreFaceRec للتعرّف](https://huggingface.co/LibreYOLO/librefacerec-l/tree/e8b0e91bf2931579177b9821171d35a759579df6) وحجمه مع [AuraFace](https://huggingface.co/fal/AuraFace-v1/tree/af6d057c9b0ec4071d4c49c80e3539258798b609). لا يُعدّ تغيير اسم الملف مصدر تدريب مستقلًا.

| الملف عند المراجعة المثبّتة أعلاه | البايتات | SHA-256 من بيانات Git LFS، لا من تشغيل أو تنزيل |
|---|---:|---|
| NXP i.MX93 · `scrfd_500m_256x256_uint8_vela.tflite` | 669872 | `c45eb3feeb3596329fca8f7fcb072073d08938ad8c0792c256daf67a0598d1eb` |
| Sabi · `tflite/face_embedding_mobilefacenet.tflite` | 5233552 | `be4bc7cfc53f7bc336d0f28b1ab92535f618c913a422b683210750f6b5354854` |
| Face100K-Edge · `model.onnx` | 393030 | `2659fa806fbd57371a995c1e67c65f62b48ad782a8394d002b7431153a20281c` |
| `librefacerec-det.onnx` | 232589 | `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4` |
| `librefacerec-l.onnx` و`glintr100.onnx` | 260694151 | `a7933ea5330113b01c9b60351d8f4c33003f145d8470ac5f0e52ee2effe25c60` |

## مرجع الملفات المفحوصة

بصمات Metrika وFaceDetector من بيانات النشر فقط. طابقت بصمات TinyFaceMatch وFaceX Nano ونسختَي SCRFD المحسوبة في الذاكرة بصمات النشر. لم تُشغّل النماذج. لا تشمل النتيجة إصدارات أو نسخًا غير المذكورة.

| الإصدار | الملف | SHA-256 المنشور |
|---|---|---|
| [SCRFD FP32](https://huggingface.co/jeandudey/scrfd-500m-bn/blob/1bd90c42698478600241e0ca9fff64442082077c/SHA256SUMS) | `scrfd_500m_bn-fp32.onnx` | `39144b7e6768bf4da009fd6040b7f16791546d878c39d9ec280e96a675f566e5` |
| [SCRFD INT8](https://huggingface.co/jeandudey/scrfd-500m-bn/blob/1bd90c42698478600241e0ca9fff64442082077c/SHA256SUMS) | `scrfd_500m_bn-int8.onnx` | `d60ffa70b3240e56fda8832152fca5bcaa41bfed7fe478cdea8e192e91e7d38b` |
| [shalev396 FaceDetector](https://huggingface.co/shalev396/face-recognition/blob/c895eabb59415dab429526d18034299a78907968/face_detector.safetensors) | `face_detector.safetensors` | `afae63139a3448c7cc1ea49b44842138daae1145d4c52ac63beb4668aceae0fd` |
| [FaceX Nano 1.0](https://github.com/facex-engine/facex/releases/tag/facex-nano-1.0) | `facex_nano.onnx` | `bd0094143bb4c7d04a76dcdad4e332f5985847b921ec4d6678c3fd89aaea3889` |
| [Metrika tiny](https://huggingface.co/metrika-labs/FaceDetector-tiny/blob/a64bfa4403e53b1cc3eb2298dadae0df02f791b0/config.json) | `onnx/model.onnx` | `4ce6ab4135fb1cf0902277f19c1b8fc38d3c577210d9f8bfd8c07c5a41164cdd` |
| [Metrika small](https://huggingface.co/metrika-labs/FaceDetector-small/blob/2714889ad582cd222ecb462c3388ae75ee910394/config.json) | `onnx/model.onnx` | `019f04bea7793c298bf9a49d626f0b75a7c3d4918bbffd59a299272c5c0803f5` |
| [Metrika medium](https://huggingface.co/metrika-labs/FaceDetector-medium/blob/c5daea0ecaa32d8234011081983b379c7d7a17dd/config.json) | `model.onnx` | `e889c2c549dd275d81243a82b505db3ed4240ec3f2f3b1eb46eb847dcf3c3bdd` |
| TinyFaceMatch v0.3.0 | `tinyfacematch-128-pretrained.onnx` | `6d8588c1dc1f91fab930be355d33d4b6be0b74d70c46ae0f9c65d89be2865aa4` |

## ترتيب المراجعة التالية

1. مراجعة أي رد موثّق على أسئلة [الملفين](https://github.com/opencv/opencv_zoo/issues/329) و[YuNet](https://github.com/opencv/opencv_zoo/issues/332) و[SFace](https://github.com/opencv/opencv_zoo/issues/331) ومطابقته مع البصمات في كتالوج التطبيق. تبقى المسودات خاصة.
2. إعطاء الأولوية لمحرك تعرّف خفيف موثّق التدريب وكاشف يوفّر النقاط الخمس. يمكن استبدال أحدهما دون الآخر إذا ثبت التوافق. تسجيل دليل التقييم الداخلي ودليل التوزيع كلًّا على حدة.
3. بعد اعتماد التجربة فقط، قياس زمن المعالجة والذاكرة واستهلاك البطارية ودقة المالك والأقفال الخاطئة على الهاتف. عرض النتيجة قبل تغيير الاختيار أو العتبة أو تفعيل القفل.
