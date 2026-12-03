-- confirm-v1513.sql
-- سباق المعلومات v1.5.13 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1513-async-hardening.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
--
-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- O1) أعمدة matches الحية: يجب أن تكون القائمة التالية بالضبط (16 عموداً)
--     — الـ13 الموثقة + 3 أعمدة إضافية وُجدت حياً (فحص 2026-12-02):
--     updated_at وstarted_at وfinished_at. أي اختلاف (عمود 17 يظهر، أو
--     عمود مفقود) يعني: أوقف التطبيق وأبلغ المنسق — قائمة الأعمدة المحروسة
--     في محفّز §200 مبنية على هذه القائمة بالضبط. هذا الاستعلام إلزامي.
SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'matches' ORDER BY column_name;
--    المتوقع: 16 صفاً بالضبط، مرتبة أبجدياً:
--    challenge_date، created_at، current_question_index، expires_at،
--    finished_at، id، match_type، player1_id، player1_score،
--    player2_id، player2_score، room_id، started_at، status،
--    updated_at، winner_id.

-- 1) سياسات matches: يجب أن تظهر سياسة الانضمام
--    "async join claims empty seat" (من ترحيل سياسة الانضمام v1.5.12)
--    وسياسة UPDATE الحية matches_update_players. غياب سياسة الانضمام
--    يعني أن ترحيل الانضمام لم يُطبَّق بعد — طبّقه أولاً، فمحفّز §200
--    يكمّله ولا يغني عنه.
SELECT policyname, cmd FROM pg_policies WHERE tablename = 'matches' ORDER BY policyname;
--    المتوقع: صف "async join claims empty seat" بـ cmd = UPDATE، وصف
--    UPDATE حي باسم matches_update_players (أو ما يعادلها).

-- 2) سياسات results: يجب أن تظهر سياستا async من ترحيل v1.5.12
--    (قراءة + إدخال) مع سياستَي results الحية القديمتين، وألا توجد أي
--    سياسة UPDATE على results إطلاقاً — هذا هو أساس N1 (الرفض الصامت
--    المؤكد حياً: 2 INSERT + 2 SELECT فقط).
SELECT policyname, cmd FROM pg_policies WHERE tablename = 'results' ORDER BY policyname;
--    المتوقع: 4 صفوف (2 SELECT + 2 INSERT)، وصفر صفوف بـ cmd = UPDATE.
--    إن ظهر صف UPDATE فأوقف وبلّغ: فرضية N1 تكون قد سقطت.

-- 3) تعريف async_has_submitted الحالي: يجب أن يحتوي شرط
--    `submitted_at is not null` — هذا ما يزيله N2.
SELECT (pg_get_functiondef(oid) LIKE '%submitted_at is not null%') AS has_null_check
  FROM pg_proc WHERE proname = 'async_has_submitted';
--    المتوقع: صف واحد، has_null_check = true.

-- 4) سياسة إدخال results الحالية: يجب ألا تذكر status إطلاقاً — هذا
--    ما يضيفه N3.
SELECT (with_check LIKE '%status%') AS mentions_status
  FROM pg_policies
  WHERE tablename = 'results'
    AND policyname = 'async results insert own in own async match';
--    المتوقع: صف واحد، mentions_status = false.

-- 5) عمود N5: يجب ألا يوجد بعد (0 صفوف) في أول تطبيق؛ وإن ظهر صف واحد
--    فالترحيل أُعيد تشغيله — آمن، تابع.
SELECT count(*) AS counted_col_rows
  FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'profiles'
    AND column_name = 'async_counted_match_ids';
--    المتوقع: 0 (أول تطبيق) أو 1 (إعادة تشغيل آمنة).

-- 6) محفّز §200 ودالة N5: يجب ألا يوجدا بعد (0 صفوف لكل منهما) في أول
--    تطبيق؛ وإن ظهرا فالترحيل أُعيد تشغيله — آمن، تابع.
SELECT count(*) AS trigger_rows FROM pg_trigger
  WHERE tgrelid = 'public.matches'::regclass
    AND tgname = 'async_join_claim_guard_trigger';
