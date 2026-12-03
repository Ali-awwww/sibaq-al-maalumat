-- confirm-v1517-room-create-throttle.sql
-- سباق المعلومات v1.5.17 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1517-room-create-throttle.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
--
-- ملاحظة: الفحوص هنا ثابتة فقط (وجود الدالة والمحفّز ونصهما).
-- الفحص السلوكي — غرفة ثانية خلال دقيقتين تُرفَض، وبعد دقيقتين
-- تُسمَح، وغرف 'daily' لا تُخنَق أبداً — لا يمكن تنفيذه على جدول
-- مؤقت، لأن دالة الحارس SECURITY DEFINER تستعلم public.rooms
-- مباشرة (search_path = public) فلا ترى الجدول المؤقت. الإثبات
-- السلوكي الكامل في pglite-1.5.17.mjs (يُشغَّل قبل النشر)، والخطوة
-- الحيّة من التطبيق في LIVE-TEST-1.5.17.md §246.

-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) دالة الحارس يجب ألا توجد بعد (0 صفوف) في أول تطبيق؛ وإن ظهر
--     صف واحد فالترحيل أُعيد تشغيله — آمن، تابع.
SELECT count(*) AS guard_rows FROM pg_proc WHERE proname = 'room_create_throttle_guard';
--    المتوقع: 0 (أول تطبيق) أو 1 (إعادة تشغيل آمنة).

-- 2) المحفّز يجب ألا يوجد بعد.
SELECT count(*) AS trigger_rows FROM pg_trigger
  WHERE tgrelid = 'public.rooms'::regclass
    AND tgname = 'room_create_throttle_trigger';
--    المتوقع: 0 (أول تطبيق) أو 1 (إعادة تشغيل آمنة).

-- 3) سلامة ما قبلها — الأعمدة التي يعتمد عليها الحارس موجودة على rooms.
SELECT column_name FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'rooms'
    AND column_name IN ('host_id', 'mode', 'created_at')
  ORDER BY column_name;
--    المتوقع: 3 صفوف: created_at، host_id، mode.

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1517-room-create-throttle.sql:

-- 4) الدالة موجودة، SECURITY DEFINER، وتذكر استثناء 'daily' ومهلة
--     الدقيقتين.
SELECT p.proname, p.prosecdef,
       (pg_get_functiondef(p.oid) LIKE '%new.mode = ''daily''%') AS excludes_daily,
       (pg_get_functiondef(p.oid) LIKE '%2 minutes%') AS has_two_minute_window,
       (pg_get_functiondef(p.oid) LIKE '%one room per creator every 2 minutes%') AS has_error_text
  FROM pg_proc p WHERE p.proname = 'room_create_throttle_guard';
--    المتوقع: صف واحد، prosecdef = true، وكل الأعمدة الثلاثة = true.

-- 5) المحفّز موجود ومفعّل على rooms، من نوع BEFORE INSERT، وينفّذ
--     دالة الحارس نفسها.
SELECT t.tgname, t.tgenabled, t.tgtype,
       p.proname AS function_name
  FROM pg_trigger t
  JOIN pg_proc p ON p.oid = t.tgfoid
  WHERE t.tgrelid = 'public.rooms'::regclass
    AND t.tgname = 'room_create_throttle_trigger';
--    المتوقع: صف واحد، tgname = room_create_throttle_trigger،
--    tgenabled = 'O' (مفعّل)، function_name = room_create_throttle_guard.
--    (tgtype عدد صحيح يرمز لـ BEFORE INSERT ROW — لا تقارنه حرفياً؛
--    المهم أن الدالة والمحفّز مرتبطان.)

-- 6) سلامة ما عداها — عدد سياسات rooms وأسماؤها كما قبل التطبيق
--     (الترحيل لم يمسّ أي سياسة).
SELECT count(*) AS rooms_policy_count FROM pg_policies WHERE tablename = 'rooms';
--    المتوقع: نفس العدد كما قبل التطبيق.

-- 7) الخطوة السلوكية الحيّة (من التطبيق بعد النشر) في
--     LIVE-TEST-1.5.17.md §246: أنشئ غرفة، ثم أنشئ ثانية خلال
--     دقيقتين — المتوقع رسالة عدّ تنازلي ودودة ورفض من الخادم؛
--     وبعد دقيقتين — المتوقع غرفة جديدة تُنشأ بنجاح.
