package com.sibaqalmaalumat.app.domain.usecase

import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.RaceMode

/**
 * Per-question timer by difficulty (Ali's decision, round 2 batch A):
 * easy 15 s, medium 10 s, hard 5 s — for every OFFLINE mode.
 *
 * Friend rooms and online races keep the room timer both players agreed
 * to (10/15/20/30 s stored on the room); the async room likewise keeps
 * its stored `question_seconds`, so two players who play the same async
 * set at different times are still scored under identical conditions and
 * the "10 in the first half" rule keeps meaning half of the room time.
 * Ghost and team battle are played locally against a recording / a
 * simulation with no agreed room timer, so they follow the difficulty
 * timer like the other offline modes.
 *
 * Pure logic — the race ViewModel asks here for every question.
 */
object QuestionTimer {

    const val EASY_SECONDS = 15
    const val MEDIUM_SECONDS = 10
    const val HARD_SECONDS = 5

    /** The old fixed timer; still the room default and the easy timer. */
    const val DEFAULT_SECONDS = 15

    /** Seconds allowed for a question of this difficulty (offline). */
    fun secondsFor(difficulty: Difficulty): Int = when (difficulty) {
        Difficulty.EASY -> EASY_SECONDS
        Difficulty.MEDIUM -> MEDIUM_SECONDS
        Difficulty.HARD -> HARD_SECONDS
    }

    /**
     * True when [mode] times each question by its difficulty. False for
     * modes whose timer is agreed/stored on a room or session shared
     * with another human: friend room, random online, async, teacher.
     */
    fun usesDifficultyTimer(mode: RaceMode): Boolean = when (mode) {
        RaceMode.TRAINING,
        RaceMode.SURVIVAL,
        RaceMode.TIME_TRIAL_60,
        RaceMode.TIME_TRIAL_120,
        RaceMode.CAMPAIGN,
        RaceMode.HIFZ,
        RaceMode.TOURNAMENT,
        RaceMode.DAILY,
        RaceMode.GHOST,
        RaceMode.TEAM_BATTLE,
        -> true
        RaceMode.RANDOM_ONLINE,
        RaceMode.FRIEND_ROOM,
        RaceMode.ASYNC,
        RaceMode.TEACHER,
        -> false
    }

    /**
     * The timer for [question] in [mode]: difficulty seconds offline,
     * the room's [roomSeconds] online. A missing question (empty set)
     * or a non-positive room value falls back to [DEFAULT_SECONDS] so
     * the timer can never be zero or negative.
     */
    fun effectiveSeconds(mode: RaceMode, question: Question?, roomSeconds: Int): Int =
        if (usesDifficultyTimer(mode) && question != null) {
            secondsFor(question.difficulty)
        } else {
            roomSeconds.takeIf { it > 0 } ?: DEFAULT_SECONDS
        }

    /**
     * Async scoring boundary (SPEC §4.11): answered in the first half
     * of the question time. Async keeps the room timer, so with the
     * stored 15 s this is exactly the old boundary (<= 7.5 s); the
     * half is derived from the effective seconds, never hard-coded.
     */
    fun asyncFirstHalf(answerTimeMs: Long, questionSeconds: Int): Boolean =
        questionSeconds > 0 && answerTimeMs.coerceAtLeast(0) * 2 <= questionSeconds * 1000L

    /**
     * Ghost replay delay: the ghost answers halfway through the
     * question. Ghost is a local replay under the difficulty timer, so
     * this is 7.5 s (easy) / 5 s (medium) / 2.5 s (hard) instead of the
     * old fixed 7.5 s — always inside the question window.
     */
    fun ghostDelayMs(questionSeconds: Int): Long =
        questionSeconds.coerceAtLeast(1) * 500L
}
