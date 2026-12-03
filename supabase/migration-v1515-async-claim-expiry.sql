-- migration-v1515-async-claim-expiry.sql
-- سباق المعلومات v1.5.15 — ملاحظة QA رقم 2: محفّز المطالبة بالانضمام
-- يفرض المهلة بنفسه.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.15،
-- وبعد ترحيلات الإصدارات السابقة إن لم تكن قد طُبِّقت بعد.
-- آمن لإعادة التشغيل: CREATE OR REPLACE / DROP TRIGGER IF EXISTS.
-- لا يمسّ أي سياسة أو دالة أو عمود خارج ما هو مذكور أدناه، ولا يغيّر أي
-- صف بيانات موجود.
--
-- الثغرة: async_join_claim_guard() (من migration-v1513-async-hardening.sql)
-- كان يفحص حالة المباراة فقط (`old.status is distinct from 'playing'`)
-- والتعليق فوقه («لا مطالبة بمقعد مباراة منتهية أو منتهية الصلاحية»)
-- كان يبالغ: النصف الثاني — المهلة — غير مطبّق. مطالبة يدوية على مباراة
-- منتهية المهلة لكن `playing` كانت تنجح (QA-1.5.14 §(b)). الاحتواء كان
-- طبقات فوقية فقط: عميل v1.5.14 يرفض الانضمام المنتهي، والفرض بتكاسل
-- ينهي المباراة، وسياسة إدخال results ترفض الإرسال بعد المهلة — فالمقعد
-- كان يُحتل على مباراة ميتة لكن لا يمكن لعبها. الثغرة المتبقية: حالة
-- سباق — انضمام يُقبل على مباراة تنتهي مهلتها بين فحص العميل وكتابة
-- الصف — وحالة عميل قديم/طلب مُصطنع يتجاوز العميل أصلاً.
--
-- الإصلاح: داخل فرع المطالبة، بعد فحص `status` مباشرة، يُرفض أي
-- `old.expires_at <= now()`.
-- لماذا `<=` لا `<`؟ ليتطابق مع سياسة الإدخال (`m.expires_at > now()` —
-- ترفض عند المساواة تماماً، migration-v1514-async-deadline.sql:32).
-- اتجاه واحد صارم في كل طبقات قاعدة البيانات.
-- لماذا هو آمن للانضمام الشرعي؟ الانضمام الشرعي يكون على مباراة
-- `playing` ومهلتها بعد 48 ساعة من الإنشاء (app.js:774 و:780:
-- `expires_at` من `room.created_at` على الخادم +
-- `ASYNC_MATCH_EXPIRY_MS`). الفحص لا يُطلق إلا بعد انقضاء المهلة، وساعة
-- الخادم واحدة في الطرفين (`now()` و`created_at` من الخادم نفسه — لا
-- انحراف ساعة). الصفوف القديمة المنتهية ولم تُسوَّ بعد: انضمامها ليس
-- شرعياً أصلاً (سياسة الإدخال ترفض إرسال صاحبها لاحقاً)، فرفض المطالبة
-- هو الفشل الصحيح مبكراً بدل نجاح كاذب ثم فشل عند الإرسال.
--
-- بعد تطبيق الترحيل أعد تشغيل confirm-v1513.sql — فحص الحارس فيه يجب
-- أن يبقى أخضر (الحارس ما زال يمنع التغييرات نفسها). ولا تغيير في العميل
-- مطلوب.

-- ============ حارس المطالبة — نفس الدالة من v1.5.13 + فحص المهلة ============
-- يُعاد إصدار الدالة كاملة (CREATE OR REPLACE) لأن PostgreSQL لا يدعم
-- تعديل جسم دالة جزئياً؛ كل سطر آخر مطابق لحرف v1.5.13 ما عدا الكتلة
-- الموسومة «v1.5.15 (QA-2)» أدناه.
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
