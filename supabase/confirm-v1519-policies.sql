-- confirm-v1519-policies.sql
-- سباق المعلومات v1.5.19 — البند 434 (قاعدة عملية دائمة):
-- التقاط حيّ لسياسات الجداول الأربعة قبل النشر.
--
-- القاعدة (من RESEARCH-1.5.18-POLICYFIX.md §6 والبند 434): أي بوابة
-- نشر تستشهد بنتيجة استعلام حي (أو بملف ترحيل طُبِّق حياً)، لا بملف
-- qa-*/سقالة فحص أبداً. بوابة REVIEW-1.5.18.md §9 توقعت حياً
-- USING (true) «كما في qa-1514/qa1514-setup.sql» — ذلك الملف سقالة
-- فحص بأسماء سياسات مختلفة عن الحية، والتوقع الخاطئ هو كيف وصلت
-- سياسة مقصورة على المضيف إلى بوابة النشر دون كشف. لا يُستشهد
-- بسكربتات qa-* أو بملفات pglite/QA-PROBES كدليل حي بعد اليوم.
--
-- الاستخدام: يُنفَّذ هذا السكربت حياً في Supabase SQL Editor قبل
-- النشر (بعد تطبيق ترحيلات v1.5.19)، وتُسجَّل مخرجاته حرفياً في
-- BUILD-1.5.19.md. السكربت قراءة فقط بالكامل (SELECT من pg_policies
-- وpg_class) — لا يغيّر شيئاً.
--
-- خطوط الأساس المعروفة من المستودع (تُقارن بالمخرجات الحية):
--   rooms: بعد v1.5.19 خمس سياسات —
--     rooms_insert, rooms_select, rooms_update_host,
--     rooms_update_claim (v1.5.18), rooms_update_close (v1.5.19).
--   matches: دالة واحدة معروفة من هذا الإصدار —
--     expire_stale_live_matches() (v1.5.19، RPC للانتهاء الكسول).
--     ما عداها مجهول من المستودع تماماً (لا يوجد تعريف CREATE POLICY
--     لـ matches_update_players في أي مكان — تعليقات فقط)؛ فمخرجات
--     الاستعلام (1) أدناه هي أول التقاط موثّق لها، وتُسجَّل كما هي.
--   results / profiles: بلا خط أساس في هذا الملف — تُسجَّل مخرجاتها
--     كما هي في BUILD-1.5.19.md.

-- ================= 1) كل سياسات الجداول الأربعة مع تعبيراتها =================
SELECT policyname, tablename, cmd, roles, qual, with_check
  FROM pg_policies
  WHERE tablename IN ('rooms', 'matches', 'results', 'profiles')
  ORDER BY tablename, policyname;
--    المتوقع: rooms = 5 صفوف بالأسماء أعلاه؛ matches = سياساتها
--    الحية + matches_update_expire_stale؛ results وprofiles كما هي
--    حياً. أي سياسة باسم مختلف عن خط الأساس أو تعبير مختلف:
--    أوقف وبلّغ المنسق قبل النشر.

-- ================= 2) RLS مفعّلة على الجداول الأربعة =================
SELECT relname, relrowsecurity AS rls_enabled, relforcerowsecurity AS rls_forced
  FROM pg_class
  WHERE oid IN ('public.rooms'::regclass, 'public.matches'::regclass,
                'public.results'::regclass, 'public.profiles'::regclass)
  ORDER BY relname;
--    المتوقع: 4 صفوف، rls_enabled = true في كلها.

-- ================= 3) فحص آلي: سياسة الإغلاق والانتهاء الكسول =================
SELECT
  (SELECT count(*) FROM pg_policies
     WHERE tablename = 'rooms' AND policyname = 'rooms_update_close'
       AND cmd = 'UPDATE') AS close_policy_rows,
  (SELECT count(*) FROM pg_proc
     WHERE proname = 'expire_stale_live_matches'
       AND pronamespace = 'public'::regnamespace) AS expiry_fn_rows,
  (SELECT count(*) FROM pg_policies WHERE tablename = 'rooms') AS rooms_policy_count;
--    المتوقع: close_policy_rows = 1، expiry_fn_rows = 1،
--    rooms_policy_count = 5.
