-- confirm-v1515-question-ids.sql
-- سباق المعلومات v1.5.15 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1515-async-question-ids.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.

-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) عمود question_ids يجب ألا يوجد بعد (0 صفوف) في أول تطبيق؛ وإن
--     ظهر صف واحد فالترحيل أُعيد تشغيله — آمن، تابع.
SELECT count(*) AS question_ids_col_rows
  FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches'
    AND column_name = 'question_ids';
--    المتوقع: 0 (أول تطبيق) أو 1 (إعادة تشغيل آمنة).

-- 2) سلامة ما عداها — أعمدة matches: 16 عموداً بالضبط (كما في تأكيد
--     v1.5.13/v1.5.14) قبل هذا الترحيل.
SELECT count(*) AS matches_column_count FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches';
--    المتوقع: 16.
SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'matches' ORDER BY column_name;
--    المتوقع: 16 صفاً بالضبط، مرتبة أبجدياً:
--    challenge_date، created_at، current_question_index، expires_at،
--    finished_at، id، match_type، player1_id، player1_score،
--    player2_id، player2_score، room_id، started_at، status،
--    updated_at، winner_id.

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1515-async-question-ids.sql:

-- 3) العمود موجود بنوعه: jsonb، يقبل NULL، بلا افتراضي.
SELECT column_name, data_type, is_nullable, column_default
  FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches'
    AND column_name = 'question_ids';
--    المتوقع: صف واحد، data_type = jsonb، is_nullable = YES،
--    column_default فارغ (NULL).

-- 4) عدد الأعمدة صار 17 — والعمود الجديد هو الوحيد المضاف.
SELECT count(*) AS matches_column_count FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches';
--    المتوقع: 17.
SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'matches' ORDER BY column_name;
--    المتوقع: القائمة السابقة + question_ids (بين player2_score و
--    room_id أبجدياً).

-- 5) الصفوف القديمة كلها NULL (لا تعبئة رجعية — الاشتقاق يبقى سلوكها).
SELECT count(*) AS rows_with_ids FROM public.matches WHERE question_ids IS NOT NULL;
--    المتوقع: 0 مباشرة بعد التطبيق (المباريات الجديدة فقط تملؤه
--    عبر تحديث best-effort من العميل).
SELECT count(*) AS async_rows_total FROM public.matches WHERE match_type = 'async';
--    المتوقع: أي عدد — قارنه مع (5): كل الصفوف القديمة NULL.

-- 6) سلامة ما عداها — عدد سياسات matches وأسماؤها كما قبل التطبيق
--     (الترحيل لم يمسّ أي سياسة).
SELECT count(*) AS matches_policy_count,
       string_agg(policyname, ', ' ORDER BY policyname) AS matches_policy_names
  FROM pg_policies WHERE tablename = 'matches';
--    المتوقع: نفس العدد والأسماء كما قبل التطبيق تماماً.

-- 7) الخطوة السلوكية الحيّة (تُنفَّذ من التطبيق بعد النشر): أنشئ
--     تحدياً غير متزامن جديداً، ثم اقرأ صفه — المتوقع: question_ids
--     مصفوفة JSON بعدد أسئلة الإعدادات (أو أقل عند النقص الإنجليزي)،
--     وكل معرّف موجود في بنك الأسئلة. مباراة قديمة (NULL) تعرض
--     المقارنة بالاشتقاق كما قبل.
