-- confirm-v1515-claim-expiry.sql
-- سباق المعلومات v1.5.15 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1515-async-claim-expiry.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
-- بعد هذا الترحيل أعد تشغيل confirm-v1513.sql كاملاً — فحوص الحارس
-- (7، 7أ، 8) يجب أن تبقى خضراء (الحارس ما زال يمنع التغييرات نفسها).

-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) دالة الحارس الحالية (من v1.5.13): يجب أن توجد وألا تذكر فحص
--     المهلة إطلاقاً — هذا ما يضيفه ترحيل v1.5.15.
SELECT (pg_get_functiondef(oid) LIKE '%expires_at <= now()%') AS has_expiry_check,
       (pg_get_functiondef(oid) LIKE '%cannot claim the seat of an expired match%') AS has_expiry_message
  FROM pg_proc WHERE proname = 'async_join_claim_guard';
--    المتوقع: صف واحد، has_expiry_check = false، has_expiry_message = false.
--    إن كانا true فالترحيل طُبِّق من قبل — آمن، تابع إلى الجزء (ب)
--    للتحقق فقط.

-- 2) محفّز الحارس موجود ومفعّل على matches (من v1.5.13).
SELECT tgname, tgenabled FROM pg_trigger
  WHERE tgrelid = 'public.matches'::regclass
    AND tgname = 'async_join_claim_guard_trigger';
--    المتوقع: صف واحد، tgname = async_join_claim_guard_trigger،
--    tgenabled = 'O' (مفعّل).

-- 3) سلامة ما عداها — أعمدة matches: يجب أن تكون 16 عموداً بالضبط
--     (كما في تأكيد v1.5.13/v1.5.14). هذا الترحيل لا يضيف عموداً —
--     أي عمود 17 هنا يعني أن ترحيل question-ids طُبِّق قبله، وهذا
--     مقبول إن كان مقصوداً، لكن رتّب التطبيق حسب BUILD-REPORT §15.
SELECT count(*) AS matches_column_count FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches';
--    المتوقع: 16 (أو 17 إن طُبِّق ترحيل question-ids أولاً — سجّل ذلك).

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1515-async-claim-expiry.sql:

-- 4) دالة الحارس تشترط الآن المهلة أيضاً (expires_at <= now()).
SELECT (pg_get_functiondef(oid) LIKE '%expires_at <= now()%') AS has_expiry_check,
       (pg_get_functiondef(oid) LIKE '%cannot claim the seat of an expired match%') AS has_expiry_message,
       (pg_get_functiondef(oid) LIKE '%old.status is distinct from%') AS still_checks_status
  FROM pg_proc WHERE proname = 'async_join_claim_guard';
--    المتوقع: صف واحد، has_expiry_check = true،
--    has_expiry_message = true، still_checks_status = true.

-- 5) المحفّز ما زال الوحيد غير الداخلي على matches (الترحيل أعاد
--     إنشاءه بالاسم نفسه، ولم يضف محفّزاً جديداً).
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

-- 6) سلامة ما عداها — عدد سياسات matches وأسماؤها (قارنها بما قبل
--     التطبيق): الترحيل لم يمسّ أي سياسة، فالعدد يجب ألا يتغير إطلاقاً.
SELECT count(*) AS matches_policy_count,
       string_agg(policyname, ', ' ORDER BY policyname) AS matches_policy_names
  FROM pg_policies WHERE tablename = 'matches';
--    المتوقع: نفس العدد والأسماء كما قبل التطبيق تماماً.

-- 7) سلامة ما عداها — عدد سياسات results لم يتغير (الترحيل لم يمسّ
--     results إطلاقاً).
SELECT count(*) AS results_policy_count FROM pg_policies WHERE tablename = 'results';
--    المتوقع: نفس العدد كما قبل التطبيق (4 في الحالة المعتادة).

-- 8) خطوة إلزامية بعد هذا الترحيل: أعد تشغيل confirm-v1513.sql
--     كاملاً — فحوص الحارس (7، 7أ، 8) يجب أن تبقى خضراء.
--     الاختبار السلوكي الحي (مطالبة على مباراة playing منتهية المهلة
--     تُرفض برسالة «cannot claim the seat of an expired match») يحتاج
--     صف مباراة منتهية + سياق مصادقة، فيبقى لـ QA/الاختبار الحي —
--     لا يُنفَّذ من SQL Editor على صفوف حقيقية.
