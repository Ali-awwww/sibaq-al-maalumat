-- confirm-v1519-match-progress-columns.sql — Sibaq v1.5.19, item 399
-- Read-only. Run part (أ) BEFORE applying
-- migration-v1519-match-progress-columns.sql, part (ب) AFTER it.
-- Every query states its expected result; the parent records the output.

-- ================= (أ) قبل التطبيق =================

-- 1) The two columns must NOT exist yet (the migration adds them).
SELECT column_name
  FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches'
    AND column_name IN ('player1_question_index', 'player2_question_index');
--    المتوقع: 0 صفوف.

-- ================= (ب) بعد التطبيق =================

-- 2) Both columns exist, integer, NOT NULL, default 0.
SELECT column_name, data_type, is_nullable, column_default
  FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches'
    AND column_name IN ('player1_question_index', 'player2_question_index')
  ORDER BY column_name;
--    المتوقع: صفان — integer / NO / 0 لكل منهما.

-- 3) The legacy shared column is untouched (old clients still write it).
SELECT column_name, data_type
  FROM information_schema.columns
  WHERE table_schema = 'public' AND table_name = 'matches'
    AND column_name = 'current_question_index';
--    المتوقع: صف واحد — integer.

-- 4) Automated check: both new columns present with default 0.
SELECT
  (SELECT count(*)::int FROM information_schema.columns
     WHERE table_schema = 'public' AND table_name = 'matches'
       AND column_name IN ('player1_question_index', 'player2_question_index')
       AND data_type = 'integer' AND is_nullable = 'NO'
       AND column_default = '0') AS progress_columns_ok;
--    المتوقع: progress_columns_ok = 2.
