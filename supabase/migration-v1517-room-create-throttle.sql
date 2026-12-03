-- migration-v1517-room-create-throttle.sql
-- سباق المعلومات v1.5.17 — البند 246 (أمر علي): حد إنشاء الغرف —
-- غرفة واحدة كل دقيقتين لكل منشئ.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.17،
-- وبعد ترحيلات الإصدارات السابقة إن لم تكن قد طُبِّقت بعد.
-- آمن لإعادة التشغيل: CREATE OR REPLACE / DROP TRIGGER IF EXISTS.
-- لا يمسّ أي سياسة أو دالة أو عمود خارج ما هو مذكور أدناه، ولا يغيّر أي
-- صف بيانات موجود.
--
-- التصميم: حارس BEFORE INSERT على rooms (SECURITY DEFINER ليرى صفوف
-- المنشئ الأخيرة مهما كانت سياسات RLS على القراءة). يرفض إدخال غرفة
-- جديدة إن كان المنشئ نفسه قد أنشأ غرفة (بأي وضع عدا 'daily') خلال
-- الدقيقتين السابقتين. الرسالة الودودة والعد التنازلي في العميل
-- (app.js: roomCreateThrottleMessage)؛ الخادم هو الضمان الخلفي ضد
-- عميل مزوّر يتخطى خنق localStorage.
--
-- استثناء واحد: غرف التحدي اليومي الوهمية (mode='daily') التي يُدخلها
-- recordDailyChallengeOnline عند تسجيل نتيجة التحدي — ليست غرفاً
-- أنشأها اللاعب، فلا تُخنَق ولا تُحتسَب ضمن الحد. (العميل أيضاً لا
-- يسجّل وقت إنشاء عند تلك الغرف.)
--
-- حد معروف: إدخالان متزامنان من جلستين مختلفتين في اللحظة نفسها قد
-- يعبران معاً — كل معاملة لا ترى صف المعاملة الأخرى غير المُلتزَمة
-- بعد (READ COMMITTED). هذا حدّ قياسي لأي حارس محفّز، ومقبول لخنق
-- تجربة استخدام بمهلة دقيقتين (لا لضمان مالي)؛ الخنق العميل يغطي
-- الحالة العادية أصلاً.

-- ============ حارس حد إنشاء الغرف ============
create or replace function public.room_create_throttle_guard()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  -- غرف التحدي اليومي الوهمية ليست إنشاء لاعب — تُستثنى دائماً.
  if new.mode = 'daily' then
    return new;
  end if;
  if new.host_id is not null and exists (
    select 1 from public.rooms
    where host_id = new.host_id
      and mode is distinct from 'daily'
      and created_at > now() - interval '2 minutes'
  ) then
    raise exception 'room create: one room per creator every 2 minutes (host_id=%)', new.host_id;
  end if;
  return new;
end;
$$;

drop trigger if exists room_create_throttle_trigger on public.rooms;
create trigger room_create_throttle_trigger
  before insert on public.rooms
  for each row execute function public.room_create_throttle_guard();

-- ================= نهاية الترحيل =================
