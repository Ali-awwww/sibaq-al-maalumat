package com.sibaqalmaalumat.app.domain.scoring

import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.usecase.MatchLength
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure scoring rules (SPEC §4.1, §5.4) — no Android dependency.
 *
 * Points: correct before the bot = 10, correct after = 5, wrong/timeout = 0.
 * Async: 10 in the first half of the question time, 5 in the second half.
 */
object Scoring {

    /** Points for one answer in a live race. */
    fun pointsForAnswer(correct: Boolean, beforeBot: Boolean, doubled: Boolean = false): Int {
        if (!correct) return 0
        val base = if (beforeBot) 10 else 5
        return if (doubled) base * 2 else base
    }

    /** Points for one answer in an async match (10 first half / 5 second half). */
    fun pointsForAsyncAnswer(correct: Boolean, answeredInFirstHalf: Boolean): Int {
        if (!correct) return 0
        return if (answeredInFirstHalf) 10 else 5
    }

    /** Team battle: a correct answer also adds +3 ally points (SPEC §4.1). */
    fun allyPointsForAnswer(correct: Boolean): Int = if (correct) 3 else 0

    /**
     * XP at the end of a race (SPEC §4.1). Points already scale with the
     * number of questions; the fixed win/pass bonus is scaled to the
     * match length the player picked (round 2 package B, see
     * [MatchLength.scaledBonus]) so a 5-question match neither farms
     * nor is short-changed against a 20. At the historical 10 questions
     * every value is exactly what it was. Modes with no picked length
     * (daily, campaign, survival, time trial, room-decided online)
     * ignore [questionCount] and keep their old bonuses.
     */
    fun xpForRace(
        mode: RaceMode,
        points: Int,
        won: Boolean,
        stars: Int = 0,
        passed: Boolean = false,
        questionCount: Int = MatchLength.DEFAULT,
    ): Int {
        val safePoints = points.coerceAtLeast(0)
        val safeStars = stars.coerceIn(0, 3)
        return when (mode) {
            RaceMode.CAMPAIGN -> safePoints + if (passed) 30 + safeStars * 10 else 8
            RaceMode.HIFZ -> safePoints + MatchLength.scaledBonus(if (passed) 25 else 8, questionCount)
            RaceMode.TRAINING, RaceMode.TOURNAMENT ->
                safePoints + MatchLength.scaledBonus(if (won) 15 else 5, questionCount)
            RaceMode.DAILY -> safePoints + if (won) 15 else 5 // +50 daily bonus is added by the caller on completion
            else -> safePoints + if (won) 15 else 5
        }
    }

    /**
     * Tournament champion bonus scaled to the round length the player
     * picked for the whole tournament (100 at the historical 10).
     */
    fun tournamentChampionXp(questionCount: Int): Int =
        MatchLength.scaledBonus(TOURNAMENT_WIN_XP, MatchLength.sanitize(questionCount))

    /**
     * Perfect-race achievement (علامة كاملة): every question of the
     * match answered correctly, in a match of at least 5 questions.
     * [raceQuestions] is the match length, not the number answered —
     * skipping most of a match and answering one right is not perfect,
     * and neither is a time trial with a single correct answer. The
     * 5-question floor keeps every previously legit path (daily 5/5,
     * a 5-question campaign level or hifz type, a picked 5).
     */
    fun isPerfectRace(correct: Int, raceQuestions: Int): Boolean =
        raceQuestions >= MatchLength.DAILY_COUNT && correct == raceQuestions

    /** Daily-challenge completion bonus (SPEC §4.8). */
    const val DAILY_BONUS_XP = 50

    /** Tournament win bonus (SPEC §4.7). */
    const val TOURNAMENT_WIN_XP = 100

    /** Daily entry gift XP (SPEC §2.7-هـ). */
    const val DAILY_ENTRY_GIFT_XP = 25

    /** Level from total XP: floor(xp/250)+1 (SPEC §5.4). */
    fun levelForXp(xp: Int): Int = xp.coerceAtLeast(0) / 250 + 1

    /** XP inside the current level (0..249). */
    fun xpInLevel(xp: Int): Int = xp.coerceAtLeast(0) % 250

    /** XP still needed to reach the next level. */
    fun xpToNextLevel(xp: Int): Int = 250 - xpInLevel(xp)

    /**
     * Campaign stars (SPEC §4.5): 3 = all correct, 2 = >=80%, 1 = pass.
     * Returns 0 when the level was not passed.
     */
    fun campaignStars(correct: Int, total: Int, passThreshold: Double): Int {
        if (total <= 0 || passThreshold !in 0.0..1.0) return 0
        val safeCorrect = correct.coerceIn(0, total)
        if (safeCorrect < ceil(total * passThreshold).toInt()) return 0
        return when {
            safeCorrect == total -> 3
            safeCorrect * 100 / total >= 80 -> 2
            else -> 1
        }
    }

    /** Campaign pass rule (SPEC §4.5): correct >= ceil(count x threshold). */
    fun campaignPassed(correct: Int, total: Int, passThreshold: Double): Boolean =
        total > 0 && passThreshold in 0.0..1.0 &&
            correct.coerceIn(0, total) >= ceil(total * passThreshold).toInt()

    /** Hifz pass rule (SPEC §4.6): accuracy >= 60%. */
    fun hifzPassed(correct: Int, total: Int): Boolean =
        total > 0 && correct.coerceIn(0, total) * 100 / total >= 60

    /**
     * Elo update (SPEC §5.2): K=32, E = 1/(1+10^((Ropp-Rme)/400)),
     * R' = round(R + 32*(S-E)), S = 1 win / 0 loss / 0.5 draw.
     */
    fun eloAfterMatch(myRating: Int, oppRating: Int, score: Double): Int {
        val safeScore = if (score.isFinite()) score.coerceIn(0.0, 1.0) else 0.5
        val expected = 1.0 / (1.0 + 10.0.pow((oppRating - myRating) / 400.0))
        return (myRating + 32 * (safeScore - expected)).roundToInt()
    }

    /** Async winner (SPEC §4.11): higher points, tie = lower total time. */
    fun asyncWinner(
        aScore: Int, aTimeMs: Long,
        bScore: Int, bTimeMs: Long,
    ): Int = when {
        aScore != bScore -> if (aScore > bScore) 0 else 1
        else -> if (aTimeMs.coerceAtLeast(0) <= bTimeMs.coerceAtLeast(0)) 0 else 1
    }
}
