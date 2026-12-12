package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.selection.QuestionSelection
import com.sibaqalmaalumat.app.domain.usecase.GhostLink
import com.sibaqalmaalumat.app.domain.usecase.LiveResultRules
import com.sibaqalmaalumat.app.domain.usecase.SeenQuestionsRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * v1.0.2 cycle tests, written red first:
 * 1. ORDER questions display + check in English.
 * 2. Ghost link v2 carries no per-question answers; v1 links still decode.
 * 3. Live result waits for the opponent's last answer before deciding.
 * 4. Near-repeat prevention + "new questions for you" counter rules.
 */
class Cycle102Test {

    private fun orderQuestion() = Question(
        id = 62,
        category = "السيرة",
        difficulty = Difficulty.MEDIUM,
        type = QuestionType.ORDER,
        questionText = "رتّب هذه الغزوات",
        options = listOf("أُحد", "بدر", "فتح مكة", "الخندق"),
        correctIndex = null,
        correctOrder = listOf("بدر", "أُحد", "الخندق", "فتح مكة"),
        explanation = "شرح",
        source = "مصدر",
        enQuestion = "Order these battles",
        enOptions = listOf("Uhud", "Badr", "Conquest of Makkah", "The Trench"),
        enExplanation = "explanation",
        hifzType = null,
        enCorrectOrder = listOf("Badr", "Uhud", "The Trench", "Conquest of Makkah"),
    )

    // ---- 1. ORDER in English ----

    @Test fun `order question shows english options and english correct order`() {
        val q = orderQuestion()
        assertEquals(
            listOf("Uhud", "Badr", "Conquest of Makkah", "The Trench"),
            q.displayOptions(english = true),
        )
        assertEquals(
            listOf("Badr", "Uhud", "The Trench", "Conquest of Makkah"),
            q.displayCorrectOrder(english = true),
        )
        assertEquals(q.correctOrder, q.displayCorrectOrder(english = false))
    }

    @Test fun `order answer is accepted in either language and rejected when wrong`() {
        val q = orderQuestion()
        assertTrue(q.isCorrectOrder(listOf("Badr", "Uhud", "The Trench", "Conquest of Makkah")))
        assertTrue(q.isCorrectOrder(listOf("بدر", "أُحد", "الخندق", "فتح مكة")))
        assertFalse(q.isCorrectOrder(listOf("Uhud", "Badr", "The Trench", "Conquest of Makkah")))
        assertFalse(q.isCorrectOrder(emptyList()))
    }

    @Test fun `order question without english falls back to arabic order`() {
        val q = orderQuestion().copy(enOptions = null, enCorrectOrder = null)
        assertEquals(q.correctOrder, q.displayCorrectOrder(english = true))
        assertEquals(q.options, q.displayOptions(english = true))
    }

    // ---- 2. Ghost link v2 ----

    @Test fun `ghost v2 link carries only the total score, no answers`() {
        val payload = GhostLink.Payload(
            matchId = "m1",
            playerName = "أحمد",
            questionIds = listOf(11, 22, 33),
            ghostScore = 20,
        )
        val link = GhostLink.encode(payload)
        val raw = String(
            Base64.getUrlDecoder().decode(link.substringAfter("d=")),
            Charsets.UTF_8,
        )
        // No chosen indices, no correct 1/0 list: nothing that reveals answers.
        assertEquals("v2|m1|أحمد|11,22,33|20", raw)
        assertEquals(payload, GhostLink.decode(link.substringAfter("d=")))
    }

    @Test fun `old v1 ghost links still decode with their recorded round`() {
        val raw = "v1|m9|سارة|11,22,33|0,-1,2|1,0,1"
        val encoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(raw.toByteArray(Charsets.UTF_8))
        val decoded = GhostLink.decode(encoded)!!
        assertEquals(listOf(11, 22, 33), decoded.questionIds)
        assertEquals(listOf(true, false, true), decoded.legacyCorrect)
        assertEquals(20, decoded.ghostScore)
    }

