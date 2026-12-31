# نشر سباق المعلومات

آخر تحديث: 2026-12-31. التطبيق الأصيل Kotlin/Compose في `app/`،
وهاتف علي هو الحكم الأخير على أي إصدار.

## الطريقة المعتمدة: تلقائية عند الدفع

دفع `main` برقم نسخة جديد (`versionName`/`versionCode` في
`app/build.gradle.kts`، والعداد تصاعدي لا يُعاد) يشغّل
`.github/workflows/release.yml`:

1. يقرأ رقم النسخة، ويتخطى بهدوء إن كان الإصدار منشوراً أصلاً.
2. يشغّل اختبارات الوحدة `:app:testDebugUnitTest` — فشلها يوقف النشر.
3. يبني APK موقّعاً بمفتاح v2 ويتحقق من بصمة الشهادة:
   `ce850ce4fcfbc581b254005e5722decb11fa8d363d7260471d6454df4c01c0a2`
4. ينشئ GitHub Release `v<versionName>` بملاحظات من أول قسم في
   `RELEASE_NOTES.md`، ثم يولّد `delta-release.yml` تحديث الفرق.
5. المعرض (apps-showcase) يلتقط أحدث إصدار تلقائياً؛ يُعلن «ما الجديد»
   في غرفة الفريق مع رابط المنصة.

## الأسرار (أسماء فقط، في GitHub Actions)

`SIBAQ_KEYSTORE_BASE64_V2`، `SIBAQ_STORE_PASSWORD`، `SIBAQ_KEY_ALIAS`،
`SIBAQ_KEY_PASSWORD`. الأسرار القديمة بلا بادئة SIBAQ تخص المفتاح
المحروق ونسخة الويب، لا تُستعمل أبداً. بسبب تغيير المفتاح في
2026-12-15 يجب حذف النسخ الأقدم من v1.0.8 قبل التثبيت.

قبل كل إصدار: حدّث `RELEASE_NOTES.md` بقسم «ما الجديد» بلغة
المستخدم، وشغّل `python3 tools/bank_audit.py` إن مسّ البنك.
