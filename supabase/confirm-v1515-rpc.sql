-- confirm-v1515-rpc.sql
-- سباق المعلومات v1.5.15 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1515-async-bump.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.

-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) دالة bump_async_submitted يجب ألا توجد بعد (0 صفوف) في أول
--     تطبيق؛ وإن ظهر صف واحد فالترحيل أُعيد تشغيله — آمن، تابع.
SELECT count(*) AS rpc_rows FROM pg_proc WHERE proname = 'bump_async_submitted';
--    المتوقع: 0 (أول تطبيق) أو 1 (إعادة تشغيل آمنة).

-- 2) سلامة ما عداها — عمودا العدّاد والنقاط موجودان على matches.
SELECT column_name FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches'
    AND column_name IN ('current_question_index', 'player1_score', 'player2_score')
  ORDER BY column_name;
--    المتوقع: 3 صفوف: current_question_index، player1_score،
--    player2_score.

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1515-async-bump.sql:

-- 3) الدالة موجودة، SECURITY DEFINER، بلا قيمة عائدة (void).
SELECT p.proname, p.prosecdef, pg_get_function_result(p.oid) AS returns,
       pg_get_function_arguments(p.oid) AS args
  FROM pg_proc p WHERE p.proname = 'bump_async_submitted';
--    المتوقع: صف واحد، prosecdef = true، returns = void،
--    args = p_match_id uuid, p_score_col text, p_score integer.

-- 4) الدالة تشترط العضوية + صف results + الحالة playing + سقف 2 —
--     اقرأ التعريف وتأكد من الأسطر الأربعة حرفياً.
SELECT (pg_get_functiondef(oid) LIKE '%player1_id = auth.uid() or player2_id = auth.uid()%') AS has_membership_guard,
       (pg_get_functiondef(oid) LIKE '%exists (select 1 from public.results%') AS has_results_guard,
       (pg_get_functiondef(oid) LIKE '%status = ''playing''%') AS has_playing_guard,
       (pg_get_functiondef(oid) LIKE '%least(2, coalesce(current_question_index, 0) + 1)%') AS has_cap_2,
       (pg_get_functiondef(oid) LIKE '%bad score column%') AS rejects_bad_column
  FROM pg_proc WHERE proname = 'bump_async_submitted';
--    المتوقع: صف واحد، كل الأعمدة الخمسة = true.

-- 5) الدالة قابلة للتنفيذ من authenticated فقط (يُقرأ من قائمة
--     الصلاحيات مباشرة دون افتراض وجود أدوار Supabase في كل بيئة).
SELECT p.proname, p.proacl FROM pg_proc p WHERE p.proname = 'bump_async_submitted';
--    المتوقع: صف واحد، وproacl يحتوي `authenticated=X/` (منح
--    للمصادَقين) ولا يحتوي مدخلاً يبدأ بـ `=X` (أي لا تنفيذ عام PUBLIC).
--    في SQL Editor يمكن أيضاً التحقق مباشرة:
--    SELECT has_function_privilege('authenticated', 'public.bump_async_submitted(uuid, text, integer)', 'execute') AS authenticated_can_execute,
--           has_function_privilege('anon', 'public.bump_async_submitted(uuid, text, integer)', 'execute') AS anon_can_execute;
--    -- المتوقع هناك: authenticated_can_execute = true، anon_can_execute = false.

-- 6) اختبار دخان آمن (بلا سياق مصادقة في SQL Editor يكون auth.uid()
--     NULL فلا يطابق أي صف — لا يمسّ أي صف، ولا يرمي خطأ):
SELECT public.bump_async_submitted('00000000-0000-0000-0000-000000000000', 'player1_score', 10) AS smoke_result;
--    المتوقع: smoke_result خالٍ (void — بلا قيمة)، وبلا خطأ.
--    عمود سيئ يجب أن يرمي خطأ صريحاً:
--    SELECT public.bump_async_submitted('00000000-0000-0000-0000-000000000000', 'winner_id', 10);
--    -- المتوقع: خطأ «bump_async_submitted: bad score column».

-- 7) سلامة ما عداها — عدد سياسات matches وأسماؤها كما قبل التطبيق
--     (الترحيل لم يمسّ أي سياسة).
SELECT count(*) AS matches_policy_count FROM pg_policies WHERE tablename = 'matches';
--    المتوقع: نفس العدد كما قبل التطبيق.

-- 8) اختبار القبول الحي (إرسالان متزامنان → العدّاد 2) — لا يمكن
--     تنفيذه من SQL Editor بجلسة واحدة؛ يُنفَّذ من التطبيق بعد
--     النشر: لاعبان يرسلان جولتيهما في الوقت نفسه على المباراة
--     نفسها، ثم تُقرأ current_question_index — المتوقع: 2.
--     (في SQL Editor يمكن تقريبه بجلستين متوازيتين تستدعيان الدالة
--     معاً على مباراة اختبار playing فيها صفا results — لكن ذلك
--     يحتاج سياقي مصادقة مختلفين، فيبقى لـ QA/الاختبار الحي.)
