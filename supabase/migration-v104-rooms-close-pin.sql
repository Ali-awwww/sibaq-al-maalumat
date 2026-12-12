-- migration-v104-rooms-close-pin.sql
-- Sibaq native v1.0.4 — Konan review defect in
-- migration-v1519-rooms-claim-close.sql, verified against source:
--
-- 1) rooms_update_close WITH CHECK only restricts the new status to
--    'finished', and rooms_claim_pin_guard only fires on
--    waiting->playing. So an authorized closer (host, claimer, match
--    participant, or anyone when the match is expired) could rewrite
--    host_id / code / mode / question_count / settings / claimed_by
--    in the SAME update that closes the room. RLS cannot compare old
--    vs new; the trigger can.
-- 2) claimed_by was not bound to auth.uid() on claim: a claimer could
--    record someone else as claimed_by, giving that user close rights
--    (room_may_close) they never earned.
--
-- Fix: extend rooms_claim_pin_guard —
--   * claim (waiting->playing): claimed_by must equal auth.uid()
--     (both clients already send their own id: web app.js claim and
--     native SupabaseClient.claimRoom);
--   * close (waiting|playing -> finished): only status and
--     finished_at may change; every other column is pinned.
-- All existing close call sites update only status/finished_at
-- (web app.js close paths, native closeRoom, and the SECURITY DEFINER
-- expire_stale_live_matches), so no legitimate flow breaks.
--
-- Idempotent: CREATE OR REPLACE + DROP TRIGGER IF EXISTS.
-- Apply once in the Supabase SQL Editor. NOT applied by this cycle.

create or replace function public.rooms_claim_pin_guard()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  -- Claim transition: waiting -> playing.
  if old.status = 'waiting' and new.status = 'playing' then
    if auth.uid() is null then
      raise exception 'rooms claim: auth.uid() is null';
    end if;
    -- v1.0.4: the claimer records THEMSELVES, nobody else.
    if new.claimed_by is distinct from auth.uid() then
      raise exception 'rooms claim: claimed_by must equal auth.uid()';
    end if;
    if old.mode is distinct from 'async'
       and old.created_at < now() - interval '10 minutes' then
      raise exception 'rooms claim: stale room (older than 10 minutes)';
    end if;
    if new.host_id is distinct from old.host_id
       or new.code is distinct from old.code
       or new.mode is distinct from old.mode
       or new.question_count is distinct from old.question_count
       or new.question_seconds is distinct from old.question_seconds
       or new.match_seconds is distinct from old.match_seconds
       or new.question_lang is distinct from old.question_lang
       or new.max_players is distinct from old.max_players
       or new.created_at is distinct from old.created_at
       or new.finished_at is distinct from old.finished_at
       or new.daily_challenge_date is distinct from old.daily_challenge_date
    then
      raise exception 'rooms claim: only status, started_at and claimed_by may change on claim';
    end if;
  end if;

  -- Close transition (v1.0.4): waiting|playing -> finished pins every
  -- column except status and finished_at, whoever the closer is.
  if old.status in ('waiting', 'playing') and new.status = 'finished' then
    if new.host_id is distinct from old.host_id
       or new.code is distinct from old.code
       or new.mode is distinct from old.mode
       or new.question_count is distinct from old.question_count
       or new.question_seconds is distinct from old.question_seconds
       or new.match_seconds is distinct from old.match_seconds
       or new.question_lang is distinct from old.question_lang
       or new.max_players is distinct from old.max_players
       or new.created_at is distinct from old.created_at
       or new.started_at is distinct from old.started_at
       or new.claimed_by is distinct from old.claimed_by
       or new.daily_challenge_date is distinct from old.daily_challenge_date
    then
      raise exception 'rooms close: only status and finished_at may change on close';
    end if;
  end if;

  return new;
end;
$$;

drop trigger if exists rooms_claim_pin_trigger on public.rooms;
create trigger rooms_claim_pin_trigger
  before update on public.rooms
  for each row execute function public.rooms_claim_pin_guard();
