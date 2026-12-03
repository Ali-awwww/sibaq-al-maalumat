-- confirm-v1517-async-duration-guard.sql
-- سباق المعلومات v1.5.17 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1517-async-duration-guard.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
--
-- ملاحظة: الفحوص هنا ثابتة فقط (وجود الدالة والمحفّز ونصهما).
-- الفحص السلوكي — مدة فوق السقف تُرفَض، ومدة عند السقف تُسمَح،
-- ومدة سالبة تُرفَض، وصف بلا غرفة يُسمَح — لا يمكن تنفيذه على جدول
-- مؤقت، لأن دالة الحارس SECURITY DEFINER تستعلم public.matches
-- وpublic.rooms مباشرة (search_path = public) فلا ترى الجداول
-- المؤقتة. الإثبات السلوكي الكامل في pglite-1.5.17.mjs (يُشغَّل
-- قبل النشر)، والخطوة الحيّة في LIVE-TEST-1.5.17.md §235.

-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) دالة الحارس يجب ألا توجد بعد (0 صفوف) في أول تطبيق؛ وإن ظهر
--     صف واحد فالترحيل أُعيد تشغيله — آمن، تابع.
SELECT count(*) AS guard_rows FROM pg_proc WHERE proname = 'async_result_duration_guard';
--    المتوقع: 0 (أول تطبيق) أو 1 (إعادة تشغيل آمنة).

-- 2) المحفّز يجب ألا يوجد بعد.
SELECT count(*) AS trigger_rows FROM pg_trigger
  WHERE tgrelid = 'public.results'::regclass
    AND tgname = 'async_result_duration_guard_trigger';
--    المتوقع: 0 (أول تطبيق) أو 1 (إعادة تشغيل آمنة).

-- 3) سلامة ما قبلها — الأعمدة التي يعتمد عليها الحارس موجودة.
SELECT column_name FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'results'
    AND column_name IN ('duration_seconds', 'match_id')
  ORDER BY column_name;
--    المتوقع: صفان: duration_seconds، match_id.
SELECT column_name FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches'
    AND column_name IN ('room_id')
  ORDER BY column_name;
--    المتوقع: صف واحد: room_id.
SELECT column_name FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'rooms'
    AND column_name IN ('question_count', 'question_seconds')
  ORDER BY column_name;
--    المتوقع: صفان: question_count، question_seconds.

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1517-async-duration-guard.sql:

-- 4) الدالة موجودة، SECURITY DEFINER، وتذكر سقف الأسئلة × الثواني
--     ورفض المدة السالبة.
SELECT p.proname, p.prosecdef,
       (pg_get_functiondef(p.oid) LIKE '%question_count%') AS reads_question_count,
       (pg_get_functiondef(p.oid) LIKE '%question_seconds%') AS reads_question_seconds,
       (pg_get_functiondef(p.oid) LIKE '%exceeds the race cap%') AS has_cap_error,
       (pg_get_functiondef(p.oid) LIKE '%must not be negative%') AS rejects_negative
  FROM pg_proc p WHERE p.proname = 'async_result_duration_guard';
--    المتوقع: صف واحد، prosecdef = true، وكل الأعمدة الأربعة = true.

-- 5) المحفّز موجود ومفعّل على results، وينفّذ دالة الحارس نفسها.
SELECT t.tgname, t.tgenabled,
       p.proname AS function_name
  FROM pg_trigger t
  JOIN pg_proc p ON p.oid = t.tgfoid
  WHERE t.tgrelid = 'public.results'::regclass
    AND t.tgname = 'async_result_duration_guard_trigger';
--    المتوقع: صف واحد، tgname = async_result_duration_guard_trigger،
--    tgenabled = 'O' (مفعّل)، function_name = async_result_duration_guard.

-- 6) سلامة ما عداها — عدد سياسات results وأسماؤها كما قبل التطبيق
--     (الترحيل لم يمسّ أي سياسة).
SELECT count(*) AS results_policy_count FROM pg_policies WHERE tablename = 'results';
--    المتوقع: نفس العدد كما قبل التطبيق.
