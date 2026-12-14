package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.selection.Mulberry32
import com.sibaqalmaalumat.app.domain.usecase.BotEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-1 domain audit (package A): every fixed defect gets a regression
 * test here, grouped by the rule it pins.
 */
class Round1DomainAuditTest {

    private fun question(difficulty: Difficulty) = Question(
        id = 1, category = "القرآن", difficulty = difficulty, type = QuestionType.MCQ,
        questionText = "سؤال؟", options = listOf("أ", "ب"), correctIndex = 0,
        correctOrder = null, explanation = "", source = "",
        enQuestion = null, enOptions = null, enExplanation = null, hifzType = null,
    )

    // ---- Bot difficulty levels: the choice must change strength ----

    @Test fun `bot levels escalate in accuracy at every question difficulty`() {
        for (difficulty in Difficulty.entries) {
            val siraj = BotEngine.accuracyFor(difficulty, Bot.SIRAJ)
            val hafiz = BotEngine.accuracyFor(difficulty, Bot.HAFIZ)
            val qari = BotEngine.accuracyFor(difficulty, Bot.QARI)
            assertTrue("$difficulty: $siraj < $hafiz < $qari", siraj < hafiz && hafiz < qari)
        }
        // سراج keeps the original SPEC numbers.
        assertEquals(0.85, BotEngine.accuracyFor(Difficulty.EASY, Bot.SIRAJ), 0.0)
        assertEquals(0.65, BotEngine.accuracyFor(Difficulty.MEDIUM, Bot.SIRAJ), 0.0)
        assertEquals(0.45, BotEngine.accuracyFor(Difficulty.HARD, Bot.SIRAJ), 0.0)
        assertEquals(0.65, BotEngine.accuracyFor(Difficulty.HARD, Bot.QARI), 0.0)
    }

    @Test fun `bot levels escalate in speed and stay in range`() {
        assertTrue(BotEngine.delayRangeMs(Bot.QARI).last < BotEngine.delayRangeMs(Bot.SIRAJ).last)
        assertTrue(BotEngine.delayRangeMs(Bot.HAFIZ).first < BotEngine.delayRangeMs(Bot.SIRAJ).first)
        for (bot in Bot.entries) {
            val rng = Mulberry32(7)
            repeat(200) {
                assertTrue(BotEngine.answerDelayMs(rng, bot) in BotEngine.delayRangeMs(bot))
            }
        }
    }

    @Test fun `harder bot answers more questions correctly over many draws`() {
        val hard = question(Difficulty.HARD)
        fun correctCount(bot: Bot): Int {
            val rng = Mulberry32(99)
            return (1..2000).count { BotEngine.answersCorrectly(hard, rng, bot) }
        }
        assertTrue(correctCount(Bot.QARI) > correctCount(Bot.HAFIZ))
        assertTrue(correctCount(Bot.HAFIZ) > correctCount(Bot.SIRAJ))
    }
}
