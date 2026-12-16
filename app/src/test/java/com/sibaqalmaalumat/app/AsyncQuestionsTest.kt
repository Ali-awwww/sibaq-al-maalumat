package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.data.repository.AsyncRepository
import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.selection.QuestionSelection
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regression (Conan, 2026-12-16): playing an async turn immediately after
 * create/join used to serve questionCount + 3 questions (the live-race
 * tiebreak spares), while resuming from «مبارياتي» played only the stored
 * question_ids — an unfair score ceiling (130 vs 100 for a 10-question match).
 * Both paths must now serve exactly the stored set.
 */
class AsyncQuestionsTest {

    private fun sampleBank(): List<Question> = (1..50).map {
        Question(
            id = it,
            category = "الفقه",
            difficulty = Difficulty.EASY,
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

    @Test fun `immediate async play serves exactly questionCount, no tiebreak spares`() {
        val bank = sampleBank()
        for (count in listOf(5, 10, 15, 20)) {
            val played = AsyncRepository.seededQuestions(bank, count, "ABC123")
            assertEquals("count=$count", count, played.size)
        }
    }

    @Test fun `immediate play set equals the stored question_ids set`() {
        val bank = sampleBank()
        val count = 10
        val code = "XYZ789"
        // What createMatch stores in question_ids.
        val storedIds = QuestionSelection.onlineQuestions(bank, count, code)
            .take(count).map { it.id }
        // What playTurn serves immediately after create/join.
        val playedIds = AsyncRepository.seededQuestions(bank, count, code).map { it.id }
        assertEquals(storedIds, playedIds)
    }
}
