-- migration-v1519-daily-challenge-unique.sql — Sibaq v1.5.19, item 397
--
-- The daily challenge must be recorded ONCE per player per day, even when
-- two devices finish it at the same time. A client re-check
-- (sbHasDailyChallengeToday, called by recordDailyChallengeOnline before
-- inserting) is racy across devices; this unique index is the real
-- guarantee. The client treats the 23505 violation as "already recorded"
-- and skips silently.
--
-- Partial index: only daily matches participate. A daily row with a NULL
-- challenge_date never conflicts (Postgres treats NULLs as distinct in a
-- unique index) — the client always sets challenge_date for daily rows.
--
-- PRECONDITION: no duplicate (player1_id, challenge_date) daily rows may
-- exist, or this statement fails. Run confirm-v1519-daily-challenge-unique.sql
-- part (أ) first: query 1 must return 0 rows. If duplicates exist, keep
-- the earliest row per (player, day) and delete the rest before applying.
--
-- Idempotent: CREATE UNIQUE INDEX IF NOT EXISTS.

create unique index if not exists matches_daily_one_per_day
  on public.matches (player1_id, challenge_date)
  where match_type = 'daily';
