-- v1.5.8: room race settings (host sets question count, per-question time, total match time)
-- Run once in the Supabase SQL editor (project sibaq-al-maalumat, ref jobugefmtkuoboyfhmjq).
-- The app code reads these columns with safe defaults (10 / 15s / no limit) when they
-- are absent. Since v1.5.9 the app does NOT silently create a default room when the
-- insert carrying these columns fails — it shows the failure instead (a silent
-- default room looks exactly like "the settings don't apply").
ALTER TABLE public.rooms
  ADD COLUMN IF NOT EXISTS question_count integer NOT NULL DEFAULT 10,
  ADD COLUMN IF NOT EXISTS question_seconds integer NOT NULL DEFAULT 15,
  ADD COLUMN IF NOT EXISTS match_seconds integer DEFAULT NULL;

-- match_seconds NULL means "no total time limit" (the match ends when the questions run out,
-- as before). Valid values enforced by the app: count in (5,10,15,20), seconds in
-- (10,15,20,30), total in (60,120,180,300) or NULL.
