-- migration-v1519-rooms-claim-close.sql
-- سباق المعلومات v1.5.19 — البنود F1 / 435 / 436 / 437 + 429 / 430 / 431 / 433
-- (المراجع المستقل F1؛ QA-1.5.18-POLICYFIX §3؛ RESEARCH-1.5.19.md §3).
--
-- المشكلة (مقاسة تنفيذياً في PGlite، لا نظرية):
-- سياسة rooms_update_claim (v1.5.18) تسمح لأي مصادَق بقلب أي غرفة
-- waiting→playing، وRLS لا تقارن الصف القديم بالجديد — فالبيان نفسه
-- كان يعيد كتابة question_count=99 (Q2a) وhost_id+code إلى المُنضم
-- (Q2b) وmode=daily وmax_players=99 (Q2d)؛ وبعد سرقة host_id يفقد
-- المضيف الأصلي غرفته نهائياً (Q2c — إغلاقه يعيد 0 صفوف)؛ والمطالبة
-- تنجح بلا هوية (Q14) وعلى غرفة عمرها 11 دقيقة (Q18). وإغلاق الغرف
-- من غير المضيف كان مرفوضاً أصلاً (429/430/431): إنهاء غير متزامن
-- (L1288) وانتهاء كسول (L1377) وسباق حي (L2720) وفشل إدراج مباراة
-- (L742) كلها أفضل جهد صامت يعيد 0 صفوف؛ والانتهاء الكسول للمباريات
-- الحية (L761) يصدره غير مشارك بلا سياسة تسمح له (433).
--
-- الإصلاح — محفّز + سياسات، بلا أي سطح RPC جديد للعميل وبلا تغيير
-- في شكل بيان المطالبة (العميل ما زال يحدّث rooms مباشرةً):
--   1) عمود claimed_by على rooms: المطالِب يسجّل نفسه في بيان
--      المطالبة (app.js L733 وL1095). هو الدليل الوحيد على «من طالب
--      بهذه الغرفة» — وبه يُغلق المطالِب غرفةً بلا مباراة (431).
--   2) محفّز rooms_claim_pin_guard (BEFORE UPDATE): على انتقال
--      waiting→playing يرفض (أ) أي تغيير في غير status وstarted_at
--      وclaimed_by — فيغلق Q2a/Q2b/Q2d من الجذر، ومعها Q2c (لا سرقة
--      host_id أصلاً فلا حبس)؛ (ب) المطالبة بلا هوية (auth.uid() NULL
--      — Q14)؛ (ج) المطالبة بغرفة stale أقدم من 10 دقائق (Q18) —
--      غرف async مستثناة (تعيش 48 ساعة بالتصميم).
--      ما لا يغلقه المحفّز (موثّق بصراحة لا مخفي): Q3 (أي مصادَق
--      يطالب بأي غرفة waiting) وQ15 (غرف friend تُطالَب بالبيان
--      نفسه) — لا سجل «انضم» قبل المطالبة، والرمز مقروء للجميع عبر
--      rooms_select المفتوح (USING true)، فلا فحص في قاعدة البيانات
--      يميّز غريباً عن مدعوّ؛ والمطالبة العشوائية بغرفة عشوائية هي
--      التوفيق نفسه بالتصميم. إغلاقهما يتطلب تضييق rooms_select أو
--      سجل انضمام — إعادة تصميم تُترك لدورة لاحقة، لا تُدَّعى هنا.
--   3) سياسة rooms_update_close + دالة مساعدة SECURITY DEFINER
--      room_may_close: أي مصادَق يغلق غرفة playing→finished إن كان
--      مضيفها أو مطالِبها (claimed_by) أو مشاركاً في مباراة عليها
--      (playing/finished — 429/430) أو كانت مباراتها منتهية الصلاحية
--      أصلاً (433: تنظيف بعد الانتهاء الكسول). الدالة مساعدة داخلية
--      للسياسة فقط — العميل لا يستدعيها أبداً (ليست سطح RPC)؛ وهي
--      SECURITY DEFINER لأن تعبير السياسة وحده لا يرى صفوف matches
--      المحجوبة بسياسة SELECT الحية (نصّها مجهول — البند 434)،
--      والدالة تتجاوز RLS للقراءة فقط وتعيد boolean. قراءة فقط:
--      لا تكتب شيئاً، ولا تُمنح إلا للمصادَقين.
--   4) دالة الانتهاء الكسول للمباريات الحية (433 + N18):
--      expire_stale_live_matches() — SECURITY DEFINER، بلا وسائط،
--      تُنهي المباريات الحية المهجورة (random/friend، لاعبة، أقدم
--      من 30 دقيقة) إلى expired بلا فائز، وتغلق غرفها، وتعيد عددها.
--      لماذا دالة لا سياسة؟ سياسة UPDATE ضيقة على matches لا تكفي
--      وحدها: إن كانت سياسة SELECT الحية على matches مقصورة على
--      المشاركين (نصّها مجهول — البند 434) فالمسح العميل لا يرى
--      مباريات الغرباء أصلاً ليحدّثها، فتبقى playing إلى الأبد. والدالة
--      تحل N18 معها: العميل يتوقف عن تحديث مباريات غرباء مباشرةً،
--      والتنظيف يجري خادمياً بدالة ضيقة قابلة للتدقيق (حالة + نوع +
--      قِدَم فقط). أطول سباق حي ممكن (10 أسئلة × 30 ث) أقصر بكثير
--      من 30 دقيقة، فأي مباراة بهذا القِدَم مهجورة مؤكداً.
--
-- آمن لإعادة التشغيل: ADD COLUMN IF NOT EXISTS / CREATE OR REPLACE /
-- DROP IF EXISTS. لا يمسّ أي سياسة قديمة ولا أي صف بيانات.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.19،
-- وبعد ترحيلات الإصدارات السابقة إن لم تكن قد طُبِّقت بعد.

