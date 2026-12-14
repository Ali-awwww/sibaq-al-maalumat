package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.model.League
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.domain.selection.Mulberry32
import com.sibaqalmaalumat.app.domain.selection.QuestionSelection
import com.sibaqalmaalumat.app.domain.usecase.BotEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    // ---- League promotion: thresholds promote to the NEXT league ----

    @Test fun `league promotion is not one league low and champion is reachable`() {
        assertEquals(League.IRON, League.forPoints(0))
        assertEquals(League.IRON, League.forPoints(99))
        assertEquals(League.BRONZE, League.forPoints(100))
        assertEquals(League.SILVER, League.forPoints(140))
        assertEquals(League.GOLD, League.forPoints(180))
        assertEquals(League.PLATINUM, League.forPoints(220))
        assertEquals(League.DIAMOND, League.forPoints(260))
        assertEquals(League.MASTER, League.forPoints(320))
        assertEquals(League.MASTER, League.forPoints(399))
        assertEquals(League.CHAMPION, League.forPoints(400))
        assertEquals(League.CHAMPION, League.forPoints(10_000))
        assertEquals(League.IRON, League.forPoints(-50))
    }

    // ---- Mulberry32: same seed, same sequence as the web app ----

    @Test fun `mulberry32 matches the web implementation exactly`() {
        // Reference values from app.js mulberry32 (full 32-bit / 2^32).
        val rng = Mulberry32(42)
        assertEquals(0.6011037519201636, rng.nextDouble(), 0.0)
        assertEquals(0.44829055899754167, rng.nextDouble(), 0.0)
        assertEquals(0.8524657934904099, rng.nextDouble(), 0.0)
        assertEquals(0.26642920868471265, Mulberry32(0).nextDouble(), 0.0)
    }

    // ---- Kids selection: the kids constraint is never dropped ----

    @Test fun `kids training never falls back to hard questions`() {
        fun q(id: Int, category: String, difficulty: Difficulty, len: Int) = Question(
            id = id, category = category, difficulty = difficulty, type = QuestionType.MCQ,
            questionText = "س".repeat(len), options = listOf("أ", "ب"), correctIndex = 0,
            correctOrder = null, explanation = "", source = "",
            enQuestion = null, enOptions = null, enExplanation = null, hifzType = null,
        )
        val bank = listOf(
            q(1, "الفقه", Difficulty.EASY, 10),
            q(2, "الفقه", Difficulty.HARD, 200),
            q(3, "القرآن", Difficulty.EASY, 10),
            q(4, "القرآن", Difficulty.EASY, 10),
            q(5, "القرآن", Difficulty.HARD, 200),
        )
        // الفقه has one kids question; a 3-question kids race fills from
        // other categories' kids questions, never from hard ones.
        val picked = QuestionSelection.trainingQuestions(
            bank, count = 3, seed = 5, category = "الفقه", kidsMode = true,
        )
        assertEquals(3, picked.size)
        assertTrue(picked.all { QuestionSelection.kidsFilter(it) })
        assertEquals(1, picked.first().id)
        // A category with no kids questions at all still stays kids-only.
        val noKidsInCategory = QuestionSelection.trainingQuestions(
            bank, count = 2, seed = 5, category = "التاريخ", kidsMode = true,
        )
        assertTrue(noKidsInCategory.all { QuestionSelection.kidsFilter(it) })
        assertTrue(QuestionSelection.trainingQuestions(bank, 0, seed = 5).isEmpty())
        assertTrue(QuestionSelection.onlineQuestions(bank, 0, "ABC123").isEmpty())
    }

    // ---- English completeness ----

    @Test fun `partial english translation counts as untranslated`() {
        val base = question(Difficulty.EASY)
        val blank = base.copy(enQuestion = "  ", enOptions = listOf("a", "b"))
        assertFalse(blank.hasEnglish)
        assertEquals(base.questionText, blank.displayQuestion(english = true))
        val shortOptions = base.copy(enQuestion = "Q?", enOptions = listOf("a"))
        assertFalse(shortOptions.hasEnglish)
        assertEquals(base.options, shortOptions.displayOptions(english = true))
        val complete = base.copy(enQuestion = "Q?", enOptions = listOf("a", "b"))
        assertTrue(complete.hasEnglish)
        assertEquals("Q?", complete.displayQuestion(english = true))
    }

    // ---- Scoring guards ----

    @Test fun `scoring clamps impossible inputs instead of rewarding them`() {
        assertEquals(3, Scoring.campaignStars(correct = 99, total = 10, passThreshold = 0.8))
        assertFalse(Scoring.campaignPassed(correct = 10, total = 10, passThreshold = Double.NaN))
        assertEquals(0, Scoring.campaignStars(correct = 10, total = 10, passThreshold = 1.5))
        assertEquals(1216, Scoring.eloAfterMatch(1200, 1200, Double.NaN))
        assertEquals(1216, Scoring.eloAfterMatch(1200, 1200, 5.0))
    }
}
