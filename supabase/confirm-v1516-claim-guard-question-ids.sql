-- confirm-v1516-claim-guard-question-ids.sql
-- سباق المعلومات v1.5.16 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1516-claim-guard-question-ids.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
-- الفحص السلوكي (7) يعمل على جدول مؤقت بنسخة الحارس نفسها — لا يمسّ
-- أي صف حقيقي ولا يغيّر أي بيانات.

-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) دالة الحارس الحالية (من v1.5.15): يجب أن توجد وأن تذكر فحص المهلة
--     (QA-2) وألا تذكر question_ids إطلاقاً — هذا ما يضيفه ترحيل v1.5.16.
SELECT (pg_get_functiondef(oid) LIKE '%expires_at <= now()%') AS has_expiry_check,
       (pg_get_functiondef(oid) LIKE '%question_ids%') AS mentions_question_ids
  FROM pg_proc WHERE proname = 'async_join_claim_guard';
--    المتوقع: صف واحد، has_expiry_check = true،
--    mentions_question_ids = false.
--    إن كان mentions_question_ids = true فالترحيل طُبِّق من قبل —
--    آمن، تابع إلى الجزء (ب) للتحقق فقط.

-- 2) محفّز الحارس موجود ومفعّل على matches (من v1.5.13).
SELECT tgname, tgenabled FROM pg_trigger
  WHERE tgrelid = 'public.matches'::regclass
    AND tgname = 'async_join_claim_guard_trigger';
--    المتوقع: صف واحد، tgname = async_join_claim_guard_trigger،
--    tgenabled = 'O' (مفعّل).

-- 3) سلامة ما عداها — أعمدة matches: يجب أن تكون 17 عموداً بالضبط
--     (16 + question_ids من ترحيل v1.5.15). هذا الترحيل لا يضيف عموداً.
SELECT count(*) AS matches_column_count FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches';
--    المتوقع: 17.
SELECT (count(*) FILTER (WHERE column_name = 'question_ids')) AS question_ids_col_rows
  FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches';
--    المتوقع: 1 (العمود موجود أصلاً من v1.5.15 — إن كان 0 فطبّق
--    ترحيل question-ids أولاً).

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1516-claim-guard-question-ids.sql:

-- 4) دالة الحارس تذكر question_ids الآن، وما زالت تشترط المهلة والحالة.
SELECT (pg_get_functiondef(oid) LIKE '%question_ids%') AS mentions_question_ids,
       (pg_get_functiondef(oid) LIKE '%new.question_ids is distinct from old.question_ids%') AS guards_question_ids,
       (pg_get_functiondef(oid) LIKE '%expires_at <= now()%') AS has_expiry_check,
       (pg_get_functiondef(oid) LIKE '%old.status is distinct from%') AS still_checks_status
  FROM pg_proc WHERE proname = 'async_join_claim_guard';
--    المتوقع: صف واحد، كلها true.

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

-- 7) الفحص السلوكي السلبي — على جدول مؤقت، بلا أي مساس بصفوف حقيقية.
--     يُنشأ جدول مؤقت بنسخة أعمدة matches كلها، ويُعلَّق عليه حارس
--     المطالبة نفسه، ثم تُجرَّب ثلاث مطالبات: اثنتان مرفوضتان وواحدة
--     نظيفة مسموحة. أي فشل يرفع استثناءً ويوقف السكربت برسالة واضحة.
--     المتوقع في مخرجات NOTICE: ثلاث أسطر PASS بالترتيب أدناه.
DROP TABLE IF EXISTS _v1516_guard_check;
CREATE TEMP TABLE _v1516_guard_check (LIKE public.matches INCLUDING ALL);
CREATE TRIGGER _v1516_guard_check_trigger
  BEFORE UPDATE ON _v1516_guard_check
  FOR EACH ROW EXECUTE FUNCTION public.async_join_claim_guard();
INSERT INTO _v1516_guard_check
  (id, room_id, player1_id, player2_id, status, match_type,
   current_question_index, player1_score, player2_score, winner_id,
   challenge_date, created_at, expires_at, started_at, finished_at,
   updated_at, question_ids)
VALUES
  ('11111111-1111-1111-1111-111111111111',
   '22222222-2222-2222-2222-222222222222',
   '33333333-3333-3333-3333-333333333333', NULL, 'playing', 'async',
   0, 0, 0, NULL, NULL, now(), now() + interval '48 hours', NULL, NULL,
   now(), NULL);
DO $$
BEGIN
  -- 7أ) مطالبة تغيّر عموداً غير مصرّح (player1_score) — يجب أن تُرفَض.
  BEGIN
    UPDATE _v1516_guard_check
       SET player2_id = '44444444-4444-4444-4444-444444444444',
           player1_score = 99
     WHERE id = '11111111-1111-1111-1111-111111111111';
    RAISE EXCEPTION 'GUARD-NOT-BLOCKING: claim + player1_score was allowed';
  EXCEPTION WHEN OTHERS THEN
    IF SQLERRM NOT LIKE '%must not change any other column%' THEN RAISE; END IF;
    RAISE NOTICE 'NEGATIVE-CHECK-1 PASS: claim + player1_score rejected (%)', SQLERRM;
  END;
  -- 7ب) مطالبة تمرّر question_ids معها (إضافة v1.5.16) — يجب أن تُرفَض.
  BEGIN
    UPDATE _v1516_guard_check
       SET player2_id = '44444444-4444-4444-4444-444444444444',
           question_ids = '[1, 2]'::jsonb
     WHERE id = '11111111-1111-1111-1111-111111111111';
    RAISE EXCEPTION 'GUARD-NOT-BLOCKING: claim + question_ids was allowed';
  EXCEPTION WHEN OTHERS THEN
    IF SQLERRM NOT LIKE '%must not change any other column%' THEN RAISE; END IF;
    RAISE NOTICE 'NEGATIVE-CHECK-2 PASS: claim + question_ids rejected (%)', SQLERRM;
  END;
  -- 7ج) مطالبة نظيفة (player2_id وحده) — يجب أن تُسمَح.
  UPDATE _v1516_guard_check
     SET player2_id = '44444444-4444-4444-4444-444444444444'
   WHERE id = '11111111-1111-1111-1111-111111111111';
  RAISE NOTICE 'POSITIVE-CHECK PASS: clean claim (player2_id only) allowed';
END $$;
DROP TABLE _v1516_guard_check;
--    المتوقع: NOTICE 1: NEGATIVE-CHECK-1 PASS … rejected.
--    المتوقع: NOTICE 2: NEGATIVE-CHECK-2 PASS … rejected.
--    المتوقع: NOTICE 3: POSITIVE-CHECK PASS … allowed.

-- 8) خطوة إلزامية بعد هذا الترحيل: أعد تشغيل confirm-v1513.sql
--     كاملاً — فحوص الحارس (7، 7أ، 8) يجب أن تبقى خضراء.
--     والخطوة السلوكية الحيّة (تحدٍّ جديد يملأ question_ids عبر
--     كتابة best-effort من العميل) في LIVE-TEST-1.5.16.md §3.