-- ============ 1) عمود المطالِب ============
alter table public.rooms add column if not exists claimed_by uuid;

-- ============ 2) محفّز تثبيت أعمدة المطالبة ============
create or replace function public.rooms_claim_pin_guard()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  -- التثبيت يخصّ انتقال المطالبة وحده: waiting -> playing.
  if old.status = 'waiting' and new.status = 'playing' then
    -- Q14: مطالبة بلا هوية مصادَقة تُرفض. (في Supabase الحقيقي
    -- للمصادَق uid دائماً؛ هذا حارس دفاعي يثبت أن المطالبة مربوطة
    -- بهوية، لا سلوكاً حياً متوقعاً.)
    if auth.uid() is null then
      raise exception 'rooms claim: auth.uid() is null';
    end if;
    -- Q18: غرفة waiting أقدم من 10 دقائق شبح (مضيفها ذهب) — لا
    -- تُطالَب على الخادم مهما اعتقد العميل. غرف async مستثناة:
    -- تحديات 48 ساعة بالتصميم، والمطالبة عليها (L1095) شرعية.
    if old.mode is distinct from 'async'
       and old.created_at < now() - interval '10 minutes' then
      raise exception 'rooms claim: stale room (older than 10 minutes)';
    end if;
    -- Q2a/Q2b/Q2d (+Q2c بالتبعية): بيان المطالبة يغيّر status
    -- وstarted_at وclaimed_by فقط. أي عمود آخر مختلف — host_id
    -- أو code أو mode أو question_count أو question_seconds أو
    -- match_seconds أو question_lang أو max_players أو created_at
    -- أو finished_at أو daily_challenge_date — يرفض البيان كله.
    -- RLS لا ترى القديم والجديد معاً؛ المحفّز يراهما.
    if new.host_id is distinct from old.host_id
       or new.code is distinct from old.code
       or new.mode is distinct from old.mode
       or new.question_count is distinct from old.question_count
       or new.question_seconds is distinct from old.question_seconds
       or new.match_seconds is distinct from old.match_seconds
       or new.question_lang is distinct from old.question_lang
       or new.max_players is distinct from old.max_players
       or new.created_at is distinct from old.created_at
       or new.finished_at is distinct from old.finished_at
       or new.daily_challenge_date is distinct from old.daily_challenge_date
    then
      raise exception 'rooms claim: only status, started_at and claimed_by may change on claim';
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists rooms_claim_pin_trigger on public.rooms;
create trigger rooms_claim_pin_trigger
  before update on public.rooms
  for each row execute function public.rooms_claim_pin_guard();

