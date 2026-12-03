-- migration-v1517-async-duration-guard.sql
-- سباق المعلومات v1.5.17 — البند 235: حارس مدة النتائج على الخادم —
-- التعادل يُحسم بأزمنة موثوقة، والعميل المزوّر لا يستطيع تمرير مدة
-- أصغر من الحقيقة.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.17،
-- وبعد ترحيلات الإصدارات السابقة إن لم تكن قد طُبِّقت بعد.
-- آمن لإعادة التشغيل: CREATE OR REPLACE / DROP TRIGGER IF EXISTS.
-- لا يمسّ أي سياسة أو دالة أو عمود خارج ما هو مذكور أدناه، ولا يغيّر أي
-- صف بيانات موجود.
--
-- القاعدة: عند إدخال صف results جديد، إن كان له duration_seconds،
-- فيجب أن يكون <= question_count * question_seconds من غرفة المباراة
-- (نفس السقف الذي يقصّ به العميل كل سؤال عند question_seconds قبل
-- الجمع — app.js: sbSubmitAsyncResult). مدة سالبة مرفوضة أيضاً
-- (مدة سالبة تفوز بكل تعادل بنفس منطق التزوير).
--
-- لماذا هذا السقف آمن للعملاء الشرعيين؟
-- - المباريات غير المتزامنة: الغرفة تحمل إعدادات المضيف نفسها التي
--   يستخدمها العميل للقصّ، فالمدة الشرعية لا تتجاوز السقف أبداً.
-- - المباريات الحية: الغرفة تحمل إعدادات السباق نفسها (أو الافتراضي
--   10 أسئلة × 15 ثانية)، والمدة الحية مجموع أزمنة أسئلة مقصوصة
--   بساعة السباق نفسها.
-- - التحدي اليومي: غرفته الوهمية تحمل الافتراضي (10 × 15 = 150 ث)،
--   والتحدي 5 أسئلة × 15 ث كحد أقصى = 75 ث، أي دون السقف بهامش.
-- - صف بلا غرفة (room_id فارغ أو الغرفة محذوفة) يُسمَح به — الحارس
--   لا يعاقب صفاً لا يستطيع التحقق من سقفه.
-- - duration_seconds فارغ (NULL) يُسمَح به — عملاء قديمة قد لا ترسله.
--
-- ملاحظة: الحارس يفحص duration_seconds فقط، لا الأزمنة المفردة داخل
-- عمود answers (jsonb) — قصّ الأزمنة المفردة مسؤولية العميل، و
-- duration_seconds هو ما يستخدمه الحسم (asyncDecideWinner).

-- ============ حارس مدة النتائج ============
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
