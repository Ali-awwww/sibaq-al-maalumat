package com.sibaqalmaalumat.app.domain.usecase

import com.sibaqalmaalumat.app.domain.model.RaceMode

/**
 * Minimum-answer-time anti-cheat for online/live races (v1.0.3).
 *
 * A correct answer tapped faster than a human can read the question
 * (< [MIN_ANSWER_MS] after it appeared) loses only the "answered first"
 * speed bonus: it scores the normal 5 points instead of 10, and the
 * feedback says so plainly. Offline modes are never touched — a fast
 * tap against the bot punishes nobody, and a false flag there would
 * only annoy an honest player.
 */
object AntiCheatRules {

    /** Below this, a correct answer is not humanly plausible reading. */
    const val MIN_ANSWER_MS = 400L

    /** Modes where another human's fairness is at stake. */
    fun appliesTo(mode: RaceMode): Boolean = when (mode) {
        RaceMode.RANDOM_ONLINE, RaceMode.FRIEND_ROOM, RaceMode.TEACHER -> true
        else -> false
    }

    /** True when this answer must be flagged (online + correct + too fast). */
    fun isTooFast(mode: RaceMode, correct: Boolean, answerTimeMs: Long): Boolean =
        appliesTo(mode) && correct && answerTimeMs in 0 until MIN_ANSWER_MS

    /** Honest label shown in the answer feedback when flagged. */
    const val FLAGGED_LABEL_AR =
        "إجابة أسرع مما يمكن قراءته — حُسبت بالنقاط العادية دون مكافأة السرعة."
}
