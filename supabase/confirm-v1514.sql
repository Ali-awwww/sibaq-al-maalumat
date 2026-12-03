-- confirm-v1514.sql
-- سباق المعلومات v1.5.14 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1514-async-deadline.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
--
-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) سياسة إدخال results الحالية (من v1.5.13): يجب أن تشترط status فقط
--     وألا تذكر expires_at إطلاقاً — هذا ما يضيفه ترحيل v1.5.14.
SELECT (with_check LIKE '%status%') AS mentions_status,
       (with_check LIKE '%expires_at%') AS mentions_expires_at
  FROM pg_policies
  WHERE tablename = 'results'
    AND policyname = 'async results insert own in own async match';
--    المتوقع: صف واحد، mentions_status = true، mentions_expires_at = false.
--    إن كانت mentions_expires_at = true فالترحيل طُبِّق من قبل — آمن، تابع
--    إلى الجزء (ب) للتحقق فقط.

-- 2) سلامة ما عداها — أعمدة matches: يجب أن تكون القائمة التالية بالضبط
--     (16 عموداً، كما في تأكيد v1.5.13). أي اختلاف (عمود 17 يظهر، أو عمود
--     مفقود) يعني: أوقف التطبيق وأبلغ المنسق.
SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'matches' ORDER BY column_name;
--    المتوقع: 16 صفاً بالضبط، مرتبة أبجدياً:
--    challenge_date، created_at، current_question_index، expires_at،
--    finished_at، id، match_type، player1_id، player1_score،
--    player2_id، player2_score، room_id، started_at، status،
--    updated_at، winner_id.

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1514-async-deadline.sql:
--
-- 3) سياسة إدخال results تشترط الآن المهلة أيضاً (expires_at > now()).
SELECT policyname, cmd, with_check FROM pg_policies
  WHERE tablename = 'results'
    AND policyname = 'async results insert own in own async match';
--    المتوقع: صف واحد، cmd = INSERT، وwith_check يحتوي
--    `m.status = 'playing'` و`m.expires_at > now()` حرفياً (قد تعرض
--    pg_policies أقواساً إضافية — قارن المضمون لا علامات الترقيم).

-- 4) عدد سياسات results لم يتغير (الإدخال أُعيد إنشاؤه بالاسم نفسه):
--     قارنه بما قبل التطبيق — أي اختلاف آخر يعني أن الترحيل مسّ سياسة
--     لم يكن يجب أن يمسّها.
SELECT count(*) AS results_policy_count,
       string_agg(policyname, ', ' ORDER BY policyname) AS results_policy_names
  FROM pg_policies WHERE tablename = 'results';
--    المتوقع: نفس العدد والأسماء كما قبل التطبيق (4 صفوف في الحالة
--    المعتادة: سياستا async + سياستا results الحية القديمتان).

-- 5) سلامة ما عداها — عدد سياسات matches وأسماؤها (قارنها بما قبل
--     التطبيق): الترحيل لم يمسّ matches إطلاقاً، فالعدد يجب ألا يتغير.
SELECT count(*) AS matches_policy_count,
       string_agg(policyname, ', ' ORDER BY policyname) AS matches_policy_names
  FROM pg_policies WHERE tablename = 'matches';
--    المتوقع: نفس العدد والأسماء كما قبل التطبيق تماماً.
