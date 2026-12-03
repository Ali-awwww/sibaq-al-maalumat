-- migration-v1516-claim-guard-question-ids.sql
-- سباق المعلومات v1.5.16 — N4 من مراجعة v1.5.15 المستقلة (§5):
-- قائمة حراسة حارس المطالبة تفتقد question_ids.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.16،
-- وبعد ترحيلات الإصدارات السابقة إن لم تكن قد طُبِّقت بعد.
-- آمن لإعادة التشغيل: CREATE OR REPLACE / DROP TRIGGER IF EXISTS.
-- لا يمسّ أي سياسة أو دالة أو عمود خارج ما هو مذكور أدناه، ولا يغيّر أي
-- صف بيانات موجود.
--
-- الثغرة: العمود question_ids أُضيف في v1.5.15
-- (migration-v1515-async-question-ids.sql) فصار جدول matches 17 عموداً،
-- لكن قائمة حراسة async_join_claim_guard() ما زالت تحرس 15 عموداً فقط
-- (كل الأعمدة إلا player2_id — عمود المطالبة نفسه — من أصل 16). مطالبة
-- مُصطنعة بالمقعد الفارغ كانت تستطيع تمرير question_ids معها دون اعتراض
-- فتغيّر أسئلة المباراة التي تعرضها شاشة المقارنة، بينما ادعاء الحارس
-- «المطالبة تغيّر player2_id وحده» صار غير صحيح.
--
-- الإصلاح: سطر واحد في القائمة — `or new.question_ids is distinct
-- from old.question_ids` — فصارت القائمة 16 عموداً محروساً من أصل 17.
-- كل سطر آخر في الدالة مطابق حرفياً لنسخة v1.5.15
-- (migration-v1515-async-claim-expiry.sql، بما فيها فحص المهلة QA-2).
-- لماذا هو آمن للانضمام الشرعي؟ الكتابة best-effort لـ question_ids في
-- العميل (app.js، sbCreateAsyncMatch) تتم بعد الإدخال مباشرة وplayer2_id
-- ما زال NULL ولا يتغير فيها، فشرط المطالبة لا ينطبق عليها أصلاً؛
-- والانضمام الشرعي يكتب player2_id وحده فلا يعترضه المحفّز.
--
-- بعد تطبيق الترحيل أعد تشغيل confirm-v1513.sql كاملاً — فحوص الحارس
-- فيه يجب أن تبقى خضراء — ثم شغّل
-- confirm-v1516-claim-guard-question-ids.sql (الفحص السلوكي السلبي
-- فيه يعمل على جدول مؤقت، بلا أي مساس بصفوف حقيقية).

-- ============ حارس المطالبة — نفس الدالة من v1.5.15 + question_ids ============
-- يُعاد إصدار الدالة كاملة (CREATE OR REPLACE) لأن PostgreSQL لا يدعم
-- تعديل جسم دالة جزئياً؛ كل سطر آخر مطابق لحرف v1.5.15 ما عدا السطر
-- الموسوم «v1.5.16 (N4)» أدناه.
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
    -- v1.5.15 (QA-2): لا مطالبة بمقعد مباراة منتهية الصلاحية — `<=`
    -- ليتطابق مع سياسة إدخال results (`m.expires_at > now()`).
    if old.expires_at is not null and old.expires_at <= now() then
      raise exception 'async join: cannot claim the seat of an expired match';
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
      -- v1.5.16 (N4): question_ids عمود 17 (من v1.5.15) — مطالبة تمرّره
      -- معها كانت تعبر دون اعتراض؛ الآن محروس كسائر الأعمدة.
      or new.question_ids is distinct from old.question_ids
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

-- ================= نهاية الترحيل =================
