-- migration-v1517-async-elo.sql
-- سباق المعلومات v1.5.17 — البند 242: تصنيف Elo لكل لاعب —
-- يبدأ من 1200 ويتحرك بعد كل مباراة (K=32)، ويظهر في الملف ولوحة
-- المتصدرين.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.17،
-- وبعد ترحيلات الإصدارات السابقة إن لم تكن قد طُبِّقت بعد.
-- آمن لإعادة التشغيل: ADD COLUMN IF NOT EXISTS / CREATE TABLE IF NOT
-- EXISTS / CREATE OR REPLACE. لا يمسّ أي سياسة أو دالة أو عمود خارج ما
-- هو مذكور أدناه، ولا يغيّر أي صف بيانات موجود (التصنيفات الحالية
-- كلها تبدأ من 1200 الافتراضي).
--
-- التصميم:
-- - عمود profiles.rating (عدد صحيح، افتراضي 1200). العميل لا يكتب
--   rating مباشرة أبداً — الكتابة الوحيدة عبر دالة RPC أدناه.
-- - جدول elo_applied (match_id مفتاح أساسي): صف واحد لكل مباراة طُبِّق
--   عليها Elo — هو ضمان «مرة واحدة لكل مباراة». RLS مفعّلة بلا أي
--   سياسة: لا أحد يقرأ الجدول أو يكتب فيه عبر PostgREST؛ الدالة
--   SECURITY DEFINER وحدها تلمسه.
-- - دالة apply_match_elo(p_match_id, p_winner_id) SECURITY DEFINER:
--   حارس العضوية أولاً: المستدعي يجب أن يكون أحد طرفي المباراة،
--   وإلا رجع false دون مطالبة بصف الحراسة — فلا يستطيع غريب تسميم
--   صف الحراسة بفائز مزوّر قبل استدعاء اللاعب الشرعي عند النهاية.
--   ثم تطالب بصف الحراسة (ON CONFLICT DO NOTHING) — الاستدعاء
--   الثاني للمباراة نفسها يرجع false دون تغيير أي تصنيف، فيستطيع
--   العميل استدعاءها best-effort من أي جهاز دون خطر التطبيق المزدوج.
--   التعادل p_winner_id = NULL يعطي 0.5 لكل طرف. فائز ليس أحد طرفي
--   المباراة يرفع استثناءً. لاعب بلا صف profiles يُتخطى ولا يُنشأ له
--   صف (اتفاق v1513 نفسه: «بلا صف profiles لا عدّ ولا إنشاء»)،
--   ويُحسب توقّعه كـ 1200 للطرف الآخر.
-- - الصيغة: E = 1 / (1 + 10^((R_opp - R_me)/400))،‏
--   R' = round(R + 32 * (S - E))،‏ S = 1 للفائز و0 للخاسر و0.5 للتعادل.
-- - الدالة للمصادَقين فقط: REVOKE صريح من public ومن anon، و
--   GRANT للمصادَقين (authenticated).
--
-- ملاحظة للأب: لوحة المتصدرين تقرأ عرض `leaderboard` — إن لم يحمل
-- العرض عمود rating فلن يظهر Elo فيه رغم وجوده في profiles؛ تحقق
-- من تعريف العرض الحي قبل النشر (انظر BUILD-1.5.17.md).

-- ============ عمود التصنيف ============
alter table public.profiles
  add column if not exists rating integer not null default 1200;

-- ============ جدول ضمان مرة-واحدة ============
create table if not exists public.elo_applied (
  match_id uuid primary key,
  applied_at timestamptz not null default now()
);
alter table public.elo_applied enable row level security;
-- لا سياسات عمداً: الدالة SECURITY DEFINER وحدها تلمس الجدول.

-- ============ دالة تطبيق Elo ============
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