--    المتوقع: 0 (أول تطبيق) أو 1 (إعادة تشغيل آمنة).
SELECT count(*) AS rpc_rows FROM pg_proc WHERE proname = 'mark_async_counted';
--    المتوقع: 0 (أول تطبيق) أو 1 (إعادة تشغيل آمنة).

-- 6أ) محفّزات matches قبل التطبيق (v1.5.14): يجب أن تكون العشرة كلها
--    مفاتيح خارجية داخلية، وصفر محفّزات غير داخلية. هذا هو
--    أساس حارس §200: قائمة الأعمدة المحروسة مبنية على مخطط بلا محفّز
--    صيانة يحدّث updated_at. ملاحظة: أسماء RI_FKey_* هي أسماء دوال
--    المحفّزات لا أسماء المحفّزات نفسها (tgname هو
--    RI_ConstraintTrigger_a_*/c_*)، لذلك يُعدّ عبر الربط بـ pg_proc
--    على tgfoid — الفلترة على tgname تعيد 0 دائماً (مصحَّح في v1.5.14).
SELECT count(*) AS internal_trigger_count,
       count(*) FILTER (WHERE p.proname LIKE 'RI_FKey_%') AS ri_trigger_count
  FROM pg_trigger t
  JOIN pg_proc p ON p.oid = t.tgfoid
  WHERE t.tgrelid = 'public.matches'::regclass AND t.tgisinternal;
--    المتوقع: صف واحد، internal_trigger_count = 10، ri_trigger_count = 10.
SELECT tgname FROM pg_trigger
  WHERE tgrelid = 'public.matches'::regclass AND NOT tgisinternal
  ORDER BY tgname;
--    المتوقع: صفر صفوف (أول تطبيق) أو صف واحد
--    async_join_claim_guard_trigger (إعادة تشغيل آمنة).

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1513-async-hardening.sql:

-- 7) محفّز §200 موجود ومفعّل على matches.
SELECT tgname, tgenabled FROM pg_trigger
  WHERE tgrelid = 'public.matches'::regclass
    AND tgname = 'async_join_claim_guard_trigger';
--    المتوقع: صف واحد، tgname = async_join_claim_guard_trigger،
--    tgenabled = 'O' (مفعّل).

-- 7أ) حالة المحفّزات بعد التطبيق (v1.5.14): محفّز واحد غير داخلي بالضبط
--    وهو الحارس (مفعّل — انظر الاستعلام 7)، والعشرة الداخلية
--    (دوال RI_FKey_* عبر الربط بـ pg_proc على tgfoid — انظر 6أ)
--    كما هي بلا تغيير.
SELECT count(*) AS non_ri_trigger_count,
       string_agg(tgname, ', ' ORDER BY tgname) AS non_ri_trigger_names
  FROM pg_trigger
  WHERE tgrelid = 'public.matches'::regclass AND NOT tgisinternal;
--    المتوقع: صف واحد، non_ri_trigger_count = 1،
--    non_ri_trigger_names = async_join_claim_guard_trigger.
SELECT count(*) AS internal_trigger_count,
       count(*) FILTER (WHERE p.proname LIKE 'RI_FKey_%') AS ri_trigger_count
  FROM pg_trigger t
  JOIN pg_proc p ON p.oid = t.tgfoid
  WHERE t.tgrelid = 'public.matches'::regclass AND t.tgisinternal;
--    المتوقع: صف واحد، internal_trigger_count = 10، ri_trigger_count = 10.

-- 8) دالة الحارس موجودة وتشير للمحفّز إليها.
SELECT p.proname, p.prokind FROM pg_proc p WHERE p.proname = 'async_join_claim_guard';
--    المتوقع: صف واحد، proname = async_join_claim_guard، prokind = 'f'.

-- 9) N2: تعريف async_has_submitted لم يعد يذكر submitted_at إطلاقاً.
SELECT (pg_get_functiondef(oid) LIKE '%submitted_at%') AS still_mentions_submitted_at
  FROM pg_proc WHERE proname = 'async_has_submitted';
