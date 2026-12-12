-- migration-v104-async-bump-guard.sql
-- Sibaq native v1.0.4 — Konan review defects, verified against source:
--
-- A) bump_async_submitted (migration-v1515-async-bump.sql): membership
--    + own-results-row were checked, but p_score_col and p_score were
--    caller-chosen. A participant could write the OPPONENT's score
--    column, with any value (negative or huge), and repeat-call to
--    push the submitted counter to 2 alone.
--    Fix: the score column is derived from the caller's seat and
--    p_score_col must match it; p_score must equal the caller's own
--    already-inserted results.score (the RPC runs after that insert
--    in both clients) and lie within 0 .. question_count*20 (the
--    documented score ceiling: questions x 10 x 2); the counter is
--    set from the actual results count, so repeat calls are no-ops.
--
-- B) async_join_claim_guard (migration-v1516): the pin list predates
--    player1_question_index / player2_question_index
--    (migration-v1519-match-progress-columns.sql), so a crafted seat
--    claim could rewrite both progress columns. Added to the list.
--
-- Idempotent: CREATE OR REPLACE + DROP TRIGGER IF EXISTS + REVOKE/GRANT.
-- Apply once in the Supabase SQL Editor. NOT applied by this cycle.

-- ============ A) bump_async_submitted bound to the caller ============
create or replace function public.bump_async_submitted(p_match_id uuid, p_score_col text, p_score int)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_is_player1 boolean;
  v_expected_col text;
  v_result_score int;
  v_max_score int;
begin
  if v_uid is null then
    raise exception 'bump_async_submitted: auth.uid() is null';
  end if;
  if p_score_col not in ('player1_score', 'player2_score') then
    raise exception 'bump_async_submitted: bad score column';
  end if;

  select (m.player1_id = v_uid),
         coalesce(r.question_count, 10) * 20
    into v_is_player1, v_max_score
    from public.matches m
    left join public.rooms r on r.id = m.room_id
   where m.id = p_match_id
     and m.status = 'playing'
     and (m.player1_id = v_uid or m.player2_id = v_uid);
  if not found then
    return; -- not a participant / not playing: silent no-op, as before
  end if;

  -- The column must be the CALLER's own seat, never the opponent's.
  v_expected_col := case when v_is_player1 then 'player1_score' else 'player2_score' end;
  if p_score_col is distinct from v_expected_col then
    raise exception 'bump_async_submitted: score column does not belong to caller';
  end if;

  -- The value must be the caller's own submitted result score, bounded.
  select score into v_result_score
    from public.results
   where match_id = p_match_id and player_id = v_uid;
  if not found then
    return; -- no submitted round yet: nothing to mirror
  end if;
  if p_score is distinct from v_result_score
     or p_score < 0 or p_score > v_max_score then
    raise exception 'bump_async_submitted: score does not match submitted result';
  end if;

  -- Counter from the real results count: repeat calls cannot inflate it.
  if v_is_player1 then
    update public.matches
       set player1_score = p_score,
           current_question_index = least(2, (
             select count(*) from public.results where match_id = p_match_id))
     where id = p_match_id and status = 'playing' and player1_id = v_uid;
  else
    update public.matches
       set player2_score = p_score,
           current_question_index = least(2, (
             select count(*) from public.results where match_id = p_match_id))
     where id = p_match_id and status = 'playing' and player2_id = v_uid;
  end if;
end;
$$;

revoke execute on function public.bump_async_submitted(uuid, text, int) from public;
grant execute on function public.bump_async_submitted(uuid, text, int) to authenticated;

-- ============ B) async_join_claim_guard + progress columns ============
create or replace function public.async_join_claim_guard()
returns trigger
language plpgsql
set search_path = public
as $$
begin
  if old.player2_id is null and new.player2_id is not null then
    if old.status is distinct from 'playing' then
      raise exception 'async join: cannot claim the seat of a match that is not playing (status=%)', old.status;
    end if;
    if old.expires_at is not null and old.expires_at <= now() then
      raise exception 'async join: cannot claim the seat of an expired match';
    end if;
    if new.player1_id is distinct from old.player1_id
      or new.status is distinct from old.status
      or new.winner_id is distinct from old.winner_id
      or new.player1_score is distinct from old.player1_score
      or new.player2_score is distinct from old.player2_score
      or new.match_type is distinct from old.match_type
      or new.room_id is distinct from old.room_id
      or new.expires_at is distinct from old.expires_at
      or new.current_question_index is distinct from old.current_question_index
      or new.challenge_date is distinct from old.challenge_date
      or new.created_at is distinct from old.created_at
      or new.started_at is distinct from old.started_at
      or new.finished_at is distinct from old.finished_at
      or new.updated_at is distinct from old.updated_at
      or new.id is distinct from old.id
      or new.question_ids is distinct from old.question_ids
      -- v1.0.4: progress columns from migration-v1519 were unpinned.
      or new.player1_question_index is distinct from old.player1_question_index
      or new.player2_question_index is distinct from old.player2_question_index
    then
      raise exception 'async join: claiming the empty seat must not change any other column';
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists async_join_claim_guard_trigger on public.matches;
create trigger async_join_claim_guard_trigger
  before update on public.matches
  for each row execute function public.async_join_claim_guard();
