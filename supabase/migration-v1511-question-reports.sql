-- migration-v1511-question-reports.sql
-- سباق المعلومات v1.5.11 — جدول بلاغات أخطاء الأسئلة.
-- زر «أبلغ عن خطأ» داخل شاشة اللعب يرسل بلاغاً إلى هذا الجدول.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.11
-- أو بعدها مباشرة؛ البلاغات المرسلة قبل إنشاء الجدول تُحفظ في الجهاز
-- وتُرسل تلقائياً عند عودة الإنترنت بعد إنشاء الجدول.

create table if not exists public.question_reports (
  id bigint generated always as identity primary key,
  question_id integer not null,
  reason text not null check (reason in ('empty', 'wrong_answer', 'unclear', 'other')),
  note text,
  reporter_id uuid references auth.users (id) on delete set null,
  created_at timestamptz not null default now()
);

comment on table public.question_reports is 'بلاغات أخطاء الأسئلة من زر «أبلغ عن خطأ» داخل اللعب (v1.5.11)';

create index if not exists question_reports_question_id_idx
  on public.question_reports (question_id);

alter table public.question_reports enable row level security;

-- الإدخال: المستخدمون المسجَّلون فقط (بمن فيهم المجهولون عبر الدخول المجهول
-- التلقائي في التطبيق)، وبمعرّفهم هم فقط (أو بلا معرّف).
create policy "authenticated insert own report"
  on public.question_reports
  for insert to authenticated
  with check (reporter_id is null or reporter_id = auth.uid());

-- القراءة: المُبلِّغ يرى بلاغاته هو فقط. دور service_role يتجاوز RLS أصلاً،
-- فيبقى لمالك المشروع عبر اللوحة كامل الوصول للمراجعة.
create policy "reporter reads own reports"
  on public.question_reports
  for select to authenticated
  using (reporter_id = auth.uid());

-- لا سياسة UPDATE ولا DELETE إطلاقاً: لا أحد يعدّل بلاغاً أو يحذفه عبر الـ API؛
-- التعديل والحذف لمالك المشروع فقط من لوحة التحكم (service role).
