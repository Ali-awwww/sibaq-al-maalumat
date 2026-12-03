-- migration-v1518-async-duration-guard.sql
-- سباق المعلومات v1.5.18 — البند N4 (مراجع الفريق): حارس مدة النتائج
-- يقصّ ثواني الغرفة على القائمة المسموحة [10، 15، 20، 30] كما في
-- roomRaceSettings في العميل.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.18،
-- وبعد ترحيلات الإصدارات السابقة إن لم تكن قد طُبِّقت بعد.
-- آمن لإعادة التشغيل: CREATE OR REPLACE / DROP TRIGGER IF EXISTS.
-- لا يمسّ أي سياسة أو دالة أو عمود خارج ما هو مذكور أدناه، ولا يغيّر أي
-- صف بيانات موجود.
--
-- لماذا القصّ؟ غرفة مزوَّرة بإدخال مباشر تحمل question_seconds خارج
-- القائمة (مثلاً 5) كانت تجعل السقف أضيق مما يستخدمه العميل (15 ث)،
-- فيُرفض إرسال شرعي. الغرف المنشأة عبر العميل تحمل دائماً قيمة من
-- القائمة، فالقصّ لا يغيّر أي سلوك شرعي — والقيمة الخارجة عن القائمة
-- تُعامل كالافتراضي 15 ث.
--
-- القاعدة كما في v1.5.17: عند إدخال صف results جديد، إن كان له
-- duration_seconds، فيجب أن يكون <= question_count * question_seconds
-- من غرفة المباراة (بعد القصّ). مدة سالبة مرفوضة. صف بلا غرفة أو بلا
-- مدة (NULL) يُسمَح به.

-- ============ حارس مدة النتائج (إعادة تعريف مع القصّ) ============
create or replace function public.async_result_duration_guard()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  v_room_id uuid;
  v_count int;
  v_seconds int;
  v_cap numeric;
begin
  if new.duration_seconds is null then
    return new;
  end if;
  if new.duration_seconds < 0 then
    raise exception 'result duration: duration_seconds must not be negative';
  end if;
  select room_id into v_room_id from public.matches where id = new.match_id;
  if v_room_id is null then
    return new;
  end if;
  select coalesce(question_count, 10), coalesce(question_seconds, 15)
    into v_count, v_seconds
    from public.rooms where id = v_room_id;
  if not found then
    return new;
  end if;
  -- N4 (v1.5.18): clamp the room's seconds to the client-allowed list
  -- [10, 15, 20, 30] — a room forged by direct insert with seconds=5
  -- used to make the cap tighter than the client timer, rejecting
  -- legitimate submissions. Anything off-list behaves as the 15s default.
  if v_seconds not in (10, 15, 20, 30) then
    v_seconds := 15;
  end if;
  v_cap := v_count * v_seconds;
  if new.duration_seconds > v_cap then
    raise exception 'result duration: duration_seconds (%) exceeds the race cap (% from % questions at % seconds each)', new.duration_seconds, v_cap, v_count, v_seconds;
  end if;
  return new;
end;
$$;

drop trigger if exists async_result_duration_guard_trigger on public.results;
create trigger async_result_duration_guard_trigger
  before insert on public.results
  for each row execute function public.async_result_duration_guard();

-- ================= نهاية الترحيل =================
