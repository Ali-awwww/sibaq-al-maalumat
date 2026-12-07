-- 442 (v1.5.19) — confirm the leaderboard view exists live with the
-- columns the client reads. Read-only. Run live pre-publish; record the
-- output in supabase/leaderboard-view-record.sql (item 442).
--
-- (أ) capture the live view definition (paste into leaderboard-view-record.sql):
SELECT pg_get_viewdef('public.leaderboard'::regclass, true) AS leaderboard_viewdef;
--
-- (ب) the view exists with 10 columns; the client reads a 7-column subset —
--     expected (in the order the client reads them):
--     rank_position, display_name, username, total_score, games_won,
--     best_streak, rating:
SELECT column_name, data_type
FROM information_schema.columns
WHERE table_schema = 'public' AND table_name = 'leaderboard'
ORDER BY ordinal_position;
--
-- (ج) the view's top rows agree with the client's explicit ordering
--     (total_score desc, then games_won desc) — the first 10 rows of both
--     orderings must be identical; the client no longer trusts the view's
--     own ordering since v1.5.19 (442):
SELECT total_score, games_won FROM public.leaderboard
ORDER BY total_score DESC, games_won DESC LIMIT 10;
