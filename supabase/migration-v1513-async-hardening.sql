-- migration-v1513-async-hardening.sql
-- سباق المعلومات v1.5.13 — تقوية المباريات غير المتزامنة (البنود 200–205).
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.13،
-- وبعد ترحيل سياسة الانضمام migration-v1512-async-join-policy.sql إن لم
-- يكن قد طُبِّق بعد (ملف التأكيد يتحقق من وجود تلك السياسة أولاً).
-- آمن لإعادة التشغيل: DROP ... IF EXISTS / CREATE OR REPLACE /
-- ADD COLUMN IF NOT EXISTS. لا يمسّ أي سياسة أو دالة أو عمود خارج ما هو
-- مذكور أدناه، ولا يغيّر أي صف بيانات موجود.
--
-- الاختيار لـ 200 — المحفّز (trigger) لا دالة SECURITY DEFINER للانضمام:
--   * لا يحتاج أي تغيير في العميل: الانضمام في app.js:759 يبقى كما هو
--     (update ‏{player2_id}‏ وحده)، فلا خطر على مسار يعمل اليوم.
--   * يحمي كل الكتّاب لا التطبيق وحده: المحفّز يعترض أي UPDATE مُصطنع
--     يدوياً أيضاً، بينما دالة RPC كانت ستحمي الانضمام عبرها فقط وتترك
--     تحديثات matches الأخرى على حالها.
--   * يُراجَع في مكان واحد (دالة + محفّز)، وRLS تبقى كما هي بلا مساس.
--   البديل المرفوض: دالة انضمام كانت ستتطلب تغيير sbJoinAsyncMatch وحذف
--   سياسة «async join claims empty seat» — تغيير أوسع لخطر أضيق.

