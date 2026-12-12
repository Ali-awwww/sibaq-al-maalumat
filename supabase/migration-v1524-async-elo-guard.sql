-- migration-v1524-async-elo-guard.sql
-- سباق المعلومات — بلاغ كونان المراجع (2026-12-12): دالة apply_match_elo
-- كانت تثق بـp_winner_id القادم من المستدعي، ولا تفحص status المباراة
-- ولا winner_id المسجل ولا النقاط؛ حارس العضوية يكتفي بأن المستدعي أحد
-- اللاعبين. فيستطيع لاعب استدعاءها فور اكتمال الطرفين معلناً نفسه
-- فائزاً فيكسب Elo، وصف الحراسة elo_applied يمنع التطبيق الشرعي لاحقاً.
--
-- الإصلاح: لا Elo إلا لمباراة محسومة فعلاً في قاعدة البيانات:
--   - status = 'finished' وp_winner_id يطابق matches.winner_id
--     (NULL = تعادل حقيقي مسجل)، أو
--   - status = 'expired' بفائز مسجل غير فارغ يطابق p_winner_id
--     (فوز بالانسحاب — العميل الشرعي يستدعي Elo بعده، فاشتراط
--     'finished' وحده كان سيكسر Elo الانسحاب).
-- مباراة 'expired' بلا فائز (لم يلعب أحد / مجموعة) لا Elo لها أبداً،
-- فلا يستطيع أحد ادعاء تعادل عليها. الفحص قبل فحص profiles وقبل
-- مطالبة صف الحراسة، فالاستدعاء غير الشرعي يرجع false بلا أي أثر ولا
-- يسمّم elo_applied. والنتيجة تُحسب من winner_id المسجل لا من
-- p_winner_id (متطابقان بعد الفحص — دفاع مزدوج).
--
-- توافق العميل الشرعي (متحقق منه في الكود قبل كتابة هذا الملف):
-- الويب (app.js) وأندرويد (OnlineRepository) يكتبان status/winner_id
-- أولاً ثم يستدعيان Elo، وقوائم إعادة المحاولة تحمل مباريات محسومة
-- أصلاً — فيمكن تطبيق هذا الترحيل في أي وقت دون انتظار إصدار عميل.
-- باقي المنطق كما في v1.5.18 تماماً: حارس العضوية، فحص وجود صف
-- profiles قبل صف الحراسة، صف الحراسة مرة-واحدة، K=32، التعادل 0.5.
--
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor).
-- آمن لإعادة التشغيل: CREATE OR REPLACE فقط — لا يمسّ أي سياسة أو
-- جدول أو عمود، ولا يغيّر أي صف بيانات موجود، ولا يمسّ صفوف
-- elo_applied المطالب بها أصلاً.
--
-- ملاحظة متبقية (خارج نطاق هذا الملف): status/winner_id نفسيهما
-- يكتبهما العميل عبر سياسة تحديث matches، فمن يزوّر عميلاً يستطيع
-- كتابة حسم كاذب ثم استدعاء Elo — لكن ذلك يترك أثراً ظاهراً في صف
-- المباراة ويمنع الحسم الشرعي، بخلاف الثغرة الحالية الصامتة تماماً.
-- إغلاقه الكامل يحتاج حسماً خادمياً (اشتقاق الفائز من results داخل
-- الدالة) وهو تغيير أكبر يُدرس وحده.

-- ============ دالة تطبيق Elo (إعادة تعريف مع حارس الحسم) ============
create or replace function public.apply_match_elo(p_match_id uuid, p_winner_id uuid)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v_p1 uuid;
  v_p2 uuid;
  v_status text;
  v_winner uuid;
  r1 int;
  r2 int;
  rr1 numeric;
  rr2 numeric;
  e1 numeric;
  e2 numeric;
  s1 numeric;
  s2 numeric;
  v_any_profile boolean;
