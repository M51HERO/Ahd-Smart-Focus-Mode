# حقوق نموذجَي الوجه في العهد

مراجعة 31 ديسمبر 2026 للتجربة الداخلية التي تسبق توزيعًا تجاريًا. المعالجة محلية على Android. يُقارَن الوجه بقوالب مالك واحد، وقد يفحص اختبار الحضور عدة وجوه في الإطار. لا يحتاج تطبيق Windows الحالي إلى الأوزان.

**القرار الحالي** ثبت ترخيص الملفين المنشور من OpenCV وتطابقت هويتهما مع الكتالوج. لم تكتمل مراجعة مصدر التدريب التي يشترطها المشروع. تظل التجربة الفعلية والتوزيع التجاري معلّقين لكل ملف على حدة. لا توجد موافقة إضافية قدّمها صاحب المشروع. هذا تقييم للأدلة المتاحة، ولا نفترض أن ترخيص البيانات ينتقل حتمًا إلى الأوزان أو أن ترخيص الأوزان يحسم كل حقوق البيانات.

**تحديث تتبّع المصدر بعد #100:** يربط [سجل المرشّحين والفحص الساكن](FACE_MODEL_CANDIDATES.md) ملف YuNet بنقطة حفظ يذكر إعدادها WIDER FACE ووسوم labelv2، ويثبت تطابق القيم المشتركة في تصديرَي SFace لشهرَي سبتمبر وديسمبر 2021. جرت المقارنة على الملفات نفسها دون استدلال، وهي منفصلة عن فحص مؤشرات Git LFS أدناه. لم نحصل على دليل إضافي يحسم الإذن لأيّ منهما.

## الأدلة المثبّتة

راجعت [شجرة OpenCV Zoo](https://github.com/opencv/opencv_zoo/tree/48b10fa505aeb51fbd127fc60a5c660040e823b7/models) ومؤشّر Git LFS عند إدخال كل ملف. يطابق الحجم وبصمة SHA-256 القيم في [كتالوج التطبيق](../android/app/src/main/java/io/github/m51hero/covenant/FaceModelArtifacts.kt). لم يتطلب هذا الفحص تنزيل الأوزان أو تشغيلها. يشمل بيان كل مجلد جميع ملفاته، بما فيها ملف ONNX المعني.

| الملف | المصدر والترخيص | ما يحتاج إلى حسم |
|---|---|---|
| YuNet 2023mar، 232589 بايت | [إدخال الملف](https://github.com/opencv/opencv_zoo/commit/f12e12798e8314f7c074a6656816c048dcc95b7a) · [بيان النطاق](https://github.com/opencv/opencv_zoo/blob/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_detection_yunet/README.md#license) · [MIT](../android/app/src/debug/assets/model-licenses/YuNet-MIT.txt) | يصف [مستودع التدريب المحال إليه](https://github.com/ShiqiYu/YuNet.train/blob/a61a428929148171b488f024b5d6774f93cdbc13/README.md) استخدام WIDER FACE وإعادة وسم بيانات التدريب. يشير [تعليق المؤلف سنة 2020](https://github.com/ShiqiYu/YuNet.train/issues/14#issuecomment-629786640) إلى WIDER FACE، لكنه يسبق ملف مارس 2023. نحتاج تحديد بيانات هذا الوزن وقيودها الفعلية ومدى انطباقها عليه. |
| SFace 2021dec، 38696353 بايت | [إدخال الملف](https://github.com/opencv/opencv_zoo/commit/ba91a3b91d00d76e86540d4013f944bd6b514e39) · [بيان النطاق](https://github.com/opencv/opencv_zoo/blob/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_recognition_sface/README.md#license) · [Apache-2.0](../android/app/src/debug/assets/model-licenses/SFace-Apache-2.0.txt) | ينسب OpenCV النموذج إلى Yaoyao Zhong والتحويل إلى Chengrui Wang. يذكر [مستودع المؤلف](https://github.com/zhongyy/SFace) تجارب على مجموعات مختلفة من دون ربطها بهذا الملف. [رد عضو OpenCV](https://github.com/opencv/opencv_zoo/issues/318#issuecomment-5924130418) عن Apache في نقاش نسخة INT8 لا يوثّق سلسلة تدريب نسخة FP32. |

راقب [YuNet #326](https://github.com/opencv/opencv_zoo/issues/326) و[#332](https://github.com/opencv/opencv_zoo/issues/332) و[الملفين #329](https://github.com/opencv/opencv_zoo/issues/329) و[SFace #313](https://github.com/opencv/opencv_zoo/issues/313) و[#331](https://github.com/opencv/opencv_zoo/issues/331) و[#335](https://github.com/opencv/opencv_zoo/issues/335) و[#336](https://github.com/opencv/opencv_zoo/issues/336) و[مستودع المؤلف #10](https://github.com/zhongyy/SFace/issues/10). لم أجد فيها جوابًا موثّقًا يحسم السؤالين للملفين المحددين. [إذن Metrika المنشور](https://github.com/opencv/opencv_zoo/issues/326#issuecomment-7920366699) يخص أوزانًا أخرى.

## ما يلزم قبل الانتقال

1. **للتجربة** وثّق لكل بصمة مصدر التدريب وأي أوزان أولية وقيودها، ودليل شمول التقييم الداخلي المرتبط بمنتج تجاري. يمكن أن يكون الدليل بيانًا رسميًا منشورًا أو ردًا موثقًا من الجهة المخوّلة. احتفظ بالمراسلات الخاصة خارج Git. سجّل مرجع الدليل، نطاقه، تاريخ المراجعة، المسؤول والقرار لكل ملف. اطلب موافقة الأشخاص على الالتقاط قبل القياس.
2. **للتوزيع** راجع شمول الاستخدام المدفوع وإعادة توزيع الملف داخل التطبيق أو إتاحته منفصلًا. يجيز نصّا MIT وApache-2.0 الاستخدام التجاري وإعادة التوزيع ضمن شروطهما. أرفق إشعار حق المؤلف والإذن كاملين لـYuNet ونسخة Apache-2.0 لـSFace، واحتفظ بالإشعارات المنطبقة وانقل إشعارات NOTICE إن وُجدت وبيّن تغييرات الملفات عند تعديلها وفق [البند 4](https://www.apache.org/licenses/LICENSE-2.0#redistribution). لم يظهر NOTICE في الشجرة المثبّتة. أعد المراجعة لأي ملف آخر أو إعادة تصدير أو تكميم أو تغيير في قناة التوزيع.
3. **للبناء** تعرض نسخة debug النصين من الإعدادات وتفحص CI بصمتيهما وغياب الأوزان. لا ينتقل مجلد debug إلى إصدار الإنتاج. قبل أي شحن فعلي أدرج النصوص والإسنادات المطلوبة في الحزمة التي تحمل الأوزان وتحقق منها. خيار البناء المحلي والاستيراد والتحقق من البصمات لا يثبت أي منها إذنًا.

| الملف | تجربة مرتبطة بالمنتج | توزيع مدفوع | الدليل الإضافي وتاريخ الاعتماد |
|---|---|---|---|
| YuNet 2023mar | معلّق | معلّق | لا يوجد حتى الآن |
| SFace 2021dec | معلّق | معلّق | لا يوجد حتى الآن |
