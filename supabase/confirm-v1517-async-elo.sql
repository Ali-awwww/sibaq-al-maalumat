-- confirm-v1517-async-elo.sql
-- سباق المعلومات v1.5.17 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1517-async-elo.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
--
-- ملاحظة: الفحص السلوكي الكامل — تطبيق مرة واحدة (استدعاء ثانٍ
-- يرجع false دون تغيير)، وحساب K=32 الصحيح، والتعادل 0.5، ورفض
-- فائز ليس طرفاً، ورفض غير العضو — في pglite-1.5.17.mjs (يُشغَّل
-- قبل النشر). هنا اختبار دخان آمن فقط (6): بلا سياق مصادقة في
-- SQL Editor يكون auth.uid() ‏NULL‏ فيرجع false دون أي أثر.

-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) دالة apply_match_elo يجب ألا توجد بعد (0 صفوف) في أول تطبيق؛
--     وإن ظهر صف واحد فالترحيل أُعيد تشغيله — آمن، تابع.
SELECT count(*) AS rpc_rows FROM pg_proc WHERE proname = 'apply_match_elo';
--    المتوقع: 0 (أول تطبيق) أو 1 (إعادة تشغيل آمنة).

-- 2) جدول elo_applied يجب ألا يوجد بعد.
SELECT count(*) AS elo_table_rows FROM information_schema.tables
  WHERE table_schema = 'public' AND table_name = 'elo_applied';
--    المتوقع: 0 (أول تطبيق) أو 1 (إعادة تشغيل آمنة).

-- 3) عمود rating يجب ألا يوجد بعد على profiles.
SELECT count(*) AS rating_col_rows FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'profiles'
    AND column_name = 'rating';
--    المتوقع: 0 (أول تطبيق) أو 1 (إعادة تشغيل آمنة).

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1517-async-elo.sql:

-- 4) الدالة موجودة، SECURITY DEFINER، ترجع boolean.
SELECT p.proname, p.prosecdef, pg_get_function_result(p.oid) AS returns,
       pg_get_function_arguments(p.oid) AS args
  FROM pg_proc p WHERE p.proname = 'apply_match_elo';
--    المتوقع: صف واحد، prosecdef = true، returns = boolean،
--    args = p_match_id uuid, p_winner_id uuid.

-- 5) الدالة تشترط العضوية + صف الحراسة مرة-واحدة + صيغة K=32.
SELECT (pg_get_functiondef(oid) LIKE '%auth.uid() is distinct from v_p1%') AS has_membership_guard,
       (pg_get_functiondef(oid) LIKE '%on conflict (match_id) do nothing%') AS has_once_guard,
       (pg_get_functiondef(oid) LIKE '%32 * (s1 - e1)%') AS has_k32_winner,
       (pg_get_functiondef(oid) LIKE '%32 * (s2 - e2)%') AS has_k32_loser,
       (pg_get_functiondef(oid) LIKE '%power(10.0, (rr2 - rr1) / 400.0)%') AS has_expected_score,
       (pg_get_functiondef(oid) LIKE '%winner is not a player of this match%') AS rejects_bad_winner
  FROM pg_proc WHERE proname = 'apply_match_elo';
--    المتوقع: صف واحد، كل الأعمدة الستة = true.

-- 6) الدالة قابلة للتنفيذ من authenticated فقط.
SELECT has_function_privilege('authenticated', 'public.apply_match_elo(uuid, uuid)', 'execute') AS authenticated_can_execute,
       has_function_privilege('anon', 'public.apply_match_elo(uuid, uuid)', 'execute') AS anon_can_execute;
--    المتوقع: authenticated_can_execute = true، anon_can_execute = false.

-- 7) اختبار دخان آمن (بلا سياق مصادقة يكون auth.uid() ‏NULL‏ —
--     يرجع false دون مطالبة بصف حراسة ودون أي أثر):
SELECT public.apply_match_elo('00000000-0000-0000-0000-000000000000', NULL) AS smoke_result;
--    المتوقع: smoke_result = false، وبلا خطأ.
SELECT count(*) AS elo_applied_rows_after_smoke FROM public.elo_applied;
--    المتوقع: 0 (الدخان لم يطالب بأي صف حراسة).

-- 8) عمود rating موجود على profiles: عدد صحيح، افتراضي 1200.
SELECT column_name, data_type, column_default
  FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'profiles'
    AND column_name = 'rating';
--    المتوقع: صف واحد، data_type = integer، column_default = 1200.

-- 9) جدول elo_applied: مفتاح أساسي match_id، وRLS مفعّلة بلا أي
--     سياسة (الدالة وحدها تلمسه).
SELECT count(*) AS pk_rows
  FROM information_schema.table_constraints
  WHERE table_schema = 'public' AND table_name = 'elo_applied'
    AND constraint_type = 'PRIMARY KEY';
--    المتوقع: 1.
SELECT relname, relrowsecurity AS rls_enabled
  FROM pg_class WHERE oid = 'public.elo_applied'::regclass;
--    المتوقع: صف واحد، rls_enabled = true.
SELECT count(*) AS elo_policy_count FROM pg_policies WHERE tablename = 'elo_applied';
--    المتوقع: 0.

-- 10) سلامة ما عداها — عدد سياسات profiles وأسماؤها كما قبل التطبيق
--      (الترحيل لم يمسّ أي سياسة).
SELECT count(*) AS profiles_policy_count FROM pg_policies WHERE tablename = 'profiles';
--      المتوقع: نفس العدد كما قبل التطبيق.

-- 11) الخطوة السلوكية الحيّة (بعد النشر) في LIVE-TEST-1.5.17.md
--      §242: مباراة منتهية — المتوقع تصنيفا الطرفين تحركا مرة
--      واحدة فقط، والتعادل يحرّك كليهما بـ 0.5.
