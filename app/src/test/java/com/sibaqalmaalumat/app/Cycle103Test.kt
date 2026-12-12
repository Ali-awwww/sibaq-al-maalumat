package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.domain.usecase.AntiCheatRules
import com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.0.3: minimum-answer-time anti-cheat + teacher session report. */
class Cycle103Test {

    // ---- Anti-cheat ----

    @Test fun onlineTooFastCorrectIsFlagged() {
        assertTrue(AntiCheatRules.isTooFast(RaceMode.RANDOM_ONLINE, true, 120))
        assertTrue(AntiCheatRules.isTooFast(RaceMode.FRIEND_ROOM, true, 399))
        assertTrue(AntiCheatRules.isTooFast(RaceMode.TEACHER, true, 0))
    }

    @Test fun humanSpeedIsNotFlagged() {
        assertFalse(AntiCheatRules.isTooFast(RaceMode.RANDOM_ONLINE, true, 400))
        assertFalse(AntiCheatRules.isTooFast(RaceMode.RANDOM_ONLINE, true, 2500))
    }

    @Test fun offlineNeverFlagged() {
        for (mode in listOf(RaceMode.TRAINING, RaceMode.SURVIVAL, RaceMode.CAMPAIGN,
            RaceMode.DAILY, RaceMode.TOURNAMENT, RaceMode.ASYNC, RaceMode.GHOST)) {
            assertFalse(mode.id, AntiCheatRules.isTooFast(mode, true, 50))
        }
    }

    @Test fun wrongAnswerNeverFlagged() {
        assertFalse(AntiCheatRules.isTooFast(RaceMode.RANDOM_ONLINE, false, 50))
    }

    @Test fun flaggedAnswerLosesOnlySpeedBonus() {
        // Scoring path used by RaceViewModel: beforeBot && !tooFast.
        assertEquals(5, Scoring.pointsForAnswer(true, beforeBot = false))
        assertEquals(10, Scoring.pointsForAnswer(true, beforeBot = true))
        assertEquals(10, Scoring.pointsForAnswer(true, beforeBot = false, doubled = true))
    }

    // ---- Teacher report ----

    private fun answers() = listOf(
        TeacherReportRules.Answer("سارة", 1, true),
        TeacherReportRules.Answer("سارة", 2, false),
        TeacherReportRules.Answer("عمر", 1, true),
        TeacherReportRules.Answer("عمر", 2, true),
        TeacherReportRules.Answer("ليان", 1, false),
    )

    @Test fun reportAggregatesStudentsSorted() {
        val r = TeacherReportRules.build(answers())
        assertEquals(listOf("عمر", "سارة", "ليان"), r.students.map { it.name })
        assertEquals(2, r.students[0].correct)
        assertEquals(100, r.students[0].percent)
        assertEquals(50, r.students[1].percent)
        assertEquals(0, r.students[2].percent)
    }

    @Test fun reportQuestionRates() {
        val r = TeacherReportRules.build(answers())
        assertEquals(2, r.questions.size)
        assertEquals(66, r.questions[0].percent) // 2 of 3 on q1
        assertEquals(50, r.questions[1].percent) // 1 of 2 on q2
    }

    @Test fun repeatedTapCountsOnce() {
        val r = TeacherReportRules.build(
            answers() + TeacherReportRules.Answer("ليان", 1, true)
        )
        val layan = r.students.first { it.name == "ليان" }
        assertEquals(1, layan.answered)
        assertEquals(0, layan.correct)
    }

    @Test fun emptyReportIsHonest() {
        val r = TeacherReportRules.build(emptyList())
        assertTrue(r.isEmpty)
        assertTrue(TeacherReportRules.toText(r) { null }.contains("لا إجابات"))
    }

    @Test fun reportTextContainsScoresAndRates() {
        val text = TeacherReportRules.toText(TeacherReportRules.build(answers())) { qid ->
            if (qid == 1) "ما أول سورة؟" else null
        }
        assertTrue(text.contains("عمر: 2 من 2 (100%)"))
        assertTrue(text.contains("ما أول سورة؟"))
        assertTrue(text.contains("سؤال 2"))
    }
}