--    المتوقع: صف واحد، still_mentions_submitted_at = false.

-- 10) N3: سياسة إدخال results تشترط الآن status = 'playing'.
SELECT policyname, cmd, with_check FROM pg_policies
  WHERE tablename = 'results'
    AND policyname = 'async results insert own in own async match';
--    المتوقع: صف واحد، cmd = INSERT، وwith_check يحتوي
--    `m.status = 'playing'` حرفياً (قد تعرض pg_policies أقواساً إضافية
--    — قارن المضمون لا علامات الترقيم).

-- 11) عدد سياسات results لم يتغير (الإدخال أُعيد إنشاؤه بالاسم نفسه):
--     قارنه بما قبل التطبيق (الاستعلام 2) — أي اختلاف آخر يعني أن
--     الترحيل مسّ سياسة لم يكن يجب أن يمسّها.
SELECT count(*) AS results_policy_count,
       string_agg(policyname, ', ' ORDER BY policyname) AS results_policy_names
  FROM pg_policies WHERE tablename = 'results';
--    المتوقع: نفس العدد والأسماء كما قبل التطبيق (4 صفوف في الحالة
--    المعتادة: سياستا async + سياستا results الحية القديمتان).

-- 12) N5: عمود profiles موجود بنوعه وافتراضيه.
SELECT column_name, data_type, column_default, is_nullable
  FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'profiles'
    AND column_name = 'async_counted_match_ids';
--    المتوقع: صف واحد، data_type = jsonb،
--    column_default = '[]'::jsonb، is_nullable = NO.

-- 13) N5: دالة mark_async_counted موجودة، SECURITY DEFINER، تعيد boolean.
SELECT p.proname, p.prosecdef, pg_get_function_result(p.oid) AS returns
  FROM pg_proc p WHERE p.proname = 'mark_async_counted';
--    المتوقع: صف واحد، prosecdef = true، returns = boolean.

-- 14) N5: الدالة قابلة للتنفيذ من authenticated فقط (يُقرأ من قائمة
--     الصلاحيات مباشرة دون افتراض وجود أدوار Supabase في كل بيئة).
SELECT p.proname, p.proacl FROM pg_proc p WHERE p.proname = 'mark_async_counted';
--    المتوقع: صف واحد، وproacl يحتوي `authenticated=X/` (منح للمصادَقين)
--    ولا يحتوي مدخلاً يبدأ بـ `=X` (أي لا تنفيذ عام PUBLIC).
--    في SQL Editor يمكن أيضاً التحقق مباشرة:
--    SELECT has_function_privilege('authenticated', 'public.mark_async_counted(uuid)', 'execute') AS authenticated_can_execute,
--           has_function_privilege('anon', 'public.mark_async_counted(uuid)', 'execute') AS anon_can_execute;
--    -- المتوقع هناك: authenticated_can_execute = true، anon_can_execute = false.

-- 15) اختبار دخان آمن للدالة (بلا سياق مصادقة في SQL Editor يكون
--     auth.uid() ‏NULL‏ فيعيد false دون كتابة شيء — لا يمسّ أي صف):
SELECT public.mark_async_counted('00000000-0000-0000-0000-000000000000') AS smoke_result;
--    المتوقع: smoke_result = false.
--    الاختبار الحقيقي (true في المرة الأولى، false في الثانية، وعبر
--    جهازين) يحتاج حساب مستخدم فعلي — يبقى لـ QA/الاختبار الحي.

-- 16) سلامة ما عداها — عدد سياسات matches وأسماؤها (قارنها بما قبل
--     التطبيق): المحفّز ليس سياسة، فالعدد يجب ألا يتغير إطلاقاً.
SELECT count(*) AS matches_policy_count,
       string_agg(policyname, ', ' ORDER BY policyname) AS matches_policy_names
  FROM pg_policies WHERE tablename = 'matches';
--    المتوقع: نفس العدد والأسماء كما قبل التطبيق تماماً.
