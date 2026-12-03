-- migration-v1515-async-bump.sql
-- سباق المعلومات v1.5.15 — البند 214: عدّاد الجولات المرسلة يُزاد
-- ذرياً عبر دالة RPC بدل قراءة-ثم-كتابة.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.15،
-- وبعد ترحيلات الإصدارات السابقة إن لم تكن قد طُبِّقت بعد.
-- آمن لإعادة التشغيل: CREATE OR REPLACE + REVOKE/GRANT. لا يمسّ أي
-- سياسة أو دالة أو عمود خارج ما هو مذكور أدناه، ولا يغيّر أي صف بيانات
-- موجود.
--
-- الثغرة: sbSubmitAsyncResult (app.js) كان يقرأ current_question_index
-- ثم يكتب min(2, value + 1) في تحديث منفصل — فإرسالان متزامنان يقرآن 0
-- ويكتبان 1، فيبقى العدّاد 1 رغم لعب الطرفين. (الضرر الحالي صفر: كل
-- استخدامات العدّاد عتبات >= 1 فقط — N4 في sbExpireStaleAsyncMatches
-- وhostPlayed — والحسم نفسه لا يستخدم العدّاد إطلاقاً. هذا تحصين لا
-- إصلاح عطل حي: أي كود قادم يفحص `=== 2` كان سينكسر بصمت.)
--
-- التصميم: دالة SECURITY DEFINER واحدة تنفّذ جملة UPDATE واحدة —
-- SET عمود النقاط + current_question_index = LEAST(2, ... + 1).
--   * حارس العضوية: (player1_id = auth.uid() OR player2_id = auth.uid()).
--   * اشتراط صف results خاص بالمستدعي: الدالة تتجاوز RLS، فبدون هذا
--     الشرط يستطيع أي لاعب تضخيم العدّاد بمفرده. الشرط يجعل RPC غير
--     قابلة للاستخدام إلا بعد إدخال ناجح (والإدخال محكوم أصلاً بسياسة
--     المهلة والحالة).
--   * سقف 2: العدّاد لا يتجاوز عدد اللاعبَين.
--   * الحالة playing: لا زيادة بعد الحسم/الانتهاء.
--   * لا زيادة ذرية من العميل عبر PostgREST — لا `.increment()` في
--     supabase-js لتحديث — فأي «إصلاح» عميل بلا RPC هو إعادة ترتيب
--     للسباق نفسه.
--   * الفشل الآمن: العميل يستدعي RPC best-effort كما كان التحديثان
--     (فشلها لا يُفشل الإرسال نفسه لأن صف results هو الحقيقة).
-- اختبار القبول: إرسالان متزامنان (جلستان) → العدّاد 2 (يُنفَّذ حياً
-- بعد التطبيق — انظر confirm-v1515-rpc.sql).

-- ============ دالة الزيادة الذرية ============
create or replace function public.bump_async_submitted(p_match_id uuid, p_score_col text, p_score int)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if p_score_col not in ('player1_score', 'player2_score') then
    raise exception 'bump_async_submitted: bad score column';
  end if;
  if p_score_col = 'player1_score' then
    update public.matches
       set player1_score = p_score,
           current_question_index = least(2, coalesce(current_question_index, 0) + 1)
     where id = p_match_id
       and (player1_id = auth.uid() or player2_id = auth.uid())
       and status = 'playing'
       and exists (select 1 from public.results where match_id = p_match_id and player_id = auth.uid());
  else
    update public.matches
       set player2_score = p_score,
           current_question_index = least(2, coalesce(current_question_index, 0) + 1)
     where id = p_match_id
       and (player1_id = auth.uid() or player2_id = auth.uid())
       and status = 'playing'
       and exists (select 1 from public.results where match_id = p_match_id and player_id = auth.uid());
  end if;
end;
$$;

-- الدالة للمصادَقين فقط — لا استدعاء مجهول (anon).
revoke execute on function public.bump_async_submitted(uuid, text, int) from public;
grant execute on function public.bump_async_submitted(uuid, text, int) to authenticated;

-- ================= نهاية الترحيل =================