    @Test fun `ghost score schedule reaches the exact total and never goes back`() {
        // 35 points over 10 questions: cumulative targets are monotonic and
        // end exactly at 35, without revealing which questions were correct.
        val targets = (0 until 10).map { GhostLink.scoreAfterQuestion(35, it, 10) }
        assertEquals(35, targets.last())
        assertTrue(targets.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(0, GhostLink.scoreAfterQuestion(0, 9, 10))
        assertEquals(50, GhostLink.scoreAfterQuestion(50, 0, 1))
    }

    // ---- 3. Fair live result / sudden death ----

    @Test fun `live result waits while opponent still owes an answer`() {
        // I finished question 9 ahead 80-70, opponent only answered up to 8:
        // their late answer may tie or overtake, so no win may be declared.
        assertEquals(
            LiveResultRules.Decision.WAIT_FOR_OPPONENT,
            LiveResultRules.decide(
                playerScore = 80, opponentScore = 70,
                myAnsweredIndex = 9, opponentAnsweredIndex = 8,
                tiebreakRound = 0, spareAvailable = true, waitExpired = false,
            ),
        )
    }

    @Test fun `tied after both answered starts sudden death`() {
        assertEquals(
            LiveResultRules.Decision.NEXT_TIEBREAK,
            LiveResultRules.decide(80, 80, 9, 9, 0, true, false),
        )
    }

    @Test fun `sudden death decides only after both answered the round`() {
        // I answered the tiebreak correctly (90-80) but opponent has not
        // answered it yet: wait, do not declare the win early.
        assertEquals(
            LiveResultRules.Decision.WAIT_FOR_OPPONENT,
            LiveResultRules.decide(90, 80, 10, 9, 1, true, false),
        )
        // Opponent also correct: still tied, next round.
        assertEquals(
            LiveResultRules.Decision.NEXT_TIEBREAK,
            LiveResultRules.decide(90, 90, 10, 10, 1, true, false),
        )
        // Opponent wrong: I win, finish now (no extra spare questions).
        assertEquals(
            LiveResultRules.Decision.FINISH,
            LiveResultRules.decide(90, 80, 10, 10, 1, true, false),
        )
    }

    @Test fun `still tied after three sudden-death rounds is a draw`() {
        assertEquals(
            LiveResultRules.Decision.FINISH,
            LiveResultRules.decide(110, 110, 12, 12, 3, false, false),
        )
    }

    @Test fun `expired wait finishes with the known score`() {
        assertEquals(
            LiveResultRules.Decision.FINISH,
            LiveResultRules.decide(80, 70, 9, 8, 0, true, waitExpired = true),
        )
    }

    // ---- 4. Near-repeat prevention + new-questions counter ----

    private fun bank(size: Int): List<Question> = (1..size).map {
        Question(
            id = it, category = "القرآن", difficulty = Difficulty.EASY,
            type = QuestionType.MCQ, questionText = "سؤال $it",
            options = listOf("أ", "ب"), correctIndex = 0, correctOrder = null,
            explanation = "شرح", source = "مصدر",
            enQuestion = null, enOptions = null, enExplanation = null, hifzType = null,
        )
    }

    @Test fun `training avoids recently played questions while fresh ones remain`() {
        val recent = (1..40).toSet()
        val picked = QuestionSelection.trainingQuestions(
            bank(50), count = 10, seed = 5, avoidIds = recent,
        )
        assertEquals(10, picked.size)
        assertTrue("picked a recent question: ${picked.map { it.id }}",
            picked.none { it.id in recent })
    }

    @Test fun `training falls back to recent questions only when the pool runs out`() {
        val recent = (1..45).toSet()
        val picked = QuestionSelection.trainingQuestions(
            bank(50), count = 10, seed = 5, avoidIds = recent,
        )
        assertEquals(10, picked.size)
        // All 5 fresh questions are in, the rest are recent fillers.
        assertTrue(picked.map { it.id }.containsAll(listOf(46, 47, 48, 49, 50)))
    }

    @Test fun `stream puts recent questions at the end`() {
        val recent = setOf(1, 2, 3)
        val stream = QuestionSelection.shuffledStream(bank(20), seed = 3, avoidIds = recent)
        assertEquals(20, stream.size)
        assertEquals(recent, stream.takeLast(3).map { it.id }.toSet())
    }

    @Test fun `seen ids merge keeps recent capped and counts new questions`() {
        val seen = SeenQuestionsRules.mergeSeen(listOf(1, 2, 3), listOf(3, 4))
        assertEquals(setOf(1, 2, 3, 4), seen)
        val recent = SeenQuestionsRules.mergeRecent(
            listOf(1, 2, 3), listOf(4, 5), cap = 4,
        )
        assertEquals(listOf(2, 3, 4, 5), recent)
        assertEquals(6, SeenQuestionsRules.newQuestionsCount(bankIds = (1..10).toList(), seenIds = seen))
        assertEquals("1,2,3", SeenQuestionsRules.encode(listOf(1, 2, 3)))
        assertEquals(listOf(1, 2, 3), SeenQuestionsRules.decode("1,2,3"))
        assertEquals(emptyList<Int>(), SeenQuestionsRules.decode(""))
        assertEquals(emptyList<Int>(), SeenQuestionsRules.decode(null))
    }
}
