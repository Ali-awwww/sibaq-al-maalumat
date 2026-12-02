-- migration-v1512-async-matches.sql
-- سباق المعلومات v1.5.12 — المباريات غير المتزامنة (البند 58، التصميم §4.2).
-- لا جدول جديد إطلاقاً: 3 إضافات على matches/results + قيد فريد + سياستا RLS.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.12.
--
-- ⚠️ اقرأ قبل التنفيذ — افتراضات موثقة (سياسات RLS الحية غير موجودة في المستودع):
--  1) سياسات RLS الحالية على rooms/matches/results غير مقروءة من الكود المحلي.
--     السياسات أدناه مكتوبة لتُكمِّلها لا لتعارضها: لا يوجد أي DROP أو ALTER
--     POLICY هنا، وكل سياسة جديدة تُنشأ فقط إن لم توجد سياسة بالاسم نفسه
--     (نمط IF NOT EXISTS عبر pg_policies). إن وُجدت سياسة بالاسم نفسه
--     فستُتخطى — راجعها يدوياً من لوحة Supabase (Authentication > Policies)
--     قبل اعتبار الترحيل مكتملاً.
--  2) يُفترض أن سياسة قراءة matches الحية تسمح لطرفَي المباراة بقراءة صفها
--     (التدفق الحي يقرأ matches أصلاً عبر waitForOpponent وRealtime)، وأن
--     سياسة تحديث matches الحية تسمح للاعب بتحديث status/winner_id وأعمدة
--     النقاط وcurrent_question_index (recordOnlineResult وsbPushScore يفعلان
--     ذلك اليوم) — فلا سياسة UPDATE جديدة على matches هنا. إن كان تحديث
--     matches محظوراً بـ RLS فستفشل كتابة finished/expired بصمت (best-effort
--     في العميل) وتبقى المباراة «playing» — تحقق من استعلام التحقق رقم 4.
--  3) يُفترض أن سياسة إدخال matches الحية تسمح بإدخال صف match_type='async'
--     (sbCreateMatch يُدخل matches اليوم). لا سياسة INSERT جديدة على matches.
--  4) يُفترض أن عمود matches.status نصي بلا قيد check يقيّد القيم (التصميم
--     §4.2د). استعلام التحقق رقم 3 يسرد أي قيد check على status — إن وُجد
--     قيد يسرد القيم playing/finished فقط فيجب توسيعه ليشمل 'expired'
--     قبل استخدام المهلة، وإلا رُفضت كتابة expired.
--
-- انحرافان موثقان عن نص التصميم حرفياً (مع السبب):
--  أ) submitted_at: نص التصميم §4.4 يقول «وقت الخادم now() من قاعدة البيانات»،
--     بينما مثال SQL في §4.2 يضع DEFAULT NULL. نُفذ نص §4.4: العمود
--     DEFAULT now() والعميل لا يرسله إطلاقاً فيُختم بوقت الخادم. تمييز
--     «الجولة مرسلة» هو وجود الصف نفسه لا قيمة submitted_at.
--  ب) سياسة قراءة results: التصميم يسمح بقراءة صف الخصم بعد finished فقط،
--     لكن الحسم يحتاج قراءة صفي النتيجتين قبل كتابة finished (وإلا استحال
--     الحسم). أُضيف شرط ثالث: من أرسل جولته يقرأ صف خصمه — آمن لأن من لم
--     يرسل بعد لا يرى شيئاً، ومن أرسل لا يستطيع تغيير نتيجته. يُنفذ عبر
--     دالة SECURITY DEFINER (async_has_submitted) لأن سياسة تشير إلى جدولها
--     نفسه مباشرة تسبب infinite recursion في Postgres.
--  ج) matches.current_question_index يُعاد توظيفه في الوضع غير المتزامن فقط
--     كعدّاد للجولات المرسلة (0/1/2): لا يُستخدم أصلاً في async (لا تقدم
--     لحظي)، ويحتاجه العميل ليعرف هل لعب المنشئ دون قراءة نتيجته، وليعرف
--     الفرض بتكاسل هل لعب أحد أصلاً. لا عمود جديد لهذا الغرض.

-- (أ) عمود المهلة على matches — وقت خادم (timestamptz) حتى لا تؤثر ساعة الجهاز.
alter table public.matches
  add column if not exists expires_at timestamptz default null;

-- (ب) على results: متى أُرسلت الجولة + إجابات كل سؤال (لشاشة المقارنة، البند 75).
-- answers: مصفوفة JSON بنفس ترتيب أسئلة المباراة:
--   [{ "q": 0, "chosen": 2, "correct": true, "seconds": 7.4 }, ...]
--   "q" فهرس السؤال في المجموعة المزروعة (0..count-1)؛ "chosen" فهرس الخيار
--   المختار أو null عند انتهاء المؤقت (أو مصفوفة فهارس لأسئلة الترتيب)؛
--   "seconds" زمن الإجابة بالثواني.
alter table public.results
  add column if not exists submitted_at timestamptz default now(),
  add column if not exists answers jsonb default null;

