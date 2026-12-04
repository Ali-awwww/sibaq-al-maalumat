-- confirm-v1519-room-create-throttle-message.sql
-- سباق المعلومات v1.5.19 — استعلامات تأكيد قبل تطبيق
-- supabase/migration-v1519-room-create-throttle-message.sql وبعده.
-- تُلصق كتلة واحدة في Supabase SQL Editor وتُنفَّذ كما هي.
-- الجزء (أ) قبل التطبيق، والجزء (ب) بعده. النتيجة المتوقعة مكتوبة فوق
-- كل استعلام — أي اختلاف عنها يعني: أوقف التطبيق وأبلغ المنسق.
--
-- ملاحظة: لا اختبار دخان سلوكي آمن في SQL Editor للحارس: إدخال
-- غرفة اختبارية حياً ممنوع (يخنق المنشئ دقيقتين ويترك صفاً حياً) —
-- فالإثبات السلوكي هنا في pglite-1.5.19.mjs (رفض الغرفة الثانية
-- خلال دقيقتين برسالة تحوي retry_after_seconds، وقبولها بعدها).
-- هذا السكربت يتحقق من التعريف والمحفّز فقط.

-- ================= (أ) قبل التطبيق — ما الذي يجب أن يكون صحيحاً =================
--
-- 1) حارس v1.5.17 موجود، ورسالته القديمة بلا retry_after_seconds.
SELECT pg_get_functiondef(p.oid) AS definition
  FROM pg_proc p
  WHERE p.proname = 'room_create_throttle_guard' AND p.pronamespace = 'public'::regnamespace;
--    المتوقع: صف واحد، التعريف يحوي 'room create: one room per creator
--    every 2 minutes (host_id=%' ولا يحوي 'retry_after_seconds'.

-- 2) المحفّز موجود على rooms.
SELECT count(*) AS trigger_rows FROM pg_trigger
  WHERE tgname = 'room_create_throttle_trigger';
--    المتوقع: 1.

-- ================= (ب) بعد التطبيق — التحقق من الإصلاح =================
--
-- أعد تنفيذ الاستعلامات التالية فقط بعد تنفيذ
-- migration-v1519-room-create-throttle-message.sql:

-- 3) الحارس الجديد: الرسالة تحوي retry_after_seconds، والنافذة
--    ما زالت دقيقتين، وغرف daily ما زالت مستثناة.
SELECT
  (pg_get_functiondef(p.oid) LIKE '%retry_after_seconds=%') AS has_retry_seconds,
  (pg_get_functiondef(p.oid) LIKE '%2 minutes%') AS window_still_2min,
  (pg_get_functiondef(p.oid) LIKE '%new.mode = ''daily''%') AS daily_still_exempt,
  (p.prosecdef) AS still_security_definer
  FROM pg_proc p
  WHERE p.proname = 'room_create_throttle_guard' AND p.pronamespace = 'public'::regnamespace;
--    المتوقع: صف واحد، كل الأعمدة الأربعة = true.

-- 4) المحفّز ما زال واحداً على rooms (إعادة التعريف لم تضاعفه).
SELECT count(*) AS trigger_rows FROM pg_trigger
  WHERE tgname = 'room_create_throttle_trigger';
--    المتوقع: 1.

-- 5) عدم التكرار (idempotency): أعد تنفيذ الترحيل كاملاً ثم هذا
--    الاستعلام — يجب أن يبقى المحفّز واحداً والدالة واحدة.
SELECT
  (SELECT count(*) FROM pg_trigger WHERE tgname = 'room_create_throttle_trigger') AS triggers,
  (SELECT count(*) FROM pg_proc WHERE proname = 'room_create_throttle_guard' AND pronamespace = 'public'::regnamespace) AS functions;
--    المتوقع: triggers = 1، functions = 1.