-- ============ 3) دالة مساعدة الإغلاق + سياسة الإغلاق ============
-- قراءة فقط (boolean): هل يجوز لهذا المستخدم إغلاق هذه الغرفة؟
-- SECURITY DEFINER لأن السياسة وحدها قد لا ترى صف matches (سياسة
-- SELECT الحية على matches مجهولة — البند 434)، والدالة تقرأ
-- matches متجاوزةً RLS. لا تكتب شيئاً أبداً.
create or replace function public.room_may_close(p_room_id uuid, p_uid uuid)
returns boolean
language sql
security definer
set search_path = public
stable
as $$
  select exists (
    select 1 from public.rooms r
    where r.id = p_room_id
      and r.status = 'playing'
      and (
        r.host_id = p_uid
        or r.claimed_by = p_uid
        or exists (
          select 1 from public.matches m
          where m.room_id = r.id
            and m.status in ('playing', 'finished')
            and (m.player1_id = p_uid or m.player2_id = p_uid)
        )
        or exists (
          select 1 from public.matches m
          where m.room_id = r.id
            and m.status = 'expired'
        )
      )
  );
$$;

-- الدالة لا تُستدعى إلا من داخل تعبير السياسة؛ ومع ذلك تحتاج
-- المصادَقون إذنَ تنفيذ ليعمل تقييم السياسة. القراءة وحدها بلا ضرر:
-- أقصى ما تكشفه أن غرفة ما قابلة للإغلاق (معلومة تافهة).
revoke execute on function public.room_may_close(uuid, uuid) from public;
grant execute on function public.room_may_close(uuid, uuid) to authenticated;

-- 429/430/431 (+ تنظيف 433): إغلاق playing -> finished لغير المضيف.
-- المضيف مغطى أصلاً بسياسة rooms_update_host؛ هذه للمشارك والمطالِب
-- ولغرفة مباراة منتهية الصلاحية. WITH CHECK يقصر الجديد على finished
-- وحدها — لا فتح لأي انتقال آخر.
drop policy if exists rooms_update_close on public.rooms;
create policy rooms_update_close on public.rooms
  for update to authenticated
  using (status = 'playing' and public.room_may_close(id, auth.uid()))
  with check (status = 'finished');

-- ============ 4) دالة الانتهاء الكسول للمباريات الحية (433 + N18) ============
-- تنظيف خادمي ضيق: لا وسائط، لا فائز، حد 20 مباراة في الاستدعاء.
create or replace function public.expire_stale_live_matches()
returns integer
language plpgsql
security definer
set search_path = public
as $$
declare
  v_count integer := 0;
  v_room_ids uuid[];
begin
  with expired as (
    update public.matches m
       set status = 'expired', winner_id = null
     where m.id in (
       select id from public.matches
       where status = 'playing'
         and match_type in ('random', 'friend')
         and created_at < now() - interval '30 minutes'
       order by created_at asc
       limit 20
     )
     returning m.id, m.room_id
  )
  select count(*), array_agg(room_id) into v_count, v_room_ids from expired;
  -- أغلق غرف المباريات المنتهية (كانت تبقى playing شبحاً) — الغرف
  -- اللاعبة فقط؛ لا تُمسّ غرفة منتهية أصلاً.
  if v_room_ids is not null then
    update public.rooms r
       set status = 'finished', finished_at = now()
     where r.id = any (v_room_ids)
       and r.status = 'playing';
  end if;
  return coalesce(v_count, 0);
end;
$$;

revoke execute on function public.expire_stale_live_matches() from public;
grant execute on function public.expire_stale_live_matches() to authenticated;

-- ================= نهاية الترحيل =================
