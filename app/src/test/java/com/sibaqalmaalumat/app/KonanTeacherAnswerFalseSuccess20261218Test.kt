package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.usecase.TeacherRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Konan defect at 88b6016: a student's answer in a teacher session was
 * announced «أُرسلت إجابتك ✓» and its buttons disabled the moment it was
 * tapped, before the network result — TeacherViewModel ignored the
 * Boolean from TeacherRepository.submitAnswer, so a dropped connection
 * lost the answer while the student believed it had arrived and could
 * not retry. Success and the final lock now require a remote true; a
 * remote false is an honest failure with answering re-enabled.
 */
class KonanTeacherAnswerFalseSuccess20261218Test {

    @Test
    fun `tap alone never shows sent - only sending`() {
        val sending = TeacherRules.beginAnswer(
            TeacherRules.AnswerSubmission(), questionId = 7, chosenIndex = 2,
        )!!
        assertTrue(sending.isSending(7))
        assertFalse(sending.showsSent(7))
        assertFalse(sending.hasFailed(7))
        // Held while in flight so a double tap cannot double-submit.
        assertFalse(sending.canAnswer(7))
        assertNull(TeacherRules.beginAnswer(sending, questionId = 7, chosenIndex = 0))
    }

    @Test
    fun `failed remote update never shows sent and re-enables answering`() {
        val sending = TeacherRules.beginAnswer(
            TeacherRules.AnswerSubmission(), questionId = 7, chosenIndex = 2,
        )!!
        val failed = TeacherRules.completeAnswer(sending, questionId = 7, remoteOk = false)
        assertEquals(TeacherRules.AnswerPhase.FAILED, failed.phase)
        assertFalse(failed.showsSent(7))
        assertTrue(failed.hasFailed(7))
        // The student can answer again (or retry the same choice).
        assertTrue(failed.canAnswer(7))
        val retry = TeacherRules.beginAnswer(failed, questionId = 7, chosenIndex = 2)
        assertTrue(retry!!.isSending(7))
        assertFalse(retry.showsSent(7))
    }

    @Test
    fun `confirmed remote true shows sent and locks the question`() {
        val sending = TeacherRules.beginAnswer(
            TeacherRules.AnswerSubmission(), questionId = 7, chosenIndex = 1,
        )!!
        val sent = TeacherRules.completeAnswer(sending, questionId = 7, remoteOk = true)
        assertTrue(sent.showsSent(7))
        assertFalse(sent.canAnswer(7))
        assertNull(TeacherRules.beginAnswer(sent, questionId = 7, chosenIndex = 3))
        // The next question is unaffected by this question's lock.
        assertTrue(sent.canAnswer(8))
        assertFalse(sent.showsSent(8))
    }

    @Test
    fun `stale or duplicate completion cannot flip the state`() {
        val sending = TeacherRules.beginAnswer(
            TeacherRules.AnswerSubmission(), questionId = 8, chosenIndex = 0,
        )!!
        // A late result for the previous question must not mark this one.
        val untouched = TeacherRules.completeAnswer(sending, questionId = 7, remoteOk = true)
        assertTrue(untouched.isSending(8))
        assertFalse(untouched.showsSent(8))
        // A duplicate completion after failure stays failed.
        val failed = TeacherRules.completeAnswer(sending, questionId = 8, remoteOk = false)
        val again = TeacherRules.completeAnswer(failed, questionId = 8, remoteOk = true)
        assertTrue(again.hasFailed(8))
        assertFalse(again.showsSent(8))
    }
}
