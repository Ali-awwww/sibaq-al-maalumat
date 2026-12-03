-- migration-v1515-async-cancel.sql
-- سباق المعلومات v1.5.15 — البند 211: إلغاء التحدي بعلَم `cancelled`.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.15،
-- وبعد ترحيلات الإصدارات السابقة إن لم تكن قد طُبِّقت بعد.
-- آمن لإعادة التشغيل: لا DDL يُغيّر المخطط إطلاقاً — هذا الملف توثيق
-- + حارس دفاعي فقط. لا يمسّ أي سياسة أو دالة أو عمود أو صف.
--
-- القيمة الجديدة `cancelled` على عمود matches.status (نص حر — لا يوجد
-- قيد CHECK على status في أي ترحيل بالمستودع):
--   * الكاتب الوحيد: العميل، من sbCancelAsyncMatch (app.js، v1.5.15):
--     `UPDATE matches SET status='cancelled' WHERE id AND
--     player1_id=auth.uid() AND player2_id IS NULL AND status='playing'`
--     + `UPDATE rooms SET status='finished'` (قيمة موجودة أصلاً).
--   * القرّاء: asyncMatchStatusForMe (يعيد 'cancelled' أولاً قبل فحص
--     المقعد الفارغ)، sbJoinAsyncMatch (رفض صريح)، joinAsyncRoom /
--     startAsyncRace / sbSubmitAsyncResult (يرفضون أصلاً لأن
--     status ≠ 'playing')، sbExpireStaleAsyncMatches (يتخطى غير
--     playing أصلاً)، وقائمة «مبارياتي» (تخفي الملغاة)، وشارة «دورك»
--     (ليست awaiting-you فلا نقطة كاذبة).
--   * لماذا علَم لا حذف؟ لا توجد أي سياسة DELETE على matches/rooms في
--     ترحيلات المستودع، والمنشئ قد يكون لعب جولته قبل الإلغاء (صف
--     results يشير للمباراة) — فالحذف إما يفشل بقيد FK أو يُيتّم الصف.
--     العلَم يتجنب كل هذا وقابل للتراجع من قاعدة البيانات.
--   * تحذير موثق: نص سياسة UPDATE الحيّة على matches
--     (matches_update_players) غير موجود في المستودع — فهو غير موثّق
--     إن كان يسمح للمنشئ بكتابة status='cancelled'. العميل يعالج
--     الرفض بصدق (يعرض الخطأ الحقيقي ولا يدّعي النجاح)، لكن قبل
--     النشر يجب تشغيل confirm-v1515-cancel.sql حياً؛ إن منعت
--     السياسة الكتابة فالإلغاء يحتاج سياسة UPDATE إضافية أو RPC —
--     يقررها المنسق (انظر BUILD-REPORT §15).

-- ============ حارس دفاعي: قيد CHECK يمنع 'cancelled' ============
-- إن وُجد حياً قيد CHECK على status لا يذكر 'cancelled' فالترحيل
-- يفشل بصوت عالٍ هنا بدل أن يفشل الإلغاء بصمت لاحقاً في التطبيق.
-- بلا قيد من هذا النوع لا تفعل هذه الكتلة شيئاً.
do $$
declare
  blocking text;
begin
  select conname into blocking
    from pg_constraint
   where conrelid = 'public.matches'::regclass
     and contype = 'c'
     and pg_get_constraintdef(oid) ilike '%status%'
     and pg_get_constraintdef(oid) not ilike '%cancelled%'
   limit 1;
  if blocking is not null then
    raise exception 'matches status CHECK constraint % does not allow ''cancelled'' — extend it before applying v1.5.15 cancel', blocking;
  end if;
end $$;

-- ================= نهاية الترحيل =================
