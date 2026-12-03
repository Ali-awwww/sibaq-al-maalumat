-- confirm-v1514-lang.sql
-- سباق المعلومات v1.5.14 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1514-async-lang.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
--
-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) عمود question_lang غير موجود بعد في rooms.
SELECT column_name, data_type, column_default, is_nullable
  FROM information_schema.columns
  WHERE table_schema = 'public'
    AND table_name = 'rooms'
    AND column_name = 'question_lang';
--    المتوقع: صفر صفوف.
--    إن ظهر صف واحد فالترحيل طُبِّق من قبل — آمن، تابع إلى الجزء (ب)
--    للتحقق فقط.
--
-- 2) سلامة ما عداها — أعمدة الإعدادات الثلاثة من v1.5.8 ما زالت موجودة
--     بقيمها الافتراضية نفسها (الترحيل الجديد لا يمسّها).
SELECT column_name, data_type, column_default, is_nullable
  FROM information_schema.columns
  WHERE table_schema = 'public'
    AND table_name = 'rooms'
    AND column_name IN ('question_count', 'question_seconds', 'match_seconds')
  ORDER BY column_name;
--    المتوقع: 3 صفوف بالضبط:
--    match_seconds | integer | NULL | YES
--    question_count | integer | 10 | NO
--    question_seconds | integer | 15 | NO
--
-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1514-async-lang.sql:
--
-- 3) عمود question_lang موجود الآن، نصي، افتراضي 'ar'، غير قابل للقيم الفارغة.
SELECT column_name, data_type, column_default, is_nullable
  FROM information_schema.columns
  WHERE table_schema = 'public'
    AND table_name = 'rooms'
    AND column_name = 'question_lang';
--    المتوقع: صف واحد بالضبط:
--    question_lang | text | 'ar'::text | NO
--
-- 4) كل الغرف الموجودة أخذت القيمة الافتراضية 'ar' (البنك الكامل) — لا
--     غرفة قديمة تحوّلت إلى مباراة إنجليزية بصمت.
SELECT question_lang, count(*) AS rooms
  FROM public.rooms
  GROUP BY question_lang;
--    المتوقع: صف واحد: question_lang = 'ar' (أو صفر صفوف إن لم تكن هناك
--    غرف بعد). أي صف بقيمة 'en' هنا — قبل أن ينشئ أحد غرفة على v1.5.14 —
--    يعني خطأً في التطبيق: أوقف وأبلغ المنسق.
--
-- 5) قائمة أعمدة rooms كاملة — للعين فقط: يجب أن تكون القائمة السابقة
--     نفسها زائد question_lang، لا عمود آخر أُضيف أو حُذف.
SELECT column_name, data_type
  FROM information_schema.columns
  WHERE table_schema = 'public'
    AND table_name = 'rooms'
  ORDER BY column_name;
--    المتوقع: القائمة المعهودة زائد question_lang | text. أي عمود جديد
--    غيره، أو غياب أحد أعمدة v1.5.8، يعني: أوقف التطبيق وأبلغ المنسق.