-- ============ §200 — محفّز يحرس المطالبة بالمقعد الفارغ ============
-- الثغرة: عبر OR بين سياسات UPDATE يستطيع طلب مُصطنع أن يطالب بالمقعد
-- الفارغ وأن يعيد كتابة player1_id / status / winner_id / النقاط /
-- match_type / room_id / expires_at / current_question_index في نفس
-- UPDATE (مثلاً: مطالبة + status='finished' ونتيجة 100–0 مزيّفة)، أو أن
-- يطالب بمقعد مباراة finished/expired ما زال فارغاً. RLS وحدها لا تستطيع
-- التعبير عن «هذا العمود بلا تغيير» لأن USING يرى الصف القديم وWITH CHECK
-- يرى الصف الجديد — فالمقارنة بينهما مكانها محفّز.
--
-- القاعدة: عند المطالبة فقط (OLD.player2_id IS NULL وNEW.player2_id
-- IS NOT NULL) يجب أن يبقى كل عمود آخر بلا تغيير، وأن تكون حالة المباراة
-- القديمة 'playing'. أي UPDATE آخر يمرّ دون اعتراض (انظر البرهان في
-- FIX-1.5.13.md: كل مواقع تحديث matches في app.js — النتيجة الحية،
-- الإرسال، الحسم، الانتهاء، النتيجة اليومية — إما أن player2_id فيها
-- مضبوط أصلاً، أو أن player2_id لا يتغير، فشرط المطالبة لا ينطبق).
-- IS DISTINCT FROM مستخدم بدلاً من = حتى يكون NULL آمناً (يعامل NULL
-- مقابل NULL بأنه «بلا تغيير» لا رفضاً زائفاً).
-- قائمة الأعمدة المحروسة — المخطط الحي الحقيقي 16 عموداً لا 13:
--   الموثق 13: id، room_id، player1_id، player2_id، status،
--   match_type، current_question_index، player1_score، player2_score،
--   winner_id، challenge_date، created_at (ASYNC-MATCHES-DESIGN.md
--   §4.1) + expires_at من ترحيل v1.5.12.
--   الحي الإضافي 3 (اكتشفه فحص O1 قبل التطبيق 2026-12-02، ولا أثر له
--   في أي ملف بالمستودع — الجدول أُنشئ خارج المستودع): updated_at،
--   started_at، finished_at.
--   المحروس منها 15 (كل ما سبق إلا player2_id — عمود المطالبة نفسه):
--   المطالبة تغيّر player2_id وحده عبر الأعمدة الـ16 كلها.
--   started_at وfinished_at لا يكتبها شيء أبداً على matches
--   (grep: صفر كتابة أو قراءة في سياق matches في app.js وكل
--   الترحيلات — ظهورهما في الكود كله في سياق rooms فقط)، فأي مطالبة
--   تعيد كتابتهما هي هجوم دائماً — حراستهما بلا كلفة.
--   updated_at محروس أيضاً، وهذا آمن للانضمام الشرعي بفضل حقيقة حيّة
--   موثقة: لا محفّز قاعدة بيانات يحدّثه على matches (تحقيق المنسق
--   الحي 2026-12-02 18:49: Q1 — محفّزات matches العشرة كلها
--   مفاتيح خارجية داخلية RI_FKey_*، ولا محفّز صيانة؛ Q2 — افتراضي
--   updated_at هو now() عند الإدخال فقط، وstarted_at/finished_at
--   بلا افتراضي NULL؛ Q3 — صفر دوال public يذكر تعريفها
--   updated_at). فالانضمام الشرعي (يكتب player2_id وحده) لا يغيّر
--   updated_at أبداً ولا يعترضه المحفّز.
--   ⚠️ اعتماد موثق: هذه الحراسة تعتمد على تلك الحقيقة الحية. إن أضاف
--   أحدٌ يوماً محفّزاً يحدّث updated_at عند كل UPDATE، فستُرفَض
--   الانضمامات الشرعية ويجب إعادة النظر في الحارس (استثناء updated_at
--   أو إسقاط ذلك المحفّز) — راجع O1 في confirm-v1513.sql قبل أي
--   تغيير من هذا النوع.
create or replace function public.async_join_claim_guard()
returns trigger
language plpgsql
set search_path = public
as $$
begin
  -- حالة المطالبة فقط: مقعد فارغ يُملأ.
  if old.player2_id is null and new.player2_id is not null then
    -- لا مطالبة بمقعد مباراة منتهية أو منتهية الصلاحية.
    if old.status is distinct from 'playing' then
      raise exception 'async join: cannot claim the seat of a match that is not playing (status=%)', old.status;
    end if;
    -- المطالبة تغيّر player2_id وحده — لا شيء آخر.
    if new.player1_id is distinct from old.player1_id
      or new.status is distinct from old.status
      or new.winner_id is distinct from old.winner_id
      or new.player1_score is distinct from old.player1_score
      or new.player2_score is distinct from old.player2_score
      or new.match_type is distinct from old.match_type
      or new.room_id is distinct from old.room_id
      or new.expires_at is distinct from old.expires_at
      or new.current_question_index is distinct from old.current_question_index
      or new.challenge_date is distinct from old.challenge_date
      or new.created_at is distinct from old.created_at
      or new.started_at is distinct from old.started_at
      or new.finished_at is distinct from old.finished_at
      or new.updated_at is distinct from old.updated_at
      or new.id is distinct from old.id
    then
      raise exception 'async join: claiming the empty seat must not change any other column';
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists async_join_claim_guard_trigger on public.matches;
create trigger async_join_claim_guard_trigger
  before update on public.matches
  for each row execute function public.async_join_claim_guard();

-- ============ N2 — async_has_submitted بلا شرط submitted_at ============
-- الدالة كما في ترحيل v1.5.12 حرفياً (نفس الاسم والتوقيع) إلا حذف شرط
-- `submitted_at is not null`: معيار التصميم المعلن هو أن تمييز «الجولة
-- مرسلة» هو وجود الصف نفسه لا قيمة العمود، وADD COLUMN ... DEFAULT now()
-- يملأ الصفوف السابقة غير NULL أصلاً، والعميل لا يرسل submitted_at
-- أبداً — فالشرط كان حساسية NULL بلا أي حالة واقعية. إزالته سطر واحد
-- بلا أثر جانبي، وسياسة القراءة تشير للدالة بالاسم فلا ينكسر مرجعها.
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
  );
