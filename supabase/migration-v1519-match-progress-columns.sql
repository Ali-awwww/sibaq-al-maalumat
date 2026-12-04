-- migration-v1519-match-progress-columns.sql — Sibaq v1.5.19, item 399
--
-- The opponent's live progress bar reflected MY progress: both devices
-- wrote the same shared column `current_question_index` ("last writer
-- wins" — see the comment at sbSubscribeToMatch). Each player now has
-- their own column; the client writes both its own column AND the shared
-- one (the shared column stays as the legacy fallback for old clients
-- that still read it, and for rows written by an old client — see the
-- fallback heuristic in sbSubscribeToMatch).
--
-- The spectator view reads the same two columns (one per racer) instead
-- of the shared one.
--
-- Idempotent: ADD COLUMN IF NOT EXISTS. No backfill needed beyond the
-- DEFAULT 0 (a row that never pushed a question index is at question 0).

alter table public.matches
  add column if not exists player1_question_index int not null default 0;

alter table public.matches
  add column if not exists player2_question_index int not null default 0;
