-- confirm-v1519-rooms-claim-close.sql
-- سباق المعلومات v1.5.19 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1519-rooms-claim-close.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
--
-- ملاحظتان قبل البدء:
-- 1) لا يوجد اختبار دخان سلوكي آمن في SQL Editor لسياسة/محفّز: بلا
--    سياق مصادقة يكون auth.uid() ‏NULL‏، وجلسة المحرر تتجاوز RLS
--    أصلاً، وتغيير صفوف حية ممنوع — فالإثبات السلوكي هنا في
--    pglite-1.5.19-f1.mjs (‏SET ROLE authenticated‏ + ‏auth.uid()‎
--    مختبَر + بيانات المطالبة والإغلاق نفسها)، والإثبات الحي في
--    LIVE-TEST (مطابقة عشوائية حقيقية بين حسابين + إنهاء من المُنضم).
-- 2) صياغة pg_get_expr قد تُظهر ‎::text‎ بعد القيم ('waiting'::text)
--    حسب إصدار Postgres — فحوص LIKE أدناه تتسامح معها.
--
-- خطوط الأساس (البند 415): أسماء السياسات وتعبيراتها مسرودة صراحةً
-- للمقارنة سطراً بسطر، لا «نفس العدد كما قبل» بلا خط أساس.

-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) سياسات rooms الحية اليوم (4 فقط) مع تعبيراتها — بوابة F1.
SELECT polname,
       pg_get_expr(polqual, polrelid) AS using_expr,
       pg_get_expr(polwithcheck, polrelid) AS with_check_expr
  FROM pg_policy WHERE polrelid = 'public.rooms'::regclass
  ORDER BY polname;
--    المتوقع: 4 صفوف بالضبط —
--    rooms_insert      | USING ‏NULL‏               | WITH CHECK host_id = auth.uid()
--    rooms_select      | USING true                | WITH CHECK ‏NULL‏
--    rooms_update_claim | USING status = 'waiting' | WITH CHECK status = 'playing'
--    rooms_update_host | USING host_id = auth.uid() | WITH CHECK host_id = auth.uid()
--    إن ظهرت سياسة خامسة أو تعبير مختلف: أوقف وبلّغ المنسق.

-- 2) السياسات الأربع القديمة بتعبيراتها حرفياً (فحص آلي).
SELECT
  (SELECT pg_get_expr(polwithcheck, polrelid) LIKE '%host_id = auth.uid()%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_insert')
    AS insert_checks_host,
  (SELECT pg_get_expr(polqual, polrelid) = 'true'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_select')
    AS select_is_open,
  (SELECT pg_get_expr(polqual, polrelid) LIKE '%status = ''waiting''%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_claim')
    AS claim_using_is_waiting,
  (SELECT pg_get_expr(polwithcheck, polrelid) LIKE '%status = ''playing''%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_claim')
    AS claim_check_is_playing,
  (SELECT pg_get_expr(polqual, polrelid) LIKE '%host_id = auth.uid()%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_host')
    AS update_host_using_is_host,
  (SELECT pg_get_expr(polwithcheck, polrelid) LIKE '%host_id = auth.uid()%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_host')
    AS update_host_check_is_host;
--    المتوقع: صف واحد، كل الأعمدة الستة = true.

-- 3) سياسة الإغلاق ودالة المساعدة والمحفّز وعمود claimed_by —
--    كلها غير موجودة بعد.
SELECT
  (SELECT count(*) FROM pg_policy
     WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_close')
    AS close_policy_rows,
  (SELECT count(*) FROM pg_proc
     WHERE proname = 'room_may_close' AND pronamespace = 'public'::regnamespace)
    AS helper_rows,
  (SELECT count(*) FROM pg_proc
     WHERE proname = 'rooms_claim_pin_guard' AND pronamespace = 'public'::regnamespace)
    AS trigger_fn_rows,
  (SELECT count(*) FROM pg_trigger WHERE tgname = 'rooms_claim_pin_trigger')
    AS trigger_rows,
  (SELECT count(*) FROM information_schema.columns
     WHERE table_schema = 'public' AND table_name = 'rooms' AND column_name = 'claimed_by')
    AS claimed_by_rows;
--    المتوقع: صف واحد، كل الأعمدة الخمسة = 0.

-- 4) أعمدة rooms التي يثبّتها المحفّز موجودة كلها حياً (فإن نقص
--    عمود — مثلاً daily_challenge_date أو question_lang — أوقف
--    التطبيق: المحفّز يشير إليه ويفشل عند أول مطالبة).
SELECT column_name FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'rooms'
    AND column_name IN ('host_id', 'code', 'mode', 'question_count',
      'question_seconds', 'match_seconds', 'question_lang',
      'max_players', 'created_at', 'finished_at',
      'daily_challenge_date', 'started_at', 'status')
  ORDER BY column_name;
