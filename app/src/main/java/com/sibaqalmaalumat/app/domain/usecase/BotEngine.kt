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
 */
object BotEngine {

    /** Answer-delay range in milliseconds for a bot level. */
    fun delayRangeMs(bot: Bot): LongRange = when (bot) {
        Bot.SIRAJ -> 2200L..6100L
        Bot.HAFIZ -> 1800L..5000L
        Bot.QARI -> 1400L..4200L
    }

    /** Random answer delay in milliseconds, uniform in the bot's range. */
    fun answerDelayMs(rng: Mulberry32, bot: Bot = Bot.SIRAJ): Long {
        val range = delayRangeMs(bot)
        return (range.first + rng.nextDouble() * (range.last - range.first)).toLong()
            .coerceIn(range)
    }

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