begin
  if p_match_id is null then
    return false;
  end if;
  select player1_id, player2_id, status, winner_id
    into v_p1, v_p2, v_status, v_winner
    from public.matches where id = p_match_id;
  if not found or v_p1 is null or v_p2 is null then
    -- لا زوج لاعبين (مباراة بلا خصم بعد) — لا صف حراسة، ولا إعادة
    -- محاولة لازمة: المباراة بلا خصم لا تصنيف لها.
    return false;
  end if;
  if p_winner_id is not null and p_winner_id <> v_p1 and p_winner_id <> v_p2 then
    raise exception 'apply_match_elo: winner is not a player of this match';
  end if;
  -- حارس العضوية — قبل مطالبة صف الحراسة، فلا يستطيع غريب تسميمه.
  -- (بلا سياق مصادقة يكون auth.uid() ‏NULL‏ فيرجع false دون أي أثر.)
  if auth.uid() is distinct from v_p1 and auth.uid() is distinct from v_p2 then
    return false;
  end if;
  -- حارس الحسم (بلاغ كونان 2026-12-12): لا Elo لمباراة غير محسومة
  -- في قاعدة البيانات، ولا لفائز لا يطابق المسجل. 'finished' تقبل
  -- التعادل المسجل (winner_id فارغ)؛ 'expired' لا تقبل إلا فائز
  -- انسحاب مسجلاً. يرجع false بلا مطالبة بصف الحراسة، فلا يمنع
  -- التطبيق الشرعي بعد الحسم الحقيقي.
  if not (
    (v_status = 'finished' and p_winner_id is not distinct from v_winner)
    or (v_status = 'expired' and v_winner is not null
        and p_winner_id is not distinct from v_winner)
  ) then
    return false;
  end if;
  -- N9 (v1.5.18): claim the guard row only after verifying at least
  -- one profiles row exists — with neither player profiled, the old
  -- code claimed the row and returned true while moving no rating,
  -- so no retry was possible after the profiles were created.
  select exists(select 1 from public.profiles where id = v_p1 or id = v_p2) into v_any_profile;
  if not v_any_profile then
    return false;
  end if;
  -- مرة واحدة لكل مباراة: صف الحراسة هو الضمان.
  insert into public.elo_applied (match_id) values (p_match_id)
    on conflict (match_id) do nothing;
  if not found then
    return false;
  end if;
  -- تصنيف كل لاعب (NULL = بلا صف profiles — يُتخطى لاحقاً).
  select rating into r1 from public.profiles where id = v_p1;
  if not found then r1 := null; end if;
  select rating into r2 from public.profiles where id = v_p2;
  if not found then r2 := null; end if;
  -- لاعب بلا صف يُعامل كـ 1200 في توقّع خصمه.
  rr1 := coalesce(r1, 1200);
  rr2 := coalesce(r2, 1200);
  -- النتيجة من الفائز المسجل في المباراة، لا من وسيط المستدعي.
  s1 := case when v_winner is null then 0.5 when v_winner = v_p1 then 1 else 0 end;
  s2 := 1 - s1;
  e1 := 1.0 / (1.0 + power(10.0, (rr2 - rr1) / 400.0));
  e2 := 1.0 - e1;
  if r1 is not null then
    update public.profiles
       set rating = round(rr1 + 32 * (s1 - e1))::integer
     where id = v_p1;
  end if;
  if r2 is not null then
    update public.profiles
       set rating = round(rr2 + 32 * (s2 - e2))::integer
     where id = v_p2;
  end if;
  return true;
end;
$$;

-- الدالة للمصادَقين فقط — لا استدعاء مجهول (anon).
revoke execute on function public.apply_match_elo(uuid, uuid) from public;
revoke execute on function public.apply_match_elo(uuid, uuid) from anon;
grant execute on function public.apply_match_elo(uuid, uuid) to authenticated;

-- ================= نهاية الترحيل =================
