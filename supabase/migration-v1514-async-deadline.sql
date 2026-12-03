-- migration-v1514-async-deadline.sql
-- سباق المعلومات v1.5.14 — البند 206: مهلة المباراة غير المتزامنة في قاعدة
-- البيانات نفسها.
-- يُنفَّذ مرة واحدة من لوحة تحكم Supabase (SQL Editor) قبل نشر v1.5.14،
-- وبعد ترحيل v1.5.13 (supabase/migration-v1513-async-hardening.sql) إن لم
-- يكن قد طُبِّق بعد.
-- آمن لإعادة التشغيل: DROP POLICY IF EXISTS ثم CREATE POLICY بالاسم نفسه.
-- لا يمسّ أي سياسة أو دالة أو عمود أو صف بيانات آخر.
--
-- الثغرة: سياسة إدخال results من v1.5.13 تشترط m.status = 'playing' فقط،
-- فإدخالٌ يصل بعد انتهاء المهلة — قبل أن يشغّل أي جهاز الفرض بتكاسل —
-- كان يُقبل، ثم يقلب الحسم المباراة إلى finished. العميل في v1.5.14
-- يعيد قراءة المهلة قبل الإرسال (app.js، sbSubmitAsyncResult)، لكن قاعدة
-- البيانات هي الضمان النهائي ضد عميل قديم أو طلب مُصطنع.
--
-- القاعدة الجديدة: الإدخال مرفوض بعد المهلة. الصيغة
-- `(m.expires_at is null or m.expires_at > now())` لا
-- `m.expires_at > now()` وحدها — عمداً: مباراة بلا expires_at (بلا مهلة)
-- لا تُرفَض؛ العميل يعامل غياب المهلة بالمعنى نفسه (لا مهلة = لا فرض).
-- عند تطابق expires_at مع now() تماماً يُرفَض الإدخال (>) — الاتجاه الآمن:
-- إرسال متأخر يُرفَض ولا يقلب مباراة منتهية.
drop policy if exists "async results insert own in own async match" on public.results;
create policy "async results insert own in own async match"
  on public.results
  for insert to authenticated
  with check (
    player_id = auth.uid()
    and exists (
      select 1 from public.matches m
      where m.id = match_id
        and m.match_type = 'async'
        and m.status = 'playing'
        and (m.expires_at is null or m.expires_at > now())
        and (m.player1_id = auth.uid() or m.player2_id = auth.uid())
    )
  );

-- ================= نهاية الترحيل =================
-- ملاحظة: لا SQL هنا لبقية بنود v1.5.14 — إصلاحها في العميل فقط (app.js):
-- 206 حراس المهلة في الانضمام/البدء/الإرسال + إغلاق الغرفة عند الفرض
-- بتكاسل؛ 221 نقاط الدوري عبر بوابة mark_async_counted نفسها؛ 208 شاشة
-- «جاهز؟» وشاشة تفاصيل المباراة؛ 216 لغة المباراة تُحفظ في الغرفة
-- (ترحيل منفصل: supabase/migration-v1514-async-lang.sql).
