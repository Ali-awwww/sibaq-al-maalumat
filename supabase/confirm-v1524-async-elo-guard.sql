-- confirm-v1524-async-elo-guard.sql
-- سباق المعلومات — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1524-async-elo-guard.sql وبعده
-- (حارس الحسم في apply_match_elo — بلاغ كونان المراجع 2026-12-12).
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
--
-- هنا اختبار دخان آمن فقط (6): بلا سياق مصادقة في SQL Editor يكون
-- auth.uid() ‏NULL‏ فيرجع false دون أي أثر. الفحص السلوكي الكامل
-- (مباراة playing يرجع false بلا صف حراسة، ثم بعد الحسم يرجع true
-- مرة واحدة؛ فائز مخالف للمسجل يرجع false؛ expired بلا فائز يرجع
-- false؛ expired بفائز انسحاب يرجع true) يحتاج سياق مصادقة لاعب
-- حقيقي — يُنفَّذ من عميل اختبار لا من SQL Editor.

-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) دالة apply_match_elo موجودة أصلاً (صف واحد)؛ الترحيل يعيد
--     تعريفها فقط — لا صف جديد.
SELECT count(*) AS rpc_rows FROM pg_proc WHERE proname = 'apply_match_elo';
--    المتوقع: 1.

-- 2) عمودا status وwinner_id موجودان على matches (يقرأهما الحارس).
SELECT column_name, data_type FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches'
    AND column_name IN ('status', 'winner_id')
  ORDER BY column_name;
--    المتوقع: صفان — status نصي، winner_id من نوع uuid.

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1524-async-elo-guard.sql:

-- 3) الدالة موجودة، SECURITY DEFINER، ترجع boolean.
SELECT p.proname, p.prosecdef, pg_get_function_result(p.oid) AS returns,
       pg_get_function_arguments(p.oid) AS args
  FROM pg_proc p WHERE p.proname = 'apply_match_elo';
--    المتوقع: صف واحد، prosecdef = true، returns = boolean،
--    args = p_match_id uuid, p_winner_id uuid.

-- 4) الدالة تحمل حارس الحسم + الحراس السابقين كلهم.
SELECT (pg_get_functiondef(oid) LIKE '%v_status = ''finished''%') AS has_finished_guard,
       (pg_get_functiondef(oid) LIKE '%v_status = ''expired''%') AS has_expired_guard,
       (pg_get_functiondef(oid) LIKE '%p_winner_id is not distinct from v_winner%') AS matches_recorded_winner,
       (pg_get_functiondef(oid) LIKE '%auth.uid() is distinct from v_p1%') AS has_membership_guard,
       (pg_get_functiondef(oid) LIKE '%v_any_profile%') AS has_profile_existence_check,
       (pg_get_functiondef(oid) LIKE '%on conflict (match_id) do nothing%') AS has_once_guard,
       (pg_get_functiondef(oid) LIKE '%32 * (s1 - e1)%') AS has_k32_winner,
       (pg_get_functiondef(oid) LIKE '%32 * (s2 - e2)%') AS has_k32_loser
  FROM pg_proc WHERE proname = 'apply_match_elo';
--    المتوقع: صف واحد، كل الأعمدة الثمانية = true.

-- 5) الدالة قابلة للتنفيذ من authenticated فقط.
SELECT has_function_privilege('authenticated', 'public.apply_match_elo(uuid, uuid)', 'execute') AS authenticated_can_execute,
       has_function_privilege('anon', 'public.apply_match_elo(uuid, uuid)', 'execute') AS anon_can_execute;
--    المتوقع: authenticated_can_execute = true، anon_can_execute = false.

-- 6) اختبار دخان آمن (بلا سياق مصادقة يكون auth.uid() ‏NULL‏ —
--     يرجع false دون مطالبة بصف حراسة ودون أي أثر):
SELECT public.apply_match_elo('00000000-0000-0000-0000-000000000000', NULL) AS smoke_result;
--    المتوقع: smoke_result = false، وبلا خطأ.

-- 7) سلامة ما عداها — أسماء سياسات matches كما قبل التطبيق
--      (الترحيل لم يمسّ أي سياسة). نفّذ هذا الاستعلام قبل التطبيق
--      أيضاً وقارن القائمتين.
SELECT policyname FROM pg_policies WHERE tablename = 'matches' ORDER BY policyname;
--      المتوقع: نفس الأسماء تماماً كما قبل التطبيق.
