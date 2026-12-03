-- confirm-v1518-async-duration-guard.sql
-- سباق المعلومات v1.5.18 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1518-async-duration-guard.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
--
-- ملاحظة: الفحوص هنا ثابتة فقط (وجود الدالة والمحفّز ونصهما).
-- الفحص السلوكي — غرفة بثوانٍ مزوَّرة (5) يُقصّ سقفها إلى 15 ث
-- فيُقبل 150 ويُرفض 151، ومدة فوق السقف تُرفَض، ومدة سالبة تُرفَض —
-- في pglite-1.5.18.mjs (يُشغَّل قبل النشر).
--
-- N12 (v1.5.18): الفحص (6) يسرد أسماء السياسات صراحةً للمقارنة
-- بدل «نفس العدد كما قبل» بلا خط أساس — نفّذه قبل التطبيق وبعده
-- وقارن القائمتين سطراً بسطر.

-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) دالة الحارس موجودة أصلاً من v1.5.17 (صف واحد)؛ الترحيل يعيد
--     تعريفها فقط — لا صف جديد.
SELECT count(*) AS guard_rows FROM pg_proc WHERE proname = 'async_result_duration_guard';
--    المتوقع: 1 (من v1.5.17).

-- 2) المحفّز موجود أصلاً من v1.5.17 (صف واحد).
SELECT count(*) AS trigger_rows FROM pg_trigger
  WHERE tgrelid = 'public.results'::regclass
    AND tgname = 'async_result_duration_guard_trigger';
--    المتوقع: 1 (من v1.5.17).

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
-- migration-v1518-async-duration-guard.sql:

-- 4) الدالة موجودة، SECURITY DEFINER، وتذكر القصّ على القائمة
--     [10، 15، 20، 30] ورفض المدة السالبة.
SELECT p.proname, p.prosecdef,
       (pg_get_functiondef(p.oid) LIKE '%question_count%') AS reads_question_count,
       (pg_get_functiondef(p.oid) LIKE '%question_seconds%') AS reads_question_seconds,
       (pg_get_functiondef(p.oid) LIKE '%not in (10, 15, 20, 30)%') AS clamps_seconds_list,
       (pg_get_functiondef(p.oid) LIKE '%exceeds the race cap%') AS has_cap_error,
       (pg_get_functiondef(p.oid) LIKE '%must not be negative%') AS rejects_negative
  FROM pg_proc p WHERE p.proname = 'async_result_duration_guard';
--    المتوقع: صف واحد، prosecdef = true، وكل الأعمدة الخمسة = true.

-- 5) المحفّز موجود ومفعّل على results، وينفّذ دالة الحارس نفسها.
SELECT t.tgname, t.tgenabled,
       p.proname AS function_name
  FROM pg_trigger t
  JOIN pg_proc p ON p.oid = t.tgfoid
  WHERE t.tgrelid = 'public.results'::regclass
    AND t.tgname = 'async_result_duration_guard_trigger';
--    المتوقع: صف واحد، tgname = async_result_duration_guard_trigger،
--    tgenabled = 'O' (مفعّل)، function_name = async_result_duration_guard.

-- 6) سلامة ما عداها — أسماء سياسات results كما قبل التطبيق
--     (الترحيل لم يمسّ أي سياسة). نفّذ هذا الاستعلام قبل التطبيق
--     أيضاً وقارن القائمتين.
SELECT policyname FROM pg_policies WHERE tablename = 'results' ORDER BY policyname;
--    المتوقع: نفس الأسماء تماماً كما قبل التطبيق.
