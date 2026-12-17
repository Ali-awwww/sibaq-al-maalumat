package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.data.remote.Match
import com.sibaqalmaalumat.app.data.repository.AsyncRepository
import com.sibaqalmaalumat.app.domain.usecase.AsyncRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Konan defect at a835cc6: the async match card judged «دورك» from the
 * waiting/playing status alone, while the turn counter excluded expired
 * matches and playTurnByMatch had no expiry guard — a match past its
 * 48-hour window showed «دورك — العب» and its round still started.
 * Card, counter and play guard now share AsyncRepository.isMyTurn.
 */
class KonanAsyncExpired20261218Test {

    private val nowMs = Instant.parse("2026-12-18T00:00:00Z").toEpochMilli()

    private fun match(
        status: String,
        createdHoursAgo: Long,
        expiresAt: String? = null,
    ): Match = Match(
        id = "m1", roomId = "r1", player1Id = "me", player2Id = null,
        player1Score = 0, player2Score = 0,
        player1QuestionIndex = 0, player2QuestionIndex = 0,
        status = status, winnerId = null, matchType = "async",
        questionIds = listOf(1, 2, 3), expiresAt = expiresAt,
        challengeDate = null,
        createdAt = Instant.ofEpochMilli(nowMs - createdHoursAgo * 3_600_000L).toString(),
    )

    @Test
    fun `expired waiting match is not my turn and reads expired`() {
        val expired = match(status = "waiting", createdHoursAgo = 49)
        assertTrue(AsyncRepository.isExpired(expired, nowMs))
        assertFalse(AsyncRepository.isMyTurn(expired, nowMs))
        assertEquals("expired", AsyncRepository.effectiveStatus(expired, nowMs))
    }

    @Test
    fun `expired playing match is not my turn either`() {
        val expired = match(status = "playing", createdHoursAgo = 72)
        assertFalse(AsyncRepository.isMyTurn(expired, nowMs))
        assertEquals("expired", AsyncRepository.effectiveStatus(expired, nowMs))
    }

    @Test
    fun `live waiting match inside the window is still my turn`() {
        val live = match(status = "waiting", createdHoursAgo = 47)
        assertFalse(AsyncRepository.isExpired(live, nowMs))
        assertTrue(AsyncRepository.isMyTurn(live, nowMs))
        assertEquals("waiting", AsyncRepository.effectiveStatus(live, nowMs))
    }

    @Test
    fun `row expires_at wins over created plus 48h`() {
        val pastExpiry = Instant.ofEpochMilli(nowMs - 60_000L).toString()
        val expiredByRow = match(status = "waiting", createdHoursAgo = 1, expiresAt = pastExpiry)
        assertTrue(AsyncRepository.isExpired(expiredByRow, nowMs))
        assertFalse(AsyncRepository.isMyTurn(expiredByRow, nowMs))

        val futureExpiry = Instant.ofEpochMilli(nowMs + 60_000L).toString()
        val liveByRow = match(status = "waiting", createdHoursAgo = 49, expiresAt = futureExpiry)
        assertFalse(AsyncRepository.isExpired(liveByRow, nowMs))
        assertTrue(AsyncRepository.isMyTurn(liveByRow, nowMs))
    }

    @Test
    fun `finished and cancelled keep their label and are never my turn`() {
        val finished = match(status = "finished", createdHoursAgo = 49)
        assertFalse(AsyncRepository.isMyTurn(finished, nowMs))
        assertEquals("finished", AsyncRepository.effectiveStatus(finished, nowMs))

        val cancelled = match(status = "cancelled", createdHoursAgo = 1)
        assertFalse(AsyncRepository.isMyTurn(cancelled, nowMs))
        assertEquals("cancelled", AsyncRepository.effectiveStatus(cancelled, nowMs))
    }

    @Test
    fun `unreadable timestamps never invent an expiry`() {
        assertFalse(AsyncRules.isExpiredBy(expiresAtMs = null, createdAtMs = null, nowMs = nowMs))
        val broken = match(status = "waiting", createdHoursAgo = 49).copy(createdAt = "")
        assertFalse(AsyncRepository.isExpired(broken, nowMs))
        assertTrue(AsyncRepository.isMyTurn(broken, nowMs))
    }

    @Test
    fun `counter judgment and card judgment are the same function result`() {
        // The counter filters with isMyTurn(m, now); the card and the play
        // guard call isMyTurn(match). One judgment, no disagreement.
        val matches = listOf(
            match(status = "waiting", createdHoursAgo = 49),
            match(status = "waiting", createdHoursAgo = 2),
            match(status = "playing", createdHoursAgo = 50),
            match(status = "finished", createdHoursAgo = 2),
        )
        val counted = matches.filter { AsyncRepository.isMyTurn(it, nowMs) }
        assertEquals(1, counted.size)
        assertEquals("waiting", counted.single().status)
    }
}
