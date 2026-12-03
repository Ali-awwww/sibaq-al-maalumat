-- confirm-v1515-cancel.sql
-- سباق المعلومات v1.5.15 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1515-async-cancel.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
--
-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) عمود status موجود على matches بنوع نصي (القيمة 'cancelled' لا
--     تحتاج عموداً جديداً).
SELECT column_name, data_type FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches'
    AND column_name = 'status';
--    المتوقع: صف واحد، data_type = text.

-- 2) لا قيد CHECK على status يمنع 'cancelled' (وإلا فشل الترحيل
--     نفسه في كتلة DO — هذا الاستعلام هو الفحص المسبق نفسه).
SELECT conname, pg_get_constraintdef(oid) AS definition
  FROM pg_constraint
  WHERE conrelid = 'public.matches'::regclass
    AND contype = 'c'
    AND pg_get_constraintdef(oid) ILIKE '%status%';
--    المتوقع: صفر صفوف في الحالة المعتادة (لا قيد على status أصلاً).
--    إن ظهر قيد فتأكد أن تعريفه يذكر 'cancelled' — وإلا وسّعه أولاً.

-- 3) سياسة UPDATE الحيّة على matches — الفحص الأهم، ونتيجته تُقرأ
--     لا تُفترض: نص السياسة غير موجود في المستودع، فهذا الاستعلام
--     يعرض ما هو حي فعلاً.
SELECT policyname, cmd, qual, with_check FROM pg_policies
  WHERE tablename = 'matches' AND cmd = 'UPDATE' ORDER BY policyname;
--    المتوقع: صف واحد على الأقل (المعتاد: matches_update_players).
--    اقرأ with_check: إن قيّد الأعمدة المسموحة أو القيم (مثلاً
--    `status = 'playing'` فقط في WITH CHECK) فالإلغاء من العميل
--    سيُرفض حياً — أوقف وبلّغ المنسق: الإلغاء يحتاج سياسة UPDATE
--    إضافية أو RPC قبل النشر. إن كان with_check عاماً (المالك يكتب
--    صفه) فالإلغاء يعمل.
--    ملاحظة: RLS لا تظهر في pg_policies إن كانت السياسة معطلة
--    (rowsecurity off) — تحقق أيضاً أن RLS مفعّلة على matches إن
--    كنت تعتمد عليها:
SELECT relname, relrowsecurity AS rls_enabled FROM pg_class
  WHERE oid = 'public.matches'::regclass;
--    المتوقع: rls_enabled = true في الحالة المعتادة (السياسات أعلاه
--    حيّة). إن كانت false فكل الكتابة مفتوحة أصلاً ولا حاجة لسياسة.

-- 4) لا صفوف ملغاة بعد (القيمة جديدة — 0 صفوف في أول تطبيق).
SELECT count(*) AS cancelled_rows FROM public.matches
  WHERE match_type = 'async' AND status = 'cancelled';
--    المتوقع: 0 (أول تطبيق) أو أكثر (إعادة تشغيل بعد إلغاءات حيّة —
--    آمن، تابع).

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1515-async-cancel.sql:

-- 5) الترحيل لم يغيّر المخطط: عدد أعمدة matches كما قبل التطبيق
--     (16، أو 17 إن طُبِّق ترحيل question-ids قبله — سجّل ذلك).
SELECT count(*) AS matches_column_count FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches';
--    المتوقع: نفس العدد كما قبل التطبيق تماماً.

-- 6) عدد سياسات matches وأسماؤها كما قبل التطبيق (الترحيل لم يمسّ
--     أي سياسة).
SELECT count(*) AS matches_policy_count,
       string_agg(policyname, ', ' ORDER BY policyname) AS matches_policy_names
  FROM pg_policies WHERE tablename = 'matches';
--    المتوقع: نفس العدد والأسماء كما قبل التطبيق تماماً.

-- 7) الخطوة السلوكية الحيّة (لا تُنفَّذ من SQL Editor على صفوف
--     حقيقية — تُنفَّذ من التطبيق بعد النشر):
--     أنشئ تحدياً غير متزامن من حساب المنشئ، ثم ألغِه من «مبارياتي»
--     (زر «إلغاء التحدي») — المتوقع: يختفي من القائمة، وصف matches
--     يصبح status='cancelled'، وصف rooms يصبح status='finished'،
--     والانضمام برابطه بعد الإلغاء يُرفض برسالة «أُلغي هذا التحدي».
--     إن ظهر خطأ RLS بدل النجاح فالسياسة تمنع الكتابة — أوقف وبلّغ
--     المنسق (سياسة UPDATE إضافية أو RPC).
