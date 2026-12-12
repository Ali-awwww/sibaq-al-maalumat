package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.usecase.AsyncRules
import com.sibaqalmaalumat.app.domain.usecase.GhostLink
import com.sibaqalmaalumat.app.domain.usecase.TeacherRules
import com.sibaqalmaalumat.app.domain.usecase.TeamRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Slice 7 rules (SPEC §4.11 async, §4.12 teams, §4.13 teacher).
 * Written red first: the rule objects do not exist yet.
 */
class Slice7RulesTest {

    // ---- Async (SPEC §4.11) ----

    @Test fun `async player counts are only 2 4 6 8`() {
        assertTrue(AsyncRules.isValidPlayerCount(2))
        assertTrue(AsyncRules.isValidPlayerCount(4))
        assertTrue(AsyncRules.isValidPlayerCount(6))
        assertTrue(AsyncRules.isValidPlayerCount(8))
        assertFalse(AsyncRules.isValidPlayerCount(3))
        assertFalse(AsyncRules.isValidPlayerCount(1))
        assertFalse(AsyncRules.isValidPlayerCount(9))
    }

    @Test fun `async match expires after forty-eight hours`() {
        val created = 1_000L
        val hour = 3_600_000L
        assertFalse(AsyncRules.isExpired(created, created + 47 * hour))
        assertTrue(AsyncRules.isExpired(created, created + 48 * hour + 1))
        assertTrue(AsyncRules.isExpired(created, created + 49 * hour))
    }

    @Test fun `async winner is highest score then lowest total duration`() {
        val scores = listOf(
            AsyncRules.PlayerScore("a", 50, 300_000L),
            AsyncRules.PlayerScore("b", 60, 400_000L),
            AsyncRules.PlayerScore("c", 60, 250_000L),
        )
        assertEquals("c", AsyncRules.winner(scores)?.playerId)
        assertEquals("a", AsyncRules.winner(scores.filter { it.playerId != "b" && it.playerId != "c" })?.playerId)
        assertEquals(null, AsyncRules.winner(emptyList()))
    }

    @Test fun `my turn means I have not submitted and the match is open`() {
        assertTrue(AsyncRules.isMyTurn(mySubmitted = false, status = "waiting", expired = false))
        assertFalse(AsyncRules.isMyTurn(mySubmitted = true, status = "waiting", expired = false))
        assertFalse(AsyncRules.isMyTurn(mySubmitted = false, status = "finished", expired = false))
        assertFalse(AsyncRules.isMyTurn(mySubmitted = false, status = "waiting", expired = true))
    }

    @Test fun `only the creator can cancel and only before anyone joined`() {
        assertTrue(AsyncRules.canCancel(isCreator = true, joinedCount = 1))
        assertFalse(AsyncRules.canCancel(isCreator = true, joinedCount = 2))
        assertFalse(AsyncRules.canCancel(isCreator = false, joinedCount = 1))
    }

    @Test fun `wrong-question rematch keeps only wrong or timed-out questions`() {
        val answers = listOf(
            AsyncRules.Answer(1, correct = true),
            AsyncRules.Answer(2, correct = false),
            AsyncRules.Answer(3, correct = false),
            AsyncRules.Answer(4, correct = true),
        )
        assertEquals(listOf(2, 3), AsyncRules.wrongQuestionIds(answers))
        assertEquals(emptyList<Int>(), AsyncRules.wrongQuestionIds(emptyList()))
    }

    // ---- Ghost link (SPEC §4.11) ----

    @Test fun `ghost link round-trips a finished round`() {
        val payload = GhostLink.Payload(
            matchId = "m1",
            playerName = "أحمد",
            questionIds = listOf(11, 22, 33),
            chosen = listOf(0, -1, 2),
            correct = listOf(true, false, true),
        )
        val link = GhostLink.encode(payload)
        assertTrue(link.startsWith("sibaqalmaalumat://ghost?d="))
        val decoded = GhostLink.decode(link.substringAfter("d="))
        assertEquals(payload, decoded)
        assertEquals(null, GhostLink.decode("not-base64!!!"))
        assertEquals(null, GhostLink.decode(""))
    }

    // ---- Teams (SPEC §2.2-ج, §4.12) ----

    @Test fun `there are exactly three fixed rival teams`() {
        assertEquals(3, TeamRules.RIVAL_TEAMS.size)
        assertTrue(TeamRules.RIVAL_TEAMS.map { it.name }.contains("فرسان الفجر"))
        assertTrue(TeamRules.RIVAL_TEAMS.map { it.name }.contains("نخبة السيرة"))
        assertTrue(TeamRules.RIVAL_TEAMS.map { it.name }.contains("حماة المعرفة"))
    }

    @Test fun `team total is the sum of member scores`() {
        assertEquals(150, TeamRules.teamTotal(listOf(50, 60, 40)))
        assertEquals(0, TeamRules.teamTotal(emptyList()))
    }

    @Test fun `ally points are three per correct answer`() {
        assertEquals(3, TeamRules.allyPointsForAnswer(correct = true))
        assertEquals(0, TeamRules.allyPointsForAnswer(correct = false))
        assertEquals(9, TeamRules.allyPointsForCorrectCount(3))
    }

    // ---- Teacher (SPEC §4.13, §3.6) ----

    @Test fun `teacher code is five digits`() {
        assertTrue(TeacherRules.isValidCode("12345"))
        assertFalse(TeacherRules.isValidCode("1234"))
        assertFalse(TeacherRules.isValidCode("123456"))
        assertFalse(TeacherRules.isValidCode("12a45"))
        assertFalse(TeacherRules.isValidCode(""))
        val code = TeacherRules.genCode()
        assertTrue(TeacherRules.isValidCode(code))
    }

    @Test fun `teacher session expires after twenty-four hours`() {
        val created = 1_000L
        val hour = 3_600_000L
        assertFalse(TeacherRules.isExpired(created, created + 23 * hour))
        assertTrue(TeacherRules.isExpired(created, created + 24 * hour + 1))
    }
}