--    المتوقع: 13 صفاً — كل الأسماء أعلاه. أي نقص: أوقف وبلّغ المنسق.

-- 5) سياسات matches الحية اليوم مع تعبيراتها — خط الأساس (تُقارن
--    بالقائمة (12) بعد التطبيق؛ هذا الترحيل لا يضيف أي سياسة على
--    matches — الانتهاء الكسول دالة RPC لا سياسة).
SELECT policyname, cmd, qual, with_check
  FROM pg_policies WHERE tablename = 'matches'
  ORDER BY policyname;
--    المتوقع: سجّل القائمة كما هي (أسماء + تعبيرات) — لا عدد مفترض
--    هنا: نص سياسة UPDATE الحية على matches مفقود من المستودع
--    (البند 434) فهذا الاستعلام نفسه هو ما يلتقطه لأول مرة.
--    احفظ مخرجاته في BUILD-1.5.19.md قبل المتابعة.

-- 6) RLS مفعّلة على rooms وmatches.
SELECT relname, relrowsecurity AS rls_enabled, relforcerowsecurity AS rls_forced
  FROM pg_class WHERE oid IN ('public.rooms'::regclass, 'public.matches'::regclass)
  ORDER BY relname;
--    المتوقع: صفان، rls_enabled = true في كليهما، rls_forced = false.

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1519-rooms-claim-close.sql:

-- 7) سياسات rooms الآن (5) مع تعبيراتها — قارنها بالقائمة (1) سطراً بسطر.
SELECT polname,
       pg_get_expr(polqual, polrelid) AS using_expr,
       pg_get_expr(polwithcheck, polrelid) AS with_check_expr
  FROM pg_policy WHERE polrelid = 'public.rooms'::regclass
  ORDER BY polname;
--    المتوقع: 5 صفوف — الأربعة من (1) كما هي تماماً بلا أي تغيير، زائد:
--    rooms_update_close | USING status = 'playing' AND public.room_may_close(id, auth.uid())
--                       | WITH CHECK status = 'finished'

-- 8) سياسة الإغلاق: UPDATE فقط، للمصادَقين فقط، والانتقال وحده.
SELECT policyname, cmd, roles, qual, with_check
  FROM pg_policies WHERE tablename = 'rooms' AND policyname = 'rooms_update_close';
--    المتوقع: صف واحد، cmd = UPDATE، roles = {authenticated}،
--    qual يحوي room_may_close، with_check يحوي status = 'finished'.

-- 9) دالة المساعدة: SECURITY DEFINER، قراءة فقط (لا تكتب)،
--    والمصادَقون يملكون تنفيذها.
SELECT p.proname,
       (p.prosecdef) AS is_security_definer,
       (p.provolatile = 's') AS is_stable,
       pg_get_functiondef(p.oid) LIKE '%insert into%' OR
       pg_get_functiondef(p.oid) LIKE '%update %' OR
       pg_get_functiondef(p.oid) LIKE '%delete from%'
         AS writes_anything,
       has_function_privilege('authenticated', p.oid, 'execute')
         AS authenticated_can_execute
  FROM pg_proc p
  WHERE p.proname = 'room_may_close' AND p.pronamespace = 'public'::regnamespace;
--    المتوقع: صف واحد، is_security_definer = true، is_stable = true،
--    writes_anything = false، authenticated_can_execute = true.

-- 10) المحفّز موجود على rooms، والدالة موجودة، والعمود موجود.
SELECT
  (SELECT count(*) FROM pg_trigger WHERE tgname = 'rooms_claim_pin_trigger')
    AS trigger_rows,
  (SELECT count(*) FROM pg_proc
     WHERE proname = 'rooms_claim_pin_guard' AND pronamespace = 'public'::regnamespace)
    AS trigger_fn_rows,
  (SELECT data_type FROM information_schema.columns
     WHERE table_schema = 'public' AND table_name = 'rooms' AND column_name = 'claimed_by')
    AS claimed_by_type;
--    المتوقع: trigger_rows = 1، trigger_fn_rows = 1،
--    claimed_by_type = 'uuid'.

