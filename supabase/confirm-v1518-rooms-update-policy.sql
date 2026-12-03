-- confirm-v1518-rooms-update-policy.sql
-- سباق المعلومات v1.5.18 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1518-rooms-update-policy.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
--
-- ملاحظتان قبل البدء:
-- 1) لا يوجد اختبار دخان سلوكي آمن في SQL Editor لسياسة: بلا سياق
--    مصادقة يكون auth.uid() ‏NULL‏، وجلسة المحرر تتجاوز RLS أصلاً،
--    وتغيير صفوف حية ممنوع — فالإثبات السلوكي هنا في
--    pglite-1.5.18-policyfix.mjs (‏SET ROLE authenticated‏ +
--    ‏auth.uid()‎ مختبَر + المطالبة الذرية نفسها)، والإثبات الحي في
--    LIVE-TEST-1.5.18.md §14 (مطابقة عشوائية حقيقية بين حسابين).
-- 2) صياغة pg_get_expr قد تُظهر ‎::text‎ بعد القيمتين ('waiting'::text)
--    حسب إصدار Postgres — فحوص LIKE أدناه تتسامح معها؛ المهم المساواة
--    على status والقيمتان waiting/playing.
--
-- N12 (v1.5.18): الفحص (1) يسرد أسماء السياسات وتعبيراتها صراحةً
-- للمقارنة بدل «نفس العدد كما قبل» بلا خط أساس — نفّذه قبل التطبيق
-- وبعده وقارن القائمتين سطراً بسطر.

-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) سياسات rooms الحية اليوم (3 فقط) مع تعبيراتها — بوابة N14.
SELECT polname,
       pg_get_expr(polqual, polrelid) AS using_expr,
       pg_get_expr(polwithcheck, polrelid) AS with_check_expr
  FROM pg_policy WHERE polrelid = 'public.rooms'::regclass
  ORDER BY polname;
--    المتوقع: 3 صفوف بالضبط —
--    rooms_insert      | USING ‏NULL‏               | WITH CHECK host_id = auth.uid()
--    rooms_select      | USING true                | WITH CHECK ‏NULL‏
--    rooms_update_host | USING host_id = auth.uid() | WITH CHECK host_id = auth.uid()
--    إن ظهرت سياسة رابعة أو تعبير مختلف: أوقف وبلّغ المنسق.

-- 2) السياسات الثلاث القديمة بتعبيراتها حرفياً (فحص آلي).
SELECT
  (SELECT pg_get_expr(polwithcheck, polrelid) LIKE '%host_id = auth.uid()%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_insert')
    AS insert_checks_host,
  (SELECT pg_get_expr(polqual, polrelid) = 'true'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_select')
    AS select_is_open,
  (SELECT pg_get_expr(polqual, polrelid) LIKE '%host_id = auth.uid()%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_host')
    AS update_host_using_is_host,
  (SELECT pg_get_expr(polwithcheck, polrelid) LIKE '%host_id = auth.uid()%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_host')
    AS update_host_check_is_host;
--    المتوقع: صف واحد، كل الأعمدة الأربعة = true.

-- 3) سياسة المطالبة غير موجودة بعد.
SELECT count(*) AS claim_policy_rows FROM pg_policy
  WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_claim';
--    المتوقع: 0.

-- 4) RLS مفعّلة على rooms.
SELECT relname, relrowsecurity AS rls_enabled, relforcerowsecurity AS rls_forced
  FROM pg_class WHERE oid = 'public.rooms'::regclass;
--    المتوقع: صف واحد، rls_enabled = true، rls_forced = false.

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1518-rooms-update-policy.sql:

-- 5) سياسات rooms الآن (4) مع تعبيراتها — قارنها بالقائمة (1) سطراً بسطر.
SELECT polname,
       pg_get_expr(polqual, polrelid) AS using_expr,
       pg_get_expr(polwithcheck, polrelid) AS with_check_expr
  FROM pg_policy WHERE polrelid = 'public.rooms'::regclass
  ORDER BY polname;
--    المتوقع: 4 صفوف — الثلاثة من (1) كما هي تماماً بلا أي تغيير، زائد:
--    rooms_update_claim | USING status = 'waiting' | WITH CHECK status = 'playing'
--    (قد تظهر ‎::text‎ بعد 'waiting' و'playing' — مقبول).

-- 6) سياسة المطالبة: UPDATE فقط، للمصادَقين فقط، والانتقال وحده.
SELECT policyname, cmd, roles, qual, with_check
  FROM pg_policies WHERE tablename = 'rooms' AND policyname = 'rooms_update_claim';
--    المتوقع: صف واحد، cmd = UPDATE، roles = {authenticated}،
--    qual يحوي status = 'waiting'، with_check يحوي status = 'playing'.

-- 7) فحص آلي لسياسة المطالبة (يتسامح مع ‎::text‎).
SELECT
  (SELECT pg_get_expr(polqual, polrelid) LIKE '%status = ''waiting''%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_claim')
    AS claim_using_is_waiting,
  (SELECT pg_get_expr(polwithcheck, polrelid) LIKE '%status = ''playing''%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_claim')
    AS claim_check_is_playing,
  (SELECT polcmd = 'w'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_claim')
    AS claim_is_update_only;
--    المتوقع: صف واحد، كل الأعمدة الثلاثة = true.

-- 8) السياسات الثلاث القديمة لم تُمس (نفس فحص (2) بعد التطبيق).
SELECT
  (SELECT pg_get_expr(polwithcheck, polrelid) LIKE '%host_id = auth.uid()%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_insert')
    AS insert_checks_host,
  (SELECT pg_get_expr(polqual, polrelid) = 'true'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_select')
    AS select_is_open,
  (SELECT pg_get_expr(polqual, polrelid) LIKE '%host_id = auth.uid()%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_host')
    AS update_host_using_is_host,
  (SELECT pg_get_expr(polwithcheck, polrelid) LIKE '%host_id = auth.uid()%'
     FROM pg_policy WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_host')
    AS update_host_check_is_host,
  (SELECT count(*) FROM pg_policy WHERE polrelid = 'public.rooms'::regclass)
    AS rooms_policy_count;
--    المتوقع: صف واحد، الأعمدة الأربعة الأولى = true،
--    rooms_policy_count = 4.

-- 9) RLS ما زالت مفعّلة على rooms (الترحيل لم يعطّلها).
SELECT relname, relrowsecurity AS rls_enabled
  FROM pg_class WHERE oid = 'public.rooms'::regclass;
--    المتوقع: صف واحد، rls_enabled = true.

-- 10) عدم التكرار (idempotency): أعد تنفيذ الترحيل كاملاً ثم هذا
--      الاستعلام — يجب أن يبقى العدد 4 وسياسة واحدة بالاسم نفسه.
SELECT count(*) AS claim_policy_rows FROM pg_policy
  WHERE polrelid = 'public.rooms'::regclass AND polname = 'rooms_update_claim';
--     المتوقع: 1.

-- 11) الخطوة السلوكية الحيّة (بعد النشر) في LIVE-TEST-1.5.18.md
--      §14 إلزامياً: مطابقة عشوائية حقيقية بين حسابين — المتوقع أن
--      تنجح المطالبة ويبدأ السباق؛ إن فشلت بخطأ سياسة/صلاحيات
--      فالمشكلة في تطبيق الترحيل لا في الكود.
