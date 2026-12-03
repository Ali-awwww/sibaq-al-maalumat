-- migration-v1518-async-elo.sql
-- سباق المعلومات v1.5.18 — البند N9 (مراجع الفريق): دالة apply_match_elo
-- تطالب بصف الحراسة فقط بعد التحقق من وجود صف profiles واحد على الأقل.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.18،
-- وبعد ترحيلات الإصدارات السابقة إن لم تكن قد طُبِّقت بعد.
-- آمن لإعادة التشغيل: CREATE OR REPLACE فقط — لا يمسّ أي سياسة أو
-- جدول أو عمود، ولا يغيّر أي صف بيانات موجود، ولا يمسّ صفوف
-- elo_applied المطالب بها أصلاً.
--
-- لماذا؟ إن كان كلا اللاعبين بلا صف profiles، كانت الدالة تطالب بصف
-- الحراسة وتعيد true رغم عدم تحريك أي تصنيف — فلا إعادة محاولة بعد
-- إنشاء الصفين لاحقاً. الآن ترجع false بلا مطالبة، فيستطيع العميل
-- إعادة الاستدعاء بعد إنشاء الصفين. باقي المنطق كما في v1.5.17 تماماً:
-- حارس العضوية أولاً، ثم صف الحراسة مرة-واحدة، ثم K=32، والتعادل 0.5.

-- ============ دالة تطبيق Elo (إعادة تعريف مع فحص وجود الصف) ============
create or replace function public.apply_match_elo(p_match_id uuid, p_winner_id uuid)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v_p1 uuid;
  v_p2 uuid;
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
  select player1_id, player2_id into v_p1, v_p2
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
  s1 := case when p_winner_id is null then 0.5 when p_winner_id = v_p1 then 1 else 0 end;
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