$$;

-- ============ N3 — سياسة إدخال results تشترط مباراة playing ============
-- كان WITH CHECK يسمح بالإدخال في أي مباراة async يكون المُدخل طرفاً فيها
-- بلا نظر للحالة، فيستطيع لاعب الإرسال بعد أن كتب جهاز خصمه فوزاً
-- بالانسحاب. يُعاد إنشاء السياسة بالاسم نفسه مع سطر واحد إضافي داخل
-- EXISTS: `and m.status = 'playing'` — فأي إدخال بعد finished أو expired
-- يُرفض من القاعدة نفسها، ومسار الإرسال الطبيعي (الحالة playing دائماً
-- أثناء الجولة) لا يتأثر. العميل يعيد قراءة الحالة قبل الإدخال أيضاً
-- (app.js، sbSubmitAsyncResult) ليعرض شاشة الانتهاء بدل خطأ RLS خام.
drop policy if exists "async results insert own in own async match" on public.results;
create policy "async results insert own in own async match"
  on public.results
  for insert to authenticated
  with check (
    player_id = auth.uid()
    and exists (
      select 1 from public.matches m
      where m.id = match_id
        and m.match_type = 'async'
        and m.status = 'playing'
        and (m.player1_id = auth.uid() or m.player2_id = auth.uid())
    )
  );

-- ============ N5 — حارس عدّ XP/الفوز من الخادم ============
-- كان الحارس مفتاح localStorage على الجهاز فقط، فإعادة التثبيت أو جهاز
-- ثانٍ على الحساب نفسه يعيد عدّ XP/الفوز/المباريات عند كل إعادة عرض
-- لمباراة منتهية ويدفع الإجماليات المنتفخة إلى profiles. الإصلاح: عمود
-- jsonb على profiles يسرد المباريات المحسوبة لهذا الحساب + دالة
-- SECURITY DEFINER تُلحق المعرف ذرياً وتعيد true في المرة الأولى فقط.
-- الدالة تتجاوز RLS (تعمل بصلاحيات المالك) لكنها تتحقق من الملكية بنفسها:
-- كل قراءة وكتابة مقيدة بـ id = auth.uid()، فالمستدعي لا يمسّ إلا صفه.
-- لا حاجة لتعديل سياسة UPDATE على profiles: الدالة لا تمرّ عبر RLS،
-- وتحديث الإجماليات نفسه ما زال يتم من العميل كما في v1.5.12.
alter table public.profiles
  add column if not exists async_counted_match_ids jsonb not null default '[]'::jsonb;

create or replace function public.mark_async_counted(p_match_id uuid)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
begin
  if p_match_id is null then
    return false;
  end if;
  -- بلا صف profiles للمستدعي لا عدّ ولا إنشاء صف هنا.
  if not exists (select 1 from public.profiles where id = auth.uid()) then
    return false;
  end if;
  -- UPDATE واحد ذري: قفل الصف يسلْسل استدعاءَين متزامنين من جهازين،
  -- وشرط WHERE يجعل الإلحاق يحدث في المرة الأولى فقط.
  -- FOUND = هذا الاستدعاء كان الأول (true)؛ وإلا فالمباراة محسوبة (false).
  update public.profiles
    set async_counted_match_ids =
      coalesce(async_counted_match_ids, '[]'::jsonb) || to_jsonb(p_match_id::text)
    where id = auth.uid()
      and not (coalesce(async_counted_match_ids, '[]'::jsonb) @> to_jsonb(p_match_id::text));
  return found;
end;
$$;

-- الدالة للمصادَقين فقط — لا استدعاء مجهول (anon).
revoke execute on function public.mark_async_counted(uuid) from public;
grant execute on function public.mark_async_counted(uuid) to authenticated;

-- ================= نهاية الترحيل =================
-- ملاحظة: لا SQL هنا لـ N1 وN4 — إصلاحهما في العميل فقط (app.js):
-- N1 حذف upsert من results في sbPushScore واشتقاق التقدم من matches؛
-- N4 كتابة انسحاب الخصم بدل `continue` في sbExpireStaleAsyncMatches.
