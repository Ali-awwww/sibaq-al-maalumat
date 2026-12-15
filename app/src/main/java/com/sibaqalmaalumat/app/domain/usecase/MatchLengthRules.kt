package com.sibaqalmaalumat.app.domain.usecase

import com.sibaqalmaalumat.app.domain.model.RaceMode
import kotlin.math.roundToInt

/**
 * Match length (Ali's decision, round 2 package B): the player picks how
 * many questions a match has — 5/10/15/20 — for the modes that have a
 * match length to pick: training, tournament rounds and hifz training.
 *
 * Modes without a pick, by design:
 * - Survival / time trial: unbounded streams (one mistake / the clock).
 * - Daily: fixed at 5, seeded by the date so every player gets the same
 *   5 that day and results stay comparable; a per-player length would
 *   break that fairness (and the server-side daily record assumes 5).
 * - Campaign: length is part of each level's design (5-10 by chapter).
 * - Friend rooms already pick from the same [CHOICES] when the room is
 *   created; both sides play the room's count, so the room — not the
 *   local preference — decides. Online/async/ghost/team/teacher counts
 *   likewise come from the room/session, never from this preference.
 */
object MatchLength {

    /** The lengths a player may pick (same set friend rooms offer). */
    val CHOICES: List<Int> = listOf(5, 10, 15, 20)

    /** Default length — the historical fixed length of these modes. */
    const val DEFAULT: Int = 10

    /** Daily challenge length, fixed by design (see above). */
    const val DAILY_COUNT: Int = 5

    /** Any stored/passed value outside [CHOICES] falls back to [DEFAULT]. */
    fun sanitize(count: Int): Int = if (count in CHOICES) count else DEFAULT

    /** True for modes whose length the player picks locally. */
    fun isChoosable(mode: RaceMode): Boolean = when (mode) {
        RaceMode.TRAINING, RaceMode.TOURNAMENT, RaceMode.HIFZ -> true
        else -> false
    }

    /**
     * Questions a race of [mode] actually gets for the player's [chosen]
     * length, capped by what the pool can supply ([poolSize] — the hifz
     * bank holds 20 questions, 5 per type, so a 20 pick in one type
     * honestly yields 5). Returns null for modes with no fixed length
     * (survival/time trial streams, campaign levels, room-decided
     * online counts): the caller keeps its existing behaviour there.
     */
    fun effectiveCount(mode: RaceMode, chosen: Int, poolSize: Int = Int.MAX_VALUE): Int? =
        when {
            isChoosable(mode) -> minOf(sanitize(chosen), poolSize.coerceAtLeast(0))
            mode == RaceMode.DAILY -> DAILY_COUNT
            else -> null
        }

    /**
     * A fixed match bonus scaled to the match length, relative to the
     * historical [DEFAULT]-question match: round(base x count / 10).
     * At 10 questions the bonus is exactly the old value; a 5-question
     * match earns about half the bonus of a 10, a 20 about double — the
     * same rate per question, so short matches are neither a farm nor
     * a penalty. Points themselves (10/5 per answer) already scale
     * with the number of questions and are not touched here.
     */
    fun scaledBonus(base: Int, questionCount: Int): Int {
        if (base <= 0 || questionCount <= 0) return 0
        return (base.toDouble() * questionCount / DEFAULT).roundToInt()
    }
}
