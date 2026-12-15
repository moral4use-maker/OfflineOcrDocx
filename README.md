# تطبيق OCR أوفلاين إلى DOCX (Android)

تم تحديث القالب ليدعم تحميل نماذجك المسماة كما في لقطة الشاشة، مع تمكين NNAPI تلقائياً عند التوفر.
الكود ينشئ جلسات ONNX Runtime للنماذج التالية ويهيئ خطوط المعالجة، مع بقاء Postprocess لكشف النص وفك ترميز النص TODO.

المجلدات المهمة:
- app/src/main/assets/models/ : ضع ملفات ONNX التالية (أو بدائلها بنفس الأسماء):
  - PP-DocLayout-M_int8.onnx (أو PP-DocLayout-M/S/fp16)
  - PP-OCRv6_medium_det_int8.onnx (أو small_det/medium_det_fp16/PP-OCRv5_mobile_det)
  - PP-LCNet_x1_0_doc_ori.onnx (اختياري)
  - PP-LCNet_x0_25_textline_ori.onnx (اختياري)
  - PP-OCRv6_medium_rec_int8.onnx (إن كان متعدد اللغات)
  - arabic_PP-OCRv5_mobile_rec.onnx (اختياري)
  - en_PP-OCRv5_mobile_rec.onnx (اختياري)
  - SLANet_plus.onnx (هيكل الجداول)

- app/src/main/java/com/example/offlineocrdocx/model/ModelRegistry.kt : يحدد أسماء الملفات المستخدمة من الأصول.
- ocr/OrtSessionManager.kt : تفعيل NNAPI (SDK ≥ 27) وضبط الخيوط.
- ocr/LayoutAnalyzer.kt, TextDetector.kt, TextRecognizer.kt : تنفيذ التحميل + الاستدعاء + TODO للمعالجات اللاحقة.

التشغيل الحالي:
- يولد ملف DOCX بنص تجريبي RTL/LTR للتأكد من صلاحية التصدير. بعد إتمام Postprocess وDecoder سيظهر نص OCR الحقيقي.

الخطوات التالية (مطلوبة لإخراج OCR فعلي):
1) TextDetector: تطبيق DB postprocess (thresh + box extraction + unclip + mapping للإحداثيات للصورة الأصلية).
2) TextRecognizer: إضافة قاموس الحروف (dictionary) وفك الترميز CTC/Attention لتحويل المخرجات إلى نص.
3) LayoutAnalyzer: فك ترميز مخرجات DocLayout إلى كتل نوعية (نص/جدول/صورة/معادلة).
4) SLANet_plus: تحويل البنية إلى خلايا rows/cols مع rowSpan/colSpan ثم بناء جدول DOCX.

الأداء:
- استخدم نماذج int8 قدر الإمكان. عدد خيوط 2–4. NNAPI مفعّل تلقائياً عند الأجهزة الداعمة.

التخصيصات الأخيرة:
- تقدير أنماط الخط (غامق/مائل) عبر Heuristics على كل صندوق نصي وتمريرها إلى DOCX (run.setBold / run.setItalic).
- دعم RTL/Bidi على مستوى الفقرة، وخط افتراضي "Amiri" للعربية و"Calibri" لللاتينية.
- الاحتفاظ بالتشكيل طالما أنه موجود في القاموس/الناتج من نموذج التعرف.
- لا تزال الرسومات/الأشكال والجداول تتطلب تفعيل DocLayout/SLANet_plus لإعادة البناء الدقيق داخل DOCX.

المستجدات:
- تفعيل مصنف اتجاه المستند/السطر (LCNet) للالتفاف 0/180 تلقائياً.
- محاولة فك مخرجات DocLayout إلى كتل نص/جدول/صورة/معادلة.
- هيكل أولي لـ SLANet_plus لاستخراج جداول؛ يعود بصورة الجدول كحل بديل إن فشل فك البنية.
- تحسين كشف النص إلى رباعيات تقريبية مع unclip.
- دمج خلايا الجداول (rowSpan/colSpan) داخل DOCX.

الإعدادات الافتراضية المعتمدة:
- minSdk = 26، المعمارية arm64-v8a فقط افتراضياً (يمكن إضافة armeabi-v7a عند الحاجة). يتطلب Apache POI المستخدم لتصدير DOCX Android 8.0 (API 26) أو أحدث.
- DPI = 300، الخيوط = 3، NNAPI مفعّل تلقائياً.
- المعادلات تُدرج صوراً. الجداول تُبنى بنيوياً مع SLANet_plus، وإن فشل تُدرج صورة.
- خطوط DOCX: Amiri للعربية و Calibri للاتينية.

استيراد النماذج والقواميس بعد التثبيت:
- أضفنا شاشة "إدارة النماذج والقواميس" من الصفحة الرئيسية.
- يمكنك استيراد ملفات ONNX وTXT من وحدة التخزين المحلية. يتم نسخها إلى:
  - models -> Android/data/<package>/files/models
  - dicts  -> Android/data/<package>/files/dicts
- يفضّل تسمية الملفات كما في ModelRegistry/DictRegistry؛ عند عدم التطابق، سنستخدم الاسم كما هو.
- يفضل استيراد: DocLayout، Detector، Recognizer، LCNet (اختياري)، SLANet_plus (جداول) وقواميسها.

تدفق الاستخدام:
- اختر PP-OCRv5 أو PP-OCRv6 ثم استورد الملفات المطلوبة في الخانات المطابقة. تعرض كل خانة اسم الملف المتوقع، والاسم الأصلي للملف المستورد، وحجمه.
- اختر صورة أو PDF واضغط "Start extraction". يظهر مؤشر تقدم أثناء المعالجة.
- عند وجود محتوى مستخرج، تفتح شاشة معاينة للمحتوى ويتيح زر "Download DOCX" اختيار مكان حفظ مستند Word. إذا لم يُستخرج أي محتوى، لن يُنشأ مستند فارغ.