-- تأكيد القيمة الافتراضية حتى لو كان العمود موجوداً من تشغيل سابق جزئي.
alter table public.results alter column submitted_at set default now();

-- (ج) جولة واحدة فقط لكل لاعب في كل مباراة — يمنع إعادة اللعب على مستوى
-- قاعدة البيانات لا على مستوى العميل فقط.
create unique index if not exists results_match_player_unique
  on public.results (match_id, player_id);

-- (د) قيمة حالة جديدة 'expired' — لا تغيير في نوع العمود (status نصي).
-- إن وُجد قيد check على القيم فوسّعه ليشمل 'expired' (انظر استعلام التحقق 3).

-- (هـ) RLS — دالة مساعدة ثم سياستان على results فقط (إضافيتان، لا تحذفان شيئاً).
-- دالة SECURITY DEFINER: هل أرسل هذا اللاعب جولته في هذه المباراة؟
-- (تتجاوز RLS لأنها تعمل بصلاحيات المالك؛ تُستدعى من السياسة فقط).
create or replace function public.async_has_submitted(p_match_id uuid, p_player_id uuid)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (
    select 1 from public.results
    where match_id = p_match_id
      and player_id = p_player_id
      and submitted_at is not null
  );
$$;

-- قراءة صفوف results: صاحب الصف فقط، ما دامت المباراة غير منتهية؛
-- بعد انتهاء المباراة (status='finished') يرى كل لاعب صف خصمه؛
-- ومن أرسل جولته يرى صف خصمه أيضاً (للحسم — انظر الانحراف «ب» أعلاه).
do $$
begin
  if not exists (
    select 1 from pg_policies
    where schemaname = 'public' and tablename = 'results'
      and policyname = 'async results read own or finished'
  ) then
    create policy "async results read own or finished"
      on public.results
      for select to authenticated
      using (
        player_id = auth.uid()
        or exists (
          select 1 from public.matches m
          where m.id = match_id
            and m.status = 'finished'
            and (m.player1_id = auth.uid() or m.player2_id = auth.uid())
        )
        or public.async_has_submitted(match_id, auth.uid())
      );
  end if;
end $$;

-- إدخال results: اللاعب نفسه فقط، وفقط في مباراة هو طرف فيها
-- (player1_id أو player2_id = auth.uid()) وmatch_type='async'.
do $$
begin
  if not exists (
    select 1 from pg_policies
    where schemaname = 'public' and tablename = 'results'
      and policyname = 'async results insert own in own async match'
  ) then
    create policy "async results insert own in own async match"
      on public.results
      for insert to authenticated
      with check (
        player_id = auth.uid()
        and exists (
          select 1 from public.matches m
          where m.id = match_id
            and m.match_type = 'async'
            and (m.player1_id = auth.uid() or m.player2_id = auth.uid())
        )
      );
  end if;
end $$;

-- لا سياسة UPDATE ولا DELETE على results إطلاقاً: جولة مرسلة نهائية (§6.3).
-- التعديل والحذف لمالك المشروع فقط من لوحة التحكم (service role).

-- ================= استعلامات التحقق (تُنفذ بعد الترحيل، في SQL Editor) =================
-- 1) الأعمدة موجودة:
-- select column_name, data_type, column_default
--   from information_schema.columns
--   where table_schema = 'public'
--     and ((table_name = 'matches' and column_name = 'expires_at')
--       or (table_name = 'results' and column_name in ('submitted_at', 'answers')))
--   order by table_name, column_name;
--    -- المتوقع: 3 صفوف؛ submitted_at بقيمة افتراضية now().
--
-- 2) القيد الفريد موجود:
-- select indexname from pg_indexes
--   where schemaname = 'public' and tablename = 'results'
--     and indexname = 'results_match_player_unique';
--    -- المتوقع: صف واحد.
--
-- 3) أي قيد check على matches.status (يجب أن يشمل 'expired' أو ألا يوجد):
-- select conname, pg_get_constraintdef(oid) as definition
--   from pg_constraint
--   where conrelid = 'public.matches'::regclass and contype = 'c';
--    -- المتوقع: لا صفوف، أو قيد يتضمن 'expired'. إن وُجد قيد بدونه فوسّعه
--    -- قبل الاعتماد على المهلة.
--
-- 4) لا جولات مكررة أصلاً (يجب أن يعيد صفر صفوف — وإلا فشل إنشاء القيد الفريد):
-- select match_id, player_id, count(*) from public.results
--   group by match_id, player_id having count(*) > 1;
--
-- 5) السياستان الجديدتان موجودتان:
-- select policyname, cmd from pg_policies
--   where schemaname = 'public' and tablename = 'results'
--     and policyname like 'async results%';
--    -- المتوقع: صفان (select + insert).
--
-- 6) اختبار رفض الإدخال الثاني (يُنفذ بحساب مستخدم بعد إنشاء مباراة تجريبية،
--    ثم تُحذف المباراة التجريبية): إدخال صف results ثانٍ بنفس (match_id,
--    player_id) يجب أن يفشل بخطأ unique violation (23505).
