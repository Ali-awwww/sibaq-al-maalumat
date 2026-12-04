-- migration-v1519-room-create-throttle-message.sql
-- سباق المعلومات v1.5.19 — البند F2 (مراجع مستقل) / M3 (QA):
-- رسالة خنق إنشاء الغرف بلا عدّ تنازلي.
--
-- المشكلة: حارس v1.5.17 كان يرفع
--   'room create: one room per creator every 2 minutes (host_id=%)'
-- بلا عدد الثواني المتبقية — ففرع room create: في friendlyDbError
-- (app.js) كان يعيد نصاً ثابتاً «بعد دقيقتين» رغم وجود
-- roomCreateThrottleMessage بعدّاد ثوانٍ حقيقي. والعدّاد المحلي
-- (localStorage) لا يكفي وحده: الخادم يرفض أيضاً حين يكون سجل
-- الإنشاء من جهاز آخر أو بعد مسح التخزين، فيكون العدّاد المحلي 0.
--
-- الإصلاح: الحارس نفسه يحسب الثواني المتبقية من آخر غرفة للمنشئ
-- ويضمّنها في الرسالة:
--   'room create: ... (host_id=%, retry_after_seconds=87)'
-- والعميل (friendlyDbError) يقرأ retry_after_seconds أولاً، ثم العدّاد
-- المحلي، ثم النص الثابت. صيغة الرسالة السابقة محفوظة حرفياً في
-- بدايتها (room create: ... host_id=...) فلا ينكسر أي فحص يطابقها.
--
-- آمن لإعادة التشغيل: CREATE OR REPLACE / DROP TRIGGER IF EXISTS —
-- نفس نمط ترحيل v1.5.17، ولا يمسّ أي سياسة أو جدول أو صف بيانات.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.19.

-- ============ حارس حد إنشاء الغرف (مع عدد الثواني) ============
create or replace function public.room_create_throttle_guard()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  v_last timestamptz;
  v_remaining int;
begin
  -- غرف التحدي اليومي الوهمية ليست إنشاء لاعب — تُستثنى دائماً.
  if new.mode = 'daily' then
    return new;
  end if;
  if new.host_id is not null then
    select max(created_at) into v_last from public.rooms
    where host_id = new.host_id
      and mode is distinct from 'daily'
      and created_at > now() - interval '2 minutes';
    if v_last is not null then
      -- الثواني المتبقية حتى انقضاء الدقيقتين (1 على الأقل — الغرفة
      -- داخل النافذة حتماً هنا، فالباقي موجب).
      v_remaining := greatest(1, 120 - floor(extract(epoch from (now() - v_last)))::int);
      raise exception 'room create: one room per creator every 2 minutes (host_id=%, retry_after_seconds=%)', new.host_id, v_remaining;
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists room_create_throttle_trigger on public.rooms;
create trigger room_create_throttle_trigger
  before insert on public.rooms
  for each row execute function public.room_create_throttle_guard();

-- ================= نهاية الترحيل =================
