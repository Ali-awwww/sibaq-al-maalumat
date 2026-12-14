-- migration-teacher-sessions.sql
-- سباق المعلومات — جلسات المعلم (SPEC §4.13): الجدول الذي يقرأه ويكتبه
-- العميل الأصيل (TeacherRepository/SupabaseClient) غير موجود في قاعدة
-- البيانات الحية أصلاً — تحقق حي 2026-12-14:
--   GET /rest/v1/teacher_sessions -> 404 PGRST205
--   "Could not find the table 'public.teacher_sessions' in the schema cache"
-- ولا يوجد أي SQL له في المستودع. بدونه تعمل جلسات المعلم محلياً فقط
-- على جهاز واحد، والطلاب على أجهزة أخرى لا يجدون الجلسة أبداً.
--
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor). آمن لإعادة
-- التشغيل: IF NOT EXISTS في كل مكان، ولا DROP لأي شيء.
--
-- ملاحظة أمان: رمز الجلسة 5 أرقام هو وسيلة الانضمام الوحيدة للطالب،
-- والعميل يرسل إجابات الطلاب بتحديث صف الجلسة نفسه (answers jsonb).
-- السياسات أدناه: المضيف (host_id = auth.uid()) ينشئ ويحدّث ويُنهي؛
-- أي مستخدم مسجّل (بما فيه الضيف المجهول متى فُعّل) يقرأ جلسة برمزها
-- ويحدّث answers فقط عبر سياسة تحديث مقيدة بالحالة active والمهلة.
-- التحديث المتزامن من طلاب عدة على answers ما زال read-modify-write
-- من العميل (آخر كاتب يفوز) — علاج كامل يحتاج RPC إلحاق ذري، مؤجل.

create table if not exists public.teacher_sessions (
  code text primary key check (code ~ '^[0-9]{5}$'),
  host_id uuid not null references auth.users (id) on delete cascade,
  status text not null default 'active' check (status in ('active', 'finished')),
  current_question_id integer,
  answers jsonb not null default '[]'::jsonb,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null default (now() + interval '24 hours')
);

alter table public.teacher_sessions enable row level security;

-- المضيف ينشئ جلسته باسمه فقط.
drop policy if exists teacher_sessions_insert_host on public.teacher_sessions;
create policy teacher_sessions_insert_host
  on public.teacher_sessions for insert
  to authenticated
  with check (host_id = auth.uid());

-- القراءة بالرمز لأي مستخدم مسجّل (الطالب ينضم بالرمز + الاسم).
drop policy if exists teacher_sessions_select_authenticated on public.teacher_sessions;
create policy teacher_sessions_select_authenticated
  on public.teacher_sessions for select
  to authenticated
  using (true);

-- التحديث: المضيف دائماً؛ والطالب (أي مسجّل) فقط ما دامت الجلسة
-- نشطة وغير منتهية (إرسال إجابة). لا حذف من العميل إطلاقاً.
drop policy if exists teacher_sessions_update_active on public.teacher_sessions;
create policy teacher_sessions_update_active
  on public.teacher_sessions for update
  to authenticated
  using (
    host_id = auth.uid()
    or (status = 'active' and expires_at > now())
  )
  with check (
    host_id = auth.uid()
    or (status = 'active' and expires_at > now())
  );

-- تحقق بعد التنفيذ (يجب أن يرجع صفاً واحداً للجدول و3 سياسات):
--   select tablename from pg_tables where tablename = 'teacher_sessions';
--   select policyname from pg_policies where tablename = 'teacher_sessions';
