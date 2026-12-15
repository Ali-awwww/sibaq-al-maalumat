package com.sibaqalmaalumat.app.domain.usecase

import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.selection.Mulberry32

/**
 * Bot engine (SPEC §4.1): each bot is a difficulty level the player can
 * choose — سراج (easy) keeps the original SPEC numbers (answers after a
 * random 2.2-6.1 s; accuracy easy 85%, medium 65%, hard 45%), حافظ
 * (medium) is faster and more accurate, and قارئ (hard) is fastest and
 * most accurate. Before this, every bot shared سراج's numbers, so the
 * tournament rounds and any opponent choice changed the name only.
 * Pure logic — the ViewModel drives the timing.
 *
 * Round 2 calibration (difficulty timer easy 15 / medium 10 / hard 5 s):
 * the ranges above were tuned for a fixed 15 s question, where سراج's
 * slowest answer (6.1 s) landed at ~41% of the window. On a 5 s hard
 * question that same delay would arrive after the question had already
 * timed out. The delay therefore scales in proportion to the question
 * window (questionSeconds / 15): unchanged on easy (15 s), x2/3 on
 * medium, x1/3 on hard — سراج 733-2033 ms on hard, قارئ 467-1400 ms —
 * so the bot's position inside the window, and the player's chance to
 * answer first for 10 points, stay exactly as calibrated, and the bot
 * always answers inside the window. The freeze power scales the same
 * way (was a fixed +5 s = 1/3 of 15 s; now 1/3 of the window, so a
 * frozen bot on hard still answers at most at ~3.7 s of 5 s instead of
 * being pushed past the timeout entirely).
 */
object BotEngine {

    /** The window the base delay ranges were tuned for. */
    private const val BASE_QUESTION_SECONDS = 15

    /** Answer-delay range in ms for a bot level at the base 15 s window. */
    private fun baseDelayRangeMs(bot: Bot): LongRange = when (bot) {
        Bot.SIRAJ -> 2200L..6100L
        Bot.HAFIZ -> 1800L..5000L
        Bot.QARI -> 1400L..4200L
    }

    /**
     * Answer-delay range in milliseconds for a bot level, scaled to a
     * question window of [questionSeconds] (15 = the original ranges).
     */
    fun delayRangeMs(bot: Bot, questionSeconds: Int = BASE_QUESTION_SECONDS): LongRange {
        val base = baseDelayRangeMs(bot)
        val seconds = questionSeconds.coerceAtLeast(1)
        fun scale(ms: Long): Long =
            (ms * seconds / BASE_QUESTION_SECONDS).coerceIn(1L, seconds * 1000L - 1)
        return scale(base.first)..scale(base.last)
    }

    /** Random answer delay in milliseconds, uniform in the bot's range. */
    fun answerDelayMs(
        rng: Mulberry32,
        bot: Bot = Bot.SIRAJ,
        questionSeconds: Int = BASE_QUESTION_SECONDS,
    ): Long {
        val range = delayRangeMs(bot, questionSeconds)
        return (range.first + rng.nextDouble() * (range.last - range.first)).toLong()
            .coerceIn(range)
    }

    /**
     * Extra bot delay from the freeze power: 1/3 of the question window
     * (5000 ms at the old fixed 15 s, 3333 ms at 10 s, 1666 ms at 5 s).
     */
    fun freezeDelayMs(questionSeconds: Int): Long =
        questionSeconds.coerceAtLeast(1) * 1000L / 3

    /** Accuracy for a question difficulty at a bot level (SPEC §4.1). */
    fun accuracyFor(difficulty: Difficulty, bot: Bot = Bot.SIRAJ): Double = when (bot) {
        Bot.SIRAJ -> when (difficulty) {
            Difficulty.EASY -> 0.85
            Difficulty.MEDIUM -> 0.65
            Difficulty.HARD -> 0.45
        }
        Bot.HAFIZ -> when (difficulty) {
            Difficulty.EASY -> 0.90
            Difficulty.MEDIUM -> 0.75
            Difficulty.HARD -> 0.55
        }
        Bot.QARI -> when (difficulty) {
            Difficulty.EASY -> 0.95
            Difficulty.MEDIUM -> 0.85
            Difficulty.HARD -> 0.65
        }
    }

    /** Whether the bot answers this question correctly. */
    fun answersCorrectly(question: Question, rng: Mulberry32, bot: Bot = Bot.SIRAJ): Boolean =
        rng.nextDouble() < accuracyFor(question.difficulty, bot)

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
