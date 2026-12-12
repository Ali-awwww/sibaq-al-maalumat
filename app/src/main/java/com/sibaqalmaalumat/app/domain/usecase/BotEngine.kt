package com.sibaqalmaalumat.app.domain.usecase

import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.selection.Mulberry32
import com.sibaqalmaalumat.app.domain.selection.seededShuffle

/**
 * Bot engine (SPEC §4.1): the bot answers after a random 2.2-6.1 s and its
 * accuracy depends on the question difficulty: easy 85%, medium 65%,
 * hard 45%. Pure logic — the ViewModel drives the timing.
 */
object BotEngine {

    /** Random answer delay in milliseconds, uniform in [2200, 6100]. */
    fun answerDelayMs(rng: Mulberry32): Long = (2200 + rng.nextDouble() * (6100 - 2200)).toLong()

    /** Accuracy for a difficulty (SPEC §4.1). */
    fun accuracyFor(difficulty: Difficulty): Double = when (difficulty) {
        Difficulty.EASY -> 0.85
        Difficulty.MEDIUM -> 0.65
        Difficulty.HARD -> 0.45
    }

    /** Whether the bot answers this question correctly. */
    fun answersCorrectly(question: Question, rng: Mulberry32): Boolean =
        rng.nextDouble() < accuracyFor(question.difficulty)

    /**
     * The bot's chosen option index for a question it gets wrong: any option
     * except the correct one (for ORDER questions it just fails).
     */
    fun wrongOptionIndex(question: Question, rng: Mulberry32): Int? {
        val correct = question.correctIndex ?: return null
        val wrong = question.options.indices.filter { it != correct }
        if (wrong.isEmpty()) return null
        return wrong[rng.nextInt(wrong.size)]
    }
}
