package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.selection.Mulberry32
import com.sibaqalmaalumat.app.domain.selection.QuestionSelection
import com.sibaqalmaalumat.app.domain.selection.seededShuffle
import com.sibaqalmaalumat.app.domain.usecase.BotEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionTest {

    private fun sampleBank(): List<Question> = (1..50).map {
        Question(
            id = it,
            category = if (it % 2 == 0) "الفقه" else "القرآن",
            difficulty = if (it % 3 == 0) Difficulty.HARD else Difficulty.EASY,
            type = QuestionType.MCQ,
            questionText = "سؤال رقم $it؟",
            options = listOf("أ", "ب", "ج", "د"),
            correctIndex = 0,
            correctOrder = null,
            explanation = "شرح",
            source = "مصدر",
            enQuestion = null, enOptions = null, enExplanation = null,
            hifzType = null,
        )
    }

    @Test fun `same mulberry32 seed gives same sequence`() {
        val a = Mulberry32(42)
        val b = Mulberry32(42)
        repeat(20) { assertEquals(a.nextDouble(), b.nextDouble(), 0.0) }
    }

    @Test fun `different seeds give different sequences`() {
        val a = Mulberry32(1)
        val b = Mulberry32(2)
        val seqA = List(10) { a.nextDouble() }
        val seqB = List(10) { b.nextDouble() }
        assertNotEquals(seqA, seqB)
    }

    @Test fun `seeded shuffle is deterministic and a permutation`() {
        val items = (1..20).toList()
        val first = seededShuffle(items, Mulberry32(977 + 131))
        val second = seededShuffle(items, Mulberry32(977 + 131))
        assertEquals(first, second)
        assertEquals(items.sorted(), first.sorted())
        assertNotEquals(items, first)
    }

    @Test fun `training selection takes count and is deterministic`() {
        val bank = sampleBank()
        val first = QuestionSelection.trainingQuestions(bank, 10, seed = 1234)
        val second = QuestionSelection.trainingQuestions(bank, 10, seed = 1234)
        assertEquals(first, second)
        assertEquals(10, first.size)
        assertEquals(10, first.map { it.id }.toSet().size)
    }

    @Test fun `training selection respects category filter`() {
        val bank = sampleBank()
        val picked = QuestionSelection.trainingQuestions(bank, 10, seed = 7, category = "الفقه")
        assertTrue(picked.all { it.category == "الفقه" })
    }

    @Test fun `daily selection is deterministic for a date seed`() {
        val bank = sampleBank()
        val first = QuestionSelection.dailyQuestions(bank, dateSeed = 20261211)
        val second = QuestionSelection.dailyQuestions(bank, dateSeed = 20261211)
        assertEquals(first, second)
        assertEquals(5, first.size)
        val otherDay = QuestionSelection.dailyQuestions(bank, dateSeed = 20261212)
        assertNotEquals(first, otherDay)
    }

    @Test fun `bot accuracy matches spec by difficulty`() {
        assertEquals(0.85, BotEngine.accuracyFor(Difficulty.EASY), 0.0)
        assertEquals(0.65, BotEngine.accuracyFor(Difficulty.MEDIUM), 0.0)
        assertEquals(0.45, BotEngine.accuracyFor(Difficulty.HARD), 0.0)
    }

    @Test fun `bot delay is within 2_2 to 6_1 seconds`() {
        val rng = Mulberry32(99)
        repeat(100) {
            val d = BotEngine.answerDelayMs(rng)
            assertTrue(d in 2200..6100)
        }
    }

    @Test fun `bot correctness rate is near accuracy over many draws`() {
        val rng = Mulberry32(5)
        val q = sampleBank().first { it.difficulty == Difficulty.EASY }
        val correct = (1..1000).count { BotEngine.answersCorrectly(q, rng) }
        assertTrue("easy accuracy $correct/1000 should be near 850", correct in 800..900)
    }
}
