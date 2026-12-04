-- confirm-v1519-daily-challenge-unique.sql — Sibaq v1.5.19, item 397
-- Read-only. Run part (أ) BEFORE applying
-- migration-v1519-daily-challenge-unique.sql, part (ب) AFTER it.
-- Every query states its expected result; the parent records the output.

-- ================= (أ) قبل التطبيق =================

-- 1) Duplicate daily rows that would block the unique index (must be 0).
SELECT player1_id, challenge_date, count(*) AS rows
  FROM public.matches
  WHERE match_type = 'daily' AND challenge_date IS NOT NULL
  GROUP BY player1_id, challenge_date
  HAVING count(*) > 1;
--    المتوقع: 0 صفوف. إن وُجدت صفوف، احتفظ بالأقدم لكل (لاعب، يوم)
--    واحذف الباقي قبل تطبيق الترحيل.

-- 2) The daily rows the index will cover (sanity: challenge_date is set).
SELECT count(*) AS daily_rows,
       count(*) FILTER (WHERE challenge_date IS NULL) AS daily_rows_without_date
  FROM public.matches WHERE match_type = 'daily';
--    المتوقع: daily_rows_without_date = 0.

-- ================= (ب) بعد التطبيق =================

-- 3) The index exists, unique, partial on daily matches only.
SELECT indexname, indexdef
  FROM pg_indexes
  WHERE schemaname = 'public' AND tablename = 'matches'
    AND indexname = 'matches_daily_one_per_day';
--    المتوقع: صف واحد، indexdef يحوي UNIQUE و(match_type = 'daily').

-- 4) Automated check: exactly one such index.
SELECT
  (SELECT count(*)::int FROM pg_indexes
     WHERE schemaname = 'public' AND tablename = 'matches'
       AND indexname = 'matches_daily_one_per_day') AS daily_unique_index_rows;
--    المتوقع: daily_unique_index_rows = 1.