-- 11) دالة الانتهاء الكسول (433 + N18): SECURITY DEFINER، بلا
--     وسائط، وتعيد عدداً؛ والمصادَقون يملكون تنفيذها؛ وتعريفها
--     يقيّد النوعين (random/friend) والقِدَم (30 دقيقة) وبلا فائز.
SELECT p.proname,
       (p.prosecdef) AS is_security_definer,
       (pg_get_function_identity_arguments(p.oid) = '') AS takes_no_args,
       (pg_get_function_result(p.oid) = 'integer') AS returns_count,
       has_function_privilege('authenticated', p.oid, 'execute')
         AS authenticated_can_execute,
       (pg_get_functiondef(p.oid) LIKE '%match_type in (%''random'', ''friend''%)%')
         AS types_pinned,
       (pg_get_functiondef(p.oid) LIKE '%interval ''30 minutes''%')
         AS age_pinned,
       (pg_get_functiondef(p.oid) LIKE '%winner_id = null%')
         AS winner_stays_null
  FROM pg_proc p
  WHERE p.proname = 'expire_stale_live_matches' AND p.pronamespace = 'public'::regnamespace;
--    المتوقع: صف واحد، كل الأعمدة السبعة = true.

-- 12) سياسات matches لم تُمس (نفس قائمة (5) بعد التطبيق — هذا
--     الترحيل لا يضيف سياسة على matches).
SELECT policyname, cmd FROM pg_policies WHERE tablename = 'matches'
  ORDER BY policyname;
--    المتوقع: القائمة (5) نفسها حرفياً، بلا أي صف إضافي.

-- 13) السياسات الأربع القديمة على rooms لم تُمس (نفس فحص (2)).
SELECT
  (SELECT pg_get_expr(polwithcheck, polrelid) LIKE '%host_id = auth.uid()%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_insert')
    AS insert_checks_host,
  (SELECT pg_get_expr(polqual, polrelid) = 'true'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_select')
    AS select_is_open,
  (SELECT pg_get_expr(polqual, polrelid) LIKE '%status = ''waiting''%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_claim')
    AS claim_using_is_waiting,
  (SELECT pg_get_expr(polwithcheck, polrelid) LIKE '%status = ''playing''%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_claim')
    AS claim_check_is_playing,
  (SELECT pg_get_expr(polqual, polrelid) LIKE '%host_id = auth.uid()%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_host')
    AS update_host_using_is_host,
  (SELECT pg_get_expr(polwithcheck, polrelid) LIKE '%host_id = auth.uid()%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_host')
    AS update_host_check_is_host,
  (SELECT count(*) FROM pg_policy WHERE polrelid = 'public.rooms'::regclass)
    AS rooms_policy_count;
--    المتوقع: صف واحد، الأعمدة الستة الأولى = true،
--    rooms_policy_count = 5.

-- 14) عدم التكرار (idempotency): أعد تنفيذ الترحيل كاملاً ثم هذا
--      الاستعلام — يجب أن تبقى الأعداد كما هي.
SELECT
  (SELECT count(*) FROM pg_policy WHERE polrelid = 'public.rooms'::regclass) AS rooms_policies,
  (SELECT count(*) FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_close') AS close_policies,
  (SELECT count(*) FROM pg_proc WHERE proname = 'expire_stale_live_matches' AND pronamespace = 'public'::regnamespace) AS expiry_fns,
  (SELECT count(*) FROM pg_trigger WHERE tgname = 'rooms_claim_pin_trigger') AS triggers,
  (SELECT count(*) FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'rooms' AND column_name = 'claimed_by') AS claimed_by_cols;
--    المتوقع: rooms_policies = 5، close_policies = 1،
--    expiry_fns = 1، triggers = 1، claimed_by_cols = 1.

-- 15) RLS ما زالت مفعّلة على rooms وmatches (الترحيل لم يعطّلها).
SELECT relname, relrowsecurity AS rls_enabled
  FROM pg_class WHERE oid IN ('public.rooms'::regclass, 'public.matches'::regclass)
  ORDER BY relname;
--    المتوقع: صفان، rls_enabled = true في كليهما.

-- 16) الخطوات السلوكية الحيّة (بعد النشر) في LIVE-TEST إلزامياً:
--     مطابقة عشوائية حقيقية بين حسابين + إنهاء السباق من المُنضم
--     (الغرفة يجب أن تنتهي finished) + انتظار 60 ثانية بلا خصم
--     (الغرفة يجب أن تنتهي finished لا waiting).
